package com.mobilegh.data

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.mobilegh.service.MobileApprovalService
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf

data class ApprovalMonitorState(
    val device: MobileApprovalDevice? = null,
    val enabled: Boolean = true,
    val request: MobileApprovalRequest? = null,
    val dialogVisible: Boolean = false,
    val connected: Boolean = false,
    val busy: Boolean = false,
    val error: String? = null,
    val approvedId: Int? = null,
    val rejectedId: Int? = null,
    val hasExpiredRequest: Boolean = false,
)

/** Global request state: survives navigation, never shares approval between device/account identities. */
object MobileApprovalMonitor {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutableState = MutableStateFlow(ApprovalMonitorState())
    val state = mutableState.asStateFlow()
    private var refreshJob: kotlinx.coroutines.Job? = null
    private val pollMutex = Mutex()
    private var notifiedId: Int? = null
    private var dismissedId: Int? = null
    private var notificationTarget: Int? = null
    /** 最近收到的推送附带上下文（按 requestId 索引，保留最近 16 条），保证推送先到或后到都能与轮询请求合并。 */
    private val pushContexts = LinkedHashMap<Int, MobileApprovalRequestContext>()
    var foreground = false
        private set

    fun recordPushContext(requestId: Int, authContext: MobileApprovalRequestContext) {
        synchronized(pushContexts) {
            pushContexts.remove(requestId)
            pushContexts[requestId] = authContext
            while (pushContexts.size > 16) {
                val oldest = pushContexts.keys.firstOrNull() ?: break
                pushContexts.remove(oldest)
            }
        }
        val current = state.value
        val active = current.request
        if (active != null && active.id == requestId) {
            val enriched = enrichRequest(active, existing = active, nowMs = active.receivedAtMs)
            if (enriched != active) {
                mutableState.value = current.copy(request = enriched)
            }
        }
    }

    internal fun enrichRequest(
        raw: MobileApprovalRequest,
        existing: MobileApprovalRequest? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): MobileApprovalRequest {
        val pushCtx = synchronized(pushContexts) { pushContexts[raw.id] }
        val sameAsExisting = MobileApprovalProtocol.sameRequest(raw, existing)
        val mergedCtx = pushCtx ?: if (sameAsExisting) existing?.context else raw.context
        val firstSeenMs = when {
            mergedCtx?.receivedAtMs?.let { it > 0L } == true -> mergedCtx.receivedAtMs
            sameAsExisting && (existing?.receivedAtMs ?: 0L) > 0L -> existing!!.receivedAtMs
            raw.receivedAtMs > 0L -> raw.receivedAtMs
            else -> nowMs
        }
        val mergedEmail = raw.userEmail ?: if (sameAsExisting) existing?.userEmail else null
        return raw.copy(userEmail = mergedEmail, receivedAtMs = firstSeenMs, context = mergedCtx)
    }

    fun reload(context: Context) {
        val device = MobileApproval.device(context)
        val enabled = MobileApproval.enabled(context)
        if (device != state.value.device || enabled != state.value.enabled) {
            val previous = state.value
            refreshJob?.cancel()
            notifiedId = null; dismissedId = null
            synchronized(pushContexts) { pushContexts.clear() }
            mutableState.value = ApprovalMonitorState(device, enabled)
            // Cold starts must preserve the system notification being tapped; poll validates its id.
            if (previous.device != null || device == null || !enabled) MobileApprovalNotifications.clearRequest(context)
        }
    }

    /**
     * 启动检测。用普通服务（不是前台服务）：前台服务必须常驻一条通知，
     * 而验证请求只需要「应用开着时弹窗、退到后台时提醒一次」。
     */
    fun ensureStarted(context: Context) {
        reload(context)
        // 顺手清掉旧版本留下的「正在监控」常驻通知频道
        runCatching { MobileApprovalNotifications.channels(context) }
        if (state.value.device == null || !state.value.enabled) return
        runCatching { context.startService(Intent(context, MobileApprovalService::class.java)) }
            .onFailure { AppLog.warn("2fa", tr("系统暂未允许后台验证检测，请打开 App 后重试")) }
    }

    fun setForeground(context: Context, visible: Boolean) {
        foreground = visible
        if (visible) {
            // 人已经在应用里了，后台那条提醒没有意义，弹窗才是主路径
            MobileApprovalNotifications.clearRequest(context)
            ensureStarted(context)
            refresh(context)
        }
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        MobileApproval.setEnabled(context, enabled)
        reload(context)
        if (enabled) ensureStarted(context)
        else {
            context.stopService(Intent(context, MobileApprovalService::class.java))
            MobileApprovalNotifications.clearRequest(context)
        }
    }

    fun dismiss() {
        dismissedId = state.value.request?.id
        mutableState.value = state.value.copy(dialogVisible = false)
    }

    fun show() {
        if (state.value.request != null) mutableState.value = state.value.copy(dialogVisible = true, error = null)
    }

    fun openNotification(context: Context, id: Int) {
        notificationTarget = id
        refresh(context)
    }

    fun refresh(context: Context) {
        if (refreshJob?.isActive == true || state.value.busy) return
        refreshJob = scope.launch { pollOnce(context.applicationContext) }
    }

    suspend fun pollOnce(context: Context) = pollMutex.withLock {
        val snapshot = state.value
        val device = snapshot.device ?: return@withLock
        if (!snapshot.enabled || snapshot.busy) return@withLock
        try {
            val pollResult = MobileApproval.pollStatus(context, device)
            val rawRequest = pollResult.request
            if (state.value.device != device || !state.value.enabled || state.value.busy) return@withLock
            val current = state.value
            if (rawRequest != null && (rawRequest.id == current.approvedId || rawRequest.id == current.rejectedId)) return@withLock
            if (rawRequest == null) {
                MobileApprovalNotifications.clearRequest(context)
                if (notificationTarget != null) {
                    notificationTarget = null
                    mutableState.value = current.copy(request = null, dialogVisible = false, connected = true,
                        hasExpiredRequest = pollResult.hasExpiredAuthRequest,
                        error = tr("验证请求已结束，请在浏览器重新发起"))
                } else mutableState.value = current.copy(request = null, dialogVisible = false, connected = true,
                    hasExpiredRequest = pollResult.hasExpiredAuthRequest)
                return@withLock
            }
            val request = enrichRequest(rawRequest, existing = current.request)
            val changed = !MobileApprovalProtocol.sameRequest(request, current.request)
            val fromNotification = notificationTarget == request.id
            notificationTarget = null
            val visible = fromNotification || current.dialogVisible || (changed && dismissedId != request.id)
            mutableState.value = current.copy(
                request = request,
                dialogVisible = visible,
                connected = true,
                hasExpiredRequest = pollResult.hasExpiredAuthRequest,
                error = if (changed) null else current.error,
                approvedId = if (changed) null else current.approvedId,
                rejectedId = if (changed) null else current.rejectedId,
            )
            // 应用开着就直接弹对话框，不发系统通知；只有退到后台才提醒一次
            if (!foreground && notifiedId != request.id) {
                if (MobileApprovalNotifications.request(context, device, request)) notifiedId = request.id
            }
            if (changed) AppLog.info("2fa", trf("收到 GitHub 验证请求 {0}", request.id))
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
            if (state.value.device == device) mutableState.value = state.value.copy(connected = false, error = e.networkHint() ?: e.message ?: tr("无法读取验证请求"))
        }
    }

    fun approve(context: Context, expected: MobileApprovalRequest, digits: String) {
        val current = state.value
        val device = current.device ?: return
        if (current.busy || !MobileApprovalProtocol.sameRequest(expected, current.request) || !current.enabled) return
        mutableState.value = current.copy(busy = true, error = null)
        scope.launch {
            try {
                MobileApproval.approve(context.applicationContext, device, expected, digits)
                if (state.value.device == device && MobileApprovalProtocol.sameRequest(expected, state.value.request)) {
                    mutableState.value = state.value.copy(request = null, dialogVisible = false, busy = false, approvedId = expected.id, rejectedId = null, error = null)
                    MobileApprovalNotifications.clearRequest(context)
                    AppLog.info("2fa", trf("GitHub 验证请求 {0} 已批准", expected.id))
                }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                if (state.value.device == device) mutableState.value = state.value.copy(busy = false, error = e.networkHint() ?: e.message ?: tr("未能批准这次验证请求"))
            } finally {
                if (state.value.device == device && state.value.busy) mutableState.value = state.value.copy(busy = false)
            }
        }
    }

    fun reject(context: Context, expected: MobileApprovalRequest) {
        val current = state.value
        val device = current.device ?: return
        if (current.busy || !MobileApprovalProtocol.sameRequest(expected, current.request) || !current.enabled) return
        mutableState.value = current.copy(busy = true, error = null)
        scope.launch {
            try {
                MobileApproval.reject(context.applicationContext, device, expected)
                if (state.value.device == device && MobileApprovalProtocol.sameRequest(expected, state.value.request)) {
                    mutableState.value = state.value.copy(request = null, dialogVisible = false, busy = false, rejectedId = expected.id, approvedId = null, error = null)
                    MobileApprovalNotifications.clearRequest(context)
                    AppLog.info("2fa", trf("GitHub 验证请求 {0} 已拒绝", expected.id))
                }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                if (state.value.device == device) mutableState.value = state.value.copy(busy = false, error = e.networkHint() ?: e.message ?: tr("未能拒绝这次验证请求"))
            } finally {
                if (state.value.device == device && state.value.busy) mutableState.value = state.value.copy(busy = false)
            }
        }
    }
}
