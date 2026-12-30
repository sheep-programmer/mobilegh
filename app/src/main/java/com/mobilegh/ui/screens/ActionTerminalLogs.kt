package com.mobilegh.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mobilegh.data.ActionLine
import com.mobilegh.data.ApiException
import com.mobilegh.data.GitHub
import com.mobilegh.data.Job
import com.mobilegh.data.LiveOutput
import com.mobilegh.data.hasLogSource
import com.mobilegh.data.parseJobLog
import com.mobilegh.data.parseStepLog
import com.mobilegh.data.stepPollDelay
import com.mobilegh.i18n.tr
import com.mobilegh.nav.friendly
import com.mobilegh.nav.retain
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

internal class TerminalLogs {
    var archive by mutableStateOf<List<ActionLine>?>(null)
    var rawArchive: String? = null
    var archiveError by mutableStateOf<String?>(null)
    val outputs = mutableStateMapOf<Int, List<ActionLine>>()
    val errors = mutableStateMapOf<Int, String>()
    val finished = mutableStateMapOf<Int, Boolean>()
    val requests = Semaphore(4)
    var unpublished by mutableStateOf<Int?>(null)
    var connection by mutableStateOf<LiveConnection?>(null)
    var live by mutableStateOf<LiveOutput?>(null)
        private set

    fun acceptLive(output: LiveOutput) {
        if (unpublished != output.step || output.step in errors || archive != null) return
        live = output.extend(live)
        connection = LiveConnection.Receiving
    }

    // A web preview is a bounded snapshot, never an authoritative step or archive.
    private val visible by derivedStateOf {
        val published = outputs.toMap()
        val preview = live
        if (preview == null || archive != null || preview.step in published) published
        else published + (preview.step to preview.lines)
    }

    fun visibleOutputs(): Map<Int, List<ActionLine>> = visible

    fun clearPreview() {
        live = null
        connection = null
        unpublished = null
    }

    fun publishStep(number: Int, lines: List<ActionLine>) {
        if (unpublished == number) {
            unpublished = null
            connection = null
        }
        if (live?.step == number) live = null
        outputs[number] = lines
    }
}

@Composable
internal fun rememberTerminalLogs(
    owner: String, name: String, job: Job, expanded: Set<Int>, needAll: Boolean, retry: Int,
): TerminalLogs {
    val logs = retain("logs:${job.id}") { TerminalLogs() }
    val visible = actionsVisible()
    val completed = job.status == "completed"
    LaunchedEffect(job.id, visible, completed, job.steps, retry) {
        if (!visible || !completed || logs.archive != null) return@LaunchedEffect
        for (pause in listOf(0L, 2_000L, 4_000L, 8_000L, 16_000L)) {
            delay(pause)
            try {
                logs.archive = withContext(Dispatchers.Default) {
                    val raw = GitHub.jobLog(owner, name, job.id)
                    logs.rawArchive = raw.takeIf { it.length <= 3_000_000 }
                    parseJobLog(raw, job.steps)
                }
                logs.clearPreview()
                logs.archiveError = null
                break
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                logs.archiveError = if (failure is ApiException && failure.code in listOf(202, 204, 404) && pause < 16_000L) {
                    tr("日志正在生成")
                } else failure.friendly()
                if (failure is ApiException && failure.code !in listOf(202, 204, 404, 409, 502, 503, 504)) break
            }
        }
    }

    // Each step owns its request. A transition cancels the live poll and fetches the
    // final flush once, even if the user has already closed the previous section.
    if (!visible) return logs
    // Global operations can use the archive. An opened step always gets its own blob,
    // even when a coarse timestamp window already supplied some of its lines.
    val readAllSteps = needAll && logs.archive == null && (!completed || logs.archiveError != null)
    for (step in job.steps) {
        val number = step.number
        val live = step.status == "in_progress"
        if (!step.hasLogSource() || (!live && logs.finished[number] == true)) continue
        if (!live && !readAllSteps && number !in expanded && number !in logs.outputs &&
            number != logs.unpublished && number != logs.live?.step) continue
        key(number) {
            LaunchedEffect(job.id, live, retry) {
                logs.errors.remove(number)
                if (live && logs.unpublished != number) logs.connection = null
                var previous: String? = null
                var misses = 0
                do {
                    var interval = 2_500L
                    try {
                        val raw = logs.requests.withPermit { GitHub.stepLog(owner, name, job.id, number) }
                        if (raw != null && (raw.isNotBlank() || !live)) {
                            if (raw != previous) {
                                logs.publishStep(number, withContext(Dispatchers.Default) { parseStepLog(raw, number) })
                                previous = raw
                                misses = 0
                            } else if (live) interval = stepPollDelay(++misses)
                            logs.errors.remove(number)
                            if (!live) {
                                logs.finished[number] = true
                                break
                            }
                        } else if (live) {
                            logs.errors.remove(number)
                            if (number !in logs.outputs) logs.unpublished = number
                            interval = stepPollDelay(++misses)
                        } else if (++misses >= 3) {
                            logs.errors[number] = tr("步骤日志暂不可用")
                            break
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        logs.errors[number] = if (failure is ApiException && failure.code == 403) {
                            tr("GitHub 拒绝了日志请求。请检查 Actions 读取权限和剩余请求额度。")
                        } else failure.friendly()
                        if (!live || (failure is ApiException && failure.code in listOf(401, 403, 410))) break
                        interval = if (failure is ApiException && failure.code == 429) 60_000L else 6_000L
                    }
                    delay(interval)
                } while (true)
            }
        }
    }
    return logs
}
