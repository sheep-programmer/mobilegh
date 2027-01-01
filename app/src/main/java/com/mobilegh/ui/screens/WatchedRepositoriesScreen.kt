package com.mobilegh.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.Repo
import com.mobilegh.data.Session
import com.mobilegh.data.WatchedRepositoriesClient
import com.mobilegh.data.filterWatchedRepositories
import com.mobilegh.data.refreshWatchCache
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.friendly
import com.mobilegh.nav.rememberBrowseLoader
import com.mobilegh.nav.retain
import com.mobilegh.nav.sameAccount
import com.mobilegh.ui.components.*
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun WatchedRepositoriesScreen() {
    val entry = LocalEntry.current
    val nav = LocalNav.current
    val title = tr("仓库订阅")
    fun active() = entry.sameAccount() && !entry.login.isNullOrBlank() && !Session.authExpired
    if (!active()) {
        Page(title) { pad ->
            EmptyState(tr("请重新登录后查看仓库订阅"), modifier = Modifier.padding(pad).fillMaxSize())
        }
        return
    }
    val client = remember(entry) { WatchedRepositoriesClient(active = ::active) }
    val loader = rememberBrowseLoader("watched-repositories", "subscriptions", verifyCached = true) {
        client.list()
    }
    var query by rememberSaveable { mutableStateOf("") }
    var cancelled by retain("watch-cancelled") { mutableStateOf(emptyList<Repo>()) }
    var busy by retain("watch-busy") { mutableStateOf<Long?>(null) }
    var failure by retain("watch-failure") { mutableStateOf<String?>(null) }
    var revisit by retain("watch-revisit") { mutableStateOf(false) }
    var pending by remember { mutableStateOf<Repo?>(null) }

    fun loading() = loader.loading || loader.silentRefreshing
    fun canChange() = active() && busy == null && !loading() && loader.successVersion > 0 &&
        loader.error == null && loader.silentErrorMessage == null

    fun refresh() {
        if (!active() || busy != null || loading()) return
        failure = null
        loader.refresh(fromPull = true)
    }

    LaunchedEffect(entry) {
        if (revisit) {
            revisit = false
            if (busy == null && !loading()) loader.refreshSilently()
        }
    }

    fun change(repo: Repo, watching: Boolean) {
        val current = loader.data ?: return
        if (!canChange() || current.any { it.id == repo.id } == watching) return
        busy = repo.id
        failure = null
        entry.scope.launch {
            try {
                client.set(repo, watching)
                val remaining = cancelled.filterNot { it.id == repo.id }
                cancelled = if (watching) remaining else remaining + repo
                loader.accept(if (watching) current + repo else current.filterNot { it.id == repo.id })
                refreshWatchCache(repo, watching)
            } catch (cancelledJob: CancellationException) {
                throw cancelledJob
            } catch (error: Exception) {
                if (active()) failure = trf("{0}：{1}", repo.fullName, error.friendly())
            } finally {
                busy = null
            }
        }
    }

    val error = loader.error ?: loader.silentErrorMessage
    val code = loader.httpErrorCode ?: loader.silentErrorCode
    if (error != null && (code == 401 || code == 403)) {
        Page(title) { pad ->
            ErrorState(error, Modifier.padding(pad).fillMaxSize(), ::refresh)
        }
        return
    }
    Page(title, subtitle = loader.data?.let { trf("已订阅 {0} 个仓库", it.size) }, actions = {
        OcButton(R.drawable.oc_sync, ::refresh, enabled = busy == null && !loading(), description = tr("刷新"))
    }) { pad ->
        LoadBox(loader, Modifier.padding(pad).fillMaxSize(), onRefresh = ::refresh, refreshError = error, skeleton = Skeleton.Repo) { repos ->
            val ids = remember(repos) { repos.mapTo(hashSetOf()) { it.id } }
            val all = remember(repos, cancelled) {
                (repos + cancelled.filterNot { it.id in ids }).sortedBy { it.fullName.lowercase() }
            }
            val shown = remember(all, query) { filterWatchedRepositories(all, query) }
            Column(Modifier.fillMaxSize()) {
                CompactSearchField(query, { query = it }, tr("搜索仓库、所有者或简介"),
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
                error?.let { InlineError(it, Modifier.padding(horizontal = 16.dp), ::refresh) }
                failure?.let { InlineError(it, Modifier.padding(horizontal = 16.dp)) }
                if (shown.isEmpty()) {
                    EmptyState(if (query.isBlank()) tr("暂无订阅的仓库") else tr("没有匹配的仓库"), R.drawable.oc_eye)
                } else {
                    ScrollbarLazyColumn(Modifier.fillMaxSize(), state = key(query) { rememberLazyListState() }) {
                        items(shown, key = { it.id }) { repo ->
                            val watching = repo.id in ids
                            WatchRow(repo, watching, busy == repo.id, canChange(), onOpen = {
                                if (busy == null && active()) {
                                    revisit = true
                                    nav.openRepo(repo)
                                }
                            }) {
                                if (watching) pending = repo else change(repo, true)
                            }
                            HDivider()
                        }
                    }
                }
            }
        }
    }
    pending?.let { repo ->
        GhDialog(tr("取消订阅？"), { pending = null }, confirm = tr("取消订阅"), danger = true,
            confirmEnabled = canChange(), onConfirm = {
                pending = null
                change(repo, false)
            }) {
            Text(trf("取消订阅 {0} 后，你参与的对话有更新或有人 @ 你时，你仍会收到通知。", repo.fullName))
        }
    }
}

@Composable
private fun WatchRow(
    repo: Repo, watching: Boolean, saving: Boolean, enabled: Boolean,
    onOpen: () -> Unit, onChange: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Avatar(repo.owner.avatarUrl, 32.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (repo.isPrivate) {
                    Oc(R.drawable.oc_lock, Gh.c.fgMuted, 14.dp)
                    Spacer(Modifier.width(4.dp))
                }
                Text(repo.fullName, color = Gh.c.fg, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            }
            if (!watching) Text(tr("已取消订阅"), color = Gh.c.fgMuted, fontSize = 13.sp)
            else repo.description?.takeIf { it.isNotBlank() }?.let {
                Text(it, color = Gh.c.fgMuted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        GhButton(when {
            saving -> tr("保存中…")
            watching -> tr("取消订阅")
            else -> tr("恢复订阅")
        }, enabled = enabled, onClick = onChange)
    }
}
