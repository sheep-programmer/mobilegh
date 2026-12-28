package com.mobilegh.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import com.mobilegh.data.Session
import com.mobilegh.data.decodeLiveOutput
import com.mobilegh.data.GitHubSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonPrimitive

internal enum class LiveConnection { Connecting, Waiting, Receiving, SignIn, Unavailable }

/**
 * Let GitHub's own job page handle its live connection. Only rendered text from the
 * requested step crosses into the terminal, without a JS bridge or app credentials.
 */
internal fun liveOutputScript(url: String, login: String, step: Int): String = """
    (() => {
      if (location.origin + location.pathname !== ${JsonPrimitive(url)}) return false;
      const user = document.querySelector('meta[name="user-login"]');
      if (!user && document.readyState === 'loading') return null;
      if (!user || user.content.toLowerCase() !== ${JsonPrimitive(login.lowercase())}) return 'login';
      const root = document.querySelector('check-steps');
      if (!root) return null;
      const section = root.querySelector('check-step[data-number="$step"]');
      if (!section || !section.hasAttribute('data-in-progress')) return null;
      const details = section.querySelector('details');
      if (!details && !section.childElementCount && !customElements.get('check-step')) return 'initializing';
      if (details && !details.open) details.open = true;
      // GitHub virtualizes older log rows. Keep the live tail mounted, independent
      // of the user's scroll position in the native terminal.
      if (details) details.scrollIntoView({block:'end',behavior:'instant'});
      const nodes = section.getElementsByClassName('CheckStep-line-content');
      if (!nodes.length) return details ? 'waiting' : null;
      const rows = [];
      let remaining = 131072, truncated = false;
      for (let i = nodes.length - 1; i >= 0; i--) {
        if (rows.length >= 500 || remaining <= 0) { truncated = true; break; }
        const cell = nodes[i], line = cell.closest('.CheckStep-line');
        const stamp = line && line.querySelector('.CheckStep-line-timestamp');
        let text = cell.textContent || '';
        const limit = Math.min(8192, remaining);
        if (text.length > limit) { text = text.slice(0, limit - 1) + '…'; truncated = true; }
        remaining -= text.length;
        const kind = ['error','warning','notice','command'].find(k => line && line.classList.contains('log-line-' + k));
        const number = line && line.querySelector('.CheckStep-line-number');
        rows.push([text, stamp ? stamp.textContent.trim().slice(0,40) : '', kind || '',
                   number ? Number(number.textContent.trim()) : 0]);
      }
      return {step:$step, rows:rows.reverse(), truncated};
    })()
""".trimIndent()

@Composable
internal fun LiveJobOutput(url: String, login: String, step: Int, retry: Int, logs: TerminalLogs) {
    val generation = Session.generation
    if (Session.login != login) return
    key(url, generation, retry, GitHubSession.revision) {
        LiveJobPage(url, login, step, generation, logs)
    }
}

@Composable
private fun LiveJobPage(url: String, login: String, step: Int, generation: Int, logs: TerminalLogs) {
    val page = remember { GitHubPage(url) }
    val failure = page.failure
    if (failure != null) {
        LaunchedEffect(failure) { logs.connection = if (failure == PageFailure.SignIn) LiveConnection.SignIn else LiveConnection.Unavailable }
        return
    }
    GitHubPageView(page)
    LaunchedEffect(page.ready, step, page.web) {
        logs.connection = LiveConnection.Connecting
        if (!page.ready) {
            delay(45_000)
            page.failure = PageFailure.Unavailable
            return@LaunchedEffect
        }
        val web = page.web ?: return@LaunchedEffect
        val script = liveOutputScript(url, login, step)
        var previous: String? = null
        var missing = 0
        fun current() = generation == Session.generation && login == Session.login && page.web === web &&
            page.matches(web.url) && page.failure == null && page.ready
        while (current()) {
            val raw = withTimeoutOrNull(4_000) { web.evaluatePage(script) }
            if (!current()) break
            when (raw) {
                "\"login\"" -> page.failure = PageFailure.SignIn
                null, "false" -> page.failure = PageFailure.Unavailable
                "\"initializing\"" -> if (++missing >= 60) page.failure = PageFailure.Unavailable
                "null" -> if (++missing >= 15) page.failure = PageFailure.Unavailable
                "\"waiting\"" -> {
                    missing = 0
                    logs.connection = LiveConnection.Waiting
                }
                else -> {
                    missing = 0
                    if (raw == previous) {
                        logs.connection = LiveConnection.Receiving
                        delay(1_000)
                        continue
                    }
                    val output = withContext(Dispatchers.Default) { decodeLiveOutput(raw, step) }
                    if (!current()) break
                    if (output == null) page.failure = PageFailure.Unavailable
                    else {
                        logs.acceptLive(output)
                        previous = raw
                    }
                }
            }
            delay(1_000)
        }
    }
}
