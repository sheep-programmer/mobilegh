package com.mobilegh.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Surface
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import com.mobilegh.ui.aboveNavigation
import com.mobilegh.ui.LocalFloatingNavigationHeight
import com.mobilegh.R
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Loader
import com.mobilegh.nav.Pager
import com.mobilegh.ui.theme.Gh
import com.mobilegh.ui.theme.Dimens
import com.mobilegh.ui.theme.Motion
import com.mobilegh.ui.theme.TextSizes
import com.mobilegh.ui.theme.parseHex
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf

// ---------------- 图标 ----------------

/** [contentDescription] 为空时图标按装饰处理（读屏跳过），与原来的行为一致 */
@Composable
fun Oc(@DrawableRes icon: Int, tint: Color = Gh.c.fgMuted, size: Dp = 16.dp, modifier: Modifier = Modifier, contentDescription: String? = null) {
    Icon(painterResource(icon), contentDescription, modifier.size(size), tint = tint)
}

/**
 * 悬浮文字提示：长按触发悬浮气泡，松开或点击外部自动关闭。
 * 适配移动端触控，采用与应用主题一致的悬浮卡片风格。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GhTooltip(
    tooltip: String?,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    if (tooltip.isNullOrBlank()) {
        content()
        return
    }
    val tooltipState = rememberTooltipState()
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Below),
        tooltip = {
            PlainTooltip(
                modifier = Modifier.border(1.dp, Gh.c.border, RoundedCornerShape(6.dp)),
                shape = RoundedCornerShape(6.dp),
                containerColor = Gh.c.canvasSubtle,
                contentColor = Gh.c.fg,
            ) {
                Text(
                    text = tooltip,
                    color = Gh.c.fg,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                )
            }
        },
        state = tooltipState,
        modifier = modifier,
        content = content,
    )
}

@Composable
fun OcButton(@DrawableRes icon: Int, onClick: () -> Unit, tint: Color = Gh.c.fg, enabled: Boolean = true, description: String? = null) {
    val label = description ?: when (icon) {
        R.drawable.oc_arrow_left -> tr("返回")
        R.drawable.oc_kebab_horizontal -> tr("更多操作")
        R.drawable.oc_x -> tr("关闭")
        R.drawable.oc_plus -> tr("添加")
        R.drawable.oc_gear -> tr("设置")
        R.drawable.oc_sync -> tr("刷新")
        R.drawable.oc_copy -> tr("复制")
        R.drawable.oc_light_bulb -> tr("帮助")
        R.drawable.oc_search -> tr("搜索")
        R.drawable.oc_eye -> tr("查看")
        R.drawable.oc_check -> tr("完成")
        R.drawable.oc_checklist -> tr("全部完成")
        R.drawable.oc_repo -> tr("按仓库分组")
        R.drawable.oc_trash -> tr("删除")
        R.drawable.oc_pencil -> tr("编辑")
        R.drawable.oc_filter -> tr("筛选")
        R.drawable.oc_filter_remove -> tr("清除筛选")
        R.drawable.oc_download -> tr("下载")
        R.drawable.oc_history -> tr("提交历史")
        R.drawable.oc_git_branch -> tr("分支")
        R.drawable.oc_file_code -> tr("查看文件")
        R.drawable.oc_tag -> tr("选择标签")
        R.drawable.oc_link_external -> tr("在浏览器中打开")
        R.drawable.oc_shield_lock -> tr("组织访问诊断")
        R.drawable.oc_star -> tr("星标")
        R.drawable.oc_star_fill -> tr("取消星标")
        R.drawable.oc_arrow_up -> tr("上移")
        R.drawable.oc_arrow_down -> tr("下移")
        R.drawable.oc_paper_airplane -> tr("发送")
        R.drawable.oc_play -> tr("运行")
        R.drawable.oc_repo_forked -> tr("Fork")
        R.drawable.oc_scan -> tr("扫码")
        R.drawable.oc_paperclip -> tr("添加附件")
        R.drawable.oc_code -> tr("代码")
        R.drawable.oc_heading -> tr("标题")
        R.drawable.oc_bold -> tr("加粗")
        R.drawable.oc_italic -> tr("斜体")
        R.drawable.oc_strikethrough -> tr("删除线")
        R.drawable.oc_link -> tr("链接")
        R.drawable.oc_quote -> tr("引用")
        R.drawable.oc_list_unordered -> tr("无序列表")
        R.drawable.oc_list_ordered -> tr("有序列表")
        R.drawable.oc_mention -> tr("提及用户")
        R.drawable.oc_screen_full -> tr("全屏编辑")
        R.drawable.oc_share_android -> tr("分享")
        R.drawable.oc_bell -> tr("通知")
        R.drawable.oc_bookmark -> tr("收藏")
        R.drawable.oc_bookmark_fill -> tr("取消收藏")
        R.drawable.oc_book -> tr("Wiki")
        R.drawable.oc_wrap_text -> tr("自动换行")
        else -> tr("操作")
    }
    GhTooltip(label) {
        IconButton(onClick = onClick, enabled = enabled) {
            Icon(painterResource(icon), label, Modifier.size(20.dp), tint = if (enabled) tint else Gh.c.fgMuted.copy(alpha = 0.28f))
        }
    }
}

// ---------------- 页面骨架 ----------------

@Composable
fun Page(
    title: String,
    subtitle: String? = null,
    back: Boolean = true,
    actions: @Composable RowScope.() -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    floating: @Composable () -> Unit = {},
    contentWindowInsets: WindowInsets? = null,
    onBack: (() -> Unit)? = null,
    /** 副标题（如 owner/repo）可点：仓库内页面用它回到仓库主页，和网页版的面包屑一致 */
    onSubtitleClick: (() -> Unit)? = null,
    /** 页面内的撤销提示（见 offerUndo）；传入后显示在底部，不占用内容区 */
    snackbar: SnackbarHostState? = null,
    translationInMenu: Boolean = false,
    showTranslateButton: Boolean = true,
    content: @Composable (PaddingValues) -> Unit,
) {
    val nav = LocalNav.current
    val registry = LocalPageTranslationRegistry.current
    val currentEntry = com.mobilegh.nav.LocalEntry.current
    val entryId = if (registry != null && showTranslateButton) currentEntry.id else null
    // 页面内的主列表登记到这里（见 RegisterScrollTop），右下角的「回到顶部」按钮据此显示和回滚
    val scrollTop = remember { ScrollTopTarget() }
    val translation = remember(currentEntry.id) { PageTranslation() }
    androidx.compose.runtime.DisposableEffect(registry, entryId, translation) {
        if (entryId != null && registry != null) {
            registry.register(entryId, translation)
            onDispose { registry.unregister(entryId, translation) }
        } else {
            onDispose {}
        }
    }
    CompositionLocalProvider(
        LocalScrollTopTarget provides scrollTop,
        LocalPageTranslation provides translation,
    ) {
        Scaffold(
            containerColor = Gh.c.canvas,
            topBar = {
                Column {
                    TopAppBar(
                        title = {
                            Column {
                                Text(
                                    title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    style = if (!back && subtitle == null) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
                                )
                                if (subtitle != null) Text(
                                    subtitle,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (onSubtitleClick != null) Gh.c.accent else Gh.c.fgMuted,
                                    modifier = if (onSubtitleClick != null) {
                                        Modifier.clip(RoundedCornerShape(4.dp)).clickable(onClick = onSubtitleClick).padding(vertical = 1.dp)
                                    } else Modifier,
                                )
                            }
                        },
                        navigationIcon = {
                            if (back || onBack != null) OcButton(R.drawable.oc_arrow_left, { if (onBack != null) onBack() else nav.pop() })
                        },
                        actions = {
                            if (showTranslateButton && com.mobilegh.data.TranslationEngine.topBarButtonEnabled) {
                                PageTranslationButton(translation)
                            }
                            actions()
                        },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = Gh.c.header, titleContentColor = Gh.c.fg),
                    )
                    HDivider()
                }
            },
            bottomBar = bottomBar,
            snackbarHost = {
                if (snackbar != null) SnackbarHost(snackbar, Modifier.padding(bottom = LocalFloatingNavigationHeight.current).padding(horizontal = 8.dp, vertical = 4.dp)) { data ->
                    val colors = Gh.c
                    Snackbar(
                        data,
                        shape = RoundedCornerShape(6.dp),
                        containerColor = colors.canvasSubtle,
                        contentColor = colors.fg,
                        actionColor = colors.accent,
                        dismissActionContentColor = colors.fgMuted,
                    )
                }
            },
            floatingActionButton = {
                Column(Modifier.padding(bottom = LocalFloatingNavigationHeight.current), horizontalAlignment = Alignment.End) {
                    floating()
                    ScrollToTopButton(scrollTop)
                }
            },
            // Scaffold places both the snackbar and the floating actions above these insets.
            contentWindowInsets = contentWindowInsets ?: if (snackbar != null) WindowInsets.safeDrawing
                else androidx.compose.material3.ScaffoldDefaults.contentWindowInsets,
            content = content,
        )
    }
}

@Composable
fun HDivider(modifier: Modifier = Modifier) = HorizontalDivider(modifier, thickness = 1.dp, color = Gh.c.borderMuted)

/** 首次加载的占位。知道内容长什么样时传 [skeleton] 显示骨架屏，否则居中显示 Spinner。 */
@Composable
fun Loading(modifier: Modifier = Modifier.fillMaxSize(), skeleton: Skeleton? = null) {
    if (skeleton == null) CenteredSpinner(modifier) else SkeletonLoader(skeleton, modifier)
}

@Composable
fun ErrorState(
    msg: String,
    modifier: Modifier = Modifier.fillMaxSize(),
    retry: (() -> Unit)? = null,
) = ErrorState(msg, modifier, retry, action = null, onAction = null)

@Composable
fun ErrorState(
    msg: String,
    modifier: Modifier,
    retry: (() -> Unit)?,
    action: String?,
    onAction: (() -> Unit)?,
) {
    Column(modifier.padding(horizontal = 24.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Oc(R.drawable.oc_alert, Gh.c.fgMuted, 32.dp)
        Spacer(Modifier.height(16.dp))
        Text(msg, Modifier.widthIn(max = 440.dp), color = Gh.c.fg, fontSize = 15.sp,
            lineHeight = 22.sp, textAlign = TextAlign.Center)
        if (action != null && onAction != null) {
            Spacer(Modifier.height(16.dp))
            GhButton(action, primary = true, onClick = onAction)
        }
        if (retry != null) {
            Spacer(Modifier.height(if (action != null && onAction != null) 8.dp else 16.dp))
            GhButton(tr("重试"), icon = R.drawable.oc_sync, onClick = retry)
        }
    }
}

/** 卡片、弹窗内的小块错误：图标 + 文字 + 可选重试 */
@Composable
fun InlineError(msg: String, modifier: Modifier = Modifier, retry: (() -> Unit)? = null) {
    val g = Gh.c
    Row(modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Oc(R.drawable.oc_alert, g.attention, 16.dp)
        Spacer(Modifier.width(8.dp))
        Text(msg, Modifier.weight(1f).padding(end = if (retry == null) 0.dp else 10.dp),
            color = g.fgMuted, fontSize = 13.sp, lineHeight = 19.sp)
        if (retry != null) SectionActionChip(tr("重试"), onClick = retry)
    }
}

/** 空状态：在可用空间内居中；懒列表中用 [emptyItem] 撑满剩余高度 */
@Composable
fun EmptyState(
    msg: String,
    @DrawableRes icon: Int = R.drawable.oc_inbox,
    modifier: Modifier = Modifier.fillMaxSize(),
    action: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(modifier.padding(horizontal = 24.dp, vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Oc(icon, Gh.c.fgMuted, 32.dp)
        Spacer(Modifier.height(16.dp))
        Text(msg, Modifier.widthIn(max = 400.dp), color = Gh.c.fg, fontSize = 15.sp, lineHeight = 22.sp, textAlign = TextAlign.Center)
        if (action != null && onAction != null) {
            Spacer(Modifier.height(16.dp))
            GhButton(action, onClick = onAction)
        }
    }
}

private const val EMPTY_KEY = "__empty__"
private const val FOOTER_KEY = "__footer__"
private const val GROUP_KEY = "__group__"

internal fun LazyListScope.loadingItem(state: LazyListState, skeleton: Skeleton? = null) {
    item(key = EMPTY_KEY) { Loading(Modifier.fillMaxWidth().heightIn(min = remainingHeight(state, EMPTY_KEY)), skeleton) }
}

/** Compose uses this value as a reusable slot type for rows in heterogeneous lazy lists. */
internal fun lazyContentType(value: Any?): String = value?.let {
    it::class.simpleName ?: "item"
} ?: "null"

/** 懒列表末尾的空状态，撑满列表剩余的可见高度 */
fun LazyListScope.emptyItem(
    state: LazyListState,
    msg: String,
    @DrawableRes icon: Int = R.drawable.oc_inbox,
    action: String? = null,
    onAction: (() -> Unit)? = null,
) {
    item(key = EMPTY_KEY) { EmptyState(msg, icon, Modifier.fillMaxWidth().heightIn(min = remainingHeight(state, EMPTY_KEY)), action, onAction) }
}

/** 指定条目到可见区域底部的高度；条目偏移不受自身高度影响，因此不会循环测量 */
@Composable
private fun remainingHeight(state: LazyListState, key: Any): Dp {
    val px by remember(state, key) {
        derivedStateOf {
            val li = state.layoutInfo
            val self = li.visibleItemsInfo.firstOrNull { it.key == key } ?: return@derivedStateOf 0
            (li.viewportEndOffset - li.afterContentPadding - self.offset).coerceAtLeast(0)
        }
    }
    return with(LocalDensity.current) { px.toDp() }
}

@Composable
internal fun RefreshBox(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier,
    error: String?,
    content: @Composable BoxScope.() -> Unit,
) {
    val context = rememberCtx()
    var pulled by remember { mutableStateOf(false) }
    LaunchedEffect(pulled, isRefreshing) {
        if (pulled && !isRefreshing) {
            pulled = false
            if (error != null) context.toast(trf("刷新失败：{0}", error))
        }
    }
    GhPullToRefreshBox(isRefreshing, {
        if (!isRefreshing) {
            pulled = true
            onRefresh()
        }
    }, modifier, content = content)
}

/** 下拉刷新：下拉时圆弧随手势补全，松手后换成同一位置的 [GhSpinner]。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GhPullToRefreshBox(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val state = rememberPullToRefreshState()
    PullToRefreshBox(isRefreshing, onRefresh, modifier, state, indicator = {
        val g = Gh.c
        PullToRefreshDefaults.IndicatorBox(
            state = state,
            isRefreshing = isRefreshing,
            modifier = Modifier.align(Alignment.TopCenter),
            containerColor = if (g.dark) g.canvasSubtle else g.canvas,
        ) {
            if (isRefreshing) GhSpinner(Modifier.size(18.dp), g.fg)
            else Canvas(Modifier.size(18.dp)) {
                val width = 2.dp.toPx()
                val reach = state.distanceFraction.coerceIn(0f, 1f)
                val ring = Stroke(width, cap = StrokeCap.Round)
                val area = androidx.compose.ui.geometry.Size(size.width - width, size.height - width)
                val corner = androidx.compose.ui.geometry.Offset(width / 2f, width / 2f)
                drawArc(g.fgMuted.copy(alpha = 0.25f), 0f, 360f, false, corner, area, style = ring)
                drawArc(g.fg.copy(alpha = 0.4f + 0.6f * reach), -90f, 300f * reach, false, corner, area, style = ring)
            }
        }
    }, content = content)
}

/** 加载容器：加载中/错误/内容 + 下拉刷新，切换时平滑淡入过渡 */
@Composable
fun <T> LoadBox(
    loader: Loader<T>,
    modifier: Modifier = Modifier.fillMaxSize(),
    onRefresh: () -> Unit = { loader.refresh(fromPull = true) },
    alsoRefreshing: Boolean = false,
    refreshError: String? = loader.error,
    skeleton: Skeleton? = null,
    content: @Composable (T) -> Unit,
) {
    val state = when {
        loader.data != null -> 2
        loader.error != null -> 1
        else -> 0
    }
    androidx.compose.animation.Crossfade(
        targetState = state,
        modifier = modifier,
        animationSpec = tween(Motion.NORMAL, easing = Motion.Out),
        label = "load-box",
    ) { s ->
        when (s) {
            2 -> loader.data?.let { d ->
                RefreshBox(loader.refreshing || alsoRefreshing, onRefresh, Modifier.fillMaxSize(), refreshError) { content(d) }
            }
            1 -> ErrorState(loader.error ?: tr("加载失败"), Modifier.fillMaxSize()) { loader.load(true) }
            else -> Loading(Modifier.fillMaxSize(), skeleton)
        }
    }
}

/** 自动分页的列表 */
@Composable
fun <T> PagedList(
    pager: Pager<T>,
    modifier: Modifier = Modifier.fillMaxSize(),
    state: LazyListState = rememberLazyListState(),
    empty: String = tr("暂无内容"),
    @DrawableRes emptyIcon: Int = R.drawable.oc_inbox,
    emptyAction: String = tr("刷新"),
    onEmptyAction: (() -> Unit)? = null,
    divider: Boolean = true,
    /** 每组共用一圈边框和左右留白，组内自带分隔线。 */
    boxed: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(top = 8.dp, bottom = 16.dp),
    onRefresh: () -> Unit = {},
    /** 本地过滤时关闭自动翻页，避免空结果页持续触发请求；底部提供显式“加载更多”。 */
    autoLoad: Boolean = true,
    itemFilter: ((T) -> Boolean)? = null,
    /** 只对已加载条目排序：分页数据无法在服务端重排时使用 */
    itemSort: Comparator<T>? = null,
    /** 反转 [itemSort] / 原始顺序，用于正序与倒序切换 */
    itemReverse: Boolean = false,
    itemKey: ((T) -> Any)? = null,
    header: LazyListScope.() -> Unit = {},
    /** 已加载条目全部被 [itemFilter] 过滤掉时的提示 */
    filteredEmpty: String = tr("没有匹配的内容"),
    extraItems: List<T> = emptyList(),
    hasHeaderResults: Boolean = false,
    leadingItems: List<T> = emptyList(),
    /** 非空时按该键分组（保持首次出现的顺序），每组前插入 [groupHeader]，每组有自己的标题 */
    groupKey: ((T) -> Any)? = null,
    groupHeader: @Composable LazyItemScope.(List<T>) -> Unit = {},
    /** 首页加载时显示的骨架样式；为空则显示 Spinner */
    skeleton: Skeleton? = null,
    item: @Composable LazyItemScope.(T) -> Unit,
) {
    RegisterScrollTop(state)
    val visibleItems = remember(pager, extraItems, leadingItems, itemFilter, itemSort, itemReverse, itemKey) {
        derivedStateOf {
            val snapshot = if (leadingItems.isEmpty()) pager.items.toList() else leadingItems + pager.items
            val combined = if (extraItems.isEmpty()) snapshot else snapshot + extraItems
            val filtered = if (itemFilter == null) combined else combined.filter(itemFilter)
            val ordered = if (itemSort == null) filtered else filtered.sortedWith(itemSort)
            val directed = if (itemReverse) ordered.asReversed() else ordered
            if (itemKey == null) directed else directed.distinctBy(itemKey)
        }
    }
    LaunchedEffect(pager, state, autoLoad, visibleItems) {
        if (!autoLoad) return@LaunchedEffect
        snapshotFlow {
            val li = state.layoutInfo
            val last = li.visibleItemsInfo.lastOrNull()
            // 第一页刚提交时 layoutInfo 可能仍只有加载占位，不能据此连发下一页。
            pager.canLoadMore && pager.error == null && last != null &&
                li.totalItemsCount > visibleItems.value.size && last.index >= li.totalItemsCount - 10
        }.collect { if (it) pager.loadMore() }
    }
    val refresh = {
        onRefresh()
        pager.pullRefresh(keepPages = !autoLoad) {
            if (!state.canScrollBackward) state.requestScrollToItem(0)
        }
    }
    RefreshBox(pager.refreshing, refresh, modifier.clipToBounds(), pager.error.takeIf { pager.items.isNotEmpty() }) {
        ScrollbarLazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = contentPadding.aboveNavigation()) {
            header()
            val visibleRows = visibleItems.value
            fun rows(list: List<T>) = itemsIndexed(
                list,
                key = if (itemKey == null) null else { _, value -> itemKey(value) },
                contentType = { _, value -> lazyContentType(value) },
            ) { i, it ->
                when {
                    boxed -> Column(Modifier.groupItem(i == 0, i == list.lastIndex, Gh.c.border, Gh.c.canvas)) { item(it) }
                    divider -> Column(Modifier.bottomLine(Gh.c.borderMuted)) { item(it) }
                    else -> item(it)
                }
            }
            if (groupKey == null) rows(visibleRows)
            else visibleRows.groupBy(groupKey).forEach { (k, list) ->
                item(key = "$GROUP_KEY$k") { groupHeader(list) }
                rows(list)
            }
            // 空列表占位项不能与常态 footer 共用 key：LazyColumn 按 key 锚定滚动位置，
            // 首批数据插到占位项上方时会跟随它滚到列表中部/底部，而不是停在顶部
            val footerKey = if (visibleRows.isEmpty()) EMPTY_KEY else FOOTER_KEY
            item(key = footerKey, contentType = FOOTER_KEY) {
                // 首屏加载、空状态与首屏错误在剩余可见区域居中。
                val fill = if (visibleRows.isEmpty()) Modifier.fillMaxWidth().heightIn(min = remainingHeight(state, footerKey)) else Modifier.fillMaxWidth()
                when {
                    pager.error != null && pager.items.isEmpty() -> ErrorState(pager.error!!, fill, retry = pager::retry)
                    pager.error != null -> Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                        SectionActionChip(tr("加载失败，点击重试")) { pager.retry() }
                    }
                    pager.loading && !pager.refreshing ->
                        if (visibleRows.isEmpty() && skeleton != null) Loading(fill, skeleton) else Loading(fill.padding(24.dp))
                    !autoLoad && !pager.loading && !pager.end && visibleRows.isEmpty() -> EmptyState(
                        filteredEmpty, emptyIcon, fill, tr("加载更多"), { pager.loadMore() },
                    )
                    !autoLoad && !pager.loading && !pager.end -> Box(
                        Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center,
                    ) { SectionActionChip(tr("加载更多")) { pager.loadMore() } }
                    pager.end && visibleRows.isEmpty() && !hasHeaderResults -> EmptyState(
                        if (pager.items.isEmpty()) empty else filteredEmpty, emptyIcon, fill, emptyAction,
                        onEmptyAction ?: refresh,
                    )
                }
            }
        }
        if (!pager.usesBrowseCache && pager.silentRefreshing && pager.items.isNotEmpty()) {
            SilentRefreshBanner(Modifier.align(Alignment.TopCenter))
        }
    }
}

@Composable
internal fun SilentRefreshBanner(modifier: Modifier = Modifier) {
    val desc = tr("正在后台刷新…")
    GhProgressBar(
        modifier = modifier
            .fillMaxWidth()
            .height(2.dp)
            .testTag("paged-list-silent-refresh")
            .semantics { contentDescription = desc },
        color = Gh.c.accent,
        trackColor = Gh.c.accent.copy(alpha = 0.14f),
    )
}

// ---------------- 小部件 ----------------

/** 紧凑可点区域的按压反馈：轻微缩小、不回弹，不改变语义。 */
fun Modifier.pressScale(enabled: Boolean = true, pressedScale: Float = 0.97f): Modifier = composed {
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (enabled && pressed) pressedScale else 1f,
        animationSpec = tween(Motion.FAST, easing = Motion.Out),
        label = "press-scale",
    )
    this
        .pointerInput(enabled) {
            if (!enabled) return@pointerInput
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                pressed = true
                try {
                    waitForUpOrCancellation()
                } finally {
                    pressed = false
                }
            }
        }
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GhButton(
    text: String,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    danger: Boolean = false,
    enabled: Boolean = true,
    @DrawableRes icon: Int? = null,
    // 图标单独换色，例如已 Star 的星标用黄色；禁用时仍按统一的灰色
    iconTint: Color? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val g = Gh.c
    val colors = if (primary) {
        ButtonDefaults.buttonColors(containerColor = if (danger) g.emphasis(g.danger) else g.btnPrimary, contentColor = Color.White)
    } else {
        ButtonDefaults.outlinedButtonColors(containerColor = g.btnBg, contentColor = if (danger) g.danger else g.fg)
    }
    val content: @Composable RowScope.() -> Unit = {
        if (icon != null) {
            Oc(icon, iconTint?.takeIf { enabled } ?: if (!enabled || primary || danger) LocalContentColor.current else g.fgMuted)
            Spacer(Modifier.width(6.dp))
        }
        // 按钮文字始终单行：窄屏下宁可省略，也不逐字断行（如「同步 GitHub 置 / 顶」）
        Text(text, fontWeight = FontWeight.Medium, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    val shape = RoundedCornerShape(Dimens.radius)
    val pad = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
    if (onLongClick != null) {
        // Material 的 Button 不支持长按；需要长按的按钮（如 Star 长按加入列表）用 Surface 复刻同款样式
        Surface(
            modifier.minimumInteractiveComponentSize().heightIn(min = 44.dp).clip(shape)
                .combinedClickable(enabled = enabled, role = androidx.compose.ui.semantics.Role.Button,
                    onClick = onClick, onLongClick = onLongClick),
            shape = shape, border = if (primary) null else BorderStroke(1.dp, g.border),
            color = if (enabled) colors.containerColor else colors.disabledContainerColor,
            contentColor = if (enabled) colors.contentColor else colors.disabledContentColor,
        ) {
            ProvideTextStyle(MaterialTheme.typography.labelLarge) {
                Row(Modifier.padding(pad), horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically, content = content)
            }
        }
        return
    }
    if (primary) {
        Button(
            onClick, modifier.heightIn(min = 44.dp), enabled = enabled, shape = shape, contentPadding = pad,
            colors = colors,
            content = content,
        )
    } else {
        OutlinedButton(
            onClick, modifier.heightIn(min = 44.dp), enabled = enabled, shape = shape, contentPadding = pad,
            border = BorderStroke(1.dp, g.border),
            colors = colors,
            content = content,
        )
    }
}

/**
 * 并排的操作按钮（如「同步 GitHub 置顶」「添加收藏」）。
 * 宽度够时并排、按剩余宽度均分；窄屏放不下时每颗按钮独占一行、满宽显示。
 * 替代 Row + weight(1f)：后者在窄屏会把按钮压成半宽，文字被迫逐字断行。
 */
@Composable
fun ButtonRowAdaptive(
    modifier: Modifier = Modifier,
    spacing: Dp = 8.dp,
    content: @Composable () -> Unit,
) {
    Layout(content = content, modifier = modifier) { measurables, constraints ->
        if (measurables.isEmpty()) return@Layout layout(constraints.minWidth, constraints.minHeight) {}
        val gapPx = spacing.roundToPx()
        val gaps = gapPx * (measurables.size - 1)
        // 按钮自然宽度（按文字长度算出，不受分配宽度影响）
        val naturals = measurables.map { it.maxIntrinsicWidth(0) }
        val naturalTotal = naturals.sum() + gaps
        val bounded = constraints.hasBoundedWidth
        val horizontal = !bounded || naturalTotal <= constraints.maxWidth
        val width = if (bounded) constraints.maxWidth else naturalTotal
        val placeables: List<androidx.compose.ui.layout.Placeable>
        val height: Int
        if (horizontal) {
            // 多出来的宽度均分给每颗按钮，保持并排等宽的观感
            val slack = if (bounded) (constraints.maxWidth - naturalTotal) / measurables.size else 0
            placeables = measurables.mapIndexed { i, m ->
                val w = naturals[i] + slack
                m.measure(Constraints(minWidth = w, maxWidth = w, minHeight = 0, maxHeight = constraints.maxHeight))
            }
            height = placeables.maxOf { it.height }
        } else {
            placeables = measurables.map { m ->
                m.measure(Constraints(minWidth = width, maxWidth = width, minHeight = 0, maxHeight = constraints.maxHeight))
            }
            height = placeables.sumOf { it.height } + gaps
        }
        layout(width, height) {
            var x = 0
            var y = 0
            placeables.forEach { p ->
                if (horizontal) {
                    p.placeRelative(x, 0)
                    x += p.width + gapPx
                } else {
                    p.placeRelative(0, y)
                    y += p.height + gapPx
                }
            }
        }
    }
}

@Composable
fun TextLink(text: String, color: Color = Gh.c.accent, onClick: () -> Unit) {
    // 点击区至少 48dp（minimumInteractiveComponentSize 须放在 clickable 之前），文字外观不变
    Text(text, color = color, fontSize = 14.sp, modifier = Modifier.minimumInteractiveComponentSize().clip(RoundedCornerShape(6.dp)).clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 8.dp))
}

@Composable
fun Counter(n: Int, modifier: Modifier = Modifier) {
    Text(
        fmtCount(n),
        modifier.background(Gh.c.neutralMuted, RoundedCornerShape(50)).padding(horizontal = 7.dp, vertical = 1.dp),
        fontSize = 12.sp, fontWeight = FontWeight.Medium, color = Gh.c.fg,
    )
}

@Composable
fun MetadataRow(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    ProvideTextStyle(androidx.compose.ui.text.TextStyle(color = Gh.c.fgMuted, fontSize = 12.sp, lineHeight = 17.sp)) {
        FlowRow(
            modifier = modifier,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) { content() }
    }
}

@Composable
fun Pill(text: String, color: Color = Gh.c.fgMuted, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier.border(1.dp, color.copy(alpha = 0.6f), RoundedCornerShape(50)).padding(horizontal = 7.dp, vertical = 1.dp),
        fontSize = 11.sp, fontWeight = FontWeight.Medium, color = color,
    )
}

@Composable
fun LabelChip(name: String, hex: String) {
    val base = parseHex(hex) ?: Gh.c.fgMuted
    val dark = Gh.c.dark
    val bg = if (dark) base.copy(alpha = 0.18f) else base
    val fg = if (dark) lighten(base) else if (base.luminance() > 0.5f) Color(0xFF1F2328) else Color.White
    Text(
        name,
        Modifier
            .background(bg, RoundedCornerShape(50))
            .then(if (dark) Modifier.border(1.dp, base.copy(alpha = 0.3f), RoundedCornerShape(50)) else Modifier)
            .padding(horizontal = 8.dp, vertical = 1.dp),
        fontSize = 12.sp, fontWeight = FontWeight.Medium, color = fg, maxLines = 1,
    )
}

private fun lighten(c: Color): Color {
    val f = 0.45f
    return Color(c.red + (1 - c.red) * f, c.green + (1 - c.green) * f, c.blue + (1 - c.blue) * f)
}

@Composable
fun Topic(name: String, onClick: (() -> Unit)? = null) {
    Text(
        name,
        Modifier
            .background(Gh.c.accentSubtle, RoundedCornerShape(50))
            .clip(RoundedCornerShape(50))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 10.dp, vertical = 2.dp),
        fontSize = 12.sp, fontWeight = FontWeight.Medium, color = Gh.c.accent,
    )
}

enum class IssueState { Open, Closed, NotPlanned, Merged, Draft, PrOpen, PrClosed }

fun issueState(state: String, reason: String?, isPull: Boolean, merged: Boolean, draft: Boolean): IssueState = when {
    isPull && merged -> IssueState.Merged
    isPull && state == "open" && draft -> IssueState.Draft
    isPull && state == "open" -> IssueState.PrOpen
    isPull -> IssueState.PrClosed
    state == "open" -> IssueState.Open
    reason == "not_planned" -> IssueState.NotPlanned
    else -> IssueState.Closed
}

@Composable
fun stateVisual(s: IssueState): Triple<Int, Color, String> {
    val g = Gh.c
    return when (s) {
        IssueState.Open -> Triple(R.drawable.oc_issue_opened, g.success, tr("开启"))
        IssueState.Closed -> Triple(R.drawable.oc_issue_closed, g.done, tr("已关闭"))
        IssueState.NotPlanned -> Triple(R.drawable.oc_skip, g.fgMuted, tr("不计划"))
        IssueState.Merged -> Triple(R.drawable.oc_git_merge, g.done, tr("已合并"))
        IssueState.Draft -> Triple(R.drawable.oc_git_pull_request_draft, g.fgMuted, tr("草稿"))
        IssueState.PrOpen -> Triple(R.drawable.oc_git_pull_request, g.success, tr("开启"))
        IssueState.PrClosed -> Triple(R.drawable.oc_git_pull_request_closed, g.danger, tr("已关闭"))
    }
}

@Composable
fun StateBadge(s: IssueState) {
    val (icon, color, text) = stateVisual(s)
    val background = Gh.c.emphasis(color)
    val foreground = Gh.c.onEmphasis(background)
    Row(
        Modifier.background(background, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Oc(icon, foreground, 14.dp)
        Spacer(Modifier.width(4.dp))
        Text(text, color = foreground, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, trailing: @Composable RowScope.() -> Unit = {}) {
    Row(modifier.fillMaxWidth().padding(start = Dimens.pagePadding, end = Dimens.pagePadding, top = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text,
            fontWeight = FontWeight.SemiBold,
            fontSize = TextSizes.section,
            color = Gh.c.fg,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        trailing()
    }
}

/**
 * 节标题右侧的操作文字圆框按钮：浅色背景 + 圆角边框 + 文字标签 + 长按提示。
 * 替代纯图标或裸文字，文字一目了然，圆框具备明确的边界与触控手感。
 */
@Composable
fun SectionActionChip(
    text: String,
    modifier: Modifier = Modifier,
    tooltip: String? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val g = Gh.c
    GhTooltip(tooltip ?: text) {
        Box(
            modifier
                .clip(RoundedCornerShape(Dimens.radiusSmall))
                .background(g.btnBg)
                .border(1.dp, g.border, RoundedCornerShape(Dimens.radiusSmall))
                .clickable(enabled = enabled, onClick = onClick)
                .heightIn(min = 30.dp)
                .padding(horizontal = 10.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Medium,
                color = if (enabled) g.fg else g.fgMuted,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * 节标题右侧的操作圆圈按钮：圆形浅色背景 + 图标 + 长按悬浮提示。
 * 替代裸文字链接，与 README 大纲、通知筛选等圆圈风格一致。
 */
@Composable
fun SectionActionCircle(
    @DrawableRes icon: Int,
    tooltip: String,
    modifier: Modifier = Modifier,
    tint: Color = Gh.c.accent,
    onClick: () -> Unit,
) {
    GhTooltip(tooltip) {
        Box(
            modifier
                .size(32.dp)
                .pressScale()
                .clip(CircleShape)
                .background(tint.copy(alpha = if (Gh.c.dark) 0.18f else 0.12f))
                .clickable(onClick = onClick)
                .semantics { contentDescription = tooltip },
            contentAlignment = Alignment.Center,
        ) {
            Oc(icon, tint, 16.dp)
        }
    }
}

/** 菜单图标：GitHub Mobile 的实心色块 + 白色图标 */
@Composable
fun MenuIcon(@DrawableRes icon: Int, tint: Color = Gh.c.fgMuted) = IconTile(icon, tint, 30.dp, 16.dp)

/** 实心色块图标，[tint] 传前景语义色，底色自动换成对应的 emphasis 色。 */
@Composable
internal fun IconTile(@DrawableRes icon: Int, tint: Color, size: Dp, iconSize: Dp, modifier: Modifier = Modifier) {
    val background = Gh.c.emphasis(tint)
    Box(modifier.size(size).background(background, RoundedCornerShape(size * 0.22f)), contentAlignment = Alignment.Center) {
        Oc(icon, Gh.c.onEmphasis(background), iconSize)
    }
}

/** GitHub 风格的菜单行（带图标、标题、计数和箭头） */
@Composable
fun MenuRow(
    @DrawableRes icon: Int,
    title: String,
    iconBg: Color? = null,
    value: String? = null,
    count: Int? = null,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MenuIcon(icon, iconBg ?: Gh.c.fgMuted)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, lineHeight = 21.sp, color = Gh.c.fg)
            if (!value.isNullOrBlank()) Text(
                value,
                Modifier.padding(top = 3.dp),
                color = Gh.c.fgMuted,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
        }
        if (count != null) {
            Spacer(Modifier.width(8.dp))
            Counter(count)
        }
        Spacer(Modifier.width(6.dp))
        Oc(R.drawable.oc_chevron_right, Gh.c.fgMuted, 14.dp)
    }
}

@Composable
fun Card(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(Dimens.cardRadius)
    Box(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Gh.c.canvas)
            .border(1.dp, Gh.c.border, shape),
    ) { content() }
}

/**
 * 图标 + 单行文字。[maxLines] 默认 1，适合统计数字等短文本；
 * 网址、公司、位置等长度不受控的内容应传 [Int.MAX_VALUE]，避免被省略号截断。
 */
@Composable
fun IconText(
    @DrawableRes icon: Int,
    text: String,
    color: Color = Gh.c.fgMuted,
    modifier: Modifier = Modifier,
    bold: Boolean = false,
    maxLines: Int = 1,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Oc(icon, color, 14.dp)
        Spacer(Modifier.width(4.dp))
        Text(
            text, color = color, fontSize = 13.sp, maxLines = maxLines, overflow = TextOverflow.Ellipsis,
            fontWeight = if (bold) FontWeight.SemiBold else null,
        )
    }
}

/** 通栏列表行的底部细线，直接画在行上，不多占一个布局节点 */
internal fun Modifier.bottomLine(color: Color): Modifier = drawBehind {
    val stroke = 1.dp.toPx()
    drawRect(color, androidx.compose.ui.geometry.Offset(0f, size.height - stroke), androidx.compose.ui.geometry.Size(size.width, stroke))
}

/** 列表分组框中的一行：首行圆角上边，末行圆角下边，行间只画一条分隔线 */
fun Modifier.groupItem(first: Boolean, last: Boolean, border: Color, bg: Color): Modifier {
    if (!first && !last) {
        return padding(horizontal = Dimens.pagePadding).background(bg).drawWithContent {
            drawContent()
            val stroke = 1.dp.toPx()
            drawRect(border, size = androidx.compose.ui.geometry.Size(stroke, size.height))
            drawRect(border, androidx.compose.ui.geometry.Offset(size.width - stroke, 0f), androidx.compose.ui.geometry.Size(stroke, size.height))
            drawRect(border, androidx.compose.ui.geometry.Offset(0f, size.height - stroke), androidx.compose.ui.geometry.Size(size.width, stroke))
        }
    }
    val topRadius = if (first) Dimens.cardRadius else 0.dp
    val bottomRadius = if (last) Dimens.cardRadius else 0.dp
    val shape = RoundedCornerShape(topRadius, topRadius, bottomRadius, bottomRadius)
    return this
        .padding(horizontal = Dimens.pagePadding)
        .clip(shape)
        .background(bg)
        .drawWithCache {
            val sw = 1.dp.toPx()
            val outline = shape.createOutline(size, layoutDirection, this)
            val stroke = androidx.compose.ui.graphics.drawscope.Stroke(sw * 2)
            onDrawWithContent {
                drawContent()
                drawOutline(outline, border, style = stroke)
                if (!first) drawRect(bg, androidx.compose.ui.geometry.Offset(sw, 0f), androidx.compose.ui.geometry.Size((size.width - sw * 2).coerceAtLeast(0f), sw))
            }
        }
}

/** LazyColumn 中以分组框渲染一组条目 */
fun <T> LazyListScope.boxedItems(list: List<T>, key: ((T) -> Any)? = null, content: @Composable (T) -> Unit) {
    itemsIndexed(list, key = key?.let { k -> { _: Int, t: T -> k(t) } }) { i, t ->
        Column(Modifier.groupItem(i == 0, i == list.lastIndex, Gh.c.border, Gh.c.canvas)) { content(t) }
    }
}

/** 带边框的分组容器，子项之间自动画分隔线 */
@Composable
fun MenuGroup(modifier: Modifier = Modifier.padding(horizontal = 16.dp), content: @Composable () -> Unit) {
    val g = Gh.c
    val ys = remember { ArrayList<Int>() }
    Card(modifier) {
        androidx.compose.ui.layout.Layout(
            content,
            Modifier.drawWithContent {
                drawContent()
                ys.forEach { y -> drawLine(g.borderMuted, androidx.compose.ui.geometry.Offset(0f, y.toFloat()), androidx.compose.ui.geometry.Offset(size.width, y.toFloat()), 1.dp.toPx()) }
            },
        ) { ms, c ->
            val ps = ms.map { it.measure(c.copy(minHeight = 0)) }
            layout(c.maxWidth, ps.sumOf { it.height }) {
                ys.clear()
                var y = 0
                ps.forEachIndexed { i, p ->
                    if (i > 0) ys.add(y)
                    p.place(0, y)
                    y += p.height
                }
            }
        }
    }
}

// ---------------- 格式化 ----------------

fun fmtCount(n: Int): String = when {
    n >= 1_000_000 -> "%.1fm".format(n / 1_000_000.0).replace(".0m", "m")
    n >= 10_000 -> "${n / 1000}k"
    n >= 1_000 -> "%.1fk".format(n / 1000.0).replace(".0k", "k")
    else -> n.toString()
}

fun fmtSize(b: Long): String = when {
    b >= 1L shl 30 -> "%.1f GB".format(b / (1L shl 30).toDouble())
    b >= 1L shl 20 -> "%.1f MB".format(b / (1L shl 20).toDouble())
    b >= 1L shl 10 -> "%.1f KB".format(b / 1024.0)
    else -> "$b B"
}

fun parseInstant(iso: String?): Instant? = iso?.let { runCatching { Instant.parse(it) }.getOrNull() }

fun relTime(iso: String?): String {
    val t = parseInstant(iso) ?: return ""
    val d = Duration.between(t, Instant.now())
    val s = d.seconds
    return when {
        s < 60 -> tr("刚刚")
        s < 3600 -> trf("{0} 分钟前", s / 60)
        s < 86400 -> trf("{0} 小时前", s / 3600)
        s < 86400 * 30 -> trf("{0} 天前", s / 86400)
        s < 86400 * 365 -> trf("{0} 个月前", s / (86400 * 30))
        else -> trf("{0} 年前", s / (86400 * 365))
    }
}

private val DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd")
private val DATETIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

fun fmtDate(iso: String?): String = parseInstant(iso)?.atZone(ZoneId.systemDefault())?.format(DATE) ?: ""
fun fmtDateTime(iso: String?): String = parseInstant(iso)?.atZone(ZoneId.systemDefault())?.format(DATETIME) ?: ""

/** 计算账号自注册至今的累计天数（向上最小为 1 天，避免刚注册显示 0 天）。 */
fun registrationDays(createdAt: String?, now: Instant = Instant.now()): Long? {
    val start = parseInstant(createdAt) ?: return null
    val days = Duration.between(start, now).toDays().coerceAtLeast(0L)
    return days + 1L
}

/** 将累计注册天数格式化为易读跨度（如「5 年 3 个月」或「128 天」）。 */
fun fmtRegistrationSpan(days: Long): String {
    val safe = days.coerceAtLeast(1L)
    val years = safe / 365L
    val remDays = safe % 365L
    val months = remDays / 30L
    return when {
        years > 0L && months > 0L -> trf("{0} 年 {1} 个月", years, months)
        years > 0L -> trf("{0} 年", years)
        else -> trf("{0} 天", safe)
    }
}

fun fmtDuration(from: String?, to: String?): String {
    val a = parseInstant(from) ?: return ""
    val b = parseInstant(to) ?: Instant.now()
    val s = Duration.between(a, b).seconds.coerceAtLeast(0)
    return when {
        s < 60 -> trf("{0}秒", s)
        s < 3600 -> trf("{0}分{1}秒", s / 60, s % 60)
        else -> trf("{0}时{1}分", s / 3600, s % 3600 / 60)
    }
}

// ---------------- 系统交互 ----------------

fun Context.toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

fun Context.copy(text: String, label: String = tr("已复制")) {
    (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("text", text))
    toast(label)
}

fun Context.share(text: String) {
    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), tr("分享")))
}

/** 用外部浏览器打开（绕开本应用自身的 github.com 链接拦截） */
fun Context.openBrowser(url: String) {
    val generic = Intent(Intent.ACTION_VIEW, "https://example.com".toUri()).addCategory(Intent.CATEGORY_BROWSABLE)
    val matches = packageManager.queryIntentActivities(generic, PackageManager.MATCH_DEFAULT_ONLY)
        .map { it.activityInfo.packageName }.filter { it != packageName && it != "android" }.distinct()
    val preferred = packageManager.resolveActivity(generic, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
    val ordered = matches.sortedBy { if (it == preferred) 0 else 1 }
    val targets = ordered.map { name -> Intent(Intent.ACTION_VIEW, url.toUri()).addCategory(Intent.CATEGORY_BROWSABLE).setPackage(name) }
    if (targets.isEmpty()) {
        toast(tr("请先安装或启用浏览器"))
        return
    }
    val intent = if (targets.size == 1 || targets[0].`package` == preferred) targets[0]
        else Intent.createChooser(targets[0], tr("选择浏览器")).putExtra(Intent.EXTRA_INITIAL_INTENTS, targets.drop(1).toTypedArray())
    runCatching { startActivity(intent) }.onFailure { toast(trf("无法打开浏览器：{0}", it.message)) }
}

@Composable
fun rememberCtx(): Context = LocalContext.current
