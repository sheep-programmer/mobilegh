package com.mobilegh.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.ui.aboveNavigation
import com.mobilegh.R
import com.mobilegh.data.Event
import com.mobilegh.data.GitHub
import com.mobilegh.data.ImageFetch
import com.mobilegh.data.Session
import com.mobilegh.i18n.I18n
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Pager
import com.mobilegh.nav.Tab
import com.mobilegh.nav.rememberBrowsePager
import com.mobilegh.nav.retain
import com.mobilegh.ui.components.Skeleton
import com.mobilegh.ui.components.Dropdown
import com.mobilegh.ui.components.EmptyState
import com.mobilegh.ui.components.ErrorState
import com.mobilegh.ui.components.EventCat
import com.mobilegh.ui.components.EventItem
import com.mobilegh.ui.components.GhButton
import com.mobilegh.ui.components.Loading
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.OcButton
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.RefreshBox
import com.mobilegh.ui.components.RegisterScrollTop
import com.mobilegh.ui.components.ScrollbarLazyColumn
import com.mobilegh.ui.components.toast
import com.mobilegh.ui.theme.Dimens
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 动态流页面：展示关注的开发者与仓库的动态事件流。
 * 原先内嵌在首页，现由「我的工作」入口点开查看，保持首页简洁高效。
 */
@Composable
fun FeedScreen() {
    val login = Session.login ?: return
    val feed = rememberBrowsePager("feed:$login", "events") { page, force -> GitHub.received(login, page, force) }
    FeedContent(login, feed)
}

@Composable
internal fun FeedContent(login: String, feed: Pager<Event>) {
    val nav = LocalNav.current
    var category by rememberSaveable(login) { mutableStateOf(EventCat.All) }
    val options = remember(I18n.isEnglish) { EventCat.filterOptions.map { it.label } }
    val state = rememberEntryLazyListState("feed:$login:${category.name}")
    val filtered = category != EventCat.All

    val index = rememberFeedIndex(login, state, category) { feed.items.toList() }
    val indexing = feed.items.toList() != index.source

    var toolbarRefresh by remember(feed) { mutableStateOf(false) }
    if (toolbarRefresh && !feed.refreshing) {
        val context = LocalContext.current
        LaunchedEffect(feed) {
            toolbarRefresh = false
            feed.error?.takeIf { feed.items.isNotEmpty() }?.let { context.toast(trf("刷新失败：{0}", it)) }
        }
    }
    fun refresh(fromToolbar: Boolean) {
        if (!feed.loading && !indexing) {
            toolbarRefresh = fromToolbar
            feed.pullRefresh(keepPages = filtered || state.canScrollBackward)
        }
    }

    Page(
        title = tr("动态"),
        actions = {
            Dropdown(
                label = category.label,
                options = options,
                onSelect = { category = EventCat.filterOptions[it] },
                active = filtered,
            )
            OcButton(R.drawable.oc_sync, { refresh(fromToolbar = true) }, enabled = !feed.loading && !indexing)
        },
    ) { pad ->
        RegisterScrollTop(state)
        RefreshBox(
            feed.refreshing, { refresh(fromToolbar = false) },
            Modifier.padding(pad).fillMaxSize().clipToBounds().background(Gh.c.canvasSubtle),
            feed.error.takeIf { feed.items.isNotEmpty() },
        ) {
            FeedList(
                feed, state, index, category,
                onClear = { category = EventCat.All },
                onExplore = {
                    nav.popToRoot()
                    nav.select(Tab.Explore)
                },
            )
        }
    }
}

@Composable
internal fun rememberFeedIndex(
    key: String,
    state: LazyListState,
    category: EventCat,
    events: () -> List<Event>,
): FeedIndex {
    var index by retain("feed-index:$key") { mutableStateOf(FeedIndex(emptyList())) }
    val source = events()
    if (source != index.source) {
        LaunchedEffect(key, source) {
            val previous = index
            val updated = withContext(Dispatchers.Default) { FeedIndex(source, previous) }
            if (events() != source) return@LaunchedEffect
            index = updated
        }
    }
    val firstKey = index[category].firstOrNull()?.key
    val displayedFirst = remember(key, state, category) { mutableStateOf(firstKey) }
    SideEffect {
        if (displayedFirst.value != firstKey) {
            if (displayedFirst.value != null && !state.canScrollBackward) state.requestScrollToItem(0)
            displayedFirst.value = firstKey
        }
    }
    return index
}

@Composable
internal fun FeedList(
    feed: Pager<Event>,
    state: LazyListState,
    index: FeedIndex,
    category: EventCat,
    onClear: () -> Unit,
    onExplore: () -> Unit,
    renderEvent: (@Composable (Event) -> Unit)? = null,
) {
    val indexing = feed.items.toList() != index.source
    val rows = index[category]
    val avatarUrls = remember(rows) { rows.mapNotNull { it.event.actor.avatarUrl.takeIf(String::isNotBlank) }.distinct() }
    LaunchedEffect(avatarUrls) { ImageFetch.prefetchAvatars(avatarUrls) }
    val filtered = category != EventCat.All
    if (!filtered && rows.isNotEmpty() && !indexing) {
        LaunchedEffect(feed, state, index) {
            snapshotFlow {
                val last = state.layoutInfo.visibleItemsInfo.lastOrNull()?.index
                last != null && last >= rows.size - 6 && feed.canLoadMore && feed.error == null
            }.collect { nearEnd ->
                if (nearEnd && feed.items.toList() == index.source) feed.loadMore()
            }
        }
    }

    val busy = feed.loading && !feed.refreshing
    if (rows.isEmpty() && (busy || indexing)) {
        Loading(skeleton = Skeleton.Feed)
        return
    }
    val colors = Gh.c
    val card = remember(colors) {
        val shape = RoundedCornerShape(Dimens.cardRadius)
        Modifier.fillMaxWidth().clip(shape).background(colors.canvas).border(1.dp, colors.borderMuted, shape)
    }
    val error = feed.error
    val more = filtered && !feed.end
    ScrollbarLazyColumn(
        Modifier.fillMaxSize(), state,
        contentPadding = PaddingValues(Dimens.pagePadding).aboveNavigation(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(rows, key = { it.key }, contentType = { "event" }) { row ->
            if (renderEvent == null) EventItem(row.event, card) else renderEvent(row.event)
        }
        if (rows.isEmpty()) {
            item(key = "empty") {
                val fill = Modifier.fillParentMaxSize()
                when {
                    index.source.isNotEmpty() || (more && error == null) -> FeedNoMatches(fill, feed, onClear)
                    error != null -> ErrorState(error, fill, retry = feed::retry)
                    feed.end -> EmptyState(
                        tr("还没有动态。试试关注开发者或 Star 仓库。"), R.drawable.oc_pulse,
                        fill, tr("去探索"), onExplore,
                    )
                    feed.loadedOnce -> Box(fill, contentAlignment = Alignment.Center) {
                        GhButton(tr("加载更多"), enabled = feed.canLoadMore, onClick = feed::loadMore)
                    }
                    else -> Loading(fill, Skeleton.Feed)
                }
            }
        } else if (error != null || busy || more) {
            item(key = "footer") {
                Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                    when {
                        error != null -> GhButton(tr("加载失败，点击重试"), onClick = feed::retry)
                        busy -> Loading(Modifier.fillMaxWidth())
                        else -> GhButton(tr("加载更多"), enabled = !indexing && feed.canLoadMore, onClick = feed::loadMore)
                    }
                }
            }
        }
    }
}

@Composable
private fun FeedNoMatches(modifier: Modifier, feed: Pager<Event>, onClear: () -> Unit) {
    Column(
        modifier, horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Oc(R.drawable.oc_filter, Gh.c.fgMuted, 32.dp)
        Text(tr("没有匹配的内容"), color = Gh.c.fgMuted, fontSize = 14.sp, textAlign = TextAlign.Center)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
            GhButton(tr("清除筛选"), icon = R.drawable.oc_filter_remove, onClick = onClear)
            if (feed.error != null) GhButton(tr("加载失败，点击重试"), onClick = feed::retry)
            else if (!feed.end) GhButton(tr("加载更多"), enabled = feed.canLoadMore, onClick = feed::loadMore)
        }
    }
}
