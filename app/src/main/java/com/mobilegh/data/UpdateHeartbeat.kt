package com.mobilegh.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mobilegh.i18n.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.Serializable

internal const val FOREGROUND_COOLDOWN_MS = 2 * 60 * 1000L
internal const val HEARTBEAT_INTERVAL_MS = 15 * 60 * 1000L

internal class UpdateHeartbeat(
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val check: suspend () -> Unit,
) {
    private var heartbeat: kotlinx.coroutines.Job? = null
    private var lastAttempt: Long? = null

    fun setForeground(visible: Boolean) {
        if (!visible) {
            heartbeat?.cancel()
            heartbeat = null
        } else if (heartbeat?.isActive != true) {
            heartbeat = scope.launch {
                lastAttempt?.let { delay((FOREGROUND_COOLDOWN_MS - (now() - it)).coerceAtLeast(0)) }
                while (true) {
                    lastAttempt = now()
                    check()
                    delay(HEARTBEAT_INTERVAL_MS)
                }
            }
        }
    }
}

sealed interface ReleaseResult {
    data class Modified(val release: Release, val etag: String?) : ReleaseResult
    data object NotModified : ReleaseResult
    data object NotFound : ReleaseResult
}

@Serializable
internal data class ReleaseSnapshot(val latestEtag: String? = null, val available: Update.Info? = null)

internal class UpdateChecks(
    initial: ReleaseSnapshot,
    private val now: () -> Long,
    private val fetch: suspend (String?, Boolean) -> ReleaseResult,
    private val resolve: (Release) -> Update.Info?,
    private val save: (ReleaseSnapshot) -> Unit,
) {
    private val inFlight = Mutex()
    var snapshot by mutableStateOf(initial)
        private set
    var checking by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var lastCheckAt: Long? = null
        private set

    suspend fun check(force: Boolean, quiet: Boolean): Update.Info? {
        if (quiet) {
            if (!inFlight.tryLock()) return snapshot.available
        } else inFlight.lock()
        try {
            if (!quiet) {
                checking = true
                error = null
            }
            val result = fetch(if (quiet) snapshot.latestEtag else null, force)
            val next = when (result) {
                ReleaseResult.NotModified -> snapshot
                ReleaseResult.NotFound -> ReleaseSnapshot()
                is ReleaseResult.Modified -> ReleaseSnapshot(result.etag, resolve(result.release))
            }
            if (next != snapshot) {
                save(next)
                snapshot = next
            }
            error = null
            lastCheckAt = now()
            return next.available
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (!quiet) error = failure.networkHint() ?: failure.message ?: tr("检查更新失败")
            return null
        } finally {
            if (!quiet) checking = false
            inFlight.unlock()
        }
    }
}

internal fun shouldPromptUpdate(version: String, skipped: String?, prompted: String?) =
    version != skipped && version != prompted
