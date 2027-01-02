package com.mobilegh.ui.screens

import com.mobilegh.ui.components.GhSpinner
import com.mobilegh.ui.components.GhPullToRefreshBox
import com.mobilegh.ui.components.ScrollbarLazyColumn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.BrowseCache
import com.mobilegh.data.ContributionDates
import com.mobilegh.data.ContributionRange
import com.mobilegh.data.ContributionRecord
import com.mobilegh.data.ContributionSnapshot
import com.mobilegh.data.ContributionSource
import com.mobilegh.data.ContributionStats
import com.mobilegh.data.covers
import com.mobilegh.data.previewRows
import com.mobilegh.data.loadContributorRanking
import com.mobilegh.data.rankingSlot
import com.mobilegh.data.canReadPublicGraph
import com.mobilegh.data.asPartialRanking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import com.mobilegh.data.ImageFetch
import com.mobilegh.data.ContributionStatus
import com.mobilegh.data.ContributionSummary
import com.mobilegh.data.ContributorContribution
import com.mobilegh.data.ContributorListState
import com.mobilegh.data.ContributorPager
import com.mobilegh.data.ContributorScanPhase
import com.mobilegh.data.PersonActivity
import com.mobilegh.data.PersonHistory
import com.mobilegh.data.commitAuthorKey
import com.mobilegh.data.aggregateContributions
import com.mobilegh.data.contributorMatches
import com.mobilegh.data.normalizeContributorQuery
import com.mobilegh.data.validateContributionDates
import com.mobilegh.data.withPreviewTotals
import com.mobilegh.nav.Loader
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Screen
import com.mobilegh.nav.friendly
import com.mobilegh.data.repoGroup
import com.mobilegh.nav.rememberBrowseLoader
import com.mobilegh.nav.retain
import com.mobilegh.ui.components.Avatar
import com.mobilegh.ui.components.Card
import com.mobilegh.ui.components.ErrorState
import com.mobilegh.ui.components.GhButton
import com.mobilegh.ui.components.HDivider
import com.mobilegh.ui.components.Loading
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.SectionActionChip
import com.mobilegh.ui.components.Skeleton
import com.mobilegh.ui.theme.Gh
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf

@Composable
internal fun rememberContributorPreview(owner: String, name: String): Loader<ContributionSnapshot> {
    val entry = LocalEntry.current
    val nav = LocalNav.current
    return remember(entry, owner, name) {
        val parent = if (entry.screen is Screen.Contributors) nav.stack.lastOrNull {
            it.generation == entry.generation && it.screen == Screen.Repo(owner, name)
        } else null
        val host = parent ?: entry
        val key = "contributor-preview"
        @Suppress("UNCHECKED_CAST")
        host.bag.getOrPut(key) {
            Loader(host.scope) { force -> ContributionStats.currentPreview(owner, name, force) }
                .cached(BrowseCache.slot<ContributionSnapshot>(repoGroup(owner, name), "$key-v2"))
        } as Loader<ContributionSnapshot>
    }
}

private class ContributorPages {
    private var first: ContributionSnapshot? = null
    private var retained: ContributorPager? = null

    fun forSnapshot(current: ContributionSnapshot?, entry: com.mobilegh.nav.Entry, owner: String, name: String): ContributorPager {
        if (first == current) retained?.let { return it }
        first = current
        val known = current?.records.orEmpty().mapNotNullTo(HashSet()) { it.author?.commitAuthorKey() }
        return ContributorPager(
            entry.scope,
            ContributorListState(records = current?.records.orEmpty(), nextPage = current?.nextPage, mergeByLogin = current?.commitPaged == true),
            fetchPage = { page ->
                if (current?.commitPaged == true) {
                    ContributionStats.commitAuthorPage(owner, name, page, known = known, commitRef = current.commitRef).also { result ->
                        result.records.mapNotNullTo(known) { it.author?.commitAuthorKey() }
                    }
                } else ContributionStats.contributorPage(owner, name, page)
            },
        ).also { retained = it }
    }
}

@Composable
fun ContributorsScreen(owner: String, name: String) {
    val g = Gh.c
    val preview = rememberContributorPreview(owner, name)
    val entry = LocalEntry.current
    val loader = rememberBrowseLoader("contribution-list-v2", repoGroup(owner, name)) { force ->
        ContributionStats.firstPage(owner, name, force)
    }
    val current = loader.data
    val largeList = current != null && !current.weeklyEligible
    val ranking = retain("contribution-ranking") { host ->
        Loader(host.scope) { force -> loadContributorRanking(owner, name, force) }
            .cached(rankingSlot(owner, name))
    }
    val branch = rememberBrowseLoader("branch-commit-count", repoGroup(owner, name), deferred = true) {
        ContributionStats.branchCommitCount(owner, name, it)
    }
    val allowRanking = current != null && !current.rateLimited &&
        (current.oversized || current.status == ContributionStatus.Ready && current.records.isNotEmpty())
    val network = androidx.compose.ui.platform.LocalContext.current.getSystemService(android.net.ConnectivityManager::class.java)
    val earlyGraph = remember(owner, name) {
        val repo = repoSlot(owner, name)?.peek()?.data
        repo?.visibility == "public" && !repo.isPrivate && canReadPublicGraph(owner, name) &&
            network?.isActiveNetworkMetered == false
    }
    var requestedRanking by retain("contributors-requested") { mutableStateOf(false) }
    LaunchedEffect(current, ranking, requestedRanking) {
        if (!allowRanking && current != null) return@LaunchedEffect
        // 大响应仅在非计费网络自动读，用户仍可显式拉取。缓存不受网络类型限制。
        val auto = if (current == null) earlyGraph else current.weeklyEligible || network?.isActiveNetworkMetered == false
        if (auto || allowRanking && requestedRanking) ranking.startIfNeeded()
        else if (!ranking.started) {
            val slot = rankingSlot(owner, name)
            val cached = slot?.peek() ?: slot?.takeIf { it.mayHaveSnapshot() }?.read()
            if (cached != null && slot != null && !slot.stale(cached) && !ranking.started &&
                (current != null || cached.data.fromWebGraph)) ranking.accept(cached.data, persist = false)
        }
        if (current?.oversized == true) branch.startIfNeeded()
    }
    val canShowGraph = allowRanking || current == null && loader.httpErrorCode !in setOf(401, 403, 404, 410)
    val ranked = remember(ranking.data, canShowGraph, largeList) {
        val data = ranking.data
        when {
            data == null || !canShowGraph -> null
            largeList -> data.asPartialRanking()
            else -> data
        }
    }
    // 直接从详情列表回填父页，不再为同一个仓库额外请求 per_page=3。
    val rankingPreview = ranked.takeIf { current?.oversized == true }
    LaunchedEffect(current, rankingPreview, loader.successVersion) {
        val baseline = current ?: return@LaunchedEffect
        val top = rankingPreview ?: baseline
        if (top.status == ContributionStatus.Empty) {
            preview.accept(top.previewRows())
            return@LaunchedEffect
        }
        if (top.status != ContributionStatus.Ready || top.records.isEmpty()) return@LaunchedEffect
        val rows = top.previewRows()
        if (preview.data != rows) preview.accept(rows)
        val checked = ContributionStats.checkedTotals(owner, name, rows)
        if (preview.data == rows && checked != rows && !preview.loading && !preview.silentRefreshing) preview.accept(checked)
    }
    val weekRefresh = retain("week-refresh") { mutableIntStateOf(0) }
    fun refresh(fromPull: Boolean = false) {
        BrowseCache.expire(repoGroup(owner, name, "contributor-weeks"))
        weekRefresh.intValue++
        if ((allowRanking || earlyGraph && current == null) && ranking.started && !ranking.loading && !ranking.silentRefreshing) ranking.refresh()
        if (branch.started) branch.refresh()
        loader.refresh(fromPull)
    }
    var selected by rememberSaveable(owner, name) { mutableIntStateOf(0) }
    val today = Instant.now().atOffset(ZoneOffset.UTC).toLocalDate()
    var startDate by rememberSaveable(owner, name) { mutableStateOf(today.minusDays(29).toString()) }
    var endDate by rememberSaveable(owner, name) { mutableStateOf(today.toString()) }
    var query by rememberSaveable(owner, name) { mutableStateOf("") }
    // 搜索不到已加载的人时，只有用户点按才去仓库里查这个登录名，避免每敲一个字就发一次请求
    var lookup by rememberSaveable(owner, name) { mutableStateOf<String?>(null) }
    val dates = remember(startDate, endDate, today) { validateContributionDates(startDate, endDate, today) }
    val needle = normalizeContributorQuery(query)
    // 周榜和作者列表的统计范围不同。始终保留两份数据，匿名作者也可以从列表找到。
    val listHasOthers = remember(current, ranked) {
        current != null && ranked != null && !ranked.covers(current)
    }
    val rankedAuthors = remember(ranked) {
        ranked?.records.orEmpty().filter { !it.author?.login.isNullOrBlank() }.associateBy { it.author!!.login.lowercase(Locale.ROOT) }
    }
    var choice by rememberSaveable(owner, name) { mutableStateOf<Boolean?>(null) }
    val listState = rememberEntryLazyListState("contributors-list")
    val rankState = rememberEntryLazyListState("contributors-ranking")
    LaunchedEffect(ranked, largeList) {
        if (ranked != null && choice == null) {
            choice = (ranked.fromWebGraph || !largeList || current.records.isEmpty()) && needle.isEmpty() && !listState.canScrollBackward
        }
    }
    val useRanking = ranked != null && choice == true
    val activeList = if (useRanking) rankState else listState
    val commitPaged = (current ?: preview.data)?.commitPaged == true && !useRanking
    // 同一份首页保留已翻过的页数，打开用户主页再返回不从头扫描。
    val retained = retain("contributors-pager") { ContributorPages() }
    val pager = remember(current, owner, name) {
        retained.forSnapshot(current, entry, owner, name)
    }
    DisposableEffect(pager) { onDispose { pager.close() } }
    val pagingState by pager.state.collectAsState()
    LaunchedEffect(pager, needle, useRanking, lookup) {
        pager.setQuery("")
        if (!useRanking && !commitPaged && needle.isNotBlank() && lookup == null && current?.rateLimited != true) {
            delay(350)
            pager.setQuery(needle)
        }
    }
    LaunchedEffect(pager, useRanking, needle) {
        if (useRanking || needle.isNotEmpty() || current?.rateLimited == true) return@LaunchedEffect
        snapshotFlow {
            val info = listState.layoutInfo
            val remaining = info.totalItemsCount - (info.visibleItemsInfo.lastOrNull()?.index ?: 0)
            listState.canScrollBackward && remaining in 1..LOAD_AHEAD_ITEMS
        }.collect { if (it) pager.loadNext() }
    }
    val pagedList = remember(current, pagingState.records, pagingState.nextPage) {
        current?.copy(records = pagingState.records, truncated = pagingState.nextPage != null, nextPage = pagingState.nextPage)
    }
    // 常规仓库在进入贡献者页时等待完整周统计/代码行数就绪，不先闪出只有 3 条 bare 数据的简陋预览列表。
    val awaitingInitialRanking = ranked == null && current != null && !current.oversized && current.weeklyEligible &&
        !current.rateLimited && (!ranking.started || ranking.loading) && ranking.error == null
    val baseSnapshot = when {
        useRanking -> ranked
        awaitingInitialRanking -> null
        pagedList != null -> pagedList
        !loader.loading && loader.error == null -> preview.data
        else -> null
    }
    val stale = !useRanking && (loader.error != null || loader.silentErrorMessage != null)
    val range = if (baseSnapshot?.source == ContributionSource.ContributorList) ContributionRange.All
        else ContributionRange.entries.getOrElse(selected) { ContributionRange.All }
    val totals = if (!useRanking && current?.status == ContributionStatus.Ready && !current.oversized) preview.data else null
    val snapshot = remember(baseSnapshot, totals) { baseSnapshot?.withPreviewTotals(totals) }
    LaunchedEffect(snapshot) {
        val avatars = snapshot?.records.orEmpty().asSequence().mapNotNull { it.author?.avatarUrl?.takeIf(String::isNotBlank) }
            .distinct().take(8).toList()
        ImageFetch.prefetchAvatars(avatars, maxCount = 8)
    }
    val requestedDates = dates.dates.takeIf { range == ContributionRange.Custom }
    var summaryState by remember(range, requestedDates, today, useRanking, commitPaged, snapshot?.source) {
        mutableStateOf<ContributionSummary?>(null)
    }
    LaunchedEffect(snapshot, range, requestedDates, today, useRanking, commitPaged) {
        if (snapshot == null || (range == ContributionRange.Custom && requestedDates == null)) return@LaunchedEffect
        summaryState = withContext(Dispatchers.Default) {
            aggregateContributions(snapshot, range, requestedDates, today.atStartOfDay(ZoneOffset.UTC).toInstant(), keepOrder = snapshot.commitPaged)
        }
    }
    val summary = summaryState
    val visible = remember(summary, needle) {
        summary?.contributors?.withIndex()?.filter { contributorMatches(it.value.author, needle) }.orEmpty()
    }

    Page(tr("贡献者"), subtitle = "$owner/$name", actions = {
        IconButton(
            onClick = { refresh() }, enabled = !loader.loading && !loader.silentRefreshing,
            modifier = Modifier.semantics { contentDescription = tr("刷新贡献统计") },
        ) {
            if (loader.silentRefreshing || ranking.silentRefreshing) {
                GhSpinner(Modifier.size(18.dp), strokeWidth = 2.dp, color = g.accent)
            } else Oc(R.drawable.oc_sync, g.fgMuted, 20.dp)
        }
    }) { pad ->
        when {
            snapshot == null && loader.error != null -> ErrorState(loader.error!!, Modifier.padding(pad).fillMaxSize()) { refresh() }
            snapshot == null -> ContributorLoadingSkeleton(Modifier.padding(pad).fillMaxSize())
            else -> Column(Modifier.padding(pad).fillMaxSize()) {
                if (ranked != null && current != null) ContributorTabs(useRanking, current.commitPaged) {
                    choice = it
                    lookup = null
                }
                if (ranked != null && (ranking.error != null || ranking.silentErrorMessage != null)) {
                    RankingRetry(tr("暂时显示上次的周榜"), Modifier.padding(horizontal = 16.dp)) { ranking.refresh() }
                }
                GhPullToRefreshBox(
                    isRefreshing = loader.refreshing, onRefresh = { refresh(fromPull = true) },
                    modifier = Modifier.fillMaxSize(),
                ) {
                    ScrollbarLazyColumn(Modifier.fillMaxSize(), state = activeList) {
                        if (allowRanking && (current.oversized || ranked == null)) item {
                            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) status@{
                                if (current.oversized) {
                                    branch.data?.let { Text(trf("默认分支共 {0} 次提交", contributionCount(it)), color = g.fg,
                                        fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
                                }
                                if (ranked != null) return@status
                                if (!ranking.started && largeList) {
                                    SectionActionChip(tr("加载贡献排名和周趋势")) { requestedRanking = true }
                                } else if (!ranking.started || ranking.loading || ranking.silentRefreshing) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        GhSpinner(Modifier.size(14.dp), strokeWidth = 2.dp, color = g.accent)
                                        Text(tr("正在加载贡献排名…"), color = g.fgMuted, fontSize = 12.sp)
                                    }
                                } else if (ranking.error != null || ranking.silentErrorMessage != null) {
                                    RankingRetry(ranking.error ?: ranking.silentErrorMessage.orEmpty()) { ranking.refresh() }
                                }
                            }
                        }
                        // 日期编辑时只更新下方统计，保留输入焦点和软键盘。
                        if (snapshot.source == ContributionSource.Statistics) item(key = "contribution-range") {
                            ContributionRangeFilter(
                                range, startDate, endDate, today, dates.error,
                                onSelect = { selected = it.ordinal },
                                onStartChange = { startDate = it },
                                onEndChange = { endDate = it },
                            )
                        }
                        if (stale || (!useRanking && current?.message != null)) item {
                            ContributionNotice(
                                buildList {
                                    if (stale) add(trf("暂时显示上次的统计结果。{0}", loader.error ?: loader.silentErrorMessage ?: current?.message.orEmpty()))
                                    else current?.message?.let { add(it) }
                                }.joinToString("\n"), loader.loading,
                            ) { refresh() }
                        }
                        if (range == ContributionRange.Custom && dates.error != null) {
                            item { ContributionEmpty(tr("请检查日期范围"), tr("请输入有效日期。结束日期不能晚于今天（UTC）。")) }
                            return@ScrollbarLazyColumn
                        }
                        if (summary == null) {
                            item { Loading(Modifier.fillMaxWidth().height(200.dp), Skeleton.Feed) }
                            return@ScrollbarLazyColumn
                        }
                        // 大仓库的列表模式直接从排名开始，不展示统计汇总卡片
                        if (snapshot.source == ContributionSource.Statistics) item { ContributionOverview(summary, range, snapshot) }
                        when {
                            snapshot.records.isEmpty() -> {
                                item {
                                    ContributionEmpty(
                                        when (snapshot.status) {
                                            ContributionStatus.Pending -> tr("GitHub 还在统计每周数据")
                                            ContributionStatus.Empty -> tr("GitHub 未返回贡献统计")
                                            else -> tr("暂无可用的贡献者数据")
                                        },
                                        if (snapshot.status == ContributionStatus.Empty) tr("仓库可能是空的，也可能还没有统计结果。请稍后刷新。")
                                        else tr("请稍后刷新。"), loader.loading,
                                    ) { refresh() }
                                }
                                // The list is unavailable (too large, timed out), but an exact login can still be looked up in the repository.
                                if (snapshot.source == ContributionSource.ContributorList && snapshot.status != ContributionStatus.Empty) {
                                    contributorSearchField(query) { query = it; lookup = null }
                                    exactLoginLookup(owner, name, needle, lookup, showButton = true) { lookup = it }
                                    if (pagingState.nextPage != null) item {
                                        ContributorLoadMore(pagingState, onLoad = { pager.loadNext() }, onRetry = { pager.resume() })
                                    }
                                }
                            }
                            summary.rangeUnavailable -> item {
                                ContributionEmpty(
                                    tr("所选日期没有每周统计"),
                                    if (snapshot.source == ContributionSource.ContributorList)
                                        tr("目前只有累计提交数。请选择「全部提交」，或稍后再查看每周统计。")
                                    else tr("请换一个有数据的日期范围，或选择「全部提交」查看累计提交数。"),
                                )
                            }
                            summary.contributors.isEmpty() -> item {
                                ContributionEmpty(tr("该范围内没有贡献"), tr("这些周里没有提交，也没有增删代码。"))
                            }
                            else -> {
                                contributorSearchField(query) { query = it; lookup = null }
                                if (needle.isNotEmpty() && !commitPaged && !useRanking && lookup == null) item {
                                    ContributorScanStatus(pagingState, visible.size,
                                        onStop = { pager.stopScan() }, onResume = { pager.resume() })
                                }
                                item {
                                    Text(
                                        if (commitPaged) tr("近期提交（已加载）")
                                        else trf("{0}（{1} 位贡献者）", when {
                                            useRanking && range == ContributionRange.All -> tr("提交排名")
                                            range == ContributionRange.All -> tr("累计提交排名")
                                            else -> tr("提交排名（按整周统计）")
                                        }, visible.size),
                                        Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                        color = g.fgMuted, fontSize = 12.sp,
                                    )
                                }
                                if (visible.isEmpty()) {
                                    if (useRanking && listHasOthers && needle.isNotBlank()) item {
                                        Box(Modifier.padding(horizontal = 16.dp)) {
                                            SectionActionChip(tr("在贡献者列表中查找")) { choice = false; lookup = null }
                                        }
                                    }
                                    item {
                                        ContributionEmpty(tr("已加载的贡献者中没有匹配项"),
                                            if (pagingState.scanPhase == ContributorScanPhase.Scanning) tr("还在查找其他贡献者，找到后会显示在这里。")
                                            else if (commitPaged) tr("向下滚动可加载更早的提交。也可以输入完整的 GitHub 用户名，在整个仓库中查找。")
                                            else tr("输入完整的 GitHub 用户名，可在整个仓库中查找。"))
                                    }
                                }
                                exactLoginLookup(owner, name, needle, lookup, showButton = commitPaged || snapshot.partialRanking || visible.isEmpty()) { lookup = it }
                                items(visible, key = { "${snapshot.source}:${it.value.key}" }) { (index, contributor) ->
                                    val author = contributor.author?.login?.takeIf { it.isNotBlank() }
                                    val nav = LocalNav.current
                                    ContributorRow(
                                        index + 1, contributor, range, snapshot.truncated,
                                        owner = owner, name = name,
                                        weeklyRecord = if (!useRanking) rankedAuthors[author?.lowercase(Locale.ROOT)]?.takeIf {
                                            val id = contributor.author?.id ?: 0L
                                            id == 0L || it.author?.id == 0L || it.author?.id == id
                                        } else null,
                                        onExpand = { choice = useRanking },
                                        onViewCommits = if (author != null && (range != ContributionRange.Custom || dates.error == null)) ({
                                            val requested = summary.includedDates.takeIf { summary.requestedDates != null }
                                            nav.push(Screen.Commits(owner, name, null, author = author,
                                                since = requested?.start?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toString(),
                                                until = requested?.end?.plusDays(1)?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.minusSeconds(1)?.toString()))
                                        }) else null,
                                    )
                                }
                                if (!useRanking && (needle.isEmpty() || commitPaged) && pagingState.nextPage != null) item {
                                    ContributorLoadMore(pagingState, onLoad = { pager.loadNext() }, onRetry = { pager.resume() })
                                }
                            }
                        }
                        item { Spacer(Modifier.height(16.dp)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun RankingRetry(message: String, modifier: Modifier = Modifier, retry: () -> Unit) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(message, Modifier.weight(1f), color = Gh.c.fgMuted, fontSize = 12.sp)
        SectionActionChip(tr("刷新统计"), onClick = retry)
    }
}

@Composable
private fun ContributorTabs(ranked: Boolean, recent: Boolean, onSelect: (Boolean) -> Unit) {
    val g = Gh.c
    Row(Modifier.fillMaxWidth().selectableGroup()) {
        for (ranking in listOf(true, false)) {
            val selected = ranked == ranking
            val color = if (selected) g.accent else g.fgMuted
            Column(Modifier.weight(1f).selectable(selected, role = Role.Tab) { onSelect(ranking) }) {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 6.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically) {
                    Oc(if (ranking) R.drawable.oc_graph else R.drawable.oc_people, color, 16.dp)
                    Text(when {
                        ranking -> tr("贡献排名")
                        recent -> tr("最近活跃")
                        else -> tr("贡献者列表")
                    }, fontSize = 14.sp, color = color, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
                }
                Spacer(Modifier.fillMaxWidth().height(2.dp).background(if (selected) color else g.borderMuted))
            }
        }
    }
}

@Composable
private fun ContributionNotice(message: String, loading: Boolean, retry: () -> Unit) {
    val g = Gh.c
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).clip(RoundedCornerShape(6.dp))
        .background(g.attentionSubtle).padding(12.dp)) {
        Text(message, color = g.fg, fontSize = 12.sp)
        SectionActionChip(if (loading) tr("正在重试…") else tr("刷新统计"), enabled = !loading, onClick = retry)
    }
}

@Composable
private fun ContributorLoadingSkeleton(modifier: Modifier = Modifier) {
    val g = Gh.c
    Column(
        modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 顶部 2×2 指标骨架（提交数、贡献者、新增代码、删除代码）
        repeat(2) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                repeat(2) {
                    Column(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .border(1.dp, g.borderMuted, RoundedCornerShape(8.dp))
                            .background(g.canvas)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(Modifier.fillMaxWidth(0.55f).height(12.dp).clip(RoundedCornerShape(4.dp)).background(g.canvasSubtle))
                        Box(Modifier.fillMaxWidth(0.75f).height(24.dp).clip(RoundedCornerShape(4.dp)).background(g.neutralMuted))
                    }
                }
            }
        }
        // 周趋势图骨架
        Box(
            Modifier
                .fillMaxWidth()
                .height(92.dp)
                .clip(RoundedCornerShape(8.dp))
                .border(1.dp, g.borderMuted, RoundedCornerShape(8.dp))
                .background(g.canvasSubtle),
        )
        Row(
            Modifier.fillMaxWidth().padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GhSpinner(Modifier.size(14.dp), strokeWidth = 2.dp, color = g.accent)
            Text(tr("正在加载贡献统计与代码行数…"), color = g.fgMuted, fontSize = 12.sp)
        }
        // 贡献者行骨架
        Loading(Modifier.fillMaxWidth().weight(1f), Skeleton.Feed)
    }
}

@Composable
private fun ContributionOverview(summary: ContributionSummary, range: ContributionRange, snapshot: ContributionSnapshot) {
    val g = Gh.c
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (range == ContributionRange.Custom) {
            summary.requestedDates?.let { MutedText(trf("所选日期：{0}（UTC）", dateLabel(it))) }
        }
        if (summary.rangeUnavailable) return@Column
        val all = range == ContributionRange.All
        val peak = remember(summary.weekly) {
            if (summary.weekly.any { it.commits == null }) null else summary.weekly.maxOfOrNull { it.commits!! }
        }
        // 2×2 卡片大屏突出展示提交数、贡献者数与代码增删行数
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OverviewStatCard(
                label = if (all) tr("累计提交（不含合并）") else tr("整周提交"),
                value = summary.commits?.let(::contributionCount) ?: "—",
                color = g.accent,
                subtitle = peak?.let { trf("单周最高 {0}", contributionCount(it)) },
                modifier = Modifier.weight(1f),
            )
            OverviewStatCard(
                label = if (snapshot.partialRanking) tr("上榜作者") else tr("贡献者"),
                value = contributionCount(summary.contributors.size.toLong()),
                color = g.fg,
                subtitle = if (summary.weekly.isNotEmpty()) trf("统计 {0} 周", summary.weekly.size) else null,
                modifier = Modifier.weight(1f),
            )
        }
        if (summary.additions != null || summary.deletions != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OverviewStatCard(
                    label = tr("新增代码行"),
                    value = summary.additions?.let { "+${contributionCount(it)}" } ?: "—",
                    color = g.success,
                    modifier = Modifier.weight(1f),
                )
                OverviewStatCard(
                    label = tr("删除代码行"),
                    value = summary.deletions?.let { "-${contributionCount(it)}" } ?: "—",
                    color = g.danger,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        if (summary.weekly.isNotEmpty()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .border(1.dp, g.border, RoundedCornerShape(8.dp))
                    .background(g.canvas)
                    .padding(horizontal = 10.dp, vertical = 10.dp),
            ) {
                WeeklyContributionGraph(summary.weekly, height = 84.dp, initiallySelected = false)
            }
        }
        if (snapshot.partialRanking) {
            MutedText(tr("仅汇总榜内作者，累计提交数按 GitHub 贡献图计算。"))
        } else if (all && !summary.linesCoverAllCommits) {
            MutedText(tr("周趋势和行数仅统计有记录的周。"))
        }
        if (snapshot.historyTrimmed) MutedText(tr("周趋势只保留最近的记录，累计数包含全部历史。"))
        if (!all && (summary.boundaryWeeksIncluded || summary.partialCoverage)) {
            summary.includedDates?.let { MutedText(trf("实际统计的整周：{0}（UTC）", dateLabel(it))) }
        }
        HDivider()
    }
}

@Composable
private fun OverviewStatCard(
    label: String,
    value: String,
    color: Color,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
) {
    val g = Gh.c
    Column(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .border(1.dp, g.border, RoundedCornerShape(8.dp))
            .background(g.canvas)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(label, color = g.fgMuted, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(value, color = color, fontSize = 21.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (!subtitle.isNullOrBlank()) {
            Text(subtitle, color = g.fgMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun ChangeCounts(additions: Long?, deletions: Long?, activeWeeks: Long? = null) {
    if (additions == null && deletions == null && activeWeeks == null) return
    val g = Gh.c
    FlowRow(
        Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        additions?.let { MutedText(trf("新增 {0} 行", contributionCount(it)), g.success) }
        deletions?.let { MutedText(trf("删除 {0} 行", contributionCount(it)), g.danger) }
        activeWeeks?.let { MutedText(trf("活跃 {0} 周", it)) }
    }
}

@Composable
private fun ContributorRow(
    rank: Int,
    contributor: ContributorContribution,
    range: ContributionRange,
    truncated: Boolean,
    owner: String,
    name: String,
    weeklyRecord: ContributionRecord?,
    onExpand: () -> Unit,
    onViewCommits: (() -> Unit)? = null,
) {
    val g = Gh.c
    val nav = LocalNav.current
    val author = contributor.author
    val login = author?.login.orEmpty()
    val displayName = login.ifBlank { author?.name?.takeIf { it.isNotBlank() } ?: tr("未关联账号的贡献者") }
    var expanded by rememberSaveable(owner, name, contributor.key) { mutableStateOf(false) }
    val share = contributor.share
    val percentage = share?.let { String.format(Locale.getDefault(), "%.1f%%", it * 100) }
    val count = contributor.commits?.let(::contributionCount) ?: "—"
    val linkedWeekly = remember(weeklyRecord) {
        weeklyRecord?.let { aggregateContributions(ContributionSnapshot(listOf(it)), ContributionRange.All).contributors.singleOrNull() }
    }
    val rowAdditions = contributor.additions ?: linkedWeekly?.additions
    val rowDeletions = contributor.deletions ?: linkedWeekly?.deletions
    val stacked = LocalConfiguration.current.screenWidthDp / LocalDensity.current.fontScale < 315 || count.length > 9
    val expandable = contributor.weekly.isNotEmpty() || weeklyRecord != null || login.isNotBlank()
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("#$rank", color = if (rank <= 3) g.accent else g.fgMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Row(
                Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(6.dp))
                    .clickable(enabled = login.isNotBlank(), onClickLabel = tr("查看个人主页")) { nav.push(Screen.Profile(login)) },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (!author?.avatarUrl.isNullOrBlank()) {
                    Avatar(author.avatarUrl, 34.dp, square = author.type == "Organization")
                } else {
                    Box(Modifier.size(34.dp).clip(RoundedCornerShape(50)).background(g.canvasSubtle), contentAlignment = Alignment.Center) {
                        Oc(R.drawable.oc_people, g.fgMuted, 18.dp)
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(displayName, color = g.fg, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = if (login.isNotBlank()) 1 else 2, overflow = TextOverflow.Ellipsis)
                    if (stacked) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(count, color = g.fg, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        if (percentage != null) Text(percentage, color = g.fgMuted, fontSize = 12.sp)
                    }
                    if (rowAdditions != null || rowDeletions != null) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            rowAdditions?.let {
                                Text("+${contributionCount(it)}", color = g.success, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            }
                            rowDeletions?.let {
                                Text("-${contributionCount(it)}", color = g.danger, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                    if (share != null) Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50)).background(g.borderMuted)) {
                        if (share > 0) Box(Modifier.fillMaxWidth(share.toFloat().coerceIn(0f, 1f)).height(4.dp).background(g.success))
                    }
                }
            }
            if (!stacked) Column(horizontalAlignment = Alignment.End) {
                Text(count, color = g.fg, fontSize = 17.sp,
                    fontWeight = FontWeight.Bold)
                Text(
                    if (percentage != null) "${tr("提交")} · $percentage" else tr("次提交"),
                    color = g.fgMuted,
                    fontSize = 11.sp,
                )
            }
            if (expandable) IconButton(onClick = {
                if (!expanded) onExpand()
                expanded = !expanded
            }) {
                Oc(if (expanded) R.drawable.oc_chevron_down else R.drawable.oc_graph,
                    if (expanded) g.accent else g.fgMuted, 18.dp,
                    contentDescription = if (expanded) tr("收起每周趋势") else trf("查看 {0} 的每周趋势", displayName))
            }
        }
        if (expanded) {
            Column(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (truncated && percentage != null) MutedText(trf("占已加载提交的 {0}", percentage))
                val trend = if (weeklyRecord == null) contributor else remember(weeklyRecord) {
                    aggregateContributions(ContributionSnapshot(listOf(weeklyRecord)), ContributionRange.All).contributors.single()
                }
                if (trend.weekly.any { it.commits != null }) {
                    if (weeklyRecord != null) {
                        MutedText(trf("周榜提交 {0} 次，不含合并提交", trend.commits?.let(::contributionCount) ?: "—"))
                    }
                    WeeklyContributionGraph(trend.weekly, height = 62.dp)
                    ChangeCounts(trend.additions, trend.deletions, trend.activeWeeks?.toLong())
                    if (range == ContributionRange.All && !trend.linesCoverAllCommits) {
                        MutedText(tr("周趋势和行数仅统计有记录的周。"))
                    }
                } else if (login.isNotBlank() && range == ContributionRange.All) {
                    PersonActivitySection(owner, name, login)
                } else {
                    MutedText(tr("暂无每周趋势数据"))
                }
                if (onViewCommits != null) {
                    ContributionAction(tr("查看提交记录"), R.drawable.oc_git_commit, R.drawable.oc_chevron_right, onViewCommits)
                }
            }
        }
        HDivider()
    }
}

@Composable
private fun ContributionAction(label: String, icon: Int, trailing: Int? = null, onClick: () -> Unit) {
    val palette = Gh.c
    val shape = RoundedCornerShape(6.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(palette.btnBg).border(1.dp, palette.border, shape)
            .clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Oc(icon, palette.accent, 16.dp)
        Text(label, Modifier.weight(1f), color = palette.fg, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
        if (trailing != null) Oc(trailing, palette.fgMuted, 14.dp)
    }
}

/** 只有展开时才会组合这个函数，所以周趋势请求只为被展开的人发出。默认只加载最近 3 周，往回翻时才往回加载。 */
@Composable
private fun PersonActivitySection(owner: String, name: String, login: String) {
    var weeksCount by rememberSaveable(owner, name, login) { mutableIntStateOf(3) }
    var activity by remember(owner, name, login) { mutableStateOf<PersonActivity?>(null) }
    var loading by remember(owner, name, login) { mutableStateOf(true) }
    var error by remember(owner, name, login) { mutableStateOf<String?>(null) }
    var attempt by remember(owner, name, login) { mutableIntStateOf(0) }
    val weekRefresh = retain("week-refresh") { mutableIntStateOf(0) }
    val today = Instant.now().atOffset(ZoneOffset.UTC).toLocalDate()
    val currentWeek = ContributionStats.weekStart(today)
    val slot = remember(owner, name, login, currentWeek) {
        BrowseCache.slot<List<Long?>>(repoGroup(owner, name, "contributor-weeks"), "$currentWeek:${login.lowercase(Locale.ROOT)}")
    }
    val history = remember(slot, owner, name, login, weekRefresh.intValue) { PersonHistory() }
    LaunchedEffect(history, attempt, weeksCount) {
        loading = true
        error = null
        try {
            val version = slot?.version()
            var force = attempt > 0
            var previous: List<Long?>? = null
            if (history.loadedWeeks == 0 && slot != null && slot.mayHaveSnapshot()) {
                val cached = slot.peek() ?: slot.read()
                if (cached != null && cached.data.size in 1..52 && slot.version() == version) {
                    force = force || slot.stale(cached)
                    if (force) previous = cached.data
                    activity = (if (force) PersonHistory() else history).restore(currentWeek, cached.data)
                }
            }
            // 刷新只重新获取最近窗口。已缓存的历史周和新请求按日期合并。
            val requested = if (previous != null && previous.size >= weeksCount) minOf(3, weeksCount) else weeksCount
            while (history.loadedWeeks < requested) {
                val result = ContributionStats.personActivityMore(
                    owner, name, login, history,
                    addWeeks = minOf(3, requested - history.loadedWeeks), force = force,
                    onProgress = { if (previous == null) activity = it },
                )
                if (previous != null && history.loadedWeeks < requested) continue
                val updated = previous?.let { history.restore(currentWeek, it) } ?: result
                activity = updated
                if (version != null && history.anchor == currentWeek) slot.save(updated.weekly.map { it.commits }, version)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            error = e.friendly()
        } finally {
            loading = false
        }
    }
    activity?.let { shown ->
        val displayed = maxOf(weeksCount, shown.weekly.size)
        val hasEarlier = displayed < 52
        WeeklyContributionGraph(
            shown.weekly,
            height = 42.dp,
            hasEarlier = hasEarlier && !loading,
            onLoadEarlier = {
                if (hasEarlier && !loading) {
                    weeksCount = (displayed + 3).coerceAtMost(52)
                }
            },
        )
        if (loading) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GhSpinner(Modifier.size(16.dp), strokeWidth = 2.dp, color = Gh.c.fgMuted)
                MutedText(tr("正在加载更早的提交…"))
            }
        } else if (hasEarlier) {
            ContributionAction(tr("再往前看 3 周"), R.drawable.oc_history) {
                weeksCount = (displayed + 3).coerceAtMost(52)
            }
        } else if (shown.truncated) {
            MutedText(tr("提交太多，只加载了近期的一部分。更早的周会标为数据缺失。"))
        }
    }
    error?.let {
        MutedText(it)
        SectionActionChip(tr("重试"), enabled = !loading) { attempt++ }
    }
    if (activity == null && error == null) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GhSpinner(Modifier.size(16.dp), strokeWidth = 2.dp, color = Gh.c.fgMuted)
            MutedText(tr("正在加载最近 3 周趋势…"))
        }
    }
}

/** 在整个仓库里查一个登录名的提交数，用于搜索框里找不到的人（只读 Link 头，不下载提交内容）。 */
@Composable
private fun AuthorLookupCard(owner: String, name: String, login: String) {
    val g = Gh.c
    val nav = LocalNav.current
    val loader = rememberBrowseLoader("author-count-v2:$login", repoGroup(owner, name, "contributor-weeks")) {
        ContributionStats.lookupAuthor(owner, name, login, it)
    }
    val count = loader.data?.value
    Card(Modifier.padding(horizontal = 16.dp, vertical = 5.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("@$login", color = g.fg, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            when {
                count == 0L -> MutedText(tr("默认分支上没有这个作者的提交。"))
                count != null -> {
                    Text(if (loader.data?.indexed == true) trf("GitHub 搜索已收录 {0} 次提交", contributionCount(count))
                        else trf("@{0} 在默认分支提交了 {1} 次", login, contributionCount(count)), color = g.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    SectionActionChip(tr("查看提交记录")) { nav.push(Screen.Commits(owner, name, null, author = login)) }
                    PersonActivitySection(owner, name, login)
                }
                loader.error != null -> {
                    MutedText(loader.error!!)
                    SectionActionChip(tr("重试"), enabled = !loader.loading) { loader.load(true) }
                }
                else -> Row(
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GhSpinner(Modifier.size(16.dp), strokeWidth = 2.dp, color = g.fgMuted)
                    MutedText(tr("正在查找…"))
                }
            }
        }
    }
}

private val LOGIN_PATTERN = Regex("[A-Za-z0-9-]{1,39}")

/** Start loading the next contributor page when this many items or fewer remain below the viewport. */
private const val LOAD_AHEAD_ITEMS = 8

private fun LazyListScope.contributorSearchField(query: String, onQueryChange: (String) -> Unit) {
    item {
        OutlinedTextField(
            query, onQueryChange, singleLine = true,
            label = { Text(tr("搜索用户名或姓名")) },
            leadingIcon = { Oc(R.drawable.oc_search, Gh.c.fgMuted, 18.dp) },
            trailingIcon = if (query.isNotEmpty()) ({
                IconButton(onClick = { onQueryChange("") }) {
                    Oc(R.drawable.oc_x, Gh.c.fgMuted, 18.dp, contentDescription = tr("清除搜索"))
                }
            }) else null,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        )
    }
}

/** Exact-login lookup through the commits API, which works even when the contributor list is unavailable. */
private fun LazyListScope.exactLoginLookup(
    owner: String, name: String, query: String, lookup: String?,
    showButton: Boolean, onLookup: (String) -> Unit,
) {
    if (showButton && lookup == null && LOGIN_PATTERN.matches(query)) item {
        GhButton(
            trf("在整个仓库中查找 @{0}", query),
            modifier = Modifier.padding(horizontal = 16.dp),
            onClick = { onLookup(query) },
        )
    }
    lookup?.let { login -> item { AuthorLookupCard(owner, name, login) } }
}

/** Progress line for the background search scan, with 停止检索 / 继续检索 / 重试 as appropriate. */
@Composable
private fun ContributorScanStatus(state: ContributorListState, matches: Int, onStop: () -> Unit, onResume: () -> Unit) {
    val g = Gh.c
    val scanned = state.records.size
    val progress = trf("已查找 {0} 人，其中 {1} 人匹配", scanned, matches)
    Column(Modifier.padding(horizontal = 16.dp, vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        when (state.scanPhase) {
            ContributorScanPhase.Scanning -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GhSpinner(Modifier.size(16.dp), strokeWidth = 2.dp, color = g.fgMuted)
                Text(progress, Modifier.weight(1f), color = g.fgMuted, fontSize = 12.sp)
                SectionActionChip(tr("停止查找"), onClick = onStop)
            }
            ContributorScanPhase.Complete -> Text(trf("已查完全部 {0} 人，其中 {1} 人匹配", scanned, matches), color = g.fgMuted, fontSize = 12.sp)
            ContributorScanPhase.Stopped -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(trf("已停止查找。已查 {0} 人，其中 {1} 人匹配", scanned, matches), Modifier.weight(1f), color = g.fgMuted, fontSize = 12.sp)
                SectionActionChip(tr("继续查找"), onClick = onResume)
            }
            ContributorScanPhase.Failed -> {
                Text(progress, color = g.fgMuted, fontSize = 12.sp)
                MutedText(state.error.orEmpty(), g.danger)
                SectionActionChip(tr("重试"), onClick = onResume)
            }
            ContributorScanPhase.Off -> Unit
        }
    }
}

/** Footer for scrolling without a search: shows progress, an error with retry, or a manual 加载更多. */
@Composable
private fun ContributorLoadMore(state: ContributorListState, onLoad: () -> Unit, onRetry: () -> Unit) {
    val g = Gh.c
    val error = state.error
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        when {
            state.busy -> Row(
                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GhSpinner(Modifier.size(16.dp), strokeWidth = 2.dp, color = g.fgMuted)
                MutedText(tr("正在加载更多贡献者…"))
            }
            error != null -> {
                MutedText(error, g.danger)
                SectionActionChip(tr("重试"), onClick = onRetry)
            }
            else -> GhButton(trf("加载更多（已加载 {0} 人）", state.records.size), onClick = onLoad)
        }
    }
}

@Composable
private fun ContributionEmpty(title: String, detail: String, loading: Boolean = false, retry: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Oc(R.drawable.oc_people, Gh.c.fgMuted, 28.dp)
        Text(title, color = Gh.c.fg, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Text(detail, color = Gh.c.fgMuted, fontSize = 13.sp)
        if (retry != null) SectionActionChip(if (loading) tr("正在加载…") else tr("重试"), enabled = !loading, onClick = retry)
    }
}

@Composable
private fun MutedText(text: String, color: Color = Gh.c.fgMuted) {
    Text(text, color = color, fontSize = 11.sp)
}

private fun dateLabel(dates: ContributionDates) = "${dates.start} — ${dates.end}"
private fun contributionCount(value: Long) = NumberFormat.getIntegerInstance().format(value)

/** Small repository-homepage section; /contributors provides cumulative counts only. */
@Composable
internal fun ContributorPreview(
    owner: String, name: String, loader: Loader<ContributionSnapshot>, header: ContributionSnapshot? = null,
) {
    val g = Gh.c
    val nav = LocalNav.current
    val needsPreview = header == null || header.truncated && !header.rateLimited
    LaunchedEffect(loader, needsPreview) {
        if (needsPreview && loader.data == null && loader.error == null && !loader.loading) loader.load()
    }
    val snapshot = loader.data ?: header
    LaunchedEffect(loader, loader.successVersion) {
        val shown = loader.data ?: return@LaunchedEffect
        if (loader.successVersion > 0) {
            val checked = ContributionStats.checkedTotals(owner, name, shown)
            if (loader.data === shown && checked != shown && !loader.loading && !loader.silentRefreshing) loader.accept(checked)
        }
    }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Keep title and action on separate lines so large fonts never squeeze the action out.
        Text(tr("贡献者"), color = g.fg, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        SectionActionChip(tr("详细统计")) { nav.push(Screen.Contributors(owner, name)) }
        when {
            snapshot == null && loader.error == null -> Row(
                Modifier.fillMaxWidth().padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GhSpinner(Modifier.size(16.dp), strokeWidth = 2.dp, color = g.fgMuted)
                Text(tr("正在加载贡献者…"), color = g.fgMuted, fontSize = 12.sp)
            }
            snapshot == null -> {
                Text(loader.error ?: tr("贡献者暂不可用"), color = g.fgMuted, fontSize = 12.sp)
                SectionActionChip(tr("重试"), enabled = !loader.loading) { loader.load(true) }
            }
            snapshot.records.isEmpty() -> {
                MutedText(snapshot.message ?: tr("GitHub 未返回贡献者数据"))
                if (snapshot.status == ContributionStatus.Pending || snapshot.status == ContributionStatus.Unavailable) {
                    SectionActionChip(tr("重试"), enabled = !loader.loading) { loader.load(true) }
                }
            }
            else -> {
                snapshot.records.take(3).forEachIndexed { index, record ->
                    val user = record.author
                    val login = user?.login.orEmpty()
                    Card {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
                                .clickable(enabled = login.isNotBlank()) { nav.push(Screen.Profile(login)) },
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (!user?.avatarUrl.isNullOrBlank()) Avatar(user.avatarUrl, 28.dp, square = user.type == "Organization")
                                else Oc(R.drawable.oc_people, g.fgMuted, 28.dp)
                                Text(login.ifBlank { user?.name?.takeIf { it.isNotBlank() } ?: tr("未关联账号的贡献者") },
                                    Modifier.weight(1f), color = g.fg, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text("#${index + 1}", color = g.fgMuted, fontSize = 11.sp)
                            }
                            val number = record.total?.let { contributionCount(it) } ?: "—"
                            Text(if (snapshot.commitPaged) trf("近期提交 {0} 次", number) else trf("累计提交 {0} 次", number), color = g.accent,
                                fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
                MutedText(when {
                    snapshot.commitPaged -> tr("这里只统计已加载的近期提交，包括合并提交。累计排名请看「详细统计」。")
                    snapshot.partialRanking -> tr("排名只包含部分作者。累计提交数仅统计榜内作者，不含合并提交和空提交。")
                    else -> tr("按累计提交数排名。GitHub 的统计可能有延迟。")
                })
            }
        }
    }
}
