package com.mobilegh.ui.screens

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.mobilegh.R
import com.mobilegh.data.CloudFavoritesSupport
import com.mobilegh.data.FavoriteRepo
import com.mobilegh.data.GitHub
import com.mobilegh.data.HomeLayout
import com.mobilegh.data.HomePrefs
import com.mobilegh.data.OfficialFavorites
import com.mobilegh.data.RepoWrite
import com.mobilegh.data.Session
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Screen
import com.mobilegh.nav.friendly
import com.mobilegh.nav.rememberBrowseLoader
import kotlinx.coroutines.CancellationException
import com.mobilegh.ui.components.Skeleton
import com.mobilegh.ui.components.Avatar
import com.mobilegh.ui.components.boxedItems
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
import com.mobilegh.ui.theme.Dimens
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 添加首页收藏（对应官方 App 首页的 Favorites → Add favorites，与个人主页置顶仓库分开管理）：
 * 不输入时列出自己的仓库和 Star 的仓库，输入关键词后搜索全部仓库；点一行加入或移出收藏。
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
    val layout = HomePrefs.layout()
    val cloudState by OfficialFavorites.state.collectAsState()
    val login = Session.login.orEmpty()
    LaunchedEffect(login) {
        if (login.isNotBlank()) OfficialFavorites.syncFromCloud(force = false)
    }
    val mine = rememberBrowseLoader("fav-mine", RepoWrite.REPOS) { GitHub.myRepos("owner,collaborator,organization_member", "pushed", "all", 1, it) }
    val starred = rememberBrowseLoader("fav-starred", RepoWrite.STARS) { GitHub.starred(Session.login, 1, it) }
    val searchText = query
    val search = rememberBrowseLoader("fav-search:$searchText", RepoWrite.REPOS) { force ->
        if (searchText.isBlank()) emptyList() else GitHub.searchRepos(searchText, null, 1, force).items
    }
    var busyKey by remember { mutableStateOf<String?>(null) }

    fun toggle(owner: String, name: String, fullName: String, nodeId: String? = null) {
        if (busyKey != null) return
        val cur = HomePrefs.layout()
        if (!cur.isFavorite(owner, name) && cur.favorites.size >= HomeLayout.MAX_FAVORITES) {
            ctx.toast(trf("最多收藏 {0} 个仓库", HomeLayout.MAX_FAVORITES))
            return
        }
        busyKey = fullName
        scope.launch {
            try {
                val res = OfficialFavorites.toggle(owner, name, nodeId)
                ctx.toast(
                    when {
                        res.added && res.syncedToCloud -> trf("已收藏 {0} 并同步到 GitHub", fullName)
                        res.added -> trf("已收藏 {0}", fullName)
                        res.syncedToCloud -> trf("已将 {0} 移出收藏并同步到 GitHub", fullName)
                        else -> trf("已将 {0} 移出收藏", fullName)
                    },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                ctx.toast(trf("操作失败：{0}", e.friendly()))
            } finally {
                busyKey = null
            }
        }
    }

    val syncLabel = when {
        cloudState.syncing -> tr("正在同步 GitHub 收藏…")
        cloudState.support == CloudFavoritesSupport.Supported -> trf("已收藏 {0} 个仓库 · 与 GitHub 同步", layout.favorites.size)
        else -> trf("已收藏 {0} 个仓库", layout.favorites.size)
    }

    Page(
        tr("添加收藏"),
        subtitle = syncLabel,
        actions = {
            OcButton(
                R.drawable.oc_sync,
                {
                    scope.launch {
                        val res = OfficialFavorites.syncFromCloud(force = true)
                        ctx.toast(
                            res.lastError ?: if (res.support == CloudFavoritesSupport.Unavailable) {
                                tr("当前授权无法同步 GitHub 收藏，已改用本机收藏")
                            } else tr("已同步 GitHub 收藏"),
                        )
                    }
                },
                enabled = !cloudState.syncing,
                description = tr("同步 GitHub 收藏"),
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            CompactSearchField(input, { input = it }, tr("搜索仓库"), Modifier.padding(horizontal = Dimens.pagePadding, vertical = 8.dp), hint = tr("仓库名或 owner/name"))
            val listState = rememberLazyListState()
            ScrollbarLazyColumn(Modifier.fillMaxSize(), state = listState) {
                if (query.isNotBlank()) {
                    item { SectionTitle(tr("搜索结果")) }
                    val list = search.data
                    when {
                        list == null && search.loading -> loadingItem(listState, Skeleton.Repo)
                        search.error != null -> item { Text(search.error!!, Modifier.padding(16.dp), color = g.danger, fontSize = 13.sp) }
                        list.isNullOrEmpty() -> item { Text(tr("没有找到匹配的仓库"), Modifier.padding(16.dp), color = g.fgMuted, fontSize = 13.sp) }
                        else -> boxedItems(list, key = { "s:" + it.fullName }) { repo ->
                            FavoriteCandidate(
                                fullName = repo.fullName,
                                avatarUrl = repo.owner.avatarUrl,
                                isOrg = repo.owner.type == "Organization",
                                description = repo.description,
                                favorite = layout.isFavorite(repo.owner.login, repo.name),
                            ) { toggle(repo.owner.login, repo.name, repo.fullName, repo.nodeId) }
                        }
                    }
                } else {
                    item { SectionTitle(tr("你的仓库")) }
                    mine.data?.let { list ->
                        boxedItems(list, key = { "m:" + it.fullName }) { repo ->
                            FavoriteCandidate(
                                fullName = repo.fullName,
                                avatarUrl = repo.owner.avatarUrl,
                                isOrg = repo.owner.type == "Organization",
                                description = repo.description,
                                favorite = layout.isFavorite(repo.owner.login, repo.name),
                            ) { toggle(repo.owner.login, repo.name, repo.fullName, repo.nodeId) }
                        }
                    } ?: item { Loading(Modifier.fillMaxWidth().padding(24.dp)) }
                    item { SectionTitle(tr("Star 的仓库")) }
                    starred.data?.let { list ->
                        boxedItems(list, key = { "st:" + it.fullName }) { repo ->
                            FavoriteCandidate(
                                fullName = repo.fullName,
                                avatarUrl = repo.owner.avatarUrl,
                                isOrg = repo.owner.type == "Organization",
                                description = repo.description,
                                favorite = layout.isFavorite(repo.owner.login, repo.name),
                            ) { toggle(repo.owner.login, repo.name, repo.fullName, repo.nodeId) }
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
    onToggle: () -> Unit,
) {
    val g = Gh.c
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(Dimens.cardPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(avatarUrl, 28.dp, square = isOrg)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(fullName, color = g.fg, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            description?.takeIf { it.isNotBlank() }?.let {
                Text(it, color = g.fgMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        // 已收藏显示实心星，未收藏显示空心星；点整行切换
        Oc(if (favorite) R.drawable.oc_star_fill else R.drawable.oc_star, if (favorite) g.star else g.fgMuted, 20.dp)
    }
}

/**
 * 收藏夹列表（「我的工作」里的收藏夹入口）：按收藏顺序列出仓库，长按可上移、下移或移出，
 * 与官方 GitHub App Favorites（dashboardPinnedItems）双向同步，独立于个人主页置顶仓库。
 */
@Composable
fun FavoritesScreen(initialOrganize: Boolean = false) {
    val g = Gh.c
    val nav = LocalNav.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val layout = HomePrefs.layout()
    val cloudState by OfficialFavorites.state.collectAsState()
    val login = Session.login.orEmpty()
    var organizing by rememberSaveable(initialOrganize) { mutableStateOf(initialOrganize) }
    var busySync by remember { mutableStateOf(false) }

    LaunchedEffect(login) {
        if (login.isNotBlank()) OfficialFavorites.syncFromCloud(force = false)
    }

    fun syncCloud() {
        if (busySync || cloudState.syncing || login.isBlank()) return
        busySync = true
        scope.launch {
            try {
                val res = OfficialFavorites.syncFromCloud(force = true)
                when {
                    res.lastError != null -> snackbar.showSnackbar(trf("同步失败：{0}", res.lastError))
                    res.support == CloudFavoritesSupport.Unavailable -> snackbar.showSnackbar(tr("当前授权无法同步 GitHub 收藏，已改用本机收藏"))
                    res.items.isNotEmpty() -> snackbar.showSnackbar(trf("已与 GitHub 同步 {0} 个收藏仓库", res.items.size))
                    else -> snackbar.showSnackbar(tr("已同步，GitHub 上还没有收藏的仓库"))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                snackbar.showSnackbar(trf("同步失败：{0}", e.friendly()))
            } finally {
                busySync = false
            }
        }
    }

    fun persistMove(from: Int, to: Int) {
        scope.launch {
            runCatching { OfficialFavorites.move(from, to) }
                .onFailure { snackbar.showSnackbar(trf("收藏顺序同步失败：{0}", it.friendly())) }
        }
    }

    fun persistMoveBy(index: Int, delta: Int) {
        scope.launch {
            runCatching { OfficialFavorites.moveBy(index, delta) }
                .onFailure { snackbar.showSnackbar(trf("收藏顺序同步失败：{0}", it.friendly())) }
        }
    }

    val isSyncing = busySync || cloudState.syncing
    val subtitle = when {
        isSyncing -> tr("正在同步 GitHub 收藏…")
        cloudState.support == CloudFavoritesSupport.Supported -> trf("共 {0} 个仓库 · 与 GitHub 同步", layout.favorites.size)
        cloudState.support == CloudFavoritesSupport.Unavailable -> trf("共 {0} 个仓库 · 仅本机保存", layout.favorites.size)
        else -> trf("共 {0} 个仓库", layout.favorites.size)
    }

    Page(
        if (organizing) tr("整理收藏") else tr("收藏夹"),
        subtitle = subtitle,
        snackbar = snackbar,
        actions = {
            if (layout.favorites.isNotEmpty()) {
                SectionActionChip(if (organizing) tr("完成") else tr("整理")) { organizing = !organizing }
            }
            MoreMenu(
                listOf(
                    MenuAction(tr("同步 GitHub 收藏"), icon = R.drawable.oc_sync, enabled = !isSyncing) { syncCloud() },
                    MenuAction(tr("添加收藏"), icon = R.drawable.oc_plus) { nav.push(Screen.AddFavorites) },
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
                        tr("收藏后，可以直接从首页打开仓库。"),
                        color = g.fgMuted,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(18.dp))
                    ButtonRowAdaptive(spacing = 10.dp) {
                        GhButton(tr("添加仓库"), icon = R.drawable.oc_plus, primary = true) { nav.push(Screen.AddFavorites) }
                        GhButton(tr("同步 GitHub 收藏"), icon = R.drawable.oc_sync, enabled = !isSyncing) {
                            syncCloud()
                        }
                    }
                }
            } else {
                val listState = rememberLazyListState()
                val reorderScroll = rememberReorderScroll(listState)
                ScrollbarLazyColumn(
                    Modifier.fillMaxSize().onGloballyPositioned(reorderScroll::measure), state = listState,
                    contentPadding = PaddingValues(vertical = 8.dp),
                ) {
                    item {
                        if (organizing) {
                            FreeDraggableFavoritesList(
                                favorites = layout.favorites,
                                reorderScroll = reorderScroll,
                                onMove = { from, to -> persistMove(from, to) },
                                onRemove = { index, repo -> removeFavoriteWithUndo(scope, snackbar, index, repo) },
                                modifier = Modifier.padding(horizontal = 16.dp),
                            )
                        } else {
                            Column(
                                Modifier
                                    .padding(horizontal = 16.dp)
                                    .background(g.canvas, RoundedCornerShape(6.dp))
                                    .border(1.dp, g.border, RoundedCornerShape(6.dp)),
                            ) {
                                layout.favorites.forEachIndexed { i, f ->
                                    if (i > 0) HDivider()
                                    HomeFavoriteRow(
                                        f, canUp = i > 0, canDown = i < layout.favorites.lastIndex,
                                        onOpen = { nav.push(Screen.Repo(f.owner, f.name)) },
                                        onMove = { d -> persistMoveBy(i, d) },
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
                            SectionActionChip(tr("同步 GitHub 收藏"), enabled = !isSyncing) { syncCloud() }
                            SectionActionChip(tr("添加收藏")) { nav.push(Screen.AddFavorites) }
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
    onMove: (fromIndex: Int, toIndex: Int) -> Unit,
    onRemove: (index: Int, repo: FavoriteRepo) -> Unit,
    modifier: Modifier = Modifier,
    reorderScroll: ReorderScroll? = null,
) {
    val g = Gh.c
    val tick = rememberTick()
    val move by rememberUpdatedState(onMove)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val handleWidth = 42.dp
    val startPadding = 6.dp
    var dragFromIndex by remember { mutableIntStateOf(-1) }
    var dragTargetIndex by remember { mutableIntStateOf(-1) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    val rowHeights = remember(favorites.size) { MutableList(favorites.size) { 0f } }
    val rowTops = remember(favorites.size) { FloatArray(favorites.size) }

    fun Modifier.reorder(index: Int) = pointerInput(favorites, index, rtl, reorderScroll) {
        awaitEachGesture {
            val down = awaitFirstDown()
            val fromStart = if (rtl) size.width - down.position.x else down.position.x
            val start = if (fromStart <= (startPadding + handleWidth).toPx()) down
                else awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
            if (dragFromIndex != -1 || currentEvent.changes.size != 1) return@awaitEachGesture
            start.consume()
            val heights = rowHeights.toList()
            val minimum = -heights.take(index).sum()
            val maximum = heights.drop(index + 1).sum()
            var pointerY = rowTops[index] + start.position.y
            var offset = 0f
            fun shift(delta: Float) {
                offset += delta
                dragOffsetY = offset.coerceIn(minimum, maximum)
                val target = freeDragTargetIndex(index, dragOffsetY, heights)
                if (target != dragTargetIndex) {
                    dragTargetIndex = target
                    tick()
                }
                if (offset <= minimum || offset >= maximum) reorderScroll?.stop()
            }
            dragFromIndex = index
            dragTargetIndex = index
            tick()
            var dropped = false
            try {
                while (true) {
                    val change = awaitPointerEvent().changes.singleOrNull() ?: break
                    if (change.id != start.id || change.isConsumed) break
                    val delta = change.positionChange().y
                    dropped = change.changedToUp()
                    change.consume()
                    pointerY += delta
                    shift(delta)
                    if (dropped) break
                    if (offset > minimum && offset < maximum) reorderScroll?.update(pointerY, ::shift)
                }
            } finally {
                reorderScroll?.stop()
                val target = dragTargetIndex
                dragFromIndex = -1
                dragTargetIndex = -1
                dragOffsetY = 0f
                if (dropped && target != index) move(index, target)
            }
        }
    }

    val shape = RoundedCornerShape(6.dp)
    Column(
        modifier
            .fillMaxWidth()
            .background(g.canvas, shape)
            .border(1.dp, g.border, shape),
    ) {
        val draggedHeight = rowHeights.getOrNull(dragFromIndex) ?: 0f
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
                animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium),
                label = "fav_lift_$i",
            )
            Column(
                Modifier
                    .fillMaxWidth()
                    .onGloballyPositioned {
                        rowHeights[i] = it.size.height.toFloat()
                        rowTops[i] = it.positionInRoot().y
                    }
                    .reorder(i)
                    .zIndex(if (isDragging) 10f else 0f)
                    .graphicsLayer {
                        translationY = if (isDragging) dragOffsetY else animatedShift
                        scaleX = liftScale
                        scaleY = liftScale
                    },
            ) {
                if (i > 0) HDivider()
                Row(
                    Modifier
                        .fillMaxWidth()
                        .shadow(if (isDragging) 10.dp else 0.dp, shape)
                        .background(if (isDragging) g.canvas else Color.Transparent, shape)
                        .then(if (isDragging) Modifier.border(1.5.dp, g.accent, shape) else Modifier)
                        .padding(start = startPadding, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    androidx.compose.foundation.layout.Box(
                        Modifier
                            .width(handleWidth)
                            .height(44.dp)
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
                    OcButton(R.drawable.oc_arrow_up, { onMove(i, i - 1) }, g.fgMuted, i > 0, description = trf("上移 {0}", f.name))
                    OcButton(R.drawable.oc_arrow_down, { onMove(i, i + 1) }, g.fgMuted, i < favorites.lastIndex, description = trf("下移 {0}", f.name))
                    OcButton(R.drawable.oc_trash, { onRemove(i, f) }, g.fgMuted, description = trf("移出收藏 {0}", "${f.owner} / ${f.name}"))
                }
            }
        }
    }
}
