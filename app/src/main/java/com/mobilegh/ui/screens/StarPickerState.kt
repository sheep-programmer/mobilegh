package com.mobilegh.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mobilegh.data.GitHubStarList
import com.mobilegh.data.GitHub
import com.mobilegh.i18n.trf
import com.mobilegh.data.Repo
import com.mobilegh.data.RepositoryListMemberships
import com.mobilegh.data.StarListAccount
import com.mobilegh.data.StarListCache
import com.mobilegh.data.UserLists
import com.mobilegh.data.browseKey
import com.mobilegh.nav.Loader
import com.mobilegh.nav.friendly
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext

internal class StarPickerState {
    companion object {
        private val scope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }

        /** 操作已由用户确认，关闭选择器或离开页面均不取消保存。 */
        fun <T> saveInBackground(
            account: StarListAccount, onSuccess: (T) -> Unit, onError: (String) -> Unit,
            write: suspend () -> T,
        ) {
            scope.launch {
                val result = try {
                    withContext(Dispatchers.IO) { write() }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    if (account.matches(StarListAccount.current())) onError(failure.friendly())
                    return@launch
                }
                if (account.matches(StarListAccount.current())) onSuccess(result)
            }
        }

        // 浏览仓库不应挤掉全部 Star/列表页的分页快照。只淘汰没有正在处理操作的选择器。
        @Synchronized
        fun forRepo(account: StarListAccount, repo: Repo): StarPickerState {
            val key = browseKey(repo.id, repo.owner.login.lowercase(), repo.name.lowercase())
            val slot = StarListCache.snapshot<LinkedHashMap<String, StarPickerState>>(
                browseKey("star-pickers", account.login.lowercase()), account.generation,
            )
            val states = slot.value ?: LinkedHashMap<String, StarPickerState>(16, 0.75f, true).also { slot.value = it }
            states[key]?.let { return it }
            while (states.size >= 16) {
                val idle = states.entries.firstOrNull { (_, state) ->
                    !state.busy && !state.saving && state.starTarget == null
                } ?: break
                states.remove(idle.key)
            }
            return StarPickerState().also { states[key] = it }
        }
    }

    private var revision = -1L
    private var starRevision = -1L
    private var verifiedAt = 0L
    private var busy = false
    private var starWrite: Job? = null
    var starTarget by mutableStateOf<Boolean?>(null)
        private set
    var creating by mutableStateOf(false)
        private set
    private var failed = emptyMap<String, Boolean>()
    private var edits by mutableStateOf(emptyMap<String, Boolean>())
    var confirmed by mutableStateOf<RepositoryListMemberships?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    val pending get() = edits.isNotEmpty()
    val saving get() = creating || pending
    val applied get() = confirmed?.memberships.orEmpty()

    fun checked(id: String) = edits[id] ?: (id in applied)

    // Star 和列表选择共用仓库状态。页面弹出或关闭不会取消先前已确认的操作。
    fun changeStar(
        account: StarListAccount, repo: Repo, target: Boolean,
        onSuccess: () -> Unit, onFailure: (String) -> Unit,
    ) {
        if (starTarget != null || !account.matches(StarListAccount.current())) return
        starTarget = target
        verifiedAt = 0L
        starWrite = scope.launch {
            try {
                GitHub.star(repo.owner.login, repo.name, target)
                if (account.matches(StarListAccount.current())) {
                    confirmed = confirmed?.copy(starred = target)
                    verifiedAt = 0L
                    onSuccess()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (account.matches(StarListAccount.current())) onFailure(failure.friendly())
            } finally {
                starTarget = null
            }
        }
    }

    suspend fun awaitStar() {
        starWrite?.join()
    }

    fun createAndAdd(
        account: StarListAccount, repo: Repo, catalog: Loader<List<GitHubStarList>>, mine: Boolean,
        name: String, description: String, privateList: Boolean, notify: (String) -> Unit,
    ) {
        if (creating) return
        creating = true
        saveInBackground(account, onSuccess = { list ->
            val current = starListCatalogSnapshot(account).value ?: catalog.data.orEmpty()
            val updated = (current + list).distinctBy { it.id }
            catalog.accept(updated)
            updateStarListCatalogSnapshot(account, updated)
            // 创建列表和加入仓库是连续的两次写入，交接时不能短暂显示为已保存。
            edits = edits + (list.id to true)
            creating = false
            sync(account, repo, catalog, mine, notify)
        }, onError = {
            creating = false
            notify(trf("新建列表「{0}」失败：{1}", name, it))
        }) { UserLists.create(account, name, description, privateList) }
    }

    fun toggle(id: String) {
        failed = emptyMap()
        error = null
        edits = edits + (id to !checked(id))
    }

    fun retry() {
        edits = failed
        failed = emptyMap()
        error = null
        verifiedAt = 0L
    }

    private fun fresh(maxAgeMs: Long) = revision == UserLists.changes.value && starRevision == StarListCache.starRevision &&
        System.currentTimeMillis() - verifiedAt in 0..maxAgeMs

    fun accept(data: RepositoryListMemberships, listsVersion: Long, starsVersion: Long) {
        confirmed = data
        revision = listsVersion
        starRevision = starsVersion
        verifiedAt = System.currentTimeMillis()
        edits = edits.filter { (id, wanted) -> wanted != (id in data.memberships) }
        failed = failed.filter { (id, wanted) -> wanted != (id in data.memberships) }
        if (failed.isEmpty()) error = null
    }

    fun sync(
        account: StarListAccount, repo: Repo, catalog: Loader<List<GitHubStarList>>,
        mine: Boolean, notify: (String) -> Unit,
    ) {
        if (busy || !pending && fresh(120_000L)) return
        busy = true
        scope.launch {
            try {
                awaitStar()
                if (!pending || confirmed == null) {
                    val listsVersion = UserLists.changes.value
                    val starsVersion = StarListCache.starRevision
                    val data = withContext(Dispatchers.IO) {
                        UserLists.memberships(account, repo.owner.login, repo.name)
                    }
                    if (!account.matches(StarListAccount.current())) return@launch
                    accept(data, listsVersion, starsVersion)
                }
                while (pending) {
                    awaitStar()
                    val before = applied
                    val starsVersion = StarListCache.starRevision
                    val requested = edits
                    val lists = starListCatalogSnapshot(account).value ?: catalog.data.orEmpty()
                    // 等待写锁时其他页面也可能更改归属，取得锁之后再核对快照版本。
                    val recent = confirmed
                    val readAt = verifiedAt
                    val listVersion = revision
                    val starVersion = starRevision
                    val result = withContext(Dispatchers.IO) {
                        UserLists.editPicker(account, repo, lists, requested, mine) {
                            recent?.takeIf {
                                listVersion == UserLists.changes.value && starVersion == StarListCache.starRevision &&
                                    System.currentTimeMillis() - readAt in 0..1_500L
                            }
                        }
                    }
                    if (!account.matches(StarListAccount.current())) return@launch
                    accept(result, UserLists.changes.value, starsVersion)
                    val current = starListCatalogSnapshot(account).value ?: catalog.data.orEmpty()
                    val previous = before.intersect(requested.keys)
                    val appliedEdits = result.memberships.intersect(requested.keys)
                    val updated = applyStarListCountDelta(current, previous, appliedEdits)
                    catalog.accept(updated)
                    updateStarListCatalogSnapshot(account, updated)
                    if (!pending) starListChangeMessage(previous, appliedEdits, updated)?.let(notify)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (!account.matches(StarListAccount.current())) return@launch
                val writing = pending
                if (writing) failed = edits
                edits = emptyMap()
                verifiedAt = 0L
                error = failure.friendly()
                if (writing) notify(trf("没能确认 {0} 的列表更改是否已保存。请重新打开列表检查或重试。{1}", repo.name, failure.friendly()))
            } finally {
                busy = false
            }
        }
    }
}
