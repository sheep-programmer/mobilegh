package com.mobilegh.ui.screens

import com.mobilegh.ui.components.Skeleton
import com.mobilegh.ui.components.GhSpinner
import com.mobilegh.ui.components.GhPullToRefreshBox
import com.mobilegh.ui.components.ReleaseNotes

import com.mobilegh.data.ReleasePlatform
import com.mobilegh.data.matchesAsset
import com.mobilegh.data.releaseAssetSuffix

import com.mobilegh.ui.components.MenuRow
import com.mobilegh.ui.components.verticalScrollWithBar
import com.mobilegh.ui.components.ScrollbarDragState
import com.mobilegh.ui.components.ScrollbarLazyColumn
import com.mobilegh.ui.components.ScrollbarOutlineOverlay
import com.mobilegh.ui.components.activeScrollbarNodeIndex
import com.mobilegh.ui.components.buildReleaseScrollbarNodes
import com.mobilegh.ui.components.EmptyState
import com.mobilegh.ui.components.FieldAction
import com.mobilegh.ui.components.RefreshBox
import com.mobilegh.ui.components.RegisterScrollTop
import com.mobilegh.ui.components.MenuGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.GitHub
import com.mobilegh.data.Net
import com.mobilegh.data.Release
import com.mobilegh.data.releaseAssetDownloadUrl
import com.mobilegh.data.repoArchiveDownloadUrl
import com.mobilegh.data.Repo
import com.mobilegh.data.Session
import com.mobilegh.data.RepoSecurity
import com.mobilegh.data.RepoOps
import com.mobilegh.data.activeWeeklyRange
import com.mobilegh.data.transferRepositoryPayload
import com.mobilegh.data.Invitation
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Loader
import com.mobilegh.nav.Screen
import com.mobilegh.nav.act
import com.mobilegh.nav.rememberLoader
import com.mobilegh.nav.rememberBrowsePager
import com.mobilegh.nav.rememberBrowseLoader
import com.mobilegh.data.repoGroup
import com.mobilegh.nav.retain
import com.mobilegh.nav.OnRepoChanged
import com.mobilegh.data.ReleaseEdit
import com.mobilegh.data.RepoWrite
import com.mobilegh.ui.components.addLinkActions
import com.mobilegh.ui.components.DraftBinding
import com.mobilegh.ui.components.MarkdownEditor
import com.mobilegh.ui.components.editorValue
import com.mobilegh.ui.components.MenuAction
import com.mobilegh.ui.components.MoreMenu
import com.mobilegh.ui.components.rememberDraft
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.ui.text.input.TextFieldValue
import com.mobilegh.ui.components.Avatar
import com.mobilegh.ui.components.MetadataRow
import com.mobilegh.ui.components.BarChart
import com.mobilegh.ui.components.CodeFrequencyChart
import com.mobilegh.ui.components.PunchCardChart
import com.mobilegh.ui.components.Card
import com.mobilegh.ui.components.SectionActionChip
import com.mobilegh.ui.components.RadioRow
import com.mobilegh.nav.guarded
import com.mobilegh.ui.components.Dropdown
import com.mobilegh.ui.components.ErrorState
import com.mobilegh.ui.components.InlineError
import com.mobilegh.ui.components.GhButton
import com.mobilegh.ui.components.GhDialog
import com.mobilegh.ui.components.GhField
import com.mobilegh.ui.components.HDivider
import com.mobilegh.ui.components.HtmlView
import com.mobilegh.ui.components.LanguageBar
import com.mobilegh.ui.components.Legend
import com.mobilegh.ui.components.LineChart
import com.mobilegh.ui.components.LoadBox
import com.mobilegh.ui.components.Loading
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.OcButton
import com.mobilegh.ui.components.TranslationMoreMenu
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.PagedList
import com.mobilegh.ui.components.Pill
import com.mobilegh.ui.components.SectionTitle
import com.mobilegh.ui.components.StatCell
import com.mobilegh.ui.components.SwitchRow
import com.mobilegh.ui.components.boxedItems
import com.mobilegh.ui.components.copy
import com.mobilegh.ui.components.fmtCount
import com.mobilegh.ui.components.fmtDate
import com.mobilegh.ui.components.fmtSize
import com.mobilegh.ui.components.FileInfo
import com.mobilegh.ui.components.FileInfoDialog
import com.mobilegh.ui.components.fmtDateTime
import com.mobilegh.ui.components.relTime
import com.mobilegh.ui.components.rememberCtx
import com.mobilegh.ui.components.toast
import com.mobilegh.ui.components.TypeToConfirmDialog
import com.mobilegh.ui.theme.Gh
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trc
import com.mobilegh.i18n.trf
import com.mobilegh.ui.components.CompactSearchField
import com.mobilegh.data.User
import com.mobilegh.data.canDeleteRepo
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.text.TextStyle
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.size

// ======================= Releases =======================

internal enum class ReleaseTypeFilter {
    All, Stable, Prerelease;

    val label: String get() = when (this) {
        All -> tr("全部版本")
        Stable -> tr("正式版")
        Prerelease -> tr("预发布")
    }
}

internal fun releaseMatchesQuery(release: Release, query: String, typeFilter: ReleaseTypeFilter): Boolean {
    when (typeFilter) {
        ReleaseTypeFilter.All -> Unit
        ReleaseTypeFilter.Stable -> if (release.prerelease || release.draft) return false
        ReleaseTypeFilter.Prerelease -> if (!release.prerelease) return false
    }
    val q = query.trim()
    if (q.isEmpty()) return true
    return release.tagName.contains(q, ignoreCase = true) ||
        release.name?.contains(q, ignoreCase = true) == true ||
        release.body?.contains(q, ignoreCase = true) == true ||
        release.author?.login?.contains(q, ignoreCase = true) == true ||
        release.assets.any { it.name.contains(q, ignoreCase = true) }
}

private const val RELEASE_SEARCH_LOAD_LIMIT = 10

@Composable
fun ReleasesScreen(owner: String, name: String, tag: String? = null, releaseId: Long? = null) {
    val nav = LocalNav.current
    val entry = LocalEntry.current
    val ctx = rememberCtx()
    val g = Gh.c
    val scope = rememberCoroutineScope()
    val group = repoGroup(owner, name)
    val pager = rememberBrowsePager("releases", group, 10) { p, f -> GitHub.releases(owner, name, p, f) }
    val repo = rememberRepoInfo(owner, name)
    val latest = rememberBrowseLoader("latest", group) { GitHub.latestRelease(owner, name, it)?.id }
    // 链接指定的版本单独读取，不依赖列表翻到哪一页，所以不会再落到最新版本上
    val target = rememberBrowseLoader("target:${tag.orEmpty()}:${releaseId ?: ""}", group) { f ->
        when {
            releaseId != null -> GitHub.release(owner, name, releaseId, f)
            tag == null -> null
            tag == "latest" -> GitHub.latestRelease(owner, name, f)
            else -> GitHub.releaseByTag(owner, name, tag, f)
        }
    }
    val expanded = retain("expanded") { mutableStateMapOf<Long, Boolean>() }
    var platformIndex by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableIntStateOf(0) }
    var typeIndex by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableIntStateOf(0) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val platform = ReleasePlatform.entries[platformIndex]
    val typeFilter = ReleaseTypeFilter.entries[typeIndex]
    OnRepoChanged(owner, name) { pager.refresh(); latest.refresh(); target.refresh() }
    com.mobilegh.nav.OnReturnSilentRefresh(
        key = "releases:$owner/$name:${tag.orEmpty()}:${releaseId ?: ""}",
        minIntervalMs = 4_000L,
        canRefresh = { pager.loadedOnce && !pager.loading && !pager.silentRefreshing && !pager.refreshing },
    ) {
        if (pager.items.isNotEmpty()) pager.refreshSilently() else pager.refresh()
        if (!latest.loading && !latest.silentRefreshing) latest.refreshSilently()
        if ((tag != null || releaseId != null) && !target.loading && !target.silentRefreshing) target.refreshSilently()
    }
    val canPush = repo.data?.let { it.permissions?.push == true && !it.archived } == true
    var deleting by remember { mutableStateOf<Release?>(null) }
    fun menuFor(r: Release): List<MenuAction> = buildList {
        if (canPush) add(MenuAction(tr("编辑")) { nav.push(Screen.EditRelease(owner, name, r.id)) })
        if (r.htmlUrl.isNotEmpty()) addLinkActions(ctx, r.htmlUrl)
        if (canPush) add(MenuAction(tr("删除"), danger = true) { deleting = r })
    }
    val showTarget = tag != null || releaseId != null
    val targetRelease = target.data
    val loadedList = pager.items.toList()
    // 只有版本内容实际加载出来后才把关联 Release 通知标为已读，避免点进列表前就消失。
    LaunchedEffect(owner, name, targetRelease?.id, loadedList.firstOrNull()?.id, entry.login) {
        val login = entry.login?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        val loaded = buildList {
            targetRelease?.let(::add)
            addAll(loadedList.take(10))
        }
        if (loaded.isEmpty()) return@LaunchedEffect
        val keys = buildSet {
            loaded.forEach { r ->
                if (r.id > 0L) add(com.mobilegh.data.threadKeyForSegment(owner, name, "releases", r.id.toString()))
                if (r.tagName.isNotBlank()) {
                    add(com.mobilegh.data.threadKeyForSegment(owner, name, "releases/tag", r.tagName))
                }
            }
        }
        val latestStamp = loaded.mapNotNull { it.publishedAt ?: it.createdAt }
            .fold<String, String?>(null) { acc, cur -> com.mobilegh.data.latestNotificationTimestamp(acc, cur) }
        val unread = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.mobilegh.data.NotificationStore.markViewedThreadsRead(login, keys, latestStamp)
        }
        if (unread.isNotEmpty()) {
            com.mobilegh.ui.Badges.unread = (com.mobilegh.ui.Badges.unread - unread.size).coerceAtLeast(0)
            unread.forEach { n ->
                com.mobilegh.service.GitHubNotificationDelivery.cancel(ctx, n.id)
                entry.scope.launch {
                    runCatching {
                        com.mobilegh.data.OfficialNotifications.markRead(n.id, com.mobilegh.data.notificationThreadKey(n))
                    }
                }
            }
        }
    }
    val hasActiveFilter = searchQuery.isNotBlank() || typeFilter != ReleaseTypeFilter.All
    DisposableEffect(pager, hasActiveFilter) { onDispose { pager.cancelLoadAll() } }
    LaunchedEffect(pager, hasActiveFilter, pager.refreshing) {
        if (!hasActiveFilter || pager.refreshing) return@LaunchedEffect
        kotlinx.coroutines.delay(300)
        snapshotFlow { !pager.loading && !pager.silentRefreshing }.first { it }
        if (!pager.end && pager.error == null) pager.loadChunked(RELEASE_SEARCH_LOAD_LIMIT)
    }
    val visibleReleases = remember(loadedList, targetRelease?.id, searchQuery, typeFilter) {
        loadedList.filter { r ->
            (targetRelease == null || r.id != targetRelease.id) && releaseMatchesQuery(r, searchQuery, typeFilter)
        }.distinctBy { it.id }
    }
    val showTargetCard = showTarget && (targetRelease == null || releaseMatchesQuery(targetRelease, searchQuery, typeFilter))
    val targetSlotCount = if (showTargetCard) 1 else 0
    val listState = rememberEntryLazyListState("releases")
    RegisterScrollTop(listState)
    var prevReleaseFilter by remember { mutableStateOf(searchQuery to typeFilter) }
    LaunchedEffect(searchQuery, typeFilter) {
        val next = searchQuery to typeFilter
        if (prevReleaseFilter != next) {
            prevReleaseFilter = next
            listState.scrollToItem(0)
        }
    }
    LaunchedEffect(pager, listState, visibleReleases.size, hasActiveFilter) {
        if (hasActiveFilter) return@LaunchedEffect
        snapshotFlow {
            val li = listState.layoutInfo
            val last = li.visibleItemsInfo.lastOrNull()
            pager.canLoadMore && pager.error == null && last != null &&
                li.totalItemsCount > visibleReleases.size && last.index >= li.totalItemsCount - 6
        }.collect { if (it) pager.loadMore() }
    }
    var dragState by remember(listState) { mutableStateOf(ScrollbarDragState()) }
    val itemCount by remember(listState) { derivedStateOf { listState.layoutInfo.totalItemsCount } }
    val outlineEntries = remember(targetRelease, showTargetCard, visibleReleases) {
        buildList {
            if (showTargetCard && targetRelease != null) {
                val label = targetRelease.tagName.ifBlank { targetRelease.name.orEmpty() }
                add("target:${targetRelease.id}" to label)
            }
            visibleReleases.forEach { r ->
                val label = r.tagName.ifBlank { r.name.orEmpty() }
                add("rel:${r.id}" to label)
            }
        }
    }
    val releaseNodes = remember(outlineEntries, itemCount, targetSlotCount, showTargetCard, targetRelease) {
        if (outlineEntries.size < 2) emptyList()
        else {
            val firstIdx = if (showTargetCard && targetRelease != null) 0 else targetSlotCount
            val total = itemCount.coerceAtLeast(firstIdx + outlineEntries.size)
            buildReleaseScrollbarNodes(outlineEntries, firstIdx, total)
        }
    }
    val activeReleaseIndex by remember(listState, releaseNodes, dragState) {
        derivedStateOf {
            if (!dragState.dragging || releaseNodes.isEmpty()) -1
            else activeScrollbarNodeIndex(
                releaseNodes,
                dragState.fraction,
                listState.firstVisibleItemIndex,
                0,
                dragState.sectionFractions,
            )
        }
    }
    val showReleaseOutline = activeReleaseIndex >= 0
    val hasHeaderResults = (targetRelease != null && showTargetCard) || (showTarget && target.loading)
    val refreshAll = {
        latest.refresh()
        target.refresh()
        pager.pullRefresh(keepPages = hasActiveFilter) {
            if (!listState.canScrollBackward) listState.requestScrollToItem(0)
        }
    }
    fun toggleRelease(id: Long, itemIndex: Int, currentlyExpanded: Boolean) {
        expanded[id] = !currentlyExpanded
        if (currentlyExpanded) {
            // 收起长版本说明时锚定到该 Release 顶部，避免卡片高度骤减后落到下面其他版本
            scope.launch { listState.scrollToItem(itemIndex.coerceAtLeast(0)) }
        }
    }
    Page(
        "Releases", subtitle = "$owner/$name", onSubtitleClick = { nav.toRepoHome(owner, name) },
        translationInMenu = true,
        actions = {
            if (canPush) OcButton(R.drawable.oc_plus, { nav.push(Screen.EditRelease(owner, name)) })
            TranslationMoreMenu(listOf(MenuAction(tr("刷新")) { pager.refresh(); latest.refresh(); target.refresh() }))
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            // 顶部搜索框 + 精炼筛选条
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(g.canvas)
                    .padding(top = 8.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CompactSearchField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    label = tr("搜索版本"),
                    hint = tr("版本号、更新说明或文件名"),
                    modifier = Modifier.padding(horizontal = 16.dp),
                    trailing = if (searchQuery.isNotEmpty()) ({
                        FieldAction(R.drawable.oc_x, tr("清除搜索")) { searchQuery = "" }
                    }) else null,
                )
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ReleasePlatform.entries.forEachIndexed { idx, p ->
                        ReleaseFilterPill(
                            label = tr(p.label),
                            selected = platformIndex == idx,
                            onClick = { platformIndex = idx },
                        )
                    }
                    Box(
                        Modifier
                            .padding(horizontal = 2.dp)
                            .width(1.dp)
                            .height(16.dp)
                            .background(g.borderMuted),
                    )
                    ReleaseTypeFilter.entries.forEachIndexed { idx, tf ->
                        ReleaseFilterPill(
                            label = tf.label,
                            selected = typeIndex == idx,
                            onClick = { typeIndex = idx },
                        )
                    }
                }
            }
            HDivider()
            RefreshBox(
                pager.refreshing,
                refreshAll,
                Modifier.weight(1f).fillMaxWidth(),
                pager.error.takeIf { pager.items.isNotEmpty() },
            ) {
                Box(Modifier.fillMaxSize()) {
                    ScrollbarLazyColumn(
                        Modifier.fillMaxSize(),
                        state = listState,
                        contentPadding = PaddingValues(top = 6.dp, bottom = 20.dp),
                        sectionNodes = releaseNodes,
                        showSectionNodes = { showReleaseOutline },
                        activeSectionIndex = { activeReleaseIndex },
                        onDragStateChange = { dragState = it },
                    ) {
                        if (showTargetCard) item(key = "release-target") {
                            when {
                                targetRelease != null -> {
                                    val isExp = expanded[targetRelease.id] != false
                                    ReleaseCard(
                                        owner, name, targetRelease, latest.data == targetRelease.id, isExp,
                                        menu = menuFor(targetRelease), platform = platform,
                                    ) { toggleRelease(targetRelease.id, 0, isExp) }
                                }
                                target.loading -> Loading(Modifier.fillMaxWidth().heightIn(min = 120.dp))
                                target.error != null -> Text(target.error!!, Modifier.padding(16.dp), color = Gh.c.danger, fontSize = 13.sp)
                                else -> Text(trf("没有找到版本 {0}", tag ?: "#$releaseId"), Modifier.padding(16.dp), color = Gh.c.fgMuted, fontSize = 13.sp)
                            }
                        }
                        itemsIndexed(visibleReleases, key = { _, r -> r.id }) { idx, r ->
                            val isLatest = latest.data?.let { it == r.id } ?: (loadedList.firstOrNull()?.id == r.id)
                            val isExp = expanded[r.id] == true
                            ReleaseCard(
                                owner, name, r, isLatest, isExp,
                                menu = menuFor(r), platform = platform,
                            ) { toggleRelease(r.id, targetSlotCount + idx, isExp) }
                        }
                        val footerKey = if (visibleReleases.isEmpty()) "release-empty" else "release-footer"
                        item(key = footerKey) {
                            when {
                                pager.error != null && pager.items.isEmpty() -> ErrorState(pager.error!!, Modifier.fillMaxWidth().heightIn(min = 240.dp), retry = pager::retry)
                                pager.error != null -> Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                    SectionActionChip(tr("加载失败，点击重试")) { pager.retry() }
                                }
                                pager.loading && !pager.refreshing ->
                                    if (visibleReleases.isEmpty()) Loading(Modifier.fillMaxWidth().heightIn(min = 260.dp), Skeleton.Feed)
                                    else Loading(Modifier.fillMaxWidth().padding(24.dp))
                                hasActiveFilter && !pager.end && visibleReleases.isEmpty() -> EmptyState(
                                    tr("没有匹配的版本"),
                                    R.drawable.oc_tag,
                                    Modifier.fillMaxWidth().heightIn(min = 240.dp),
                                    tr("加载更多"),
                                    { pager.loadMore() },
                                )
                                hasActiveFilter && !pager.end -> Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                    SectionActionChip(tr("加载更多")) { pager.loadMore() }
                                }
                                pager.end && visibleReleases.isEmpty() && !hasHeaderResults -> EmptyState(
                                    if (pager.items.isEmpty()) tr("还没有发布版本") else tr("没有匹配的版本"),
                                    R.drawable.oc_tag,
                                    Modifier.fillMaxWidth().heightIn(min = 240.dp),
                                    if (pager.items.isEmpty()) {
                                        if (canPush) tr("新建 Release") else tr("刷新")
                                    } else tr("清除筛选"),
                                    if (pager.items.isEmpty()) {
                                        if (canPush) ({ nav.push(Screen.EditRelease(owner, name)) }) else refreshAll
                                    } else ({
                                        searchQuery = ""
                                        typeIndex = 0
                                    }),
                                )
                            }
                        }
                    }
                    ScrollbarOutlineOverlay(
                        visible = showReleaseOutline,
                        nodes = releaseNodes,
                        activeIndex = activeReleaseIndex,
                        modifier = Modifier.align(Alignment.CenterEnd).padding(end = 26.dp),
                        title = tr("版本目录"),
                        icon = R.drawable.oc_tag,
                    )
                }
            }
        }
    }
    deleting?.let { r -> DeleteReleaseDialog(owner, name, r, { deleting = null }) { deleting = null; pager.update { l -> l.removeAll { it.id == r.id } } } }
}

@Composable
private fun ReleaseFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val g = Gh.c
    val shape = RoundedCornerShape(8.dp)
    Box(
        Modifier
            .heightIn(min = 32.dp)
            .clip(shape)
            .background(if (selected) g.accentSubtle else g.canvasSubtle)
            .border(1.dp, if (selected) g.accent.copy(alpha = 0.6f) else g.borderMuted, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (selected) g.accent else g.fgMuted,
            fontSize = 12.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

@Composable
private fun DeleteReleaseDialog(owner: String, name: String, r: Release, onDismiss: () -> Unit, onDeleted: () -> Unit) {
    val g = Gh.c
    val ctx = rememberCtx()
    val entry = LocalEntry.current
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val label = r.name?.takeIf { it.isNotBlank() } ?: r.tagName
    // 删除会连同资源文件一起移除，要求输入标签名确认
    TypeToConfirmDialog(
        title = tr("删除 Release"), expected = r.tagName, ignoreCase = false,
        hint = tr("输入下面的标签名以确认："), fieldLabel = tr("标签名"), confirm = tr("删除"),
        busy = busy, onDismiss = onDismiss,
        onConfirm = {
            busy = true
            error = null
            entry.act({ busy = false; error = it }) {
                GitHub.deleteRelease(owner, name, r.id)
                RepoWrite.changed(owner, name)
                ctx.toast(trf("已删除 {0}", label))
                onDeleted()
            }
        },
    ) {
        Column {
            Text(trf("确定删除 {0} 吗？发布说明和上传的附件也会永久删除，无法恢复。", label), fontSize = 14.sp, color = g.fg)
            Spacer(Modifier.height(6.dp))
            Text(trf("标签 {0} 不会被删除。", r.tagName), fontSize = 13.sp, color = g.fgMuted)
            error?.let { InlineError(it) }
        }
    }
}

@Composable
private fun ReleaseCard(owner: String, name: String, r: Release, first: Boolean, expanded: Boolean, menu: List<MenuAction>, platform: ReleasePlatform, onToggle: () -> Unit) {
    val priv = com.mobilegh.data.Net.isPrivateRepo("$owner/$name")
    val g = Gh.c
    val nav = LocalNav.current
    val discussion = remember(r.discussionUrl, owner, name) {
        (r.discussionUrl?.let { com.mobilegh.nav.Links.route(it, Net.apiHost) } as? Screen.DiscussionDetail)
            ?.takeIf { it.owner.equals(owner, true) && it.name.equals(name, true) && it.number > 0 }
    }
    var info by remember { mutableStateOf<FileInfo?>(null) }
    info?.let { FileInfoDialog(it) { info = null } }
    Card(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
        Column(Modifier.padding(top = if (menu.isEmpty()) 12.dp else 2.dp, bottom = 12.dp)) {
            // 标题行撑满卡片宽度，「...」才能贴到右边；不撑满时 Row 只有内容宽，菜单会停在中间
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = if (menu.isEmpty()) 12.dp else 0.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    com.mobilegh.ui.components.TranslatableText(
                        r.name?.takeIf { it.isNotBlank() } ?: r.tagName,
                        fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = g.fg,
                        modifier = Modifier.weight(1f, false),
                    )
                    Spacer(Modifier.width(8.dp))
                    when {
                        r.draft -> Pill(tr("草稿"), g.fgMuted)
                        r.prerelease -> Pill(tr("预发布"), g.attention)
                        first -> Pill(tr("最新"), g.success)
                    }
                }
                if (menu.isNotEmpty()) {
                    MoreMenu(menu, g.fgMuted)
                }
            }
            MetadataRow(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                com.mobilegh.ui.components.IconText(R.drawable.oc_tag, r.tagName)
                r.author?.let { author ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Avatar(author.avatarUrl, 16.dp)
                        Text(author.login, Modifier.padding(start = 4.dp))
                    }
                }
                Text(fmtDate(r.publishedAt ?: r.createdAt))
            }
            if (!r.body.isNullOrBlank() || !r.bodyHtml.isNullOrBlank()) {
                if (expanded) {
                    ReleaseNotes(r.body, r.bodyHtml, r.htmlUrl.ifBlank { "https://github.com/$owner/$name" }, Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                    Row(Modifier.padding(horizontal = 8.dp)) { SectionActionChip(tr("收起"), onClick = onToggle) }
                } else {
                    r.body?.takeIf(String::isNotBlank)?.let { body ->
                        com.mobilegh.ui.components.TranslatableText(
                            body.replace(Regex("[#*`>_]"), "").trim(), Modifier.padding(horizontal = 12.dp),
                            fontSize = 13.sp, color = g.fgMuted, maxLines = 4, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Row(Modifier.padding(horizontal = 8.dp)) { SectionActionChip(tr("展开说明"), onClick = onToggle) }
                }
            }
            if (discussion != null) {
                SectionActionChip(tr("参与版本讨论"), Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                    nav.push(discussion)
                }
            }
            run {
                val visible = r.assets.filter { platform.matchesAsset(it.name) }
                HDivider(Modifier.padding(vertical = 6.dp))
                Text(trf("资源 ({0})", visible.size + if (platform == ReleasePlatform.All) 2 else 0), Modifier.padding(horizontal = 12.dp), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = g.fg)
                if (visible.isEmpty() && platform != ReleasePlatform.All) Text(tr("此版本没有该平台的附件"), Modifier.padding(horizontal = 12.dp, vertical = 8.dp), fontSize = 12.sp, color = g.fgMuted)
                visible.forEach { a ->
                    Row(
                        Modifier.fillMaxWidth().clickable(onClickLabel = tr("下载或分享附件")) {
                            info = FileInfo(
                                name = a.name,
                                url = releaseAssetDownloadUrl(owner, name, a.id, a.browserDownloadUrl, priv),
                                isPrivate = priv,
                                mimeType = a.contentType,
                                digest = a.digest,
                                shareUrl = a.browserDownloadUrl.takeIf {
                                    it.startsWith("https://") && '?' !in it && '@' !in it && "/releases/download/" in it
                                },
                                details = listOf(
                                    tr("说明") to (a.label ?: ""),
                                    tr("大小") to trf("{0}（{1} 字节）", fmtSize(a.size), "%,d".format(a.size)),
                                    tr("类型") to (a.contentType ?: ""),
                                    tr("下载次数") to trf("{0} 次", a.downloadCount),
                                    tr("上传者") to (a.uploader?.login ?: ""),
                                    tr("上传时间") to fmtDateTime(a.createdAt),
                                    tr("更新时间") to fmtDateTime(a.updatedAt),
                                    tr("版本") to "${r.name?.takeIf { it.isNotBlank() } ?: r.tagName}（${r.tagName}）",
                                    tr("校验值") to (a.digest ?: ""),
                                ),
                            )
                        }.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Oc(R.drawable.oc_package, g.fgMuted)
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            ReleaseAssetFilename(a.name)
                            MetadataRow {
                                Text(fmtSize(a.size), fontSize = 11.sp)
                                Text(trf("{0} 次下载", fmtCount(a.downloadCount)), fontSize = 11.sp)
                            }
                        }
                    }
                }
                if (platform == ReleasePlatform.All) listOf("zip", "tar.gz").forEach { ext ->
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            info = FileInfo(
                                name = "$name-${r.tagName}.$ext",
                                url = repoArchiveDownloadUrl(owner, name, "refs/tags/${r.tagName}", ext, priv),
                                isPrivate = priv,
                                details = listOf(
                                    tr("内容") to trf("标签 {0} 的完整源代码（{1} 压缩包）", r.tagName, ext),
                                    tr("仓库") to "$owner/$name",
                                    tr("发布时间") to fmtDateTime(r.publishedAt ?: r.createdAt),
                                    tr("大小") to tr("GitHub 会在下载时打包，暂时无法显示大小"),
                                ),
                            )
                        }.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Oc(R.drawable.oc_file_directory, g.fgMuted)
                        Spacer(Modifier.width(8.dp))
                        Text(trf("源代码 ({0})", ext), fontSize = 13.sp, color = g.accent, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun ReleaseAssetFilename(filename: String) {
    val suffix = remember(filename) { releaseAssetSuffix(filename) }
    Row(Modifier.clearAndSetSemantics { text = AnnotatedString(filename) }) {
        Text(
            filename.dropLast(suffix.length),
            modifier = Modifier.weight(1f, fill = false).alignByBaseline(),
            fontSize = 13.sp,
            color = Gh.c.accent,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        if (suffix.isNotEmpty()) {
            Text(
                suffix,
                modifier = Modifier.alignByBaseline(),
                fontSize = 13.sp,
                color = Gh.c.accent,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// ======================= 新建 / 编辑 Release =======================

private class ReleaseSeed(val repo: Repo, val release: Release?, val latestId: Long?, val tags: List<String>)

/** 读取仓库的全部标签名：标签选择器和「标签是否已存在」都要基于完整列表。GitHub 每页最多 100 个，不足一页即末页。 */
private suspend fun allTagNames(owner: String, name: String, force: Boolean): List<String> {
    val all = ArrayList<String>()
    var page = 1
    while (true) {
        val batch = GitHub.tags(owner, name, page, force)
        all += batch.map { it.name }
        if (batch.size < 100) return all
        page++
    }
}

@Composable
fun EditReleaseScreen(owner: String, name: String, releaseId: Long?) {
    val seed = rememberLoader("seed") { f ->
        val repo = GitHub.repo(owner, name, f)
        val release = releaseId?.let { GitHub.release(owner, name, it) }
        val latest = runCatching { GitHub.latestRelease(owner, name, true)?.id }.getOrNull()
        val tags = runCatching { allTagNames(owner, name, f) }.getOrDefault(emptyList())
        ReleaseSeed(repo, release, latest, tags)
    }
    Page(if (releaseId == null) tr("新建 Release") else tr("编辑 Release"), subtitle = "$owner/$name") { pad ->
        val s = seed.data
        when {
            s != null -> ReleaseForm(owner, name, s, Modifier.padding(pad))
            seed.error != null -> ErrorState(seed.error!!, Modifier.padding(pad).fillMaxSize()) { seed.load(true) }
            else -> Loading(Modifier.padding(pad).fillMaxSize())
        }
    }
}

@Composable
private fun ReleaseForm(owner: String, name: String, seed: ReleaseSeed, modifier: Modifier) {
    val g = Gh.c
    val nav = LocalNav.current
    val ctx = rememberCtx()
    val entry = LocalEntry.current
    val rel = seed.release
    val editing = rel != null
    val draft = rememberDraft("release:${owner.lowercase()}/${name.lowercase()}:${rel?.id ?: "new"}")
    val seedTitle = rel?.name.orEmpty()
    val seedNotes = rel?.body.orEmpty()
    var tag by rememberSaveable { mutableStateOf(rel?.tagName.orEmpty()) }
    var target by rememberSaveable { mutableStateOf(rel?.targetCommitish ?: seed.repo.defaultBranch) }
    var title by rememberSaveable { mutableStateOf(if (draft.initial.empty) seedTitle else draft.initial.title) }
    var notes by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(editorValue(if (draft.initial.empty) seedNotes else draft.initial.body)) }
    var prerelease by rememberSaveable { mutableStateOf(rel?.prerelease ?: false) }
    var isDraft by rememberSaveable { mutableStateOf(rel?.draft ?: false) }
    var latest by rememberSaveable { mutableStateOf(rel == null || seed.latestId == rel.id) }
    var pickTag by remember { mutableStateOf(false) }
    var pickPrevious by remember { mutableStateOf(false) }
    var previousTag by rememberSaveable { mutableStateOf("") }
    var pickTarget by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var generating by remember { mutableStateOf(false) }
    // 附件跟随 Release 保存在服务端；这里只维护本次页面里已显示的列表（上传成功后追加）
    var assets by remember(rel?.id) { mutableStateOf(rel?.assets.orEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }
    val canPush = seed.repo.permissions?.push == true && !seed.repo.archived
    val tagName = tag.trim()
    val existingTag = tagName in seed.tags
    val previous = previousTag.takeIf { it.isNotBlank() && it != tagName }
    val tagOk = tagName.isNotEmpty() && tagName.none { it.isWhitespace() }

    Column(modifier.fillMaxSize().imePadding().verticalScrollWithBar().padding(vertical = 12.dp)) {
        if (!canPush) NoPushNotice(seed.repo)
        if (!draft.initial.empty && editing) {
            Text(tr("已恢复本机草稿中的标题和说明"), Modifier.padding(horizontal = 16.dp), fontSize = 12.sp, color = g.accent)
        }
        Column(Modifier.padding(horizontal = 16.dp)) {
            GhField(
                tag, { tag = it }, trc("标签", "field"), placeholder = tr("例如 v1.0.0"),
                trailing = { OcButton(R.drawable.oc_tag, { pickTag = true }, g.fgMuted, enabled = seed.tags.isNotEmpty()) },
            )
            Spacer(Modifier.height(4.dp))
            when {
                tagName.isEmpty() -> Text(tr("选择已有标签，或输入新标签名"), fontSize = 12.sp, color = g.fgMuted)
                !tagOk -> Text(tr("标签名不能包含空格"), fontSize = 12.sp, color = g.danger)
                existingTag -> Text(trf("使用已有标签 {0}", tagName), fontSize = 12.sp, color = g.fgMuted)
                else -> Text(trf("发布时将从目标分支创建新标签 {0}", tagName), fontSize = 12.sp, color = g.success)
            }
        }
        if (!existingTag) {
            Row(
                Modifier.fillMaxWidth().clickable(enabled = !busy) { pickTarget = true }.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Oc(R.drawable.oc_git_branch, g.fgMuted)
                Spacer(Modifier.width(10.dp))
                Text(tr("目标分支"), Modifier.weight(1f), fontSize = 15.sp, color = g.fg)
                Text(target, fontSize = 14.sp, color = g.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.width(4.dp))
                Oc(R.drawable.oc_chevron_down, g.fgMuted, 12.dp)
            }
        } else Spacer(Modifier.height(12.dp))
        Column(Modifier.padding(horizontal = 16.dp)) {
            GhField(title, { title = it }, tr("标题"), placeholder = tagName.ifEmpty { null }, allowEmoji = true)
            if (seed.tags.any { it != tagName }) {
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("发布说明的起始标签"), Modifier.weight(1f), fontSize = 14.sp, color = g.fg)
                    SectionActionChip(previous ?: tr("自动选择"), Modifier.weight(1f, fill = false), enabled = !generating && !busy) {
                        pickPrevious = true
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("发布说明"), Modifier.weight(1f), fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = g.fg)
                GhButton(if (generating) tr("生成中…") else tr("自动生成说明"), enabled = tagOk && !generating && !busy) {
                    generating = true
                    error = null
                    entry.act({ generating = false; error = trf("生成失败：{0}", it) }) {
                        val n = GitHub.generateNotes(owner, name, tagName, if (existingTag) null else target, previous)
                        val text = notes.text
                        val merged = if (text.isBlank()) n.body else text.trimEnd() + "\n\n" + n.body
                        notes = TextFieldValue(merged, androidx.compose.ui.text.TextRange(merged.length))
                        if (title.isBlank()) title = n.name
                        generating = false
                    }
                }
            }
            MarkdownEditor(notes, { notes = it }, placeholder = tr("这个版本有哪些变化（支持 Markdown）"), contextRepo = "$owner/$name", minLines = 8)
            DraftBinding(draft, if (title == seedTitle && notes.text == seedNotes) com.mobilegh.data.DraftValue() else com.mobilegh.data.DraftValue(title, notes.text))
        }
        if (rel != null) {
            Spacer(Modifier.height(8.dp))
            ReleaseAssetManagementBlock(
                owner, name, rel.id, assets, canUpload = canPush && !busy,
                onUploaded = { assets = assets + it },
                onUpdated = { updated -> assets = assets.map { if (it.id == updated.id) updated else it } },
                onDeleted = { assetId -> assets = assets.filterNot { it.id == assetId } },
            )
        }
        Spacer(Modifier.height(8.dp))
        SwitchRow(tr("设为预发布"), tr("预发布版本不会标为最新版本"), prerelease, enabled = !busy) { prerelease = it }
        SwitchRow(tr("保存为草稿"), tr("只有具备写入权限的人才能查看草稿。保存草稿不会创建新标签。"), isDraft, enabled = !busy) { isDraft = it }
        SwitchRow(
            tr("设为最新"), if (prerelease || isDraft) tr("预发布版本和草稿不能标为最新版本") else tr("在仓库首页显示为最新版本"),
            latest && !prerelease && !isDraft, enabled = !busy && !prerelease && !isDraft,
        ) { latest = it }
        Column(Modifier.padding(horizontal = 16.dp)) {
            error?.let { InlineError(it) }
            Spacer(Modifier.height(12.dp))
            GhButton(
                when {
                    busy -> if (editing) tr("保存中…") else if (isDraft) tr("保存中…") else tr("发布中…")
                    editing -> tr("保存修改")
                    isDraft -> tr("保存草稿")
                    else -> tr("发布 Release")
                },
                Modifier.fillMaxWidth(), primary = true, enabled = canPush && tagOk && !busy && !generating,
            ) {
                busy = true
                error = null
                val form = ReleaseEdit(tagName, if (existingTag) null else target, title.trim(), notes.text, isDraft, prerelease, latest)
                val submitted = com.mobilegh.data.DraftValue(title, notes.text)
                entry.act({
                    busy = false
                    error = if (it.contains("already_exists", true) || it.contains("already exists", true)) trf("标签 {0} 已有对应的发布版本", tagName) else it
                }, label = if (rel == null) tr("发布 Release") else tr("保存 Release")) {
                    // saved 为 null 表示 Release 已生效、只是响应无法解析：仍按成功处理，避免用户重复发布
                    val saved = if (rel == null) GitHub.createRelease(owner, name, form) else GitHub.updateRelease(owner, name, rel.id, form)
                    RepoWrite.changed(owner, name)
                    draft.submitted(submitted)
                    ctx.toast(
                        when {
                            rel != null -> tr("已保存")
                            form.draft -> tr("已保存草稿")
                            else -> trf("已发布 {0}", saved?.name?.takeIf { n -> n.isNotBlank() } ?: saved?.tagName ?: tagName)
                        },
                    )
                    nav.pop()
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (pickTag || pickPrevious) {
        var q by remember { mutableStateOf("") }
        fun dismissPicker() {
            pickTag = false
            pickPrevious = false
        }
        GhDialog(if (pickPrevious) tr("发布说明的起始标签") else tr("选择标签"), onDismiss = ::dismissPicker) {
            Column {
                CompactSearchField(q, { q = it }, tr("筛选"))
                Spacer(Modifier.height(8.dp))
                val list = seed.tags.filter { it.contains(q, true) && (!pickPrevious || it != tagName) }
                ScrollbarLazyColumn(Modifier.heightIn(max = 360.dp)) {
                    if (pickPrevious) item {
                        RadioRow(previous == null, tr("自动选择")) { previousTag = ""; dismissPicker() }
                    }
                    boxedItems(list) { t ->
                        val selected = t == (if (pickPrevious) previous else tagName)
                        Row(Modifier.fillMaxWidth().clickable {
                            if (pickPrevious) previousTag = t else tag = t
                            dismissPicker()
                        }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Oc(R.drawable.oc_tag, if (selected) g.accent else g.fgMuted)
                            Spacer(Modifier.width(10.dp))
                            Text(
                                t,
                                Modifier.weight(1f),
                                color = if (selected) g.accent else g.fg,
                                fontSize = 14.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (selected) {
                                Spacer(Modifier.width(8.dp))
                                Oc(R.drawable.oc_check, g.accent, 16.dp)
                            }
                        }
                    }
                    if (list.isEmpty()) item { Text(tr("无匹配结果"), Modifier.padding(24.dp), color = g.fgMuted) }
                }
            }
        }
    }
    if (pickTarget) BranchPicker(owner, name, target, onDismiss = { pickTarget = false }) { target = it; pickTarget = false }
}

// ======================= Insights（官方 App 没有） =======================

@Composable
fun InsightsScreen(owner: String, name: String) {
    val colors = Gh.c
    val nav = LocalNav.current
    val group = repoGroup(owner, name)
    val views = rememberBrowseLoader("views", group, verifyCached = true, deferred = true) { GitHub.views(owner, name, it) }
    val clones = rememberBrowseLoader("clones", group, verifyCached = true, deferred = true) { GitHub.clones(owner, name, it) }
    val refs = rememberBrowseLoader("refs", group, verifyCached = true, deferred = true) { GitHub.referrers(owner, name, it) }
    val paths = rememberBrowseLoader("paths", group, verifyCached = true, deferred = true) { GitHub.popularPaths(owner, name, it) }
    val activity = rememberBrowseLoader("weekly-activity", group, deferred = true) { com.mobilegh.data.RepoInsights.activity(owner, name, it) }
    val langs = rememberBrowseLoader("langs", group, deferred = true) { GitHub.languages(owner, name, it) }
    val contributors = rememberBrowseLoader("contrib-v2", group, deferred = true) { com.mobilegh.data.RepoInsights.contributors(owner, name, it) }
    val codeFrequency = rememberBrowseLoader("code-frequency", group, deferred = true) { com.mobilegh.data.RepoInsights.codeFrequency(owner, name, it) }
    val punchCard = rememberBrowseLoader("punch-card", group, deferred = true) { com.mobilegh.data.RepoInsights.punchCard(owner, name, it) }
    val participation = rememberBrowseLoader("participation", group, deferred = true) { com.mobilegh.data.RepoInsights.participation(owner, name, it) }
    val sbom = rememberBrowseLoader("sbom", group, deferred = true) { com.mobilegh.data.RepoInsights.sbom(owner, name, it) }
    var showFullYear by rememberSaveable { mutableStateOf(false) }
    val all = listOf<Loader<*>>(views, clones, refs, paths, activity, langs, contributors, codeFrequency, punchCard, participation, sbom)
    Page(tr("洞察"), subtitle = "$owner/$name", actions = {
        MoreMenu(listOf(
            MenuAction(tr("仓库活动"), icon = R.drawable.oc_pulse) { nav.push(Screen.RepositoryActivity(owner, name)) },
            MenuAction(tr("社区健康度"), icon = R.drawable.oc_people) { nav.push(Screen.Community(owner, name)) },
        ))
    }) { pad ->
        GhPullToRefreshBox(all.any { it.refreshing }, {
            all.filter { it.started }.forEach { it.refresh(fromPull = true) }
        }, Modifier.padding(pad)) {
            ScrollbarLazyColumn(
                Modifier.fillMaxSize(), state = rememberEntryLazyListState("insights"),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 28.dp),
            ) {
                // 面板滑入附近才查数据。Entry 保留加载器，来回滚动不重复请求。
                fun panel(key: String, vararg loaders: Loader<*>, content: @Composable () -> Unit) {
                    item(key = key) {
                        LaunchedEffect(key) { loaders.forEach { it.startIfNeeded() } }
                        Column(Modifier.fillMaxWidth()) { content() }
                    }
                }
                if (all.allPanelsHidden()) item { RepoPanelNote(tr("暂无仓库统计数据")) }
                panel("activity", activity) {
                    if (!activity.panelHidden()) {
                        RepoPanel(activity) { weeks ->
                            if (weeks.isEmpty()) {
                                RepoPanelNote(tr("暂无数据"))
                            } else {
                                val range = activeWeeklyRange(weeks.map { it.total })
                                val active = if (showFullYear || range.isEmpty()) weeks else weeks.subList(range.first, range.last + 1)
                                RepoPanelTitle(
                                    if (showFullYear || active.size == weeks.size) tr("提交活跃度（最近一年）") else trf("近期提交活跃度（{0} 周）", active.size),
                                    R.drawable.oc_pulse, colors.success,
                                ) {
                                    if (active.size < weeks.size) SectionActionChip(if (showFullYear) tr("最近活跃") else tr("近一年")) { showFullYear = !showFullYear }
                                }
                                val total = active.sumOf { it.total.toLong() }
                                Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        InsightMetric(total.toString(), trc("提交", "count"), colors.success, Modifier.weight(1f))
                                        InsightMetric("%.1f".format(total.toDouble() / active.size.coerceAtLeast(1)), tr("平均每周提交"), colors.done, Modifier.weight(1f))
                                    }
                                    BarChart(
                                        active.map { it.total }, colors.success, height = 104.dp, unit = tr(" 次提交"),
                                        labels = active.map { week ->
                                            val date = java.time.Instant.ofEpochSecond(week.week).atZone(java.time.ZoneOffset.UTC).toLocalDate()
                                            trf("{0} 起的一周", date)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
                panel("langs", langs) {
                    if (!langs.panelHidden()) {
                        RepoPanelTitle(tr("语言"), R.drawable.oc_code, colors.done, langs.panelData()?.size)
                        RepoPanel(langs) { languages ->
                            if (languages.isEmpty()) RepoPanelNote(tr("暂无数据"))
                            else LanguageBar(languages, Modifier.padding(14.dp))
                        }
                    }
                }
                panel("codeFrequency", codeFrequency) {
                    if (!codeFrequency.panelHidden()) {
                        RepoPanel(codeFrequency) { weeks ->
                            val range = activeWeeklyRange(weeks.map { it.additions + it.deletions })
                            val active = if (showFullYear || range.isEmpty()) weeks else weeks.subList(range.first, range.last + 1)
                            RepoPanelTitle(tr("每周代码增删"), R.drawable.oc_code, colors.accent) {
                                if (active.size < weeks.size) SectionActionChip(if (showFullYear) tr("最近活跃") else tr("近一年")) { showFullYear = !showFullYear }
                            }
                            val additions = active.sumOf { it.additions.toLong() }
                            val deletions = active.sumOf { -it.deletions.toLong() }
                            Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                InsightMetric(additions.toString(), tr("新增行"), colors.success, Modifier.weight(1f))
                                InsightMetric(deletions.toString(), tr("删除行"), colors.danger, Modifier.weight(1f))
                            }
                            CodeFrequencyChart(active)
                        }
                    }
                }
                panel("punchCard", punchCard, participation) {
                    InsightPair(punchCard, participation,
                        first = {
                            RepoPanelTitle(tr("提交时段热力图"), R.drawable.oc_clock)
                            RepoPanel(punchCard) { card ->
                                InsightMetric(card.commits.toString(), trc("提交", "count"), colors.done, Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
                                PunchCardChart(card)
                            }
                        },
                        second = {
                            RepoPanelTitle(tr("每周提交趋势"), R.drawable.oc_people)
                            RepoPanel(participation) { stats ->
                                val range = activeWeeklyRange(stats.all)
                                val activeAll = if (showFullYear || range.isEmpty()) stats.all else stats.all.subList(range.first, range.last + 1)
                                val activeOwner = if (showFullYear || range.isEmpty()) stats.owner else stats.owner.drop(range.first).take(activeAll.size)
                                Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    InsightMetric(activeOwner.sum().toString(), tr("维护者提交"), colors.accent, Modifier.weight(1f))
                                    InsightMetric(activeAll.sum().toString(), tr("全部提交"), colors.success, Modifier.weight(1f))
                                }
                                if (activeAll.isNotEmpty()) LineChart(
                                    activeAll.indices.map { trf("第 {0} 周", it + 1) }, activeAll, activeOwner,
                                    colors.success, colors.accent, nameA = tr("全部提交"), nameB = tr("维护者提交"),
                                )
                            }
                        },
                    )
                }
                panel("sbom", sbom) {
                    if (!sbom.panelHidden()) {
                        RepoPanelTitle(tr("依赖清单"), R.drawable.oc_package)
                        RepoPanel(sbom) { document ->
                            val packages = remember(document) { com.mobilegh.data.sbomPackages(document) }
                            if (packages.isEmpty()) RepoPanelNote(tr("暂无依赖数据"))
                            packages.take(30).forEachIndexed { index, pkg ->
                                InsightRankingRow(index, pkg.name, pkg.versionInfo.orEmpty())
                            }
                        }
                    }
                }
                panel("views", views, clones) {
                    InsightPair(views, clones,
                        first = {
                            RepoPanelTitle(tr("访问量（最近 14 天）"), R.drawable.oc_eye)
                            TrafficCard(views, tr("浏览"), tr("独立访客")) { it.views.orEmpty() }
                        },
                        second = {
                            RepoPanelTitle(tr("克隆（最近 14 天）"), R.drawable.oc_download, colors.success)
                            TrafficCard(clones, trc("克隆", "stat"), tr("独立克隆者")) { it.clones.orEmpty() }
                        },
                    )
                }
                panel("refs", refs, paths) {
                    InsightPair(refs, paths,
                        first = {
                            RepoPanelTitle(tr("来源网站"), R.drawable.oc_globe)
                            RepoPanel(refs) { sources ->
                                if (sources.isEmpty()) RepoPanelNote(tr("暂无数据"))
                                sources.forEachIndexed { index, source ->
                                    InsightRankingRow(index, source.referrer, trf("{1} 位访客，{0} 次浏览", source.count, source.uniques))
                                }
                            }
                        },
                        second = {
                            RepoPanelTitle(tr("热门内容"), R.drawable.oc_graph, colors.attention)
                            RepoPanel(paths) { pages ->
                                if (pages.isEmpty()) RepoPanelNote(tr("暂无数据"))
                                pages.forEachIndexed { index, page ->
                                    val target = remember(page.path) { insightTarget(page.path) }
                                    InsightRankingRow(
                                        index, page.path.ifBlank { page.title },
                                        trf("{1} 位访客共浏览 {0} 次", page.count, page.uniques),
                                        target?.let { screen -> { nav.pushLink(screen) } },
                                    )
                                }
                            }
                        },
                    )
                }
                panel("contributors", contributors) {
                    if (!contributors.panelHidden()) {
                        RepoPanelTitle(if (contributors.data?.commitPaged == true) tr("近期活跃的作者") else tr("主要贡献者（累计提交）"), R.drawable.oc_people, colors.done) {
                            SectionActionChip(tr("详细统计"), tooltip = tr("查看贡献统计")) {
                                nav.push(Screen.Contributors(owner, name))
                            }
                        }
                        RepoPanel(contributors) { result ->
                            val people = result.records
                            if (people.isEmpty()) RepoPanelNote(tr("暂无数据"))
                            if (result.commitPaged) RepoPanelNote(tr("这里只统计已加载的近期提交，包括合并提交。累计排名请看「详细统计」。"))
                            val highest = people.maxOfOrNull { it.total ?: 0L } ?: 0L
                            people.forEachIndexed { index, record ->
                                val person = record.author ?: return@forEachIndexed
                                if (index > 0) HDivider()
                                Row(
                                    Modifier.fillMaxWidth().clickable(enabled = person.login.isNotBlank()) { nav.push(Screen.Profile(person.login)) }
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Avatar(person.avatarUrl, 32.dp)
                                    val login = person.login.ifBlank { person.name ?: tr("未关联账号的贡献者") }
                                    val count = record.total
                                    if (count == null || highest > Int.MAX_VALUE) {
                                        Text(login, Modifier.weight(1f), color = colors.fg, fontSize = 14.sp)
                                        if (count != null) Text(count.toString(), color = colors.fgMuted)
                                    } else {
                                        com.mobilegh.ui.components.RatioRow(login, count.toInt(), highest.toInt(), colors.success, Modifier.weight(1f))
                                    }
                                    if (person.login.isNotBlank()) Oc(R.drawable.oc_chevron_right, colors.fgMuted, 14.dp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun insightTarget(path: String): Screen? {
    if (!path.startsWith("/") || path.startsWith("//")) return null
    return com.mobilegh.nav.Links.route("https://github.com$path")
}

@Composable
private fun InsightPair(
    left: Loader<*>, right: Loader<*>, first: @Composable () -> Unit, second: @Composable () -> Unit,
) {
    if (left.panelHidden()) {
        if (!right.panelHidden()) second()
        return
    }
    if (right.panelHidden()) {
        first()
        return
    }
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= 720.dp) {
            Row(Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) { first() }
                Column(Modifier.weight(1f)) { second() }
            }
        } else {
            Column {
                first()
                second()
            }
        }
    }
}

@Composable
private fun InsightRankingRow(index: Int, title: String, description: String, open: (() -> Unit)? = null) {
    val colors = Gh.c
    if (index > 0) HDivider()
    Row(
        Modifier.fillMaxWidth().then(if (open == null) Modifier else Modifier.clickable(onClick = open))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(28.dp).background(colors.canvasSubtle, RoundedCornerShape(6.dp)), Alignment.Center) {
            Text((index + 1).toString(), fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = colors.fgMuted)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title.ifBlank { tr("未知") }, fontSize = 14.sp, color = colors.fg, fontWeight = FontWeight.Medium,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(description, fontSize = 12.sp, lineHeight = 17.sp, color = colors.fgMuted)
        }
        if (open != null) Oc(R.drawable.oc_chevron_right, colors.fgMuted, 14.dp)
    }
}

@Composable
private fun InsightMetric(value: String, label: String, color: Color, modifier: Modifier) {
    Column(
        modifier.background(color.copy(alpha = 0.08f), RoundedCornerShape(6.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(value, color = color, fontSize = 21.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold)
        Text(label, color = Gh.c.fgMuted, fontSize = 12.sp, lineHeight = 17.sp)
    }
}

@Composable
private fun TrafficCard(
    loader: Loader<com.mobilegh.data.Traffic>,
    totalLabel: String,
    uniqueLabel: String,
    points: (com.mobilegh.data.Traffic) -> List<com.mobilegh.data.TrafficPoint>,
) {
    val colors = Gh.c
    RepoPanel(loader) { traffic ->
        val daily = points(traffic)
        if (daily.isEmpty() && traffic.count == 0 && traffic.uniques == 0) {
            RepoPanelNote(tr("暂无数据"))
            return@RepoPanel
        }
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                InsightMetric(traffic.count.toString(), totalLabel, colors.success, Modifier.weight(1f))
                InsightMetric(traffic.uniques.toString(), uniqueLabel, colors.accent, Modifier.weight(1f))
            }
            if (daily.isNotEmpty()) LineChart(
                daily.map { com.mobilegh.data.RepoInsights.trafficDate(it.timestamp) },
                daily.map { it.count }, daily.map { it.uniques }, colors.success, colors.accent,
                nameA = totalLabel, nameB = uniqueLabel,
            )
        }
    }
}

// ======================= 仓库设置 =======================

@Composable
fun RepoSettingsScreen(owner: String, name: String) {
    val repo = rememberLoader("repo") { GitHub.repo(owner, name, true) }
    Page(tr("仓库设置"), subtitle = "$owner/$name") { pad ->
        LoadBox(repo, Modifier.padding(pad).fillMaxSize()) { r ->
            Column {
                SettingsForm(r) { repo.load(true) }
            }
        }
    }
}

/** 仓库设置「保存修改」要提交的字段：只包含和当前值不同的项 */
internal fun canToggleRepoForking(repo: Repo): Boolean =
    !repo.archived && (repo.isPrivate || repo.owner.type == "Organization")

internal fun repoSettingsPatch(r: Repo, name: String, description: String, homepage: String, defaultBranch: String): JsonObject =
    buildJsonObject {
        name.trim().takeIf { it.isNotEmpty() && it != r.name }?.let { put("name", JsonPrimitive(it)) }
        if (description != r.description.orEmpty()) put("description", JsonPrimitive(description))
        if (homepage != r.homepage.orEmpty()) put("homepage", JsonPrimitive(homepage))
        defaultBranch.trim().takeIf { it.isNotEmpty() && it != r.defaultBranch }?.let { put("default_branch", JsonPrimitive(it)) }
    }

/**
 * 标签/主题（Topics）气泡编辑器：
 * 气泡式展示当前标签，点按气泡直接移除，下方支持单项输入并通过加号或回车快速添加。
 */
@Composable
fun TopicsEditor(
    topics: List<String>,
    onTopicsChange: (List<String>) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val g = Gh.c
    var input by rememberSaveable { mutableStateOf("") }

    fun addTag(raw: String) {
        val tags = raw.split(',', '，', ' ', ';', '；')
            .map { it.trim().lowercase().replace(' ', '-') }
            .filter { it.isNotEmpty() }
        val toAdd = tags.filter { it !in topics }
        if (toAdd.isNotEmpty()) {
            onTopicsChange(topics + toAdd)
        }
        input = ""
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(tr("主题标签（Topics）"), fontSize = 13.sp, fontWeight = FontWeight.Medium, color = g.fg)

        // 标签气泡流式排列区域：有标签时渲染独立卡片
        if (topics.isNotEmpty()) {
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(g.canvasSubtle)
                    .border(1.dp, g.border, RoundedCornerShape(6.dp))
                    .padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                topics.forEach { topic ->
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(g.accent.copy(alpha = if (g.dark) 0.22f else 0.12f))
                            .border(1.dp, g.accent.copy(alpha = 0.35f), RoundedCornerShape(50))
                            .clickable(enabled = enabled) {
                                onTopicsChange(topics - topic)
                            }
                            .padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            topic,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = g.accent,
                        )
                        Spacer(Modifier.width(6.dp))
                        Box(
                            Modifier
                                .size(16.dp)
                                .clip(CircleShape)
                                .background(g.accent.copy(alpha = 0.2f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Oc(R.drawable.oc_x, g.accent, 10.dp)
                        }
                    }
                }
            }
        }

        // 紧凑一体式标签输入栏（内置右侧小型 + 按钮，不再并排放置笨重的大输入框与大加号方块）
        val canAdd = input.isNotBlank() && enabled
        val inputShape = RoundedCornerShape(6.dp)
        Row(
            Modifier
                .fillMaxWidth()
                .height(40.dp)
                .clip(inputShape)
                .background(if (enabled) g.canvas else g.canvasSubtle)
                .border(1.dp, if (canAdd) g.accent.copy(alpha = 0.6f) else g.border, inputShape)
                .padding(start = 12.dp, end = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (input.isEmpty()) {
                    Text(
                        tr("新主题名称"),
                        fontSize = 13.sp,
                        color = g.fgMuted,
                        maxLines = 1,
                    )
                }
                androidx.compose.foundation.text.BasicTextField(
                    value = input,
                    onValueChange = {
                        if (',' in it || '，' in it || ' ' in it || '\n' in it) {
                            addTag(it)
                        } else {
                            input = it.lowercase()
                        }
                    },
                    enabled = enabled,
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(
                        color = g.fg,
                        fontSize = 13.5.sp,
                    ),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(g.accent),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = {
                        if (input.isNotBlank()) addTag(input)
                    }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Box(
                Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (canAdd) g.accent else g.canvasSubtle)
                    .border(
                        1.dp,
                        if (canAdd) g.accent else g.borderMuted,
                        RoundedCornerShape(6.dp),
                    )
                    .clickable(enabled = canAdd) {
                        addTag(input)
                    }
                    .semantics { contentDescription = tr("添加主题标签") },
                contentAlignment = Alignment.Center,
            ) {
                Oc(
                    R.drawable.oc_plus,
                    if (canAdd) androidx.compose.ui.graphics.Color.White else g.fgMuted,
                    14.dp,
                )
            }
        }

        Text(
            tr("点按主题标签可移除。标签只能包含小写字母、数字和连字符。"),
            fontSize = 11.sp,
            color = g.fgMuted,
            modifier = Modifier.padding(start = 2.dp),
        )
    }
}

/**
 * 仓库页上直接编辑描述、网址和主题（与网页版「Edit repository details」一致）。
 * 和设置页共用 [repoSettingsPatch]：只提交改动过的字段。
 */
@Composable
fun EditRepoDetailsDialog(r: Repo, onDismiss: () -> Unit, onSaved: () -> Unit) {
    val entry = LocalEntry.current
    val ctx = rememberCtx()
    var desc by rememberSaveable(r.id) { mutableStateOf(r.description.orEmpty()) }
    var home by rememberSaveable(r.id) { mutableStateOf(r.homepage.orEmpty()) }
    var topics by rememberSaveable(r.id) { mutableStateOf(r.topics) }
    var saving by remember { mutableStateOf(false) }
    val o = r.owner.login
    GhDialog(
        tr("编辑仓库信息"), onDismiss = { if (!saving) onDismiss() }, confirm = tr("保存"),
        confirmEnabled = !saving, dismissEnabled = !saving, dismissOnClickOutside = false,
        onConfirm = {
            saving = true
            entry.act({ saving = false; ctx.toast(it) }) {
                val patch = repoSettingsPatch(r, r.name, desc.trim(), home.trim(), r.defaultBranch)
                if (patch.isNotEmpty()) GitHub.updateRepo(o, r.name, patch)
                val list = topics.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
                if (list != r.topics) GitHub.setTopics(o, r.name, list)
                RepoWrite.changed(o, r.name)
                saving = false
                ctx.toast(tr("已保存"))
                onSaved()
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            GhField(desc, { desc = it }, tr("描述"), Modifier.fillMaxWidth(), singleLine = false, minLines = 2, allowEmoji = true)
            GhField(home, { home = it }, tr("主页网址"), Modifier.fillMaxWidth())
            TopicsEditor(topics = topics, onTopicsChange = { topics = it }, enabled = !saving)
        }
    }
}

@Composable
private fun SettingsForm(r: Repo, reload: () -> Unit) {
    val g = Gh.c
    val nav = LocalNav.current
    val entry = LocalEntry.current
    val ctx = rememberCtx()
    var newName by rememberSaveable(r.id) { mutableStateOf(r.name) }
    var desc by rememberSaveable(r.id) { mutableStateOf(r.description.orEmpty()) }
    var home by rememberSaveable(r.id) { mutableStateOf(r.homepage.orEmpty()) }
    var topics by rememberSaveable(r.id) { mutableStateOf(r.topics) }
    var branch by rememberSaveable(r.id) { mutableStateOf(r.defaultBranch) }
    var pickBranch by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<String?>(null) }
    // 「允许 Fork」开关待确认的目标值；确认后才真正提交
    var forkTarget by remember { mutableStateOf(false) }
    var deleteBusy by remember { mutableStateOf(false) }
    var inviting by remember { mutableStateOf(false) }
    var transferOwner by remember { mutableStateOf("") }
    var transferName by remember { mutableStateOf("") }
    val o = r.owner.login
    val vulnerabilityAlerts = if (r.permissions?.admin == true) rememberLoader("vulnerability-alerts:${o}:${r.name}") { RepoSecurity.vulnerabilityAlertsEnabled(o, r.name, it) } else null

    fun patch(msg: String, vararg kv: Pair<String, Any>) {
        if (saving) return
        saving = true
        entry.act({ saving = false; ctx.toast(it) }, { saving = false; reload() }) {
            entry.guarded { GitHub.updateRepo(o, r.name, buildJsonObject {
                kv.forEach { (k, v) -> put(k, if (v is Boolean) JsonPrimitive(v) else JsonPrimitive(v.toString())) }
            }) }
            ctx.toast(msg)
        }
    }

    fun saveBasics() {
        saving = true
        entry.act({ saving = false; ctx.toast(it) }) {
            // 只提交改动过的字段：没改的默认分支也提交的话，空仓库（还没有提交）会被 GitHub 拒绝（422），
            // 而同一请求里的改名、描述却已经生效，界面就会「改成功了却报错」
            val patch = repoSettingsPatch(r, newName, desc, home, branch)
            val updated = if (patch.isEmpty()) r else GitHub.updateRepo(o, r.name, patch)
            val list = topics.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
            if (list != r.topics) GitHub.setTopics(o, updated.name, list)
            saving = false
            ctx.toast(tr("已保存"))
            if (updated.name != r.name) nav.popToRoot().also { nav.push(Screen.Repo(o, updated.name)) } else reload()
        }
    }

    Column(Modifier.fillMaxSize().verticalScrollWithBar().padding(bottom = 40.dp)) {
        SectionTitle(tr("基本信息"))
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            GhField(newName, { newName = it.replace(' ', '-') }, tr("仓库名称"))
            GhField(desc, { desc = it }, tr("描述"), singleLine = false, allowEmoji = true)
            GhField(home, { home = it }, tr("主页网址"))
            TopicsEditor(topics = topics, onTopicsChange = { topics = it }, enabled = !saving)
            Row(Modifier.fillMaxWidth().clickable { pickBranch = true }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(tr("默认分支"), color = g.fgMuted, fontSize = 12.sp)
                    Text(branch, color = g.fg, fontSize = 15.sp)
                }
                Oc(R.drawable.oc_chevron_down, g.fgMuted, 16.dp)
            }
            GhButton(tr("保存修改"), Modifier.fillMaxWidth(), primary = true, enabled = !saving) {
                // 改名会改变仓库地址，先确认；其余字段直接保存
                if (newName.trim() != r.name) confirm = "rename" else saveBasics()
            }
        }
        SectionTitle(tr("功能"))
        val canEditFeatures = !saving && !r.archived
        SwitchRow("Issues", null, r.hasIssues, enabled = canEditFeatures) { patch(tr("已更新"), "has_issues" to it) }
        SwitchRow("Wiki", null, r.hasWiki, enabled = canEditFeatures) { patch(tr("已更新"), "has_wiki" to it) }
        SwitchRow("Projects", null, r.hasProjects, enabled = canEditFeatures) { patch(tr("已更新"), "has_projects" to it) }
        SwitchRow("Discussions", null, r.hasDiscussions, enabled = canEditFeatures) { patch(tr("已更新"), "has_discussions" to it) }
        SwitchRow(tr("模板仓库"), tr("允许他人以此仓库为模板创建新仓库"), r.isTemplate, enabled = canEditFeatures) { patch(tr("已更新"), "is_template" to it) }
        SwitchRow(tr("允许 Fork"), tr("仅适用于未归档的私有仓库或组织仓库"), r.allowForking, enabled = !saving && canToggleRepoForking(r)) { forkTarget = it; confirm = "forking" }

        if (r.permissions?.admin == true) {
            SectionTitle(tr("安全与分析"))
            val security = r.securityAndAnalysis
            fun enabled(key: String): Boolean = security?.get(key)?.jsonObject?.get("status")?.jsonPrimitive?.content.equals("enabled", true)
            fun toggle(key: String, on: Boolean, action: suspend () -> Unit) {
                entry.act({ ctx.toast(it) }) { action(); reload() }
            }
            SwitchRow(tr("Dependabot 警报"), null, vulnerabilityAlerts?.data ?: enabled("dependabot_alerts"), enabled = !saving) { toggle("dependabot_alerts", it) { RepoSecurity.setVulnerabilityAlerts(o, r.name, it); vulnerabilityAlerts?.accept(it) } }
            SwitchRow(tr("自动安全修复"), null, enabled("automated_security_fixes"), enabled = !saving) { toggle("automated_security_fixes", it) { RepoSecurity.setAutomatedSecurityFixes(o, r.name, it) } }
            SwitchRow(tr("私密漏洞报告"), null, enabled("private_vulnerability_reporting"), enabled = !saving) { toggle("private_vulnerability_reporting", it) { RepoSecurity.setPrivateVulnerabilityReporting(o, r.name, it) } }
            SwitchRow(tr("机密扫描（Secret scanning）"), null, enabled("secret_scanning"), enabled = !saving) { toggle("secret_scanning", it) { RepoSecurity.patchSecurityAnalysis(o, r.name, "secret_scanning", it) } }
            SwitchRow(tr("推送保护（Push protection）"), null, enabled("secret_scanning_push_protection"), enabled = !saving) { toggle("secret_scanning_push_protection", it) { RepoSecurity.patchSecurityAnalysis(o, r.name, "secret_scanning_push_protection", it) } }

            SectionTitle(tr("仓库管理"))
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GhButton(tr("Webhooks"), Modifier.weight(1f)) { nav.push(Screen.RepoWebhooks(o, r.name)) }
                GhButton(tr("部署密钥"), Modifier.weight(1f)) { nav.push(Screen.RepoDeployKeys(o, r.name)) }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GhButton(tr("自动链接"), Modifier.weight(1f)) { nav.push(Screen.RepoAutolinks(o, r.name)) }
                GhButton(tr("转移仓库"), Modifier.weight(1f), danger = true) { confirm = "transfer" }
            }
        }

        val strategies = listOf(r.allowMergeCommit, r.allowSquashMerge, r.allowRebaseMerge)
        if (r.permissions?.admin == true && (strategies + r.allowAutoMerge + r.deleteBranchOnMerge).any { it != null }) {
            SectionTitle(tr("合并设置"))
            val enabledCount = strategies.count { it == true }
            fun canChange(selected: Boolean) = canEditFeatures && !r.disabled && (!selected || enabledCount > 1)
            val hint = if (enabledCount == 1) tr("至少保留一种合并方式") else null
            r.allowMergeCommit?.let { selected ->
                SwitchRow(tr("创建合并提交"), hint.takeIf { selected }, selected, enabled = canChange(selected)) { patch(tr("已更新"), "allow_merge_commit" to it) }
            }
            r.allowSquashMerge?.let { selected ->
                SwitchRow(tr("压缩合并（Squash）"), hint.takeIf { selected }, selected, enabled = canChange(selected)) { patch(tr("已更新"), "allow_squash_merge" to it) }
            }
            r.allowRebaseMerge?.let { selected ->
                SwitchRow(tr("变基合并（Rebase）"), hint.takeIf { selected }, selected, enabled = canChange(selected)) { patch(tr("已更新"), "allow_rebase_merge" to it) }
            }
            r.allowAutoMerge?.let { selected ->
                SwitchRow(tr("允许自动合并"), null, selected, enabled = canEditFeatures && !r.disabled) { patch(tr("已更新"), "allow_auto_merge" to it) }
            }
            r.deleteBranchOnMerge?.let { selected ->
                SwitchRow(tr("合并后自动删除源分支"), null, selected, enabled = canEditFeatures && !r.disabled) { patch(tr("已更新"), "delete_branch_on_merge" to it) }
            }
        }

        SectionTitle(tr("协作者"))
        MenuGroup {
            MenuRow(R.drawable.oc_person, tr("邀请协作者")) { inviting = true }
            MenuRow(R.drawable.oc_person, tr("管理协作者")) { nav.push(Screen.Collaborators(o, r.name)) }
        }
        SectionTitle(tr("危险操作"))
        Card(Modifier.padding(horizontal = 16.dp)) {
            Column {
                DangerRow(tr("更改可见性"), trf("当前：{0}", if (r.isPrivate) tr("私有") else tr("公开")), if (r.isPrivate) tr("设为公开") else tr("设为私有")) { confirm = "visibility" }
                HDivider()
                DangerRow(
                    if (r.archived) tr("取消归档") else tr("归档仓库"),
                    if (r.archived) tr("取消归档后可重新提交更改") else tr("归档后仓库变为只读"),
                    if (r.archived) tr("取消归档") else tr("归档此仓库"),
                ) { confirm = "archive" }
                HDivider()
                if (canDeleteRepo(Session.grantedScopes)) {
                    DangerRow(tr("永久删除仓库"), tr("删除后无法恢复，需有 delete_repo 权限"), tr("永久删除")) { confirm = "delete" }
                }
            }
        }
    }

    if (inviting) InviteCollaboratorDialog(o, r.name, { inviting = false }, isOrganization = r.owner.type.equals("Organization", true))
    if (pickBranch) BranchPicker(o, r.name, branch, onDismiss = { pickBranch = false }) { branch = it; pickBranch = false }
    when (confirm) {
        "visibility" -> GhDialog(tr("更改可见性"), { confirm = null }, confirm = if (r.isPrivate) tr("设为公开") else tr("设为私有"), danger = true, onConfirm = {
            confirm = null
            patch(tr("可见性已更改"), "private" to !r.isPrivate)
        }) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(trf("确定要把 {0} 设为{1}吗？", r.fullName, if (r.isPrivate) tr("公开") else tr("私有")), color = g.fg)
                Text(
                    if (r.isPrivate) tr("公开后，任何人都能查看仓库代码、Issues 和 PR。已经被人看到或抓取的内容无法收回。")
                    else tr("设为私有后，只有获得授权的人才能访问仓库，原有的公开链接会失效。"),
                    color = g.fgMuted, fontSize = 13.sp,
                )
            }
        }
        "archive" -> GhDialog(if (r.archived) tr("取消归档") else tr("归档仓库"), { confirm = null }, confirm = if (r.archived) tr("取消归档") else tr("归档此仓库"), danger = true, onConfirm = {
            confirm = null
            patch(if (r.archived) tr("已取消归档") else tr("已归档"), "archived" to !r.archived)
        }) { Text(if (r.archived) tr("取消归档后，有写入权限的人可以再次修改仓库。") else tr("归档后，仓库的代码、Issues 和 PR 等内容都会变为只读。"), color = g.fg) }
        "rename" -> GhDialog(tr("重命名仓库？"), { confirm = null }, confirm = tr("确认改名"), danger = true, confirmEnabled = !saving, onConfirm = {
            confirm = null
            saveBasics()
        }) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(trf("仓库将从 {0} 改名为 {1}。", r.name, newName.trim()), color = g.fg)
                Text(tr("改名后仓库地址会改变，旧地址通常会自动跳转。请手动更新本地仓库的远程地址、徽章和 Pages 地址。"), color = g.fgMuted, fontSize = 13.sp)
            }
        }
        "forking" -> GhDialog(tr("更改 Fork 权限？"), { confirm = null }, confirm = if (forkTarget) tr("允许 Fork 此仓库") else tr("禁止 Fork 此仓库"), danger = true, onConfirm = {
            confirm = null
            patch(tr("已更新"), "allow_forking" to forkTarget)
        }) {
            Text(
                if (forkTarget) tr("开启后，有访问权限的人就能 Fork 此仓库。生成的副本不再受原仓库的权限限制。")
                else tr("关闭后，其他人将无法再 Fork 此仓库。如果这是私有仓库，GitHub 还可能删除已有的 Fork。"),
                color = g.fg,
            )
        }
        "transfer" -> GhDialog(tr("转移仓库"), { confirm = null }, confirm = tr("转移"), danger = true, confirmEnabled = transferOwner.isNotBlank(), onConfirm = {
            confirm = null
            entry.act({ ctx.toast(it) }, { ctx.toast(tr("转移请求已提交")); nav.popToRoot() }) {
                RepoOps.transfer(o, r.name, transferRepositoryPayload(transferOwner, transferName.ifBlank { null }))
            }
        }) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("转移后，新所有者将接管这个仓库。请核对下方的账号或组织名称。"), color = g.fgMuted)
                GhField(transferOwner, { transferOwner = it }, tr("新所有者"))
                GhField(transferName, { transferName = it }, tr("新仓库名称（可选）"))
            }
        }
        "delete" -> TypeToConfirmDialog(
            title = tr("永久删除仓库"), expected = r.fullName, ignoreCase = true,
            hint = tr("请输入下方的仓库全名以确认删除。长按可选择或复制。"), fieldLabel = tr("仓库全名"),
            confirm = tr("我了解后果，永久删除仓库"), busy = deleteBusy,
            onDismiss = { confirm = null },
            onConfirm = {
                deleteBusy = true
                entry.act({
                    deleteBusy = false
                    confirm = null
                    ctx.toast(if (it.contains("403") || it.contains("404") || it.contains("admin", true)) tr("删除失败。令牌需要 delete_repo 权限，请重新登录或新建有此权限的令牌后重试。") else it)
                }) {
                    GitHub.deleteRepo(o, r.name)
                    deleteBusy = false
                    confirm = null
                    ctx.toast(trf("已删除 {0}", r.fullName))
                    nav.popToRoot()
                }
            },
        ) {
            Text(trf("{0} 的所有内容都将永久删除，包括代码、Issues、PR 和 Wiki，无法恢复。", r.fullName), color = g.fg, fontSize = 14.sp)
        }
    }
}

@Composable
private fun DangerRow(title: String, desc: String, action: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = Gh.c.fg)
            Text(desc, fontSize = 12.sp, color = Gh.c.fgMuted)
        }
        GhButton(action, danger = true, onClick = onClick)
    }
}

// ======================= 协作者 =======================

internal fun collaboratorPermissionsForOwner(isOrganization: Boolean): List<String> =
    if (isOrganization) listOf("pull", "triage", "push", "maintain", "admin") else emptyList()

/** 邀请协作者对话框：支持模糊搜索 GitHub 用户/昵称，实时展现候选人列表，选择后支持配置权限并进行二次确认 */
@Composable
fun InviteCollaboratorDialog(
    owner: String,
    name: String,
    onDismiss: () -> Unit,
    onSent: () -> Unit = {},
    isOrganization: Boolean = false,
) {
    val g = Gh.c
    val entry = LocalEntry.current
    val ctx = rememberCtx()
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<User>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var selectedUser by remember { mutableStateOf<User?>(null) }
    val perms = remember(isOrganization) { collaboratorPermissionsForOwner(isOrganization) }
    var perm by remember(isOrganization) { mutableStateOf(if (perms.size > 2) 2 else 0) }
    var confirmTarget by remember { mutableStateOf<Pair<String, String?>?>(null) } // targetLogin to targetName

    // 边搜边出（防抖 300ms 模糊搜索 GitHub 用户）
    LaunchedEffect(query) {
        val q = query.trim().removePrefix("@")
        if (q.isBlank()) {
            results = emptyList()
            searching = false
            return@LaunchedEffect
        }
        kotlinx.coroutines.delay(300)
        searching = true
        try {
            val res = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                GitHub.searchUsers(q, 1)
            }
            results = res.items
        } catch (_: Throwable) {
            results = emptyList()
        } finally {
            searching = false
        }
    }

    // 二次确认对话框
    confirmTarget?.let { (targetLogin, targetName) ->
        GhDialog(
            title = tr("确认邀请协作者"),
            onDismiss = { confirmTarget = null },
            confirm = tr("确认发送邀请"),
            onConfirm = {
                confirmTarget = null
                onDismiss()
                val selectedPerm = perms.getOrNull(perm)
                entry.act({ ctx.toast(it) }, onSent) {
                    GitHub.addCollaborator(owner, name, targetLogin, selectedPerm)
                    ctx.toast(trf("已向 {0} 发送协作者邀请", targetLogin))
                }
            },
        ) {
            val selectedPerm = perms.getOrNull(perm)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    trf("确定邀请「{0}」成为 {1}/{2} 的协作者吗？", targetLogin, owner, name),
                    color = g.fg,
                    fontWeight = FontWeight.Medium,
                    fontSize = 15.sp,
                )
                if (!targetName.isNullOrBlank()) {
                    Text(trf("显示名称：{0}", targetName), color = g.fgMuted, fontSize = 13.sp)
                }
                Text(
                    if (selectedPerm != null) trf("授予权限：{0}（{1}）", permZh(selectedPerm), selectedPerm)
                    else tr("协作者权限：写入（个人仓库默认）"),
                    color = g.accent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }

    val canSend = selectedUser != null || query.trim().removePrefix("@").isNotBlank()

    GhDialog(
        title = tr("邀请协作者"),
        onDismiss = onDismiss,
        confirm = tr("下一步"),
        confirmEnabled = canSend,
        onConfirm = {
            val u = selectedUser
            if (u != null) {
                confirmTarget = u.login to u.name
            } else {
                val rawLogin = query.trim().removePrefix("@")
                if (rawLogin.isNotBlank()) {
                    confirmTarget = rawLogin to null
                }
            }
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 已选中用户卡片，或搜索框
            val currentSelected = selectedUser
            if (currentSelected != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(g.accent.copy(alpha = 0.08f))
                        .border(1.dp, g.accent.copy(alpha = 0.4f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(currentSelected.avatarUrl, 36.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(currentSelected.login, color = g.fg, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        if (!currentSelected.name.isNullOrBlank()) {
                            Text(currentSelected.name, color = g.fgMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(g.canvasSubtle)
                            .border(1.dp, g.borderMuted, RoundedCornerShape(6.dp))
                            .clickable {
                                selectedUser = null
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Text(tr("更换"), fontSize = 12.sp, color = g.fgMuted)
                    }
                }
            } else {
                // 搜索输入框（支持搜用户名、昵称等）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(g.canvasSubtle, RoundedCornerShape(6.dp))
                        .border(1.dp, g.borderMuted, RoundedCornerShape(6.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Oc(R.drawable.oc_search, g.fgMuted, 16.dp)
                    Spacer(Modifier.width(8.dp))
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        textStyle = TextStyle(color = g.fg, fontSize = 14.sp),
                        decorationBox = { innerTextField ->
                            if (query.isEmpty()) {
                                Text(tr("搜索用户名或昵称…"), color = g.fgMuted, fontSize = 14.sp)
                            }
                            innerTextField()
                        },
                    )
                    if (searching) {
                        GhSpinner(Modifier.size(16.dp), color = g.accent, strokeWidth = 2.dp)
                    } else if (query.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .clickable { query = "" }
                                .padding(2.dp),
                        ) {
                            Oc(R.drawable.oc_x, g.fgMuted, 14.dp)
                        }
                    }
                }

                // 搜索结果候选列表（边搜边出，类似 GitHub 官方网页）
                if (query.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 200.dp),
                    ) {
                        if (searching && results.isEmpty()) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(tr("正在搜索…"), color = g.fgMuted, fontSize = 13.sp)
                            }
                        } else if (results.isEmpty()) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(tr("没有找到完全匹配的用户"), color = g.fgMuted, fontSize = 12.sp)
                                Text(trf("如果用户名无误，点「下一步」确认是否邀请 {0}。", query.trim().removePrefix("@")), color = g.accent, fontSize = 12.sp)
                            }
                        } else {
                            val searchScroll = rememberLazyListState()
                            ScrollbarLazyColumn(
                                state = searchScroll,
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                items(results, key = { it.login }) { u ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(g.canvasSubtle.copy(alpha = 0.5f))
                                            .border(1.dp, g.borderMuted.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                                            .clickable {
                                                selectedUser = u
                                                query = ""
                                            }
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Avatar(u.avatarUrl, 28.dp)
                                        Spacer(Modifier.width(10.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(u.login, color = g.fg, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                            if (!u.name.isNullOrBlank()) {
                                                Text(u.name, color = g.fgMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                        }
                                        Oc(R.drawable.oc_plus, g.accent, 14.dp)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 权限选择：仅组织仓库支持细分角色；个人仓库固定为默认写入权限
            if (perms.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(tr("分配权限："), color = g.fgMuted, fontSize = 14.sp)
                    Spacer(Modifier.weight(1f))
                    Dropdown(permZh(perms[perm]), perms.map(::permZh), { perm = it })
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(tr("协作者权限：写入（个人仓库默认）"), color = g.fg, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text(tr("个人仓库只能授予写入权限。组织仓库可选只读、分类管理、写入、维护或管理员权限。"), color = g.fgMuted, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
fun CollaboratorsScreen(owner: String, name: String) {
    val g = Gh.c
    val nav = LocalNav.current
    val entry = LocalEntry.current
    val ctx = rememberCtx()
    val repo = rememberRepoInfo(owner, name)
    val collabs = rememberLoader("collabs") { GitHub.collaborators(owner, name, it) }
    val pending = rememberLoader("pending") { runCatching { GitHub.pendingInvites(owner, name, it) }.getOrDefault(emptyList()) }
    var query by rememberSaveable { mutableStateOf("") }
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    var adding by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<String?>(null) }
    var cancelingInvite by remember { mutableStateOf<Invitation?>(null) }
    fun reload() { collabs.load(true); pending.load(true) }
    Page(tr("协作者"), subtitle = "$owner/$name", actions = { OcButton(R.drawable.oc_plus, { adding = true }) }) { pad ->
        LoadBox(collabs, Modifier.padding(pad).fillMaxSize(), skeleton = Skeleton.User) { list ->
            val q = query.trim().removePrefix("@")
            val inv = remember(pending.data, q) {
                val all = pending.data.orEmpty()
                if (q.isEmpty()) all else all.filter { i ->
                    i.invitee?.login?.contains(q, ignoreCase = true) == true ||
                        i.permissions.contains(q, ignoreCase = true) ||
                        permZh(i.permissions).contains(q, ignoreCase = true)
                }
            }
            val filtered = remember(list, q) {
                if (q.isEmpty()) list else list.filter { u ->
                    userMatchesQuery(u, q) ||
                        u.roleName?.contains(q, ignoreCase = true) == true ||
                        permZh(u.roleName ?: "").contains(q, ignoreCase = true)
                }
            }
            Column(Modifier.fillMaxSize()) {
                CompactSearchField(
                    query, { query = it }, tr("搜索用户名或角色"),
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    onSearch = { focus.clearFocus() },
                ) {
                    if (query.isNotEmpty()) FieldAction(R.drawable.oc_x, tr("清空搜索")) { query = "" }
                }
                HDivider()
                ScrollbarLazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    if (inv.isNotEmpty()) {
                        item { SectionTitle(tr("待接受的邀请")) }
                        boxedItems(inv) { i ->
                            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (i.invitee != null) Avatar(i.invitee.avatarUrl, 32.dp) else Oc(R.drawable.oc_mail, g.fgMuted)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(i.invitee?.login ?: tr("邮箱邀请"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = g.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(trf("权限：{0}（{1}）", permZh(i.permissions), if (i.expired) tr("已过期") else relTime(i.createdAt)), fontSize = 12.sp, color = if (i.expired) g.attention else g.fgMuted)
                                }
                                GhButton(tr("撤销邀请"), danger = true) { cancelingInvite = i }
                            }
                        }
                    }
                    if (filtered.isNotEmpty()) {
                        item { SectionTitle(trf("拥有访问权限的人 ({0})", filtered.size)) }
                        boxedItems(filtered) { u ->
                            Row(
                                Modifier.fillMaxWidth().clickable { nav.push(Screen.Profile(u.login)) }.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Avatar(u.avatarUrl, 36.dp)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(u.login, fontWeight = FontWeight.SemiBold, color = g.fg, fontSize = 15.sp)
                                    Text(permZh(u.roleName ?: ""), fontSize = 12.sp, color = g.fgMuted)
                                }
                                if (!u.login.equals(owner, true)) OcButton(R.drawable.oc_trash, { removing = u.login }, g.danger)
                            }
                        }
                    }
                    if (inv.isEmpty() && filtered.isEmpty()) {
                        item {
                            EmptyState(
                                if (q.isNotEmpty()) tr("无匹配结果") else tr("暂无协作者"),
                                R.drawable.oc_people,
                                Modifier.fillParentMaxSize(),
                            )
                        }
                    }
                }
            }
        }
    }
    if (adding) InviteCollaboratorDialog(
        owner,
        name,
        { adding = false },
        ::reload,
        isOrganization = repo.data?.owner?.type.equals("Organization", true),
    )
    removing?.let { u ->
        GhDialog(tr("移除协作者"), { removing = null }, confirm = tr("移除"), danger = true, onConfirm = {
            removing = null
            entry.act({ ctx.toast(it) }, ::reload) { GitHub.removeCollaborator(owner, name, u) }
        }) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(trf("确定将 {0} 从 {1}/{2} 移除吗？", u, owner, name), color = g.fg)
                Text(tr("移除后对方将立即失去此仓库的访问权限。"), color = g.fgMuted, fontSize = 13.sp)
            }
        }
    }
    cancelingInvite?.let { inv ->
        val target = inv.invitee?.login ?: tr("该邮箱地址")
        GhDialog(tr("撤销邀请？"), { cancelingInvite = null }, confirm = tr("撤销邀请"), danger = true, onConfirm = {
            cancelingInvite = null
            entry.act({ ctx.toast(it) }, ::reload) { GitHub.cancelInvite(owner, name, inv.id) }
        }) { Text(trf("撤销后，发给 {0} 的邀请会立即失效。如需协作，请重新发送邀请。", target), color = g.fg) }
    }
}
