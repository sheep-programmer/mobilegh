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
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.time.DayOfWeek
import java.time.ZoneId

data class MobilePushPreferences(
    val getsDirectMentions: Boolean = true,
    val getsAssignments: Boolean = true,
    val getsReviewRequests: Boolean = true,
    val getsPullRequestReviews: Boolean = true,
    val getsDeploymentRequests: Boolean = true,
    val getsCiActivity: Boolean = true,
    val getsCiFailedOnly: Boolean = true,
    val getsReleases: Boolean = false,
    val scheduledNotifications: Boolean = false,
)

data class WebNotificationPreferences(
    val getsParticipatingWeb: Boolean = true,
    val getsWatchingWeb: Boolean = true,
    val getsVulnerabilityAlertsWeb: Boolean = true,
    val getsDirectMentionMobilePush: Boolean = true,
    val getsParticipatingEmail: Boolean = true,
    val getsWatchingEmail: Boolean = true,
    val enabledCiNotifications: Boolean = true,
)

data class CloudPushSchedule(
    val id: String,
    val day: DayOfWeek,
    val startTime: String,
    val endTime: String,
    val timeZone: String = "",
)

data class OfficialPushSettingsSnapshot(
    val login: String,
    val mobileTimeZone: String? = null,
    val push: MobilePushPreferences = MobilePushPreferences(),
    val web: WebNotificationPreferences = WebNotificationPreferences(),
    val schedules: List<CloudPushSchedule> = emptyList(),
)

data class CloudPushSettingsState(
    val login: String? = null,
    val support: MobileCloudSupport = MobileCloudSupport.Unknown,
    val syncing: Boolean = false,
    val saving: Boolean = false,
    val syncedAtMs: Long = 0L,
    val lastError: String? = null,
    val snapshot: OfficialPushSettingsSnapshot? = null,
)

internal data class ScheduleDiff(
    val toCreateDays: List<DayOfWeek>,
    val toUpdateDays: List<DayOfWeek>,
    val toDeleteIds: List<String>,
)

/**
 * GitHub 官方移动端推送偏好、工作时间排班、时区及全局通知设置同步协议：
 * - 读：`viewer.mobilePushNotificationSettings`、`viewer.mobilePushNotificationSchedules`、`viewer.mobileTimeZone`、`viewer.notificationSettings`
 * - 写：`updateMobilePushNotificationSettings`、`create/update/deleteMobilePushNotificationSchedules`、`updateUserMobileTimeZone`、`updateNotificationSettings`
 */
internal class OfficialPushSettingsClient(
    private val activeAccount: () -> StarListAccount?,
    private val request: suspend (StarListAccount, String, JsonObject) -> JsonObject,
) {
    companion object {
        internal val SCHEMA_HINTS = listOf(
            "mobilePushNotificationSettings",
            "mobilePushNotificationSchedules",
            "mobileTimeZone",
            "notificationSettings",
            "updateMobilePushNotificationSettings",
            "createMobilePushNotificationSchedules",
            "updateMobilePushNotificationSchedules",
            "deleteMobilePushNotificationSchedule",
            "updateUserMobileTimeZone",
            "updateNotificationSettings",
        )

        internal const val FETCH_QUERY = """
            query OfficialPushAndNotificationSettings {
              viewer {
                login
                mobileTimeZone
                mobilePushNotificationSettings {
                  getsDirectMentions
                  getsAssignments
                  getsReviewRequests
                  getsPullRequestReviews
                  getsDeploymentRequests
                  getsCiActivity
                  getsCiFailedOnly
                  getsReleases
                  scheduledNotifications
                }
                mobilePushNotificationSchedules(first: 20) {
                  nodes {
                    id
                    day
                    startTime
                    endTime
                    timeZone
                  }
                }
                notificationSettings {
                  enabledCiNotifications
                  getsDirectMentionMobilePush
                  getsParticipatingEmail
                  getsParticipatingWeb
                  getsVulnerabilityAlertsWeb
                  getsWatchingEmail
                  getsWatchingWeb
                }
              }
            }
        """

        internal const val UPDATE_MOBILE_PUSH_MUTATION = """
            mutation UpdateMobilePushNotificationSettings(
              ${'$'}getDirectMentions: Boolean,
              ${'$'}getAssignments: Boolean,
              ${'$'}getReviewRequests: Boolean,
              ${'$'}getPullRequestReviews: Boolean,
              ${'$'}getDeploymentRequests: Boolean,
              ${'$'}getCiActivity: Boolean,
              ${'$'}getCiFailedOnly: Boolean,
              ${'$'}getReleases: Boolean,
              ${'$'}scheduledNotifications: Boolean
            ) {
              updateMobilePushNotificationSettings(input: {
                getDirectMentions: ${'$'}getDirectMentions,
                getAssignments: ${'$'}getAssignments,
                getReviewRequests: ${'$'}getReviewRequests,
                getPullRequestReviews: ${'$'}getPullRequestReviews,
                getDeploymentRequests: ${'$'}getDeploymentRequests,
                getCiActivity: ${'$'}getCiActivity,
                getCiFailedOnly: ${'$'}getCiFailedOnly,
                getReleases: ${'$'}getReleases,
                scheduledNotifications: ${'$'}scheduledNotifications
              }) {
                clientMutationId
              }
            }
        """

        internal const val UPDATE_WEB_NOTIFICATION_MUTATION = """
            mutation UpdateNotificationSettings(
              ${'$'}getsParticipatingWeb: Boolean,
              ${'$'}getsWatchingWeb: Boolean,
              ${'$'}getsVulnerabilityAlertsWeb: Boolean,
              ${'$'}getsDirectMentionMobilePush: Boolean
            ) {
              updateNotificationSettings(input: {
                getsParticipatingWeb: ${'$'}getsParticipatingWeb,
                getsWatchingWeb: ${'$'}getsWatchingWeb,
                getsVulnerabilityAlertsWeb: ${'$'}getsVulnerabilityAlertsWeb,
                getsDirectMentionMobilePush: ${'$'}getsDirectMentionMobilePush
              }) {
                clientMutationId
              }
            }
        """

        internal const val UPDATE_TIME_ZONE_MUTATION = """
            mutation UpdateUserMobileTimeZone(${'$'}timeZone: String!) {
              updateUserMobileTimeZone(input: { timeZone: ${'$'}timeZone }) {
                clientMutationId
              }
            }
        """

        internal const val CREATE_SCHEDULES_MUTATION = """
            mutation CreateMobilePushNotificationSchedules(
              ${'$'}days: [DayOfWeek!]!,
              ${'$'}startTime: MobilePushScheduleTime!,
              ${'$'}endTime: MobilePushScheduleTime!
            ) {
              createMobilePushNotificationSchedules(input: {
                days: ${'$'}days,
                startTime: ${'$'}startTime,
                endTime: ${'$'}endTime
              }) {
                clientMutationId
              }
            }
        """

        internal const val UPDATE_SCHEDULES_MUTATION = """
            mutation UpdateMobilePushNotificationSchedules(
              ${'$'}days: [DayOfWeek!]!,
              ${'$'}startTime: MobilePushScheduleTime!,
              ${'$'}endTime: MobilePushScheduleTime!
            ) {
              updateMobilePushNotificationSchedules(input: {
                days: ${'$'}days,
                startTime: ${'$'}startTime,
                endTime: ${'$'}endTime
              }) {
                clientMutationId
              }
            }
        """

        internal const val DELETE_SCHEDULE_MUTATION = """
            mutation DeleteMobilePushNotificationSchedule(${'$'}id: ID!) {
              deleteMobilePushNotificationSchedule(input: { id: ${'$'}id }) {
                clientMutationId
              }
            }
        """

        internal fun parseTimeToMinute(raw: String?): Int? {
            val parts = raw?.trim()?.split(':') ?: return null
            if (parts.size < 2) return null
            val h = parts[0].toIntOrNull() ?: return null
            val m = parts[1].toIntOrNull() ?: return null
            if (h !in 0..23 || m !in 0..59) return null
            return h * 60 + m
        }

        internal fun formatMinute(minute: Int): String {
            val clamped = minute.coerceIn(0, 23 * 60 + 59)
            return "%02d:%02d".format(clamped / 60, clamped % 60)
        }

        internal fun toWorkingHours(
            scheduledEnabled: Boolean,
            schedules: List<CloudPushSchedule>,
            fallback: WorkingHours = WorkingHours(),
        ): WorkingHours {
            if (schedules.isEmpty()) {
                return fallback.copy(enabled = scheduledEnabled)
            }
            val first = schedules.first()
            val start = parseTimeToMinute(first.startTime) ?: fallback.startMinute
            val end = parseTimeToMinute(first.endTime) ?: fallback.endMinute
            val days = schedules.mapTo(LinkedHashSet()) { it.day }
            return WorkingHours(
                enabled = scheduledEnabled,
                startMinute = start,
                endMinute = end,
                days = if (days.isEmpty()) fallback.days else days,
            )
        }

        internal fun diffSchedules(
            existing: List<CloudPushSchedule>,
            targetDays: Set<DayOfWeek>,
            startTime: String,
            endTime: String,
        ): ScheduleDiff {
            val existingByDay = existing.associateBy { it.day }
            val toDeleteIds = existing.filter { it.day !in targetDays }.map { it.id }
            val toCreateDays = DayOfWeek.entries.filter { it in targetDays && it !in existingByDay }
            val toUpdateDays = DayOfWeek.entries.filter { day ->
                val cur = existingByDay[day] ?: return@filter false
                day in targetDays && (cur.startTime != startTime || cur.endTime != endTime)
            }
            return ScheduleDiff(toCreateDays, toUpdateDays, toDeleteIds)
        }

        internal fun parseSnapshot(data: JsonObject): OfficialPushSettingsSnapshot {
            val viewer = data["viewer"] as? JsonObject ?: error(tr("未能完整加载 GitHub 推送设置，请刷新后再试"))
            val login = (viewer["login"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val tz = (viewer["mobileTimeZone"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

            val pushObj = viewer["mobilePushNotificationSettings"] as? JsonObject
            val push = if (pushObj == null) MobilePushPreferences() else MobilePushPreferences(
                getsDirectMentions = (pushObj["getsDirectMentions"] as? JsonPrimitive)?.booleanOrNull ?: true,
                getsAssignments = (pushObj["getsAssignments"] as? JsonPrimitive)?.booleanOrNull ?: true,
                getsReviewRequests = (pushObj["getsReviewRequests"] as? JsonPrimitive)?.booleanOrNull ?: true,
                getsPullRequestReviews = (pushObj["getsPullRequestReviews"] as? JsonPrimitive)?.booleanOrNull ?: true,
                getsDeploymentRequests = (pushObj["getsDeploymentRequests"] as? JsonPrimitive)?.booleanOrNull ?: true,
                getsCiActivity = (pushObj["getsCiActivity"] as? JsonPrimitive)?.booleanOrNull ?: true,
                getsCiFailedOnly = (pushObj["getsCiFailedOnly"] as? JsonPrimitive)?.booleanOrNull ?: true,
                getsReleases = (pushObj["getsReleases"] as? JsonPrimitive)?.booleanOrNull ?: false,
                scheduledNotifications = (pushObj["scheduledNotifications"] as? JsonPrimitive)?.booleanOrNull ?: false,
            )

            val webObj = viewer["notificationSettings"] as? JsonObject
            val web = if (webObj == null) WebNotificationPreferences() else WebNotificationPreferences(
                getsParticipatingWeb = (webObj["getsParticipatingWeb"] as? JsonPrimitive)?.booleanOrNull ?: true,
                getsWatchingWeb = (webObj["getsWatchingWeb"] as? JsonPrimitive)?.booleanOrNull ?: true,
                getsVulnerabilityAlertsWeb = (webObj["getsVulnerabilityAlertsWeb"] as? JsonPrimitive)?.booleanOrNull ?: true,
                getsDirectMentionMobilePush = (webObj["getsDirectMentionMobilePush"] as? JsonPrimitive)?.booleanOrNull ?: true,
                getsParticipatingEmail = (webObj["getsParticipatingEmail"] as? JsonPrimitive)?.booleanOrNull ?: true,
                getsWatchingEmail = (webObj["getsWatchingEmail"] as? JsonPrimitive)?.booleanOrNull ?: true,
                enabledCiNotifications = (webObj["enabledCiNotifications"] as? JsonPrimitive)?.booleanOrNull ?: true,
            )

            val schedNodes = (viewer["mobilePushNotificationSchedules"] as? JsonObject)?.get("nodes") as? JsonArray
            val schedules = schedNodes.orEmpty().mapNotNull { elem ->
                val obj = elem as? JsonObject ?: return@mapNotNull null
                val id = (obj["id"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val dayName = (obj["day"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                val day = runCatching { DayOfWeek.valueOf(dayName.uppercase()) }.getOrNull() ?: return@mapNotNull null
                val startTime = (obj["startTime"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val endTime = (obj["endTime"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                CloudPushSchedule(
                    id = id,
                    day = day,
                    startTime = startTime,
                    endTime = endTime,
                    timeZone = (obj["timeZone"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                )
            }
            return OfficialPushSettingsSnapshot(login, tz, push, web, schedules)
        }
    }

    private fun checkAccount(account: StarListAccount) {
        check(account.matches(activeAccount())) { tr("账号已切换或退出") }
    }

    private suspend fun call(account: StarListAccount, query: String, vars: JsonObject = JsonObject(emptyMap())): JsonObject {
        currentCoroutineContext().ensureActive()
        checkAccount(account)
        val data = request(account, query, vars)
        checkAccount(account)
        return data
    }

    suspend fun fetch(account: StarListAccount): OfficialPushSettingsSnapshot {
        val data = call(account, FETCH_QUERY)
        val snap = parseSnapshot(data)
        check(snap.login.isBlank() || snap.login.equals(account.login, ignoreCase = true)) {
            tr("GitHub 推送设置属于其他账号，请检查登录账号")
        }
        return snap
    }

    suspend fun updateMobilePush(account: StarListAccount, prefs: MobilePushPreferences) {
        val vars = buildJsonObject {
            put("getDirectMentions", prefs.getsDirectMentions)
            put("getAssignments", prefs.getsAssignments)
            put("getReviewRequests", prefs.getsReviewRequests)
            put("getPullRequestReviews", prefs.getsPullRequestReviews)
            put("getDeploymentRequests", prefs.getsDeploymentRequests)
            put("getCiActivity", prefs.getsCiActivity)
            put("getCiFailedOnly", prefs.getsCiFailedOnly)
            put("getReleases", prefs.getsReleases)
            put("scheduledNotifications", prefs.scheduledNotifications)
        }
        call(account, UPDATE_MOBILE_PUSH_MUTATION, vars)
    }

    suspend fun updateWebSettings(account: StarListAccount, prefs: WebNotificationPreferences) {
        val vars = buildJsonObject {
            put("getsParticipatingWeb", prefs.getsParticipatingWeb)
            put("getsWatchingWeb", prefs.getsWatchingWeb)
            put("getsVulnerabilityAlertsWeb", prefs.getsVulnerabilityAlertsWeb)
            put("getsDirectMentionMobilePush", prefs.getsDirectMentionMobilePush)
        }
        call(account, UPDATE_WEB_NOTIFICATION_MUTATION, vars)
    }

    suspend fun updateTimeZone(account: StarListAccount, timeZone: String) {
        if (timeZone.isBlank()) return
        call(account, UPDATE_TIME_ZONE_MUTATION, buildJsonObject { put("timeZone", timeZone) })
    }

    suspend fun createSchedules(account: StarListAccount, days: List<DayOfWeek>, startTime: String, endTime: String) {
        if (days.isEmpty()) return
        val vars = buildJsonObject {
            put("days", buildJsonArray { days.forEach { add(JsonPrimitive(it.name)) } })
            put("startTime", startTime)
            put("endTime", endTime)
        }
        call(account, CREATE_SCHEDULES_MUTATION, vars)
    }

    suspend fun updateSchedules(account: StarListAccount, days: List<DayOfWeek>, startTime: String, endTime: String) {
        if (days.isEmpty()) return
        val vars = buildJsonObject {
            put("days", buildJsonArray { days.forEach { add(JsonPrimitive(it.name)) } })
            put("startTime", startTime)
            put("endTime", endTime)
        }
        call(account, UPDATE_SCHEDULES_MUTATION, vars)
    }

    suspend fun deleteSchedule(account: StarListAccount, id: String) {
        call(account, DELETE_SCHEDULE_MUTATION, buildJsonObject { put("id", id) })
    }
}

/**
 * GitHub 官方推送偏好与工作时段排班双向同步中枢。
 */
object OfficialPushSettings {
    private const val SYNC_TTL_MS = 30_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()
    private val writeMutex = Mutex()

    private val mutableState = MutableStateFlow(CloudPushSettingsState())
    val state = mutableState.asStateFlow()

    private val client = OfficialPushSettingsClient(StarListAccount::current) { account, query, vars ->
        MobileGraphQL.execute(
            account = account,
            query = query,
            variables = vars,
            schemaHints = OfficialPushSettingsClient.SCHEMA_HINTS,
            fallbackError = tr("GitHub 推送设置同步失败"),
        )
    }

    private fun resetIfAccountChanged(login: String?) {
        if (!mutableState.value.login.equals(login, ignoreCase = true)) {
            mutableState.value = CloudPushSettingsState(login = login)
        }
    }

    fun syncAsync(force: Boolean = false) {
        scope.launch { runCatching { syncFromCloud(force = force) } }
    }

    suspend fun syncFromCloud(force: Boolean = false): CloudPushSettingsState = syncMutex.withLock {
        val account = StarListAccount.current() ?: run {
            mutableState.value = CloudPushSettingsState()
            return@withLock mutableState.value
        }
        resetIfAccountChanged(account.login)
        val cur = mutableState.value
        val now = System.currentTimeMillis()
        if (!force && cur.support != MobileCloudSupport.Unknown && now - cur.syncedAtMs < SYNC_TTL_MS) {
            return@withLock cur
        }
        mutableState.value = cur.copy(login = account.login, syncing = true, lastError = null)
        try {
            val snap = client.fetch(account)
            if (account.matches(StarListAccount.current())) {
                // 云端存在排班配置时，将云端工作时间同步进本机后台通知排班
                if (snap.schedules.isNotEmpty() || snap.push.scheduledNotifications) {
                    val curLocal = BackgroundNotificationSettings.config
                    val cloudHours = OfficialPushSettingsClient.toWorkingHours(
                        scheduledEnabled = snap.push.scheduledNotifications,
                        schedules = snap.schedules,
                        fallback = curLocal.workingHours,
                    )
                    if (cloudHours != curLocal.workingHours) {
                        BackgroundNotificationSettings.save(curLocal.copy(workingHours = cloudHours))
                    }
                }
            }
            val next = CloudPushSettingsState(
                login = account.login,
                support = MobileCloudSupport.Supported,
                syncing = false,
                syncedAtMs = System.currentTimeMillis(),
                lastError = null,
                snapshot = snap,
            )
            mutableState.value = next
            next
        } catch (e: CancellationException) {
            mutableState.value = mutableState.value.copy(syncing = false)
            throw e
        } catch (_: MobileGraphQLUnavailableException) {
            val next = CloudPushSettingsState(
                login = account.login,
                support = MobileCloudSupport.Unavailable,
                syncing = false,
                syncedAtMs = System.currentTimeMillis(),
                lastError = null,
            )
            mutableState.value = next
            next
        } catch (e: Throwable) {
            val next = mutableState.value.copy(
                login = account.login,
                syncing = false,
                lastError = e.message ?: tr("GitHub 推送设置同步失败"),
            )
            mutableState.value = next
            next
        }
    }

    suspend fun updateMobilePush(transform: (MobilePushPreferences) -> MobilePushPreferences): Boolean = writeMutex.withLock {
        val account = StarListAccount.current() ?: return@withLock false
        resetIfAccountChanged(account.login)
        val curSnap = mutableState.value.snapshot ?: return@withLock false
        val nextPush = transform(curSnap.push)
        mutableState.value = mutableState.value.copy(saving = true, lastError = null)
        try {
            client.updateMobilePush(account, nextPush)
            mutableState.value = mutableState.value.copy(
                saving = false,
                support = MobileCloudSupport.Supported,
                syncedAtMs = System.currentTimeMillis(),
                snapshot = curSnap.copy(push = nextPush),
            )
            true
        } catch (e: CancellationException) {
            mutableState.value = mutableState.value.copy(saving = false)
            throw e
        } catch (_: MobileGraphQLUnavailableException) {
            mutableState.value = mutableState.value.copy(saving = false, support = MobileCloudSupport.Unavailable)
            false
        } catch (e: Throwable) {
            mutableState.value = mutableState.value.copy(saving = false, lastError = e.message)
            throw e
        }
    }

    suspend fun updateWebSettings(transform: (WebNotificationPreferences) -> WebNotificationPreferences): Boolean = writeMutex.withLock {
        val account = StarListAccount.current() ?: return@withLock false
        resetIfAccountChanged(account.login)
        val curSnap = mutableState.value.snapshot ?: return@withLock false
        val nextWeb = transform(curSnap.web)
        mutableState.value = mutableState.value.copy(saving = true, lastError = null)
        try {
            client.updateWebSettings(account, nextWeb)
            mutableState.value = mutableState.value.copy(
                saving = false,
                support = MobileCloudSupport.Supported,
                syncedAtMs = System.currentTimeMillis(),
                snapshot = curSnap.copy(web = nextWeb),
            )
            true
        } catch (e: CancellationException) {
            mutableState.value = mutableState.value.copy(saving = false)
            throw e
        } catch (_: MobileGraphQLUnavailableException) {
            mutableState.value = mutableState.value.copy(saving = false, support = MobileCloudSupport.Unavailable)
            false
        } catch (e: Throwable) {
            mutableState.value = mutableState.value.copy(saving = false, lastError = e.message)
            throw e
        }
    }

    /** 将本机工作时间排班与时区双向同步至 GitHub 官方移动端排班接口。 */
    suspend fun syncWorkingHoursToCloud(
        workingHours: WorkingHours,
        timeZoneId: String = ZoneId.systemDefault().id,
    ): Boolean = writeMutex.withLock {
        val account = StarListAccount.current() ?: return@withLock false
        resetIfAccountChanged(account.login)
        if (mutableState.value.support == MobileCloudSupport.Unavailable) return@withLock false
        mutableState.value = mutableState.value.copy(saving = true, lastError = null)
        try {
            val base = mutableState.value.snapshot ?: client.fetch(account)
            if (base.mobileTimeZone != timeZoneId && timeZoneId.isNotBlank()) {
                client.updateTimeZone(account, timeZoneId)
            }
            val nextPush = base.push.copy(scheduledNotifications = workingHours.enabled)
            if (nextPush != base.push) {
                client.updateMobilePush(account, nextPush)
            }
            if (workingHours.enabled) {
                val startStr = OfficialPushSettingsClient.formatMinute(workingHours.startMinute)
                val endStr = OfficialPushSettingsClient.formatMinute(workingHours.endMinute)
                val diff = OfficialPushSettingsClient.diffSchedules(base.schedules, workingHours.days, startStr, endStr)
                for (delId in diff.toDeleteIds) {
                    client.deleteSchedule(account, delId)
                }
                if (diff.toCreateDays.isNotEmpty()) {
                    client.createSchedules(account, diff.toCreateDays, startStr, endStr)
                }
                if (diff.toUpdateDays.isNotEmpty()) {
                    client.updateSchedules(account, diff.toUpdateDays, startStr, endStr)
                }
            }
            val refreshed = client.fetch(account)
            mutableState.value = CloudPushSettingsState(
                login = account.login,
                support = MobileCloudSupport.Supported,
                syncing = false,
                saving = false,
                syncedAtMs = System.currentTimeMillis(),
                lastError = null,
                snapshot = refreshed,
            )
            true
        } catch (e: CancellationException) {
            mutableState.value = mutableState.value.copy(saving = false)
            throw e
        } catch (_: MobileGraphQLUnavailableException) {
            mutableState.value = mutableState.value.copy(saving = false, support = MobileCloudSupport.Unavailable)
            false
        } catch (e: Throwable) {
            mutableState.value = mutableState.value.copy(saving = false, lastError = e.message)
            false
        }
    }
}
