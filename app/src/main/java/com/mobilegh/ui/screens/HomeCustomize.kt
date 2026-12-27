package com.mobilegh.ui.screens

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.zIndex
import com.mobilegh.R
import com.mobilegh.data.*
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Screen
import com.mobilegh.nav.friendly
import kotlinx.coroutines.CancellationException
import com.mobilegh.ui.components.*
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.launch

/** 快捷入口块定义 */
data class ShortcutItem(
    val id: String,
    val label: String,
    @param:DrawableRes val icon: Int,
    val color: Color,
    val isSearch: Boolean = false,
    val search: SavedSearch? = null,
)

/** 自定义首页：「我的工作」入口的显示与顺序、保存的搜索、收藏仓库。以首页相同的「块」样式展示与拖拽。 */
@Composable
fun HomeCustomizeScreen() {
    val g = Gh.c
    val nav = LocalNav.current
    val layout = HomePrefs.layout()
    val cloudDash by OfficialDashboard.state.collectAsState()
    var pendingSearch by remember { mutableStateOf<SavedSearch?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Session.login) {
        if (Session.login != null) OfficialDashboard.syncFromCloud(force = false)
    }
    val tick = rememberTick()
    val scrollState = rememberScrollState()
    val reorderScroll = rememberReorderScroll(scrollState)
    var confirmReset by remember { mutableStateOf(false) }

    // 复用首页的图标、名称与颜色
    val builtins = homeShortcuts().associateBy { it.id }

    fun toItem(slotId: String): ShortcutItem? {
        val search = layout.search(slotId)
        if (search != null) {
            return ShortcutItem(
                id = slotId,
                label = search.name,
                icon = savedSearchIcon(search.icon),
                color = if (search.query.pulls) g.accent else g.success,
                isSearch = true,
                search = search,
            )
        }
        val builtin = builtins[slotId] ?: return null
        return ShortcutItem(
            id = slotId,
            label = builtin.label,
            icon = builtin.icon,
            color = builtin.color,
            isSearch = false,
        )
    }

    val slots = layout.slots()
    val activeSlots = slots.filter { it.visible }
    val inactiveSlots = slots.filterNot { it.visible }

    val activeItems = activeSlots.mapNotNull { toItem(it.id) }
    val inactiveItems = inactiveSlots.mapNotNull { toItem(it.id) }

    // 拖拽状态与槽位测量
    var draggedItem by remember { mutableStateOf<ShortcutItem?>(null) }
    var dragItemStartInRoot by remember { mutableStateOf(Offset.Zero) }
    var dragDelta by remember { mutableStateOf(Offset.Zero) }
    val slotBounds = remember { mutableStateMapOf<String, Rect>() }
    var containerPosInRoot by remember { mutableStateOf(Offset.Zero) }
    var activeMenuTarget by remember { mutableStateOf<ShortcutItem?>(null) }
    var lastShortcutTargetId by remember { mutableStateOf<String?>(null) }

    // 区域坐标范围
    var activeZoneBounds by remember { mutableStateOf(Rect.Zero) }
    var inactiveZoneBounds by remember { mutableStateOf(Rect.Zero) }

    fun moveActiveItem(fromIndex: Int, toIndex: Int) {
        if (fromIndex == toIndex || fromIndex !in activeItems.indices || toIndex !in activeItems.indices) return
        val current = HomePrefs.layout().slots()
        val fromSlot = current.indexOfFirst { it.id == activeItems[fromIndex].id }
        val toSlot = current.indexOfFirst { it.id == activeItems[toIndex].id }
        HomePrefs.moveShortcutTo(fromSlot, toSlot)
    }

    fun updateShortcutTarget(item: ShortcutItem) {
        val pointer = dragItemStartInRoot + dragDelta
        if (!activeZoneBounds.contains(pointer) && (pointer.y < activeZoneBounds.top - 80f || pointer.y > activeZoneBounds.bottom + 80f)) {
            if (lastShortcutTargetId != null) lastShortcutTargetId = null
            return
        }
        val targetId = activeItems
            .minByOrNull { candidate ->
                val bounds = slotBounds[candidate.id] ?: Rect.Zero
                (bounds.center - pointer).getDistance()
            }
            ?.id
        if (targetId != lastShortcutTargetId) {
            lastShortcutTargetId = targetId
            if (targetId != null && targetId != item.id) tick()
        }
    }

    fun updateShortcutDrag(item: ShortcutItem, delta: Offset) {
        dragDelta += delta
        updateShortcutTarget(item)
        reorderScroll.update(dragItemStartInRoot.y + dragDelta.y) { updateShortcutTarget(item) }
    }

    fun addInactiveItemToActive(itemId: String, targetIndex: Int = activeItems.size) {
        val activeIds = activeItems.map { it.id }.toMutableList()
        val insertAt = targetIndex.coerceIn(0, activeIds.size)
        activeIds.add(insertAt, itemId)
        val newSlots = activeIds.map { ShortcutSlot(it, visible = true) } +
                inactiveSlots.filter { it.id != itemId }.map { ShortcutSlot(it.id, visible = false) }
        HomePrefs.setShortcuts(newSlots)
    }

    fun clearShortcutDrag() {
        reorderScroll.stop()
        draggedItem = null
        dragDelta = Offset.Zero
        lastShortcutTargetId = null
    }

    val subtitle = when {
        cloudDash.syncing -> tr("正在同步 GitHub 首页设置…")
        cloudDash.support == MobileCloudSupport.Supported -> tr("快捷入口与 GitHub 同步")
        else -> tr("仅保存在本机")
    }
    Page(
        tr("自定义首页"),
        subtitle = subtitle,
        snackbar = snackbar,
        actions = {
            MoreMenu(
                listOf(
                    MenuAction(tr("同步 GitHub 首页设置"), icon = R.drawable.oc_sync, enabled = !cloudDash.syncing) {
                        scope.launch {
                            val res = OfficialDashboard.syncFromCloud(force = true)
                            snackbar.showSnackbar(
                                when {
                                    res.lastError != null -> trf("同步失败：{0}", res.lastError)
                                    res.support == MobileCloudSupport.Unavailable -> tr("当前授权无法同步 GitHub 首页设置，已改用本机设置")
                                    else -> tr("已同步 GitHub 首页设置")
                                },
                            )
                        }
                    },
                    MenuAction(tr("新建快捷入口")) { nav.push(Screen.NewShortcut) },
                    MenuAction(tr("恢复默认入口")) { confirmReset = true },
                ),
            )
        },
    ) { pad ->
        Box(
            Modifier
                .fillMaxSize()
                .onGloballyPositioned { containerPosInRoot = it.positionInRoot() }
        ) {
            Column(
                Modifier
                    .padding(pad)
                    .fillMaxSize()
                    .onGloballyPositioned(reorderScroll::measure)
                    .verticalScrollWithBar(scrollState)
                    .padding(vertical = 12.dp),
            ) {
                // 1. 工作区（首页展示的入口）
                SectionTitle(tr("我的工作"))
                if (activeItems.isNotEmpty()) Hint(tr("长按并拖动可排序。点 × 或拖到下方「未添加」可隐藏入口。"))
                Spacer(Modifier.height(10.dp))

                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .onGloballyPositioned { activeZoneBounds = it.boundsInRoot() },
                ) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                    ) {
                        if (activeItems.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 24.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    tr("从下方选择要在首页显示的入口"),
                                    fontSize = 13.sp,
                                    color = g.fgMuted,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        } else {
                            activeItems.chunked(4).forEach { row ->
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                    horizontalArrangement = Arrangement.Start,
                                ) {
                                    row.forEach { item ->
                                        val isHover = lastShortcutTargetId == item.id && draggedItem?.id != item.id
                                        key(item.id) {
                                            Box(Modifier.weight(1f)) {
                                                ShortcutBlock(
                                                    item = item,
                                                    isActive = true,
                                                    isDragging = draggedItem?.id == item.id,
                                                    isHoverTarget = isHover,
                                                    onClick = { activeMenuTarget = item },
                                                    onAction = { HomePrefs.setShortcutVisible(item.id, false) },
                                                    onDelete = { pendingSearch = item.search },
                                                    onDragStart = { startPos ->
                                                        draggedItem = item
                                                        dragItemStartInRoot = startPos
                                                        dragDelta = Offset.Zero
                                                        lastShortcutTargetId = item.id
                                                        tick()
                                                    },
                                                    onDrag = { delta -> updateShortcutDrag(item, delta) },
                                                    onDragEnd = {
                                                        updateShortcutTarget(item)
                                                        val endPos = dragItemStartInRoot + dragDelta
                                                        if (inactiveZoneBounds.contains(endPos)) {
                                                            // 拖出工作区或拖入未添加区：移出
                                                            HomePrefs.setShortcutVisible(item.id, false)
                                                        } else {
                                                            val targetId = lastShortcutTargetId
                                                            if (targetId != null && targetId != item.id) {
                                                                val current = HomePrefs.layout().slots()
                                                                val fromIndex = current.indexOfFirst { it.id == item.id }
                                                                val toIndex = current.indexOfFirst { it.id == targetId }
                                                                HomePrefs.moveShortcutTo(fromIndex, toIndex)
                                                            }
                                                        }
                                                        clearShortcutDrag()
                                                    },
                                                    onDragCancel = ::clearShortcutDrag,
                                                    onPositioned = { rect -> slotBounds[item.id] = rect },
                                                )
                                            }
                                        }
                                    }
                                    repeat(4 - row.size) {
                                        Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(20.dp))

                // 2. 未添加功能区域
                SectionTitle(tr("未添加"))
                if (inactiveItems.isNotEmpty() && activeItems.isNotEmpty()) Hint(tr("点按入口或把它拖到上方，就能添加到「我的工作」。"))
                Spacer(Modifier.height(10.dp))

                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .onGloballyPositioned { inactiveZoneBounds = it.boundsInRoot() },
                ) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                    ) {
                        if (inactiveItems.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 20.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    tr("所有入口都已添加"),
                                    fontSize = 13.sp,
                                    color = g.fgMuted,
                                )
                            }
                        } else {
                            inactiveItems.chunked(4).forEach { row ->
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                    horizontalArrangement = Arrangement.Start,
                                ) {
                                    row.forEach { item ->
                                        key(item.id) {
                                            Box(Modifier.weight(1f)) {
                                                ShortcutBlock(
                                                    item = item,
                                                    isActive = false,
                                                    isDragging = draggedItem?.id == item.id,
                                                    onClick = { addInactiveItemToActive(item.id) },
                                                    onAction = { addInactiveItemToActive(item.id) },
                                                    onDelete = { pendingSearch = item.search },
                                                    onDragStart = { startPos ->
                                                        draggedItem = item
                                                        dragItemStartInRoot = startPos
                                                        dragDelta = Offset.Zero
                                                        lastShortcutTargetId = item.id
                                                        tick()
                                                    },
                                                    onDrag = { delta -> updateShortcutDrag(item, delta) },
                                                    onDragEnd = {
                                                        val endPos = dragItemStartInRoot + dragDelta
                                                        if (activeZoneBounds.contains(endPos) || endPos.y <= activeZoneBounds.bottom + 80f) {
                                                            // 拖入上方工作区：添加
                                                            val targetIndex = activeItems.indices.minByOrNull { i ->
                                                                val bounds = slotBounds[activeItems[i].id] ?: Rect.Zero
                                                                (bounds.center - endPos).getDistance()
                                                            } ?: activeItems.size
                                                            addInactiveItemToActive(item.id, targetIndex)
                                                        }
                                                        clearShortcutDrag()
                                                    },
                                                    onDragCancel = ::clearShortcutDrag,
                                                    onPositioned = { rect -> slotBounds[item.id] = rect },
                                                )
                                            }
                                        }
                                    }
                                    repeat(4 - row.size) {
                                        Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))

                // 3. 新建快捷键入口卡片（独立全屏页）
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .clickable { nav.push(Screen.NewShortcut) },
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(g.accent.copy(alpha = if (g.dark) 0.18f else 0.11f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Oc(R.drawable.oc_plus, g.accent, 22.dp)
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                tr("新建快捷入口"),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = g.fg,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                tr("把常用的 Issue 或 PR 搜索条件保存到首页"),
                                fontSize = 12.sp,
                                color = g.fgMuted,
                            )
                        }
                        Oc(R.drawable.oc_chevron_right, g.fgMuted, 16.dp)
                    }
                }

                Spacer(Modifier.height(24.dp))

                // 4. 收藏仓库（与官方 GitHub App Favorites 双向云端同步）
                var syncingFavs by remember { mutableStateOf(false) }
                SectionTitle(
                    tr("收藏仓库"),
                    trailing = {
                        SectionActionChip(tr("同步"), tooltip = tr("同步 GitHub Mobile 收藏"), enabled = !syncingFavs) {
                            if (Session.login == null || syncingFavs) return@SectionActionChip
                            syncingFavs = true
                            scope.launch {
                                try {
                                    val res = com.mobilegh.data.OfficialFavorites.syncFromCloud(force = true)
                                    snackbar.showSnackbar(
                                        when {
                                            res.lastError != null -> trf("同步失败：{0}", res.lastError)
                                            res.support == CloudFavoritesSupport.Unavailable -> tr("当前授权无法同步 GitHub 收藏，已改用本机收藏")
                                            res.items.isNotEmpty() -> trf("已与 GitHub 同步 {0} 个收藏仓库", res.items.size)
                                            else -> tr("已同步，GitHub 上还没有收藏的仓库")
                                        },
                                    )
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Throwable) {
                                    snackbar.showSnackbar(trf("同步失败：{0}", e.friendly()))
                                } finally {
                                    syncingFavs = false
                                }
                            }
                        }
                    },
                )
                if (layout.favorites.isEmpty()) {
                    Hint(tr("在仓库页右上角的菜单里选「加入收藏」。支持同步时，收藏也会出现在 GitHub Mobile。"))
                } else {
                    Hint(tr("拖动左侧手柄或长按仓库可排序。支持同步时，松手后会自动更新 GitHub 上的收藏顺序。"))
                    Spacer(Modifier.height(8.dp))
                    FreeDraggableFavoritesList(
                        favorites = layout.favorites,
                        reorderScroll = reorderScroll,
                        onMove = { from, to ->
                            scope.launch {
                                runCatching { com.mobilegh.data.OfficialFavorites.move(from, to) }
                                    .onFailure { snackbar.showSnackbar(trf("收藏顺序同步失败：{0}", it.friendly())) }
                            }
                        },
                        onRemove = { index, repo -> removeFavoriteWithUndo(scope, snackbar, index, repo) },
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }

                Spacer(Modifier.height(36.dp))
            }

            // 悬浮拖拽时的跟随块
            draggedItem?.let { item ->
                val moving by remember { derivedStateOf { dragDelta != Offset.Zero } }
                val floatingScale by animateFloatAsState(
                    targetValue = if (moving) 1.06f else 1f,
                    animationSpec = androidx.compose.animation.core.spring(
                        dampingRatio = 0.62f,
                        stiffness = androidx.compose.animation.core.Spring.StiffnessMedium,
                    ),
                    label = "shortcut_drag_scale",
                )
                Box(
                    modifier = Modifier
                        .zIndex(999f)
                        .graphicsLayer {
                            val localPos = (dragItemStartInRoot + dragDelta) - containerPosInRoot
                            translationX = localPos.x - size.width / 2
                            translationY = localPos.y - size.height / 2
                            scaleX = floatingScale
                            scaleY = floatingScale
                        }
                        .shadow(12.dp, RoundedCornerShape(14.dp))
                        .clip(RoundedCornerShape(14.dp))
                        .background(g.canvas)
                        .border(1.5.dp, item.color, RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier
                                .size(46.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(item.color.copy(alpha = 0.20f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Oc(item.icon, item.color, 24.dp)
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            item.label,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = g.fg,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }

    if (confirmReset) ConfirmResetShortcutsDialog { confirmReset = false }
    pendingSearch?.let { search -> ConfirmDeleteSearchDialog(search) { pendingSearch = null } }
    activeMenuTarget?.let { item ->
        val idx = activeItems.indexOfFirst { it.id == item.id }
        if (idx >= 0) {
            ShortcutOrderDialog(
                item = item,
                currentIndex = idx,
                total = activeItems.size,
                onMove = { from, to -> moveActiveItem(from, to) },
                onRemove = { HomePrefs.setShortcutVisible(item.id, false) },
                onDismiss = { activeMenuTarget = null },
            )
        }
    }
}

/** 类似首页「我的工作」的块（带拖动手势与角标操作） */
@Composable
private fun ShortcutBlock(
    item: ShortcutItem,
    isActive: Boolean,
    isDragging: Boolean,
    isHoverTarget: Boolean = false,
    onClick: () -> Unit = {},
    onAction: () -> Unit,
    onDelete: () -> Unit,
    onDragStart: (Offset) -> Unit,
    onDrag: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
    onPositioned: (Rect) -> Unit = {},
) {
    val g = Gh.c
    var blockPosInRoot by remember { mutableStateOf(Offset.Zero) }
    val drag by rememberUpdatedState(onDrag)
    val finish by rememberUpdatedState(onDragEnd)
    val cancel by rememberUpdatedState(onDragCancel)

    val alpha by animateFloatAsState(if (isDragging) 0.22f else 1f, label = "block_alpha")
    val liftScale by animateFloatAsState(
        targetValue = if (isDragging) 1.06f else 1f,
        animationSpec = androidx.compose.animation.core.spring(
            dampingRatio = 0.62f,
            stiffness = androidx.compose.animation.core.Spring.StiffnessMedium,
        ),
        label = "block_lift",
    )
    val shape = RoundedCornerShape(10.dp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned {
                val bounds = Rect(it.positionInRoot(), it.size.toSize())
                blockPosInRoot = bounds.center
                onPositioned(bounds)
            }
            .graphicsLayer {
                this.alpha = alpha
                scaleX = liftScale
                scaleY = liftScale
            }
            .clip(shape)
            .background(if (isHoverTarget) g.accent.copy(alpha = if (g.dark) 0.14f else 0.07f) else Color.Transparent)
            .clickable { onClick() }
            .pointerInput(item.id) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { onDragStart(blockPosInRoot) },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        drag(dragAmount)
                    },
                    onDragEnd = { finish() },
                    onDragCancel = { cancel() },
                )
            }
            .then(
                if (isHoverTarget) {
                    Modifier.border(2.dp, g.accent, shape)
                } else Modifier
            )
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(modifier = Modifier.size(54.dp)) {
            // 中心图标方块（与首页完全一致）
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        item.color.copy(
                            alpha = if (isActive) (if (g.dark) 0.18f else 0.11f) else (if (g.dark) 0.09f else 0.05f),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Oc(
                    item.icon,
                    if (isActive) item.color else g.fgMuted,
                    22.dp,
                )
            }

            // 右上角操作角标：工作区显示红色的 －（或删除），未添加显示绿色的 ＋
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(
                        if (isActive) g.danger.copy(alpha = if (g.dark) 0.25f else 0.14f)
                        else g.btnPrimary.copy(alpha = if (g.dark) 0.25f else 0.16f),
                    )
                    .border(
                        1.dp,
                        if (isActive) g.danger.copy(alpha = 0.45f) else g.btnPrimary.copy(alpha = 0.45f),
                        CircleShape,
                    )
                    .clickable(role = Role.Button, onClick = onAction)
                    .semantics {
                        contentDescription = (if (isActive) tr("从首页隐藏") else tr("添加到首页")) + " " + item.label
                    },
                contentAlignment = Alignment.Center,
            ) {
                Oc(
                    if (isActive) R.drawable.oc_x else R.drawable.oc_plus,
                    if (isActive) g.danger else g.btnPrimary,
                    10.dp,
                )
            }

            // 如果是自定义保存的搜索，在左上角提供删除图标
            if (item.isSearch && !isActive) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(g.canvasSubtle)
                        .border(1.dp, g.border, CircleShape)
                        .clickable(role = Role.Button, onClick = onDelete)
                        .semantics { contentDescription = trf("删除搜索 {0}", item.label) },
                    contentAlignment = Alignment.Center,
                ) {
                    Oc(R.drawable.oc_trash, g.fgMuted, 10.dp)
                }
            }
        }

        Spacer(Modifier.height(6.dp))
        Text(
            item.label,
            fontSize = 12.sp,
            fontWeight = if (isActive) FontWeight.Medium else FontWeight.Normal,
            color = if (isActive) g.fg else g.fgMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(2.dp))
        Box(
            Modifier
                .size(width = 18.dp, height = 3.dp)
                .background(g.fgMuted.copy(alpha = 0.35f), RoundedCornerShape(2.dp)),
        )
    }
}

/** 调整快捷入口顺序的快捷菜单弹窗 */
@Composable
private fun ShortcutOrderDialog(
    item: ShortcutItem,
    currentIndex: Int,
    total: Int,
    onMove: (from: Int, to: Int) -> Unit,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    val g = Gh.c
    GhDialog(
        title = item.label,
        onDismiss = onDismiss,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                tr("调整入口顺序"),
                fontSize = 13.sp,
                color = g.fgMuted,
            )
            Spacer(Modifier.height(4.dp))
            if (currentIndex > 0) {
                GhButton(
                    tr("向左移动"),
                    icon = R.drawable.oc_arrow_left,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    onMove(currentIndex, currentIndex - 1)
                    onDismiss()
                }
                GhButton(
                    tr("移到最前面"),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    onMove(currentIndex, 0)
                    onDismiss()
                }
            }
            if (currentIndex < total - 1) {
                GhButton(
                    tr("向右移动"),
                    icon = R.drawable.oc_arrow_right,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    onMove(currentIndex, currentIndex + 1)
                    onDismiss()
                }
                GhButton(
                    tr("移到最后面"),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    onMove(currentIndex, total - 1)
                    onDismiss()
                }
            }
            GhButton(
                tr("从首页隐藏"),
                modifier = Modifier.fillMaxWidth(),
            ) {
                onRemove()
                onDismiss()
            }
        }
    }
}

/**
 * 新建快捷键全屏界面：
 * 具有即时效果预览、名称、图标选择器、检索类型（Issues / PR）、仓库范围与状态条件。
 */
@Composable
fun NewShortcutScreen() {
    val g = Gh.c
    val nav = LocalNav.current
    val ctx = rememberCtx()
    val scope = rememberCoroutineScope()

    var name by remember { mutableStateOf("") }
    var icon by remember { mutableStateOf("search") }
    var pulls by remember { mutableStateOf(false) }
    var repo by remember { mutableStateOf("") }
    var state by remember { mutableStateOf(IssueStateFilter.Open) }
    var involves by remember { mutableStateOf(Involvement.Created) }
    var text by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }

    val repoText = repo.trim().removePrefix("https://github.com/").trimEnd('/')
    val repoOk = repoText.isEmpty() || IssueQuery(repo = repoText).normalized().repo != null
    val kinds = Involvement.entries.filter { pulls || !it.pullsOnly }
    val query = IssueQuery(
        pulls = pulls,
        repo = repoText.ifEmpty { null },
        state = state,
        text = text,
        involves = if (repoText.isEmpty()) involves.takeIf { it in kinds } ?: Involvement.Created else null,
    ).normalized()

    val nameOver = savedSearchNameOverflow(name)
    val valid = name.isNotBlank() && nameOver == 0 && repoOk && !saving
    val previewColor = if (pulls) g.accent else g.success

    fun submitShortcut() {
        if (!valid) return
        saving = true
        scope.launch {
            try {
                val res = OfficialDashboard.addSearch(name, icon, query)
                ctx.toast(
                    if (res.syncedToCloud) tr("快捷入口已添加到首页并同步到 GitHub")
                    else tr("快捷入口已添加到首页「我的工作」"),
                )
                nav.pop()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                ctx.toast(e.message ?: tr("保存失败"))
            } finally {
                saving = false
            }
        }
    }

    Page(
        tr("新建快捷入口"),
        back = true,
        actions = {
            GhButton(
                tr("保存"),
                primary = true,
                enabled = valid,
            ) { submitShortcut() }
        },
    ) { pad ->
        Column(
            Modifier
                .padding(pad)
                .fillMaxSize()
                .verticalScrollWithBar()
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // 1. 实时首页效果预览卡片
            Card(Modifier.fillMaxWidth()) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        tr("快捷入口预览"),
                        fontSize = 12.sp,
                        color = g.fgMuted,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.height(14.dp))
                    Box(
                        modifier = Modifier
                            .size(54.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(previewColor.copy(alpha = if (g.dark) 0.20f else 0.12f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Oc(savedSearchIcon(icon), previewColor, 26.dp)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        name.ifBlank { tr("快捷入口名称") },
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (name.isBlank()) g.fgMuted else g.fg,
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(g.canvasSubtle)
                            .border(1.dp, g.border, RoundedCornerShape(12.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Oc(if (pulls) R.drawable.oc_git_pull_request else R.drawable.oc_issue_opened, previewColor, 12.dp)
                        Text(
                            query.summary(),
                            fontSize = 11.sp,
                            color = g.fgMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // 2. 基本信息卡片
            Card(Modifier.fillMaxWidth()) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text(tr("基本信息"), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = g.fg)

                    GhField(
                        name,
                        { name = it.take(HomeLayout.MAX_NAME + 8) },
                        tr("名称"),
                        placeholder = tr("如待处理的 Bug、我的 PR"),
                    )

                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (nameOver > 0) {
                            Text(
                                trf("名称不能超过 {0} 个字符", HomeLayout.MAX_NAME),
                                Modifier.weight(1f),
                                fontSize = 12.sp,
                                color = g.danger,
                            )
                        } else {
                            Spacer(Modifier.weight(1f))
                        }
                        Text(
                            "${name.trim().length}/${HomeLayout.MAX_NAME}",
                            fontSize = 12.sp,
                            color = if (nameOver > 0) g.danger else g.fgMuted,
                        )
                    }

                    SavedSearchIconPicker(icon) { icon = it }
                }
            }

            // 3. 类型与范围卡片
            Card(Modifier.fillMaxWidth()) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text(tr("类型与范围"), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = g.fg)

                    Segmented(listOf("Issues", "Pull Requests"), if (pulls) 1 else 0) {
                        pulls = it == 1
                        if (icon == "issue" || icon == "pr") icon = if (pulls) "pr" else "issue"
                    }

                    GhField(
                        repo,
                        { repo = it },
                        tr("仓库（可选）"),
                        placeholder = "owner/name",
                    )
                    if (!repoOk) {
                        Text(tr("请按 owner/name 的格式填写"), fontSize = 12.sp, color = g.danger)
                    }
                }
            }

            // 4. 筛选规则卡片
            Card(Modifier.fillMaxWidth()) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text(tr("筛选条件"), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = g.fg)

                    if (repoText.isEmpty()) {
                        Column {
                            Text(tr("我的参与方式"), fontSize = 13.sp, color = g.fgMuted)
                            Spacer(Modifier.height(6.dp))
                            Segmented(
                                kinds.map { it.label },
                                kinds.indexOf(involves).coerceAtLeast(0),
                            ) { involves = kinds[it] }
                        }
                    }

                    Column {
                        Text(tr("状态"), fontSize = 13.sp, color = g.fgMuted)
                        Spacer(Modifier.height(6.dp))
                        Chips(
                            IssueStateFilter.entries.map { it.label },
                            IssueStateFilter.entries.indexOf(state),
                        ) { state = IssueStateFilter.entries[it] }
                    }

                    GhField(
                        text,
                        { text = it },
                        tr("关键词或筛选条件（可选）"),
                        placeholder = tr("可用 label:bug 等搜索语法"),
                    )
                }
            }

            // 5. 底部保存大按钮
            GhButton(
                tr("保存到首页"),
                Modifier.fillMaxWidth(),
                primary = true,
                enabled = valid,
                icon = R.drawable.oc_check,
            ) { submitShortcut() }

            Spacer(Modifier.height(24.dp))
        }
    }
}

/** 恢复默认入口前的确认：只重置入口的顺序和显示开关，不删除保存的搜索和收藏仓库 */
@Composable
private fun ConfirmResetShortcutsDialog(onDismiss: () -> Unit) {
    val g = Gh.c
    val ctx = rememberCtx()
    GhDialog(tr("恢复默认入口？"), onDismiss, confirm = tr("恢复"), onConfirm = {
        HomePrefs.resetShortcuts()
        ctx.toast(tr("已恢复默认入口"))
        onDismiss()
    }) {
        Text(tr("首页会恢复默认的入口和排列顺序。"), color = g.fg)
    }
}

/** 纯逻辑：名称（去掉首尾空白后）超出上限的字数，0 表示合法。提示文字与保存按钮共用这一个判断 */
fun savedSearchNameOverflow(name: String, max: Int = HomeLayout.MAX_NAME): Int =
    (name.trim().length - max).coerceAtLeast(0)

@Composable
private fun Hint(text: String) {
    Text(
        text,
        Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
        fontSize = 12.sp,
        lineHeight = 16.sp,
        color = Gh.c.fgMuted,
    )
}
