package com.mobilegh.ui.screens

import com.mobilegh.ui.components.ScrollbarLazyColumn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.History
import com.mobilegh.data.MobileCloudSupport
import com.mobilegh.data.OfficialRecentInteraction
import com.mobilegh.data.OfficialRecentInteractions
import com.mobilegh.data.SearchFilterCodec
import com.mobilegh.data.SearchHistoryEntry
import com.mobilegh.data.SearchType
import com.mobilegh.data.Session
import androidx.compose.ui.text.font.FontWeight
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Screen
import com.mobilegh.ui.components.*
import com.mobilegh.ui.theme.Gh
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import kotlinx.coroutines.launch

private val searchTypeLabels get() = SearchType.labels

internal fun SearchHistoryEntry.searchScreen(): Screen.Search {
    val restored = SearchFilterCodec.decode(filters) ?: return Screen.Search(type, query)
    return Screen.Search(type, keyword, restored)
}

/**
 * 搜索历史列表。
 * [collapsed] 为 true 时只露出最近几条，并给出「查看全部」入口；
 * 全部历史放在可滚动的 [SearchHistoryScreen]，不在首页无限拉长。
 */
@Composable
fun SearchHistorySection(
    entries: List<SearchHistoryEntry>,
    onOpen: (SearchHistoryEntry) -> Unit,
    onRemove: (SearchHistoryEntry) -> Unit,
    onClear: () -> Unit,
    collapsed: Boolean = false,
) {
    if (entries.isEmpty()) return
    var expanded by rememberSaveable { mutableStateOf(false) }
    val shown = if (collapsed && !expanded) entries.take(3) else entries
    val nav = LocalNav.current
    Column {
        SectionTitle(tr("搜索历史")) {
            if (collapsed) {
                SectionActionChip(tr("查看全部")) { nav.push(Screen.SearchHistory) }
                Spacer(Modifier.width(6.dp))
            }
            SectionActionChip(tr("清空"), onClick = onClear)
        }
        shown.forEach { entry ->
            SearchHistoryRow(entry, onOpen, onRemove)
        }
        if (collapsed) {
            if (!expanded && entries.size > 3) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { expanded = true }.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(trf("展开其余 {0} 条", entries.size - 3), color = Gh.c.accent, fontSize = 13.sp)
                    Spacer(Modifier.width(4.dp))
                    Oc(R.drawable.oc_chevron_down, Gh.c.accent, 12.dp)
                }
            } else if (expanded) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { expanded = false }.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(tr("收起"), color = Gh.c.fgMuted, fontSize = 13.sp)
                    Spacer(Modifier.width(4.dp))
                    Oc(R.drawable.oc_chevron_down, Gh.c.fgMuted, 12.dp, Modifier.rotate(180f))
                }
            }
        }
        HDivider()
    }
}

@Composable
internal fun SearchHistoryRow(entry: SearchHistoryEntry, onOpen: (SearchHistoryEntry) -> Unit, onRemove: (SearchHistoryEntry) -> Unit, scoped: Boolean = false) {
    val filters = remember(entry.filters) { SearchFilterCodec.decode(entry.filters) }
    val summary = filters?.displayChips(entry.type, scoped)?.values.orEmpty().joinToString("  ")
    val title = if (filters == null) entry.query else entry.keyword.ifBlank { summary.ifBlank { entry.query } }
    Row(Modifier.fillMaxWidth().clickable { onOpen(entry) }.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Oc(R.drawable.oc_history, Gh.c.fgMuted)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(title, color = Gh.c.fg, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (summary.isNotBlank() && entry.keyword.isNotBlank()) {
                Text(summary, color = Gh.c.fgMuted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        if (!scoped) Text(searchTypeLabels.getOrElse(entry.type) { "" }, color = Gh.c.fgMuted, fontSize = 11.sp)
        IconButton({ onRemove(entry) }, Modifier.semantics { contentDescription = trf("移除搜索历史：{0}", title) }) { Oc(R.drawable.oc_x) }
    }
}

@Composable
private fun SwipeDeleteRow(
    modifier: Modifier = Modifier,
    onDelete: () -> Unit,
    content: @Composable () -> Unit,
) {
    val g = Gh.c
    val tick = rememberTick()
    val dismiss = rememberSwipeToDismissBoxState()
    SwipeToDismissBox(
        state = dismiss,
        modifier = modifier,
        enableDismissFromStartToEnd = false,
        enableDismissFromEndToStart = true,
        backgroundContent = {
            Box(
                Modifier.fillMaxSize().background(g.dangerSubtle).padding(horizontal = 20.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Oc(R.drawable.oc_trash, g.danger, 16.dp)
                    Text(tr("删除"), color = g.danger, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        },
        onDismiss = { value ->
            if (value == SwipeToDismissBoxValue.EndToStart) {
                tick()
                onDelete()
            }
        },
    ) {
        Box(Modifier.fillMaxWidth().background(g.canvas)) { content() }
    }
}

/** 独立的搜索历史页：分类型查看，支持左滑或点按逐条删除、撤销与清空 */
@Composable
fun SearchHistoryScreen() {
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val rev by History.changes.collectAsState()
    val all = remember(rev) { History.data().searches }
    var type by rememberSaveable { mutableStateOf(-1) }
    val shown = if (type < 0) all else all.filter { it.type == type }

    fun removeOne(entry: SearchHistoryEntry) {
        val before = History.data().searches
        History.removeSearch(entry)
        scope.launch {
            if (snackbar.offerUndo(tr("已删除搜索记录"))) History.restoreSearches(before)
        }
    }

    fun clearAll() {
        val before = History.data().searches
        History.clearSearches()
        scope.launch {
            if (snackbar.offerUndo(tr("已清空搜索历史"))) History.restoreSearches(before)
        }
    }

    Page(
        tr("搜索历史"),
        snackbar = snackbar,
        actions = { if (all.isNotEmpty()) OcButton(R.drawable.oc_trash, ::clearAll, description = tr("清空搜索历史")) },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            val options = listOf(tr("全部")) + searchTypeLabels
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("类型"), color = Gh.c.fgMuted, fontSize = 13.sp)
                Spacer(Modifier.weight(1f))
                Dropdown(
                    label = options.getOrElse(type + 1) { tr("全部") },
                    options = options,
                    onSelect = { type = it - 1 },
                    active = type >= 0,
                )
            }
            HDivider()
            if (all.isEmpty()) {
                EmptyState(tr("还没有搜索记录"), R.drawable.oc_history)
            } else if (shown.isEmpty()) {
                EmptyState(tr("这个类型还没有搜索记录"), R.drawable.oc_search, action = tr("查看全部")) { type = -1 }
            } else {
                ScrollbarLazyColumn {
                    items(shown, key = { "${it.type}:${it.query}:${it.keyword}:${it.filters.orEmpty()}" }) { entry ->
                        Column(Modifier.animateItem()) {
                            SwipeDeleteRow(onDelete = { removeOne(entry) }) {
                                SearchHistoryRow(entry, onOpen = { nav.push(it.searchScreen()) }, onRemove = ::removeOne)
                            }
                            HDivider()
                        }
                    }
                    item { Spacer(Modifier.height(16.dp)) }
                }
            }
        }
    }
}

@Composable
fun RecentRepositoriesScreen() {
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var filter by rememberSaveable { mutableStateOf("") }
    val rev by History.changes.collectAsState()
    val all = remember(rev) { History.data().repositories }
    val shown = all.filter { it.fullName.contains(filter.trim(), true) }
    val cloudRecent by OfficialRecentInteractions.state.collectAsState()
    val shownInteractions = remember(cloudRecent.items, filter) {
        val q = filter.trim()
        if (q.isEmpty()) cloudRecent.items
        else cloudRecent.items.filter { it.title.contains(q, true) || it.repoFullName.contains(q, true) }
    }
    val state = rememberLazyListState()

    LaunchedEffect(Session.login) {
        if (Session.login != null) OfficialRecentInteractions.syncFromCloud(force = false)
    }

    fun removeOne(repo: com.mobilegh.data.RecentRepository) {
        val before = History.data().repositories
        History.removeRepository(repo)
        scope.launch {
            if (snackbar.offerUndo(tr("已移出最近浏览"))) History.restoreRepositories(before)
        }
    }

    fun clearAll() {
        val before = History.data().repositories
        History.clearRepositories()
        scope.launch {
            if (snackbar.offerUndo(tr("已清空最近浏览"))) History.restoreRepositories(before)
        }
    }

    Page(
        tr("最近浏览"),
        snackbar = snackbar,
        actions = {
            if (tab == 0 && all.isNotEmpty()) {
                OcButton(R.drawable.oc_trash, ::clearAll, description = tr("清空最近浏览"))
            } else if (tab == 1) {
                OcButton(
                    R.drawable.oc_sync,
                    { OfficialRecentInteractions.syncAsync(force = true) },
                    enabled = !cloudRecent.loading,
                    description = tr("刷新云端互动"),
                )
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).consumeWindowInsets(pad).imePadding().fillMaxSize()) {
            Chips(listOf(tr("最近仓库"), tr("云端互动")), tab) { tab = it }
            HDivider()
            CompactSearchField(
                filter,
                { filter = it },
                if (tab == 0) tr("搜索最近浏览的仓库") else tr("搜索最近互动的 Issue / PR"),
                Modifier.padding(12.dp),
                trailing = {
                    if (filter.isNotEmpty()) FieldAction(R.drawable.oc_x, tr("清空最近浏览搜索")) { filter = "" }
                },
            )
            if (tab == 0) {
                Text(tr("仅保存在本机，按账号区分；左滑或点右侧 ✕ 可移除"), Modifier.padding(horizontal = 16.dp, vertical = 4.dp), color = Gh.c.fgMuted, fontSize = 12.sp)
                if (all.isEmpty()) EmptyState(tr("还没有浏览过仓库"), R.drawable.oc_history)
                else if (shown.isEmpty()) EmptyState(tr("没有匹配的仓库"), R.drawable.oc_search, action = tr("清除搜索")) { filter = "" }
                else ScrollbarLazyColumn(state = state) {
                    items(shown, key = { it.fullName.lowercase() }) { repo ->
                        Column(Modifier.animateItem()) {
                            SwipeDeleteRow(onDelete = { removeOne(repo) }) {
                                Row(
                                    Modifier.fillMaxWidth().clickable { nav.push(Screen.Repo(repo.owner, repo.name)) }
                                        .padding(start = 16.dp, end = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Oc(R.drawable.oc_repo, Gh.c.fgMuted)
                                    Text(repo.fullName, Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 14.dp), color = Gh.c.accent, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    IconButton(
                                        { removeOne(repo) },
                                        Modifier.semantics { contentDescription = trf("移除最近浏览：{0}", repo.fullName) },
                                    ) { Oc(R.drawable.oc_x, Gh.c.fgMuted, 18.dp) }
                                }
                            }
                            HDivider()
                        }
                    }
                }
            } else {
                Text(
                    if (cloudRecent.support == MobileCloudSupport.Unavailable) {
                        tr("当前授权不支持读取 GitHub 云端最近互动；启用数字审批或使用移动端登录后可跨设备同步")
                    } else {
                        tr("来自 GitHub 云端跨设备最近互动的 Issue 与 Pull Request")
                    },
                    Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    color = Gh.c.fgMuted,
                    fontSize = 12.sp,
                )
                when {
                    cloudRecent.loading && cloudRecent.items.isEmpty() -> Loading(Modifier.fillMaxWidth().height(160.dp))
                    cloudRecent.lastError != null && cloudRecent.items.isEmpty() -> InlineError(cloudRecent.lastError!!, Modifier.padding(16.dp)) {
                        OfficialRecentInteractions.syncAsync(force = true)
                    }
                    cloudRecent.items.isEmpty() -> EmptyState(
                        if (cloudRecent.support == MobileCloudSupport.Unavailable) tr("暂未启用云端互动同步") else tr("暂无跨设备最近互动"),
                        R.drawable.oc_history,
                    )
                    shownInteractions.isEmpty() -> EmptyState(tr("没有匹配的互动记录"), R.drawable.oc_search, action = tr("清除搜索")) { filter = "" }
                    else -> ScrollbarLazyColumn {
                        items(shownInteractions, key = { it.stableKey }) { item ->
                            RecentInteractionRow(item) {
                                nav.push(
                                    Screen.IssueDetail(
                                        owner = item.repoOwner,
                                        name = item.repoName,
                                        number = item.number,
                                        isPull = item.isPullRequest,
                                        commentId = item.commentId?.toLong(),
                                    ),
                                )
                            }
                            HDivider()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RecentInteractionRow(item: OfficialRecentInteraction, onOpen: () -> Unit) {
    val g = Gh.c
    val icon = when {
        item.isPullRequest && item.merged -> R.drawable.oc_git_merge
        item.isPullRequest && item.isDraft -> R.drawable.oc_git_pull_request_draft
        item.isPullRequest -> R.drawable.oc_git_pull_request
        item.state.equals("CLOSED", ignoreCase = true) -> R.drawable.oc_issue_closed
        else -> R.drawable.oc_issue_opened
    }
    val tint = when {
        item.isPullRequest && item.merged -> g.done
        item.state.equals("OPEN", ignoreCase = true) -> g.success
        item.isDraft -> g.fgMuted
        else -> g.danger
    }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Oc(icon, tint, 16.dp, Modifier.padding(top = 2.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${item.repoFullName} #${item.number}", fontSize = 12.sp, color = g.fgMuted, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (item.occurredAt.isNotBlank()) {
                    Text(relTime(item.occurredAt), fontSize = 12.sp, color = g.fgMuted)
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(item.title.ifBlank { "#${item.number}" }, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = g.fg, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            Pill(item.interactionLabel(), g.accent)
        }
    }
}
