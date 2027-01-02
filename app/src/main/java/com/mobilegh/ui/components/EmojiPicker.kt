package com.mobilegh.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mobilegh.R
import com.mobilegh.data.GitHubEmoji
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.launch

internal fun insertEmoji(value: TextFieldValue, emoji: GitHubEmoji.Entry): TextFieldValue {
    val start = value.selection.min
    val insertion = emoji.unicode ?: emoji.shortcode
    return TextFieldValue(
        value.text.replaceRange(start, value.selection.max, insertion),
        TextRange(start + insertion.length),
    )
}

@Composable
internal fun EmojiInsertButton(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    enabled: Boolean = true,
    description: String = tr("插入表情"),
    button: @Composable (open: () -> Unit) -> Unit = { open ->
        OcButton(R.drawable.oc_smiley, open, Gh.c.fgMuted, enabled, description)
    },
) {
    var open by remember(enabled) { mutableStateOf(false) }
    button { if (enabled) open = true }
    if (open) {
        EmojiPicker(
            onSelect = {
                onValueChange(insertEmoji(value, it))
                open = false
            },
            onDismiss = { open = false },
        )
    }
}

/** 让只保存字符串的表单记住选区，移动光标时不触发表单更新。 */
@Composable
internal fun EmojiFieldContent(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    enabled: Boolean = true,
    field: @Composable (TextFieldValue, (TextFieldValue) -> Unit, @Composable () -> Unit) -> Unit,
) {
    var local by remember { mutableStateOf(editorValue(value)) }
    val current = if (local.text == value) local else editorValue(value)
    if (local.text != value) SideEffect { local = current }
    val update: (TextFieldValue) -> Unit = { next ->
        local = next
        if (next.text != value) onValueChange(next.text)
    }
    field(current, update) {
        EmojiInsertButton(current, update, enabled, trf("在{0}中插入表情", label))
    }
}

private sealed interface EmojiTab {
    val key: String
    val label: String
    val fullTitle: String

    data object Recent : EmojiTab {
        override val key = "recent"
        override val label get() = tr("最近")
        override val fullTitle get() = tr("最近使用")
    }

    data class Group(val category: GitHubEmoji.Category) : EmojiTab {
        override val key = category.id
        override val label get() = category.label
        override val fullTitle get() = category.fullTitle
    }
}

@Composable
internal fun EmojiPicker(
    onSelect: (GitHubEmoji.Entry) -> Unit,
    onDismiss: () -> Unit,
    current: String = "",
    onRemove: (() -> Unit)? = null,
) {
    val g = Gh.c
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    val searching = query.isNotBlank()
    val searchResults = remember(query) { if (searching) GitHubEmoji.search(query) else emptyList() }
    val selected = remember(current) { GitHubEmoji.find(current) }
    val recentVersion = GitHubEmoji.recentVersion
    val recentEntries = remember(ctx, recentVersion) { GitHubEmoji.recent(ctx) }
    val tabs = remember(recentEntries.isNotEmpty()) {
        buildList<EmojiTab> {
            if (recentEntries.isNotEmpty()) add(EmojiTab.Recent)
            GitHubEmoji.Category.entries.forEach { add(EmojiTab.Group(it)) }
        }
    }
    val initialTabIndex = remember(tabs, selected) {
        val targetCategory = selected?.category ?: GitHubEmoji.Category.Smileys
        tabs.indexOfFirst { it is EmojiTab.Group && it.category == targetCategory }.coerceAtLeast(0)
    }
    val pagerState = rememberPagerState(initialPage = initialTabIndex) { tabs.size }
    val tabListState = rememberLazyListState(initialFirstVisibleItemIndex = (initialTabIndex - 1).coerceAtLeast(0))

    LaunchedEffect(pagerState.currentPage, tabs.size) {
        if (!searching && pagerState.currentPage in tabs.indices) {
            tabListState.animateScrollToItem((pagerState.currentPage - 1).coerceAtLeast(0))
        }
    }

    fun pick(entry: GitHubEmoji.Entry) {
        GitHubEmoji.recordRecent(ctx, entry)
        onSelect(entry)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(
            Modifier.systemBarsPadding().imePadding().padding(12.dp).widthIn(max = 420.dp)
                .dialogFrame().background(g.canvas).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("选择表情"), Modifier.weight(1f), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = g.fg)
                if (current.isNotBlank() && onRemove != null) {
                    TextButton(onClick = onRemove) { Text(tr("移除表情"), color = g.danger) }
                }
                OcButton(R.drawable.oc_x, onDismiss, g.fgMuted, description = tr("关闭"))
            }
            CompactSearchField(
                value = query, onValueChange = { query = it }, label = tr("搜索表情"),
                onSearch = { searchResults.singleOrNull()?.let(::pick) },
                trailing = {
                    if (query.isNotEmpty()) FieldAction(R.drawable.oc_x, tr("清除搜索")) { query = "" }
                },
            )
            if (!searching) {
                Column(Modifier.fillMaxWidth()) {
                    LazyRow(
                        state = tabListState,
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        itemsIndexed(tabs, key = { _, tab -> tab.key }) { index, tab ->
                            val active = pagerState.currentPage == index
                            val tabLabel = tab.label
                            Column(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (active) g.accentSubtle else g.canvas)
                                    .clickable(role = Role.Tab) {
                                        scope.launch { pagerState.animateScrollToPage(index) }
                                    }
                                    .semantics(mergeDescendants = true) {
                                        this.selected = active
                                        contentDescription = tabLabel
                                    }
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    when (tab) {
                                        EmojiTab.Recent -> Oc(R.drawable.oc_clock, if (active) g.accent else g.fgMuted, 13.dp)
                                        is EmojiTab.Group -> if (tab.category == GitHubEmoji.Category.GitHub) {
                                            Oc(R.drawable.oc_mark_github, if (active) g.accent else g.fgMuted, 13.dp)
                                        } else {
                                            Text(tab.category.icon, fontSize = 13.sp)
                                        }
                                    }
                                    Text(
                                        tabLabel,
                                        fontSize = 12.sp,
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (active) g.fg else g.fgMuted,
                                        maxLines = 1,
                                    )
                                }
                                Spacer(Modifier.height(3.dp))
                                Box(
                                    Modifier
                                        .width(18.dp)
                                        .height(2.dp)
                                        .clip(RoundedCornerShape(1.dp))
                                        .background(if (active) g.accent else g.canvas.copy(alpha = 0f)),
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    HDivider()
                }
            }
            Box(Modifier.fillMaxWidth().weight(1f, fill = false).height(336.dp), contentAlignment = Alignment.Center) {
                if (searching) {
                    if (searchResults.isEmpty()) {
                        Text(tr("没有匹配的表情"), Modifier.align(Alignment.TopCenter).padding(top = 12.dp), color = g.fgMuted)
                    } else {
                        key(query) {
                            EmojiGrid(
                                title = tr("搜索结果"),
                                items = searchResults,
                                selected = selected,
                                current = current,
                                onPick = ::pick,
                            )
                        }
                    }
                } else {
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxSize(),
                        key = { tabs[it].key },
                    ) { page ->
                        val tab = tabs[page]
                        val entries = remember(tab, recentEntries) {
                            when (tab) {
                                EmojiTab.Recent -> recentEntries
                                is EmojiTab.Group -> GitHubEmoji.entriesFor(tab.category)
                            }
                        }
                        EmojiGrid(
                            title = tab.fullTitle,
                            items = entries,
                            selected = selected,
                            current = current,
                            onPick = ::pick,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EmojiGrid(
    title: String,
    items: List<GitHubEmoji.Entry>,
    selected: GitHubEmoji.Entry?,
    current: String,
    onPick: (GitHubEmoji.Entry) -> Unit,
) {
    val g = Gh.c
    LazyVerticalGrid(columns = GridCells.Adaptive(48.dp), modifier = Modifier.fillMaxSize()) {
        item(key = "section:$title", span = { GridItemSpan(maxLineSpan) }) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = g.fgMuted, modifier = Modifier.weight(1f))
                Text(items.size.toString(), fontSize = 11.sp, color = g.fgMuted)
            }
        }
        items(items, key = { it.shortcode }) { item ->
            val checked = item === selected || (current.isNotEmpty() && current == item.unicode)
            Box(
                Modifier.height(48.dp).clip(RoundedCornerShape(6.dp))
                    .background(if (checked) g.accentSubtle else g.canvas)
                    .selectable(checked) { onPick(item) }
                    .semantics { contentDescription = item.shortcode },
                contentAlignment = Alignment.Center,
            ) {
                GitHubEmojiIcon(item.unicode ?: item.shortcode, 23.sp)
            }
        }
    }
}
