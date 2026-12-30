package com.mobilegh.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.ImageFetch
import com.mobilegh.data.Repo
import com.mobilegh.data.SavedItem
import com.mobilegh.data.SavedItems
import com.mobilegh.data.SavedKind
import com.mobilegh.data.Session
import com.mobilegh.i18n.tr
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Pager
import com.mobilegh.nav.Screen
import com.mobilegh.ui.components.*
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

@Composable
internal fun ExploreGridNextButton(state: LazyStaggeredGridState) {
    val scope = key(state) { rememberCoroutineScope() }
    OcButton(
        R.drawable.oc_arrow_down,
        description = tr("向下滚动"),
        enabled = state.canScrollForward,
        onClick = {
            scope.launch {
                state.animateScrollBy(state.layoutInfo.viewportSize.height * 0.8f)
            }
        },
    )
}

@Composable
internal fun ExploreChannelBar(
    channel: ExploreChannel,
    onSelect: (ExploreChannel) -> Unit,
    shuffleEnabled: Boolean,
    onShuffle: () -> Unit,
    onLanguages: (() -> Unit)?,
) {
    val g = Gh.c
    Row(
        Modifier.fillMaxWidth().padding(start = 6.dp, end = 12.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
            ExploreChannel.entries.forEach { option ->
                val selected = channel == option
                Box(
                    Modifier.clip(RoundedCornerShape(8.dp))
                        .selectable(selected, role = Role.Tab, onClick = { onSelect(option) })
                        .heightIn(min = 40.dp).padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        option.label, fontSize = 15.sp, maxLines = 1,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = if (selected) g.fg else g.fgMuted,
                    )
                    if (selected) {
                        Spacer(Modifier.align(Alignment.BottomCenter).size(22.dp, 3.dp).background(g.accent, CircleShape))
                    }
                }
            }
        }
        OcButton(R.drawable.oc_graph, { onLanguages?.invoke() }, enabled = onLanguages != null, description = tr("项目语言分布"))
        SectionActionChip(tr("换一批"), enabled = shuffleEnabled, onClick = onShuffle)
    }
}

@Composable
internal fun ExploreWaterfall(pager: Pager<Repo>, state: LazyStaggeredGridState, onRefresh: () -> Unit) {
    RegisterScrollTop(state)
    val nav = LocalNav.current
    val repos by remember(pager) { derivedStateOf { pager.items.distinctBy { it.id } } }
    LaunchedEffect(pager, state) {
        snapshotFlow {
            val info = state.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()
            nav.top === nav.root && pager.canLoadMore && pager.error == null && last != null &&
                info.totalItemsCount > repos.size && last.index >= info.totalItemsCount - 10
        }.collect { if (it) pager.loadMore() }
    }
    val refresh = {
        onRefresh()
        pager.pullRefresh { state.requestScrollToItem(0) }
    }
    val scrolling = remember(state) { { state.isScrollInProgress } }
    RefreshBox(pager.refreshing, refresh, Modifier.fillMaxSize().clipToBounds(), pager.error.takeIf { repos.isNotEmpty() }) {
        CompositionLocalProvider(LocalListScrolling provides scrolling) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val columns = exploreColumns(maxWidth.value.toInt())
                val visible = rememberExploreViewport(pager, state, columns) {
                    state.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? Long }
                }
                val emptyHeight = maxHeight * 0.78f
                LazyVerticalStaggeredGrid(
                    columns = StaggeredGridCells.Fixed(columns),
                    modifier = Modifier.fillMaxSize().testTag("explore-waterfall"),
                    state = state,
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalItemSpacing = 12.dp,
                    flingBehavior = rememberDampedFlingBehavior(),
                ) {
                    itemsIndexed(repos, key = { _, repo -> repo.id }, contentType = { _, _ -> "repository" }) { index, repo ->
                        // 首次布局时视口还没有上报，首排可直接开始读图。恢复滚动位置时只加载当前视口。
                        val onScreen by remember(visible, repo.id, index, columns) {
                            derivedStateOf {
                                val ids = visible.value
                                repo.id in ids || (ids.isEmpty() && index < columns && nav.top === nav.root &&
                                    !state.isScrollInProgress && state.firstVisibleItemIndex == 0)
                            }
                        }
                        ExploreTile(repo, onScreen)
                    }
                    item(key = if (repos.isEmpty()) "empty" else "footer", span = StaggeredGridItemSpan.FullLine) {
                        val fill = Modifier.fillMaxWidth().heightIn(min = if (repos.isEmpty()) emptyHeight else 0.dp)
                        val error = pager.error
                        when {
                            error != null && repos.isEmpty() -> ErrorState(error, fill, retry = pager::retry)
                            error != null -> Box(fill.padding(12.dp), contentAlignment = Alignment.Center) {
                                SectionActionChip(tr("加载失败，点此重试")) { pager.retry() }
                            }
                            pager.loading && !pager.refreshing -> Loading(fill.padding(18.dp))
                            repos.isEmpty() && pager.end -> EmptyState(tr("暂无内容"), R.drawable.oc_inbox, fill, tr("刷新"), refresh)
                        }
                    }
                }
            }
        }
        if (pager.silentRefreshing && repos.isNotEmpty()) SilentRefreshBanner(Modifier.align(Alignment.TopCenter))
    }
}

@Composable
private fun ExploreTile(repo: Repo, visible: Boolean) {
    val nav = LocalNav.current
    val g = Gh.c
    val owner = repo.owner.login
    val fullName = "$owner/${repo.name}"
    val shape = RoundedCornerShape(12.dp)
    val preview = rememberRepoPreview(repo, visible, showCover = true)
    Column(
        Modifier.fillMaxWidth().testTag("explore-tile-$fullName")
            .clip(shape).background(g.canvas).border(1.dp, g.borderMuted, shape)
            .clickable { nav.openRepo(repo) },
    ) {
        ExploreCover(repo, preview?.cover, visible)
        Column(Modifier.padding(horizontal = 10.dp).padding(top = 9.dp)) {
            Text(
                repo.name, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold,
                color = g.fg, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            val desc = repo.description?.takeIf(String::isNotBlank) ?: preview?.text
            if (!desc.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                TranslatableText(
                    desc, color = g.fg, fontSize = 13.sp, lineHeight = 18.sp,
                    maxLines = 3, overflow = TextOverflow.Ellipsis,
                )
            }
            val lang = repo.language
            val topic = repo.topics.firstOrNull { !it.equals(lang, ignoreCase = true) }
            if (!lang.isNullOrBlank() || topic != null) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (!lang.isNullOrBlank()) {
                        LangDot(lang, size = 8.dp)
                        Text(lang, fontSize = 11.sp, color = g.fgMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (topic != null) {
                        Text(
                            "#$topic", Modifier.weight(1f).clip(RoundedCornerShape(4.dp))
                                .clickable { nav.push(Screen.Search(query = "topic:$topic")) }
                                .padding(start = 2.dp),
                            fontSize = 11.sp, color = g.accent, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 1.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).heightIn(min = 42.dp).clickable { nav.push(Screen.Profile(owner)) },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Avatar(repo.owner.avatarUrl, 19.dp, square = repo.owner.type == "Organization", exploreVisible = visible)
                Text(owner, color = g.fgMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val id = "repo:$fullName"
            val saved = SavedItems.isSaved(id)
            val context = rememberCtx()
            Box(
                Modifier.size(42.dp).clip(CircleShape).clickable(role = Role.Button) {
                    val added = SavedItems.toggle(SavedItem(id, SavedKind.Repo, owner, repo.name, title = fullName))
                    context.toast(if (added) tr("已保存到稍后阅读") else tr("已移出稍后阅读"))
                },
                contentAlignment = Alignment.Center,
            ) {
                Oc(
                    if (saved) R.drawable.oc_bookmark_fill else R.drawable.oc_bookmark,
                    if (saved) g.accent else g.fgMuted, 17.dp,
                    contentDescription = if (saved) tr("移出稍后阅读") else tr("保存到稍后阅读"),
                )
            }
        }
    }
}

// 读像素只在后台执行一次。回滚到看过的封面时直接复用检查结果。
private val checkedCovers = java.util.WeakHashMap<ImageBitmap, Boolean>()

internal fun ImageBitmap.usableCover(): ImageBitmap? {
    val checked = synchronized(checkedCovers) { checkedCovers[this] }
    if (checked != null) return takeIf { checked }
    val valid = width >= 100 && height >= 60 && width.toFloat() / height in 0.35f..3.2f && !asAndroidBitmap().isUniform()
    synchronized(checkedCovers) { checkedCovers[this] = valid }
    return takeIf { valid }
}

private val coverRatios = listOf(1.04f, 1.37f, 1.19f, 1.48f, 0.98f)

private fun exploreColumns(widthDp: Int) = if (widthDp < 300) 1 else (widthDp / 186).coerceIn(2, 5)

// 首页预热、下一排预取和屏内显示使用同一尺寸。按列宽扣除两侧边距和列间距。
internal fun exploreCoverWidthDp(widthDp: Int): Int {
    val columns = exploreColumns(widthDp)
    return ((widthDp - 24 - (columns - 1) * 10 + columns - 1) / columns).coerceIn(96, 192)
}

@Composable
internal fun exploreCoverPixels(): Int {
    val width = exploreCoverWidthDp(LocalConfiguration.current.screenWidthDp)
    return Images.previewWidth(with(LocalDensity.current) { width.dp.roundToPx() })
}

@Composable
private fun ExploreCover(repo: Repo, url: String?, visible: Boolean) {
    // 图片到达前就确定封面高度，避免整列卡片在滑动时重排。
    val ratio = coverRatios[repo.id.mod(coverRatios.size)]
    val generation = Session.generation
    val pixels = exploreCoverPixels()
    var photo by remember(url, generation, pixels) {
        val cached = url?.let { Images.cached(it, pixels) }
        mutableStateOf(cached?.takeIf { synchronized(checkedCovers) { checkedCovers[it] == true } })
    }
    var still by remember(url, generation, pixels) { mutableStateOf<ImageBitmap?>(null) }
    if (visible && url != null && photo == null) {
        LaunchedEffect(url, generation, pixels) {
            // 临时帧只用于绘制。继续读取原图，查看大图和重访时共用完整缓存。
            val mime = ImageFetch.mimeOf(url)
            val preview = if (mime == null || mime == "image/webp" || mime == "image/gif") launch {
                val version = ImageFetch.version(url)
                val frame = version.preview.filterNotNull().first()
                val bitmap = withContext(Dispatchers.Default) { Images.decode(frame, pixels)?.usableCover() }
                if (version.ifCurrent { true } == true && photo == null) still = bitmap
            } else null
            val loaded = try {
                withContext(Dispatchers.Default) {
                    Images.loadWithRecovery(url, pixels, request = Images.ImageRequest.Cover)?.usableCover()
                }
            } finally {
                preview?.cancel()
            }
            if (generation == Session.generation && loaded != null) {
                photo = loaded
                still = null
            }
        }
    }
    val image = photo ?: still
    val overlay = Color.Black.copy(alpha = 0.60f)
    Box(Modifier.fillMaxWidth().aspectRatio(ratio).clipToBounds().background(Gh.c.canvasSubtle)) {
        if (image != null && url != null) {
            val fit = image.width.toFloat() / image.height / ratio !in 0.8f..1.25f
            Image(image, null, Modifier.matchParentSize(), contentScale = if (fit) ContentScale.Fit else ContentScale.Crop)
            Box(
                Modifier.align(Alignment.BottomEnd).size(42.dp).clip(CircleShape)
                    .clickable(role = Role.Button) { ImageViewer.open(url, repo.fullName) },
                contentAlignment = Alignment.Center,
            ) {
                Oc(
                    R.drawable.oc_screen_full, Color.White, 14.dp,
                    Modifier.background(overlay, CircleShape).padding(6.dp), contentDescription = tr("查看大图"),
                )
            }
        } else {
            ProjectArtwork(repo)
        }
        Row(
            Modifier.padding(8.dp).background(overlay, CircleShape).padding(horizontal = 7.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Oc(R.drawable.oc_star_fill, Color(0xFFFFD45C), 11.dp)
            Text(fmtCount(repo.stargazersCount), color = Color.White, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

private val artColors = listOf(
    Color(0xFF184C72), Color(0xFF653E91), Color(0xFF156854),
    Color(0xFF9A402A), Color(0xFF3745A1), Color(0xFF92395C),
)

@Composable
private fun BoxScope.ProjectArtwork(repo: Repo) {
    val seed = repo.name.hashCode()
    val base = artColors[seed.mod(artColors.size)]
    Canvas(Modifier.matchParentSize().background(base)) {
        // 只画两个圆弧和一块色面，避免每个占位图每帧重画 195 个圆角矩形。
        val radius = size.minDimension
        val center = Offset(if (seed % 2 == 0) size.width * 0.1f else size.width * 0.9f, size.height * 0.9f)
        drawCircle(Color.White.copy(alpha = 0.08f), radius * 0.6f, center)
        val line = Stroke(1.dp.toPx())
        drawCircle(Color.White.copy(alpha = 0.15f), radius * 0.73f, center, style = line)
        drawCircle(Color.White.copy(alpha = 0.12f), radius * 0.86f, center, style = line)
    }
    val initials = remember(repo.name) {
        repo.name.split('-', '_', '.').filter { it.isNotEmpty() }.take(2).joinToString("") { it.take(1) }.uppercase()
    }
    Text(
        initials, Modifier.align(Alignment.Center), color = Color.White, fontSize = 40.sp, lineHeight = 48.sp,
        maxLines = 1, fontWeight = FontWeight.Black,
    )
}
