package com.mobilegh.ui.screens

import com.mobilegh.ui.components.ScrollbarLazyColumn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import com.mobilegh.data.SearchHistoryEntry
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Screen
import com.mobilegh.ui.components.*
import com.mobilegh.ui.theme.Gh
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import kotlinx.coroutines.launch

private val searchTypeLabels get() = listOf(tr("仓库"), tr("用户"), "Issue", "PR", tr("代码"))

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
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(tr("搜索历史"), color = Gh.c.fg, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (collapsed) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { nav.push(Screen.SearchHistory) }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(tr("查看全部"), color = Gh.c.accent, fontSize = 13.sp)
                    }
                }
                if (!collapsed || entries.size > 3) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(onClick = onClear)
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(tr("清空"), color = Gh.c.fgMuted, fontSize = 13.sp)
                    }
                }
            }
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
private fun SearchHistoryRow(entry: SearchHistoryEntry, onOpen: (SearchHistoryEntry) -> Unit, onRemove: (SearchHistoryEntry) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onOpen(entry) }.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Oc(R.drawable.oc_history, Gh.c.fgMuted)
        Text(entry.query, Modifier.weight(1f).padding(horizontal = 12.dp), color = Gh.c.fg, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(searchTypeLabels.getOrElse(entry.type) { "" }, color = Gh.c.fgMuted, fontSize = 11.sp)
        IconButton({ onRemove(entry) }, Modifier.semantics { contentDescription = trf("移除搜索历史：{0}", entry.query) }) { Oc(R.drawable.oc_x) }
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
                                Row(
                                    Modifier.fillMaxWidth().clickable { nav.push(Screen.Search(entry.type, entry.query)) }
                                        .padding(start = 16.dp, end = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Oc(R.drawable.oc_history, Gh.c.fgMuted)
                                    Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 10.dp)) {
                                        Text(entry.query, color = Gh.c.fg, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        Text(searchTypeLabels.getOrElse(entry.type) { "" }, color = Gh.c.fgMuted, fontSize = 11.sp)
                                    }
                                    IconButton(
                                        { removeOne(entry) },
                                        Modifier.semantics { contentDescription = trf("移除搜索历史：{0}", entry.query) },
                                    ) { Oc(R.drawable.oc_x, Gh.c.fgMuted, 18.dp) }
                                }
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
    var filter by rememberSaveable { mutableStateOf("") }
    val rev by History.changes.collectAsState()
    val all = remember(rev) { History.data().repositories }
    val shown = all.filter { it.fullName.contains(filter.trim(), true) }
    val state = rememberLazyListState()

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
        actions = { if (all.isNotEmpty()) OcButton(R.drawable.oc_trash, ::clearAll, description = tr("清空最近浏览")) },
    ) { pad ->
        Column(Modifier.padding(pad).consumeWindowInsets(pad).imePadding().fillMaxSize()) {
            CompactSearchField(filter, { filter = it }, tr("搜索最近浏览的仓库"), Modifier.padding(12.dp), trailing = {
                if (filter.isNotEmpty()) FieldAction(R.drawable.oc_x, tr("清空最近浏览搜索")) { filter = "" }
            })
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
        }
    }
}
