package com.mobilegh.data

import com.mobilegh.i18n.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

data class OfficialRecentInteraction(
    val isPullRequest: Boolean,
    val number: Int,
    val title: String,
    val state: String,
    val isDraft: Boolean = false,
    val merged: Boolean = false,
    val url: String = "",
    val repoOwner: String,
    val repoName: String,
    val repoAvatarUrl: String = "",
    val interaction: String,
    val occurredAt: String = "",
    val commentId: Int? = null,
) {
    val repoFullName: String get() = "$repoOwner/$repoName"
    val stableKey: String get() = "${if (isPullRequest) "pr" else "issue"}:$repoFullName#$number:$occurredAt"

    fun interactionLabel(): String = when (interaction.uppercase()) {
        "AUTHORED" -> tr("创建了")
        "REOPENED" -> tr("重新打开")
        "COMMENTED" -> tr("评论了")
        "RECEIVED_COMMENT" -> tr("收到评论")
        "COMMENT_EDITED" -> tr("编辑了评论")
        "RECEIVED_COMMENT_EDITED" -> tr("评论有更新")
        "REVIEW_COMMENTED" -> tr("评审了代码")
        "REVIEW_REQUESTED" -> tr("请求评审")
        "REVIEW_RECEIVED" -> tr("收到评审")
        "DEPLOYED" -> tr("部署了")
        "ASSIGNED" -> tr("被指派")
        "REFERENCED" -> tr("被提及")
        else -> tr("互动了")
    }
}

data class CloudRecentInteractionsState(
    val login: String? = null,
    val support: MobileCloudSupport = MobileCloudSupport.Unknown,
    val loading: Boolean = false,
    val syncedAtMs: Long = 0L,
    val lastError: String? = null,
    val items: List<OfficialRecentInteraction> = emptyList(),
)

/**
 * GitHub 官方移动端跨设备最近互动查询协议：`viewer.recentInteractions(limit)`。
 * 只读补充本机仓库访问历史，展示用户在网页或其他设备最近互动过的 Issue / Pull Request。
 */
internal class OfficialRecentInteractionsClient(
    private val activeAccount: () -> StarListAccount?,
    private val request: suspend (StarListAccount, String, JsonObject) -> JsonObject,
) {
    companion object {
        internal val SCHEMA_HINTS = listOf("recentInteractions")

        internal const val FETCH_QUERY = """
            query OfficialRecentInteractions(${'$'}limit: Int!) {
              viewer {
                login
                recentInteractions(limit: ${'$'}limit) {
                  interaction
                  occurredAt
                  commentId
                  interactable {
                    __typename
                    ... on Issue {
                      number
                      title
                      state
                      url
                      repository {
                        name
                        nameWithOwner
                        owner { login avatarUrl }
                      }
                    }
                    ... on PullRequest {
                      number
                      title
                      state
                      isDraft
                      merged
                      url
                      repository {
                        name
                        nameWithOwner
                        owner { login avatarUrl }
                      }
                    }
                  }
                }
              }
            }
        """

        internal fun parseItems(data: JsonObject): Pair<String, List<OfficialRecentInteraction>> {
            val viewer = data["viewer"] as? JsonObject ?: error(tr("未能完整加载 GitHub 最近的互动记录，请刷新后再试"))
            val login = (viewer["login"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val arr = viewer["recentInteractions"] as? JsonArray ?: return login to emptyList()
            val items = arr.mapNotNull { elem ->
                val obj = elem as? JsonObject ?: return@mapNotNull null
                val target = obj["interactable"] as? JsonObject ?: return@mapNotNull null
                val typename = (target["__typename"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                val isPr = typename == "PullRequest"
                if (!isPr && typename != "Issue") return@mapNotNull null
                val number = (target["number"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null
                val title = (target["title"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                val repo = target["repository"] as? JsonObject ?: return@mapNotNull null
                val ownerObj = repo["owner"] as? JsonObject
                val owner = (ownerObj?.get("login") as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                val name = (repo["name"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                if (owner.isBlank() || name.isBlank()) return@mapNotNull null
                OfficialRecentInteraction(
                    isPullRequest = isPr,
                    number = number,
                    title = title,
                    state = (target["state"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                    isDraft = (target["isDraft"] as? JsonPrimitive)?.booleanOrNull == true,
                    merged = (target["merged"] as? JsonPrimitive)?.booleanOrNull == true,
                    url = (target["url"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                    repoOwner = owner,
                    repoName = name,
                    repoAvatarUrl = (ownerObj?.get("avatarUrl") as? JsonPrimitive)?.contentOrNull.orEmpty(),
                    interaction = (obj["interaction"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                    occurredAt = (obj["occurredAt"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                    commentId = (obj["commentId"] as? JsonPrimitive)?.intOrNull,
                )
            }
            return login to items
        }
    }

    private fun checkAccount(account: StarListAccount) {
        check(account.matches(activeAccount())) { tr("账号已切换或退出") }
    }

    suspend fun fetch(account: StarListAccount, limit: Int = 25): List<OfficialRecentInteraction> {
        currentCoroutineContext().ensureActive()
        checkAccount(account)
        val data = request(account, FETCH_QUERY, buildJsonObject { put("limit", limit.coerceIn(1, 50)) })
        checkAccount(account)
        val (login, items) = parseItems(data)
        check(login.isBlank() || login.equals(account.login, ignoreCase = true)) {
            tr("GitHub 最近的互动记录属于其他账号，请检查登录账号")
        }
        return items
    }
}

object OfficialRecentInteractions {
    private const val SYNC_TTL_MS = 30_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()

    private val mutableState = MutableStateFlow(CloudRecentInteractionsState())
    val state = mutableState.asStateFlow()

    private val client = OfficialRecentInteractionsClient(StarListAccount::current) { account, query, vars ->
        MobileGraphQL.execute(
            account = account,
            query = query,
            variables = vars,
            schemaHints = OfficialRecentInteractionsClient.SCHEMA_HINTS,
            fallbackError = tr("GitHub 最近互动同步失败"),
        )
    }

    private fun resetIfAccountChanged(login: String?) {
        if (!mutableState.value.login.equals(login, ignoreCase = true)) {
            mutableState.value = CloudRecentInteractionsState(login = login)
        }
    }

    fun syncAsync(force: Boolean = false) {
        scope.launch { runCatching { syncFromCloud(force = force) } }
    }

    suspend fun syncFromCloud(force: Boolean = false, limit: Int = 25): CloudRecentInteractionsState = mutex.withLock {
        val account = StarListAccount.current() ?: run {
            mutableState.value = CloudRecentInteractionsState()
            return@withLock mutableState.value
        }
        resetIfAccountChanged(account.login)
        val cur = mutableState.value
        val now = System.currentTimeMillis()
        if (!force && cur.support != MobileCloudSupport.Unknown && now - cur.syncedAtMs < SYNC_TTL_MS) {
            return@withLock cur
        }
        mutableState.value = cur.copy(login = account.login, loading = true, lastError = null)
        try {
            val items = client.fetch(account, limit)
            val next = CloudRecentInteractionsState(
                login = account.login,
                support = MobileCloudSupport.Supported,
                loading = false,
                syncedAtMs = System.currentTimeMillis(),
                lastError = null,
                items = items,
            )
            mutableState.value = next
            next
        } catch (e: CancellationException) {
            mutableState.value = mutableState.value.copy(loading = false)
            throw e
        } catch (_: MobileGraphQLUnavailableException) {
            val next = CloudRecentInteractionsState(
                login = account.login,
                support = MobileCloudSupport.Unavailable,
                loading = false,
                syncedAtMs = System.currentTimeMillis(),
                lastError = null,
                items = emptyList(),
            )
            mutableState.value = next
            next
        } catch (e: Throwable) {
            val next = mutableState.value.copy(
                login = account.login,
                loading = false,
                lastError = e.message ?: tr("GitHub 最近互动同步失败"),
            )
            mutableState.value = next
            next
        }
    }
}
