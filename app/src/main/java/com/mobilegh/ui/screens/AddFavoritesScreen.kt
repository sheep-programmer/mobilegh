package com.mobilegh.ui.screens

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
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
import com.mobilegh.data.Session
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Screen
import com.mobilegh.nav.friendly
import com.mobilegh.nav.rememberLoader
import kotlinx.coroutines.CancellationException
import com.mobilegh.ui.components.Avatar
import com.mobilegh.ui.components.CompactSearchField
import com.mobilegh.ui.components.GhButton
import com.mobilegh.ui.components.ButtonRowAdaptive
import com.mobilegh.ui.components.HDivider
import com.mobilegh.ui.components.Loading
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
    val pinned = rememberLoader("fav-pinned") { if (login.isBlank()) emptyList() else runCatching { GitHub.pinned(login) }.getOrDefault(emptyList()) }
    val mine = rememberLoader("fav-mine") { GitHub.myRepos("owner,collaborator,organization_member", "pushed", "all", 1, it) }
    val starred = rememberLoader("fav-starred") { GitHub.starred(Session.login, 1, it) }
    val search = rememberLoader("fav-search:$query") { force ->
        if (query.isBlank()) emptyList() else GitHub.searchRepos(query, null, 1, force).items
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
            ScrollbarLazyColumn(Modifier.fillMaxSize()) {
                if (query.isNotBlank()) {
                    item { SectionTitle(tr("搜索结果")) }
                    val list = search.data
                    when {
                        list == null && search.loading -> item { Loading(Modifier.fillMaxWidth().padding(24.dp)) }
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
    var draggedFavoriteId by remember { mutableStateOf<String?>(null) }
    var favoriteDragOffset by remember { mutableFloatStateOf(0f) }
    val favoriteRowHeights = remember { mutableStateMapOf<String, Float>() }

    fun updateFavoriteDrag(itemId: String, deltaY: Float) {
        var nextOffset = favoriteDragOffset + deltaY
        val rowHeight = favoriteRowHeights[itemId]?.takeIf { it > 0f } ?: run {
            favoriteDragOffset = nextOffset
            return
        }
        val favorites = HomePrefs.layout().favorites
        val index = favorites.indexOfFirst { it.fullName.equals(itemId, ignoreCase = true) }
        if (index < 0) return
        if (nextOffset > rowHeight / 2f && index < favorites.lastIndex) {
            HomePrefs.moveFavoriteTo(index, index + 1)
            nextOffset -= rowHeight
            tick()
        } else if (nextOffset < -rowHeight / 2f && index > 0) {
            HomePrefs.moveFavoriteTo(index, index - 1)
            nextOffset += rowHeight
            tick()
        }
        favoriteDragOffset = nextOffset
    }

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
                ScrollbarLazyColumn(Modifier.fillMaxSize()) {
                    item {
                        Column(
                            Modifier
                                .padding(horizontal = 16.dp)
                                .background(g.canvas, RoundedCornerShape(10.dp))
                                .border(1.dp, g.border, RoundedCornerShape(10.dp)),
                        ) {
                            layout.favorites.forEachIndexed { i, f ->
                                if (i > 0) HDivider()
                                if (organizing) {
                                    key(f.fullName.lowercase()) {
                                        OrganizeFavoriteRow(
                                            favorite = f,
                                            canUp = i > 0,
                                            canDown = i < layout.favorites.lastIndex,
                                            isDragging = draggedFavoriteId.equals(f.fullName, ignoreCase = true),
                                            dragOffsetY = if (draggedFavoriteId.equals(f.fullName, ignoreCase = true)) favoriteDragOffset else 0f,
                                            onHeight = { favoriteRowHeights[f.fullName] = it },
                                            onDragStart = {
                                                draggedFavoriteId = f.fullName
                                                favoriteDragOffset = 0f
                                                tick()
                                            },
                                            onDrag = { updateFavoriteDrag(f.fullName, it) },
                                            onDragEnd = {
                                                draggedFavoriteId = null
                                                favoriteDragOffset = 0f
                                            },
                                            onMove = { delta -> HomePrefs.moveFavorite(i, delta) },
                                            onRemove = { removeFavoriteWithUndo(scope, snackbar, i, f) },
                                        )
                                    }
                                } else {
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

@Composable
private fun OrganizeFavoriteRow(
    favorite: FavoriteRepo,
    canUp: Boolean,
    canDown: Boolean,
    isDragging: Boolean,
    dragOffsetY: Float,
    onHeight: (Float) -> Unit,
    onDragStart: () -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onMove: (Int) -> Unit,
    onRemove: () -> Unit,
) {
    val g = Gh.c
    val shape = RoundedCornerShape(10.dp)
    val liftScale by animateFloatAsState(
        targetValue = if (isDragging) 1.015f else 1f,
        animationSpec = spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMedium),
        label = "organize_favorite_lift",
    )
    Row(
        Modifier
            .fillMaxWidth()
            .zIndex(if (isDragging) 10f else 0f)
            .graphicsLayer {
                translationY = dragOffsetY
                scaleX = liftScale
                scaleY = liftScale
            }
            .shadow(if (isDragging) 10.dp else 0.dp, shape)
            .background(if (isDragging) g.canvas else Color.Transparent, shape)
            .then(if (isDragging) Modifier.border(1.5.dp, g.accent, shape) else Modifier)
            .onGloballyPositioned { onHeight(it.size.height.toFloat()) }
            .padding(start = 6.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.foundation.layout.Box(
            Modifier
                .width(32.dp)
                .height(40.dp)
                .clip(RoundedCornerShape(8.dp))
                .pointerInput(favorite.fullName) {
                    detectDragGestures(
                        onDragStart = { onDragStart() },
                        onDrag = { change, amount ->
                            change.consume()
                            onDrag(amount.y)
                        },
                        onDragEnd = onDragEnd,
                        onDragCancel = onDragEnd,
                    )
                }
                .semantics { contentDescription = tr("调整收藏") + " " + favorite.fullName },
            contentAlignment = Alignment.Center,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                repeat(3) {
                    androidx.compose.foundation.layout.Box(
                        Modifier
                            .width(14.dp)
                            .height(2.dp)
                            .background(if (isDragging) g.accent else g.fgMuted.copy(alpha = 0.7f), RoundedCornerShape(2.dp)),
                    )
                }
            }
        }
        Avatar("https://avatars.githubusercontent.com/${favorite.owner}", 26.dp, square = true)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                favorite.name,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = g.fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                favorite.owner,
                fontSize = 12.sp,
                color = g.fgMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        OcButton(R.drawable.oc_arrow_up, { onMove(-1) }, g.fgMuted, canUp, description = trf("上移{0}", favorite.name))
        OcButton(R.drawable.oc_arrow_down, { onMove(1) }, g.fgMuted, canDown, description = trf("下移{0}", favorite.name))
        OcButton(R.drawable.oc_trash, onRemove, g.fgMuted, description = trf("移出收藏 {0}", "${favorite.owner} / ${favorite.name}"))
    }
}
