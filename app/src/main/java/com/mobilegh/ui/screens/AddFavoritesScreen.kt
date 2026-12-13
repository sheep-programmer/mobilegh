package com.mobilegh.ui.screens

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.mobilegh.R
import com.mobilegh.data.FavoriteRepo
import com.mobilegh.data.GitHub
import com.mobilegh.data.HomeLayout
import com.mobilegh.data.HomePrefs
import com.mobilegh.data.RepoWrite
import com.mobilegh.data.Session
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Screen
import com.mobilegh.nav.friendly
import com.mobilegh.nav.rememberBrowseLoader
import kotlinx.coroutines.CancellationException
import com.mobilegh.ui.components.Avatar
import com.mobilegh.ui.components.CompactSearchField
import com.mobilegh.ui.components.GhButton
import com.mobilegh.ui.components.ButtonRowAdaptive
import com.mobilegh.ui.components.HDivider
import com.mobilegh.ui.components.Loading
import com.mobilegh.ui.components.loadingItem
import androidx.compose.foundation.lazy.rememberLazyListState
import com.mobilegh.ui.components.MenuAction
import com.mobilegh.ui.components.MoreMenu
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.OcButton
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.ScrollbarLazyColumn
import com.mobilegh.ui.components.SectionActionChip
import com.mobilegh.ui.components.SectionTitle
import com.mobilegh.ui.components.rememberCtx
import com.mobilegh.ui.components.rememberTick
import com.mobilegh.ui.components.toast
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 添加首页收藏（对应官方 App 首页的 Favorites → Add favorites）：
 * 不输入时列出 GitHub 官方置顶仓库、自己的仓库和 Star 的仓库，输入关键词后搜索全部仓库；点一行加入或移出收藏。
 */
@Composable
fun AddFavoritesScreen() {
    val ctx = rememberCtx()
    val scope = rememberCoroutineScope()
    val g = Gh.c
    var input by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(input) {
        delay(400)
        query = input.trim()
    }
    // 收藏变化时刷新勾选状态
    var version by rememberSaveable { mutableIntStateOf(0) }
    val layout = remember(version) { HomePrefs.layout() }
    val login = Session.login.orEmpty()
    val pinned = rememberBrowseLoader("fav-pinned", RepoWrite.SOCIAL, "pinned:$login") { if (login.isBlank()) emptyList() else GitHub.pinned(login) }
    val mine = rememberBrowseLoader("fav-mine", RepoWrite.REPOS) { GitHub.myRepos("owner,collaborator,organization_member", "pushed", "all", 1, it) }
    val starred = rememberBrowseLoader("fav-starred", RepoWrite.STARS) { GitHub.starred(Session.login, 1, it) }
    val searchText = query
    val search = rememberBrowseLoader("fav-search:$searchText", RepoWrite.REPOS) { force ->
        if (searchText.isBlank()) emptyList() else GitHub.searchRepos(searchText, null, 1, force).items
    }

    fun toggle(owner: String, name: String, fullName: String) {
        if (!layout.isFavorite(owner, name) && layout.favorites.size >= HomeLayout.MAX_FAVORITES) {
            ctx.toast(trf("最多收藏 {0} 个仓库", HomeLayout.MAX_FAVORITES))
            return
        }
        val added = HomePrefs.toggleFavorite(owner, name)
        version++
        ctx.toast(if (added) trf("已加入收藏：{0}", fullName) else trf("已移出收藏：{0}", fullName))
    }

    fun syncAllPinned() {
        val pins = pinned.data.orEmpty()
        if (pins.isEmpty()) {
            ctx.toast(tr("GitHub 暂无置顶仓库"))
            return
        }
        HomePrefs.syncWithPinned(pins, merge = true)
        version++
        ctx.toast(trf("已同步 {0} 个 GitHub 置顶仓库", pins.size))
    }

    Page(
        tr("添加收藏"),
        subtitle = trf("已收藏 {0} 个仓库", layout.favorites.size),
        actions = {
            if (pinned.data.orEmpty().isNotEmpty()) {
                OcButton(R.drawable.oc_sync, { syncAllPinned() }, description = tr("一键同步 GitHub 置顶"))
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            CompactSearchField(input, { input = it }, tr("搜索仓库"), Modifier.padding(12.dp), hint = tr("仓库名或 owner/name"))
            val listState = rememberLazyListState()
            ScrollbarLazyColumn(Modifier.fillMaxSize(), state = listState) {
                if (query.isNotBlank()) {
                    item { SectionTitle(tr("搜索结果")) }
                    val list = search.data
                    when {
                        list == null && search.loading -> loadingItem(listState)
                        search.error != null -> item { Text(search.error!!, Modifier.padding(16.dp), color = g.danger, fontSize = 13.sp) }
                        list.isNullOrEmpty() -> item { Text(tr("没有找到匹配的仓库"), Modifier.padding(16.dp), color = g.fgMuted, fontSize = 13.sp) }
                        else -> items(list, key = { "s:" + it.fullName }) { repo ->
                            FavoriteCandidate(
                                fullName = repo.fullName,
                                avatarUrl = repo.owner.avatarUrl,
                                isOrg = repo.owner.type == "Organization",
                                description = repo.description,
                                favorite = layout.isFavorite(repo.owner.login, repo.name),
                            ) { toggle(repo.owner.login, repo.name, repo.fullName) }
                        }
                    }
                } else {
                    val pins = pinned.data.orEmpty()
                    if (pins.isNotEmpty()) {
                        item {
                            SectionTitle(
                                tr("GitHub 置顶仓库"),
                                trailing = {
                                    SectionActionChip(tr("一键全部导入"), tooltip = tr("将全部置顶仓库加入收藏夹")) {
                                        syncAllPinned()
                                    }
                                },
                            )
                        }
                        items(pins, key = { "pin:" + it.owner.login + "/" + it.name }) { p ->
                            FavoriteCandidate(
                                fullName = "${p.owner.login}/${p.name}",
                                avatarUrl = "https://avatars.githubusercontent.com/${p.owner.login}",
                                isOrg = false,
                                description = p.description,
                                favorite = layout.isFavorite(p.owner.login, p.name),
                                badgeText = tr("GitHub 置顶"),
                            ) { toggle(p.owner.login, p.name, "${p.owner.login}/${p.name}") }
                        }
                    }
                    item { SectionTitle(tr("你的仓库")) }
                    mine.data?.let { list ->
                        items(list, key = { "m:" + it.fullName }) { repo ->
                            FavoriteCandidate(
                                fullName = repo.fullName,
                                avatarUrl = repo.owner.avatarUrl,
                                isOrg = repo.owner.type == "Organization",
                                description = repo.description,
                                favorite = layout.isFavorite(repo.owner.login, repo.name),
                            ) { toggle(repo.owner.login, repo.name, repo.fullName) }
                        }
                    } ?: item { Loading(Modifier.fillMaxWidth().padding(24.dp)) }
                    item { SectionTitle(tr("Star 的仓库")) }
                    starred.data?.let { list ->
                        items(list, key = { "st:" + it.fullName }) { repo ->
                            FavoriteCandidate(
                                fullName = repo.fullName,
                                avatarUrl = repo.owner.avatarUrl,
                                isOrg = repo.owner.type == "Organization",
                                description = repo.description,
                                favorite = layout.isFavorite(repo.owner.login, repo.name),
                            ) { toggle(repo.owner.login, repo.name, repo.fullName) }
                        }
                    } ?: item { Loading(Modifier.fillMaxWidth().padding(24.dp)) }
                }
            }
        }
    }
}

@Composable
private fun FavoriteCandidate(
    fullName: String,
    avatarUrl: String,
    isOrg: Boolean = false,
    description: String? = null,
    favorite: Boolean,
    badgeText: String? = null,
    onToggle: () -> Unit,
) {
    val g = Gh.c
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(avatarUrl, 28.dp, square = isOrg)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(fullName, color = g.fg, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (badgeText != null) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        badgeText,
                        color = g.attention,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
            description?.takeIf { it.isNotBlank() }?.let {
                Text(it, color = g.fgMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        // 已收藏显示实心星，未收藏显示空心星；点整行切换
        Oc(if (favorite) R.drawable.oc_star_fill else R.drawable.oc_star, if (favorite) g.star else g.fgMuted, 20.dp)
    }
    HDivider()
}

/**
 * 收藏夹列表（「我的工作」里的收藏夹入口）：按收藏顺序列出仓库，长按可上移、下移或移出，
 * 支持与 GitHub 官方置顶仓库双向打通与同步。
 */
@Composable
fun FavoritesScreen(initialOrganize: Boolean = false) {
    val g = Gh.c
    val nav = LocalNav.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val tick = rememberTick()
    val layout = HomePrefs.layout()
    val login = Session.login.orEmpty()
    var organizing by rememberSaveable(initialOrganize) { mutableStateOf(initialOrganize) }
    var syncingPinned by remember { mutableStateOf(false) }
    var draggingFavorite by remember { mutableStateOf(false) }

    fun syncPinned() {
        if (syncingPinned || login.isBlank()) return
        syncingPinned = true
        scope.launch {
            try {
                val pins = GitHub.pinned(login)
                if (pins.isNotEmpty()) {
                    HomePrefs.syncWithPinned(pins, merge = true)
                    snackbar.showSnackbar(trf("已同步 {0} 个 GitHub 置顶仓库", pins.size))
                } else {
                    snackbar.showSnackbar(tr("GitHub 暂无置顶仓库"))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                snackbar.showSnackbar(trf("同步失败：{0}", e.friendly()))
            } finally {
                syncingPinned = false
            }
        }
    }

    Page(
        if (organizing) tr("整理收藏") else tr("收藏夹"),
        subtitle = trf("共 {0} 个仓库", layout.favorites.size),
        snackbar = snackbar,
        actions = {
            if (layout.favorites.isNotEmpty()) {
                SectionActionChip(if (organizing) tr("完成") else tr("整理")) { organizing = !organizing }
            }
            MoreMenu(
                listOf(
                    MenuAction(tr("同步 GitHub 置顶"), icon = R.drawable.oc_sync, enabled = !syncingPinned) { syncPinned() },
                    MenuAction(tr("添加收藏")) { nav.push(Screen.AddFavorites) },
                ),
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (layout.favorites.isEmpty()) {
                Column(
                    Modifier.fillMaxSize().padding(horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Oc(R.drawable.oc_bookmark, g.fgMuted, 36.dp)
                    Spacer(Modifier.height(12.dp))
                    Text(tr("还没有收藏的仓库"), color = g.fg, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        tr("把常用仓库加入收藏，打开 App 就能一键进入。你可以直接同步 GitHub 官方置顶，也可以手动添加。"),
                        color = g.fgMuted,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(18.dp))
                    ButtonRowAdaptive(spacing = 10.dp) {
                        GhButton(tr("同步 GitHub 置顶"), icon = R.drawable.oc_sync, primary = true, enabled = !syncingPinned) {
                            syncPinned()
                        }
                        GhButton(tr("手动添加"), icon = R.drawable.oc_plus) { nav.push(Screen.AddFavorites) }
                    }
                }
            } else {
                ScrollbarLazyColumn(Modifier.fillMaxSize(), userScrollEnabled = !draggingFavorite) {
                    item {
                        if (organizing) {
                            FreeDraggableFavoritesList(
                                favorites = layout.favorites,
                                onDragActiveChange = { draggingFavorite = it },
                                onMove = { from, to -> HomePrefs.moveFavoriteTo(from, to) },
                                onRemove = { index, repo -> removeFavoriteWithUndo(scope, snackbar, index, repo) },
                                modifier = Modifier.padding(horizontal = 16.dp),
                            )
                        } else {
                            Column(
                                Modifier
                                    .padding(horizontal = 16.dp)
                                    .background(g.canvas, RoundedCornerShape(10.dp))
                                    .border(1.dp, g.border, RoundedCornerShape(10.dp)),
                            ) {
                                layout.favorites.forEachIndexed { i, f ->
                                    if (i > 0) HDivider()
                                    HomeFavoriteRow(
                                        f, canUp = i > 0, canDown = i < layout.favorites.lastIndex,
                                        onOpen = { nav.push(Screen.Repo(f.owner, f.name)) },
                                        onMove = { d -> HomePrefs.moveFavorite(i, d) },
                                        onRemove = { removeFavoriteWithUndo(scope, snackbar, i, f) },
                                    )
                                }
                            }
                        }
                    }
                    item {
                        Row(
                            Modifier.fillMaxWidth().padding(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SectionActionChip(tr("同步 GitHub 置顶"), enabled = !syncingPinned) { syncPinned() }
                            SectionActionChip(tr("添加更多收藏")) { nav.push(Screen.AddFavorites) }
                        }
                    }
                }
            }
        }
    }
}

/** 计算自由垂直拖拽时的目标槽位：按被拖行中心点落入的区间定位，可跨任意多格连续拖动。 */
internal fun freeDragTargetIndex(fromIndex: Int, offsetY: Float, heights: List<Float>): Int {
    if (heights.isEmpty() || fromIndex !in heights.indices) return fromIndex.coerceAtLeast(0)
    var fromTop = 0f
    for (i in 0 until fromIndex) fromTop += heights[i]
    val draggedCenter = fromTop + heights[fromIndex] / 2f + offsetY
    var cursor = 0f
    for (i in heights.indices) {
        val edge = cursor + heights[i]
        if (draggedCenter < edge) return i
        cursor = edge
    }
    return heights.lastIndex
}

/**
 * 自由拖拽排序的收藏仓库列表：
 * 拖拽期间不中途改写底层列表，避免条目移出组合槽导致手势中断（拖一格就停）；
 * 其余条目按弹簧平滑让位，松手后一次性提交到目标位置，全程跟手丝滑。
 */
@Composable
internal fun FreeDraggableFavoritesList(
    favorites: List<FavoriteRepo>,
    onDragActiveChange: (Boolean) -> Unit,
    onMove: (fromIndex: Int, toIndex: Int) -> Unit,
    onRemove: (index: Int, repo: FavoriteRepo) -> Unit,
    modifier: Modifier = Modifier,
) {
    val g = Gh.c
    val tick = rememberTick()
    var dragFromIndex by remember { mutableIntStateOf(-1) }
    var dragTargetIndex by remember { mutableIntStateOf(-1) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    val rowHeights = remember { mutableStateMapOf<Int, Float>() }
    var dragHeights by remember { mutableStateOf(emptyList<Float>()) }

    // 列表数量变化（删除/同步）时重置拖拽状态
    LaunchedEffect(favorites.size) {
        if (dragFromIndex !in favorites.indices) {
            dragFromIndex = -1
            dragTargetIndex = -1
            dragOffsetY = 0f
            onDragActiveChange(false)
        }
    }

    fun clampOffset(from: Int, rawOffset: Float): Float {
        val heights = dragHeights
        if (from !in heights.indices) return 0f
        var topBefore = 0f
        for (i in 0 until from) topBefore += heights[i]
        var below = 0f
        for (i in (from + 1) until heights.size) below += heights[i]
        return rawOffset.coerceIn(-topBefore, below)
    }

    fun startDrag(index: Int) {
        if (index !in favorites.indices) return
        dragHeights = List(favorites.size) { rowHeights[it]?.takeIf { height -> height > 0f } ?: 64f }
        dragFromIndex = index
        dragTargetIndex = index
        dragOffsetY = 0f
        onDragActiveChange(true)
        tick()
    }

    fun stepDrag(deltaY: Float) {
        val from = dragFromIndex
        if (from !in favorites.indices) return
        val nextOffset = clampOffset(from, dragOffsetY + deltaY)
        dragOffsetY = nextOffset
        val nextTarget = freeDragTargetIndex(from, nextOffset, dragHeights)
        if (nextTarget != dragTargetIndex) {
            dragTargetIndex = nextTarget
            tick()
        }
    }

    fun finishDrag(commit: Boolean) {
        val from = dragFromIndex
        val to = dragTargetIndex
        dragFromIndex = -1
        dragTargetIndex = -1
        dragOffsetY = 0f
        onDragActiveChange(false)
        if (commit && from in favorites.indices && to in favorites.indices && from != to) {
            onMove(from, to)
        }
    }

    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier
            .fillMaxWidth()
            .background(g.canvas, shape)
            .border(1.dp, g.border, shape),
    ) {
        val draggedHeight = dragHeights.getOrNull(dragFromIndex) ?: 64f
        favorites.forEachIndexed { i, f ->
            val isDragging = dragFromIndex == i
            val targetShift = when {
                dragFromIndex < 0 || isDragging -> 0f
                dragFromIndex < dragTargetIndex && i in (dragFromIndex + 1)..dragTargetIndex -> -draggedHeight
                dragFromIndex > dragTargetIndex && i in dragTargetIndex until dragFromIndex -> draggedHeight
                else -> 0f
            }
            val animatedShift by key(i, f.fullName) {
                animateFloatAsState(
                    targetValue = targetShift,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMedium,
                    ),
                    label = "fav_sibling_shift_$i",
                )
            }
            val liftScale by animateFloatAsState(
                targetValue = if (isDragging) 1.02f else 1f,
                animationSpec = spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMedium),
                label = "fav_lift_$i",
            )
            Column(
                Modifier
                    .fillMaxWidth()
                    .zIndex(if (isDragging) 10f else 0f)
                    .graphicsLayer {
                        translationY = if (isDragging) dragOffsetY else animatedShift
                        scaleX = liftScale
                        scaleY = liftScale
                    }
                    .onGloballyPositioned { rowHeights[i] = it.size.height.toFloat() },
            ) {
                if (i > 0) HDivider()
                Row(
                    Modifier
                        .fillMaxWidth()
                        .shadow(if (isDragging) 10.dp else 0.dp, shape)
                        .background(if (isDragging) g.canvas else Color.Transparent, shape)
                        .then(if (isDragging) Modifier.border(1.5.dp, g.accent, shape) else Modifier)
                        .pointerInput(favorites.size, i) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = { startDrag(i) },
                                onDrag = { change, amount ->
                                    change.consume()
                                    stepDrag(amount.y)
                                },
                                onDragEnd = { finishDrag(commit = true) },
                                onDragCancel = { finishDrag(commit = false) },
                            )
                        }
                        .padding(start = 6.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    androidx.compose.foundation.layout.Box(
                        Modifier
                            .width(36.dp)
                            .height(44.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .pointerInput(favorites.size, i) {
                                detectDragGestures(
                                    onDragStart = { startDrag(i) },
                                    onDrag = { change, amount ->
                                        change.consume()
                                        stepDrag(amount.y)
                                    },
                                    onDragEnd = { finishDrag(commit = true) },
                                    onDragCancel = { finishDrag(commit = false) },
                                )
                            }
                            .semantics { contentDescription = tr("调整收藏") + " " + f.fullName },
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            repeat(3) {
                                androidx.compose.foundation.layout.Box(
                                    Modifier
                                        .width(15.dp)
                                        .height(2.dp)
                                        .background(if (isDragging) g.accent else g.fgMuted.copy(alpha = 0.7f), RoundedCornerShape(2.dp)),
                                )
                            }
                        }
                    }
                    Avatar("https://avatars.githubusercontent.com/${f.owner}", 26.dp, square = true)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            f.name,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = g.fg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            f.owner,
                            fontSize = 12.sp,
                            color = g.fgMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    OcButton(R.drawable.oc_arrow_up, { onMove(i, i - 1) }, g.fgMuted, i > 0, description = trf("上移{0}", f.name))
                    OcButton(R.drawable.oc_arrow_down, { onMove(i, i + 1) }, g.fgMuted, i < favorites.lastIndex, description = trf("下移{0}", f.name))
                    OcButton(R.drawable.oc_trash, { onRemove(i, f) }, g.fgMuted, description = trf("移出收藏 {0}", "${f.owner} / ${f.name}"))
                }
            }
        }
    }
}
