package com.mobilegh.ui.screens

import com.mobilegh.ui.components.ScrollbarLazyColumn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.BrowseCache
import com.mobilegh.data.ContributionDates
import com.mobilegh.data.ContributionRange
import com.mobilegh.data.ContributionSnapshot
import com.mobilegh.data.ContributionSource
import com.mobilegh.data.ContributionStats
import com.mobilegh.data.covers
import com.mobilegh.data.previewRows
import com.mobilegh.data.loadContributorRanking
import com.mobilegh.data.rankingSlot
import com.mobilegh.ui.components.Segmented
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
    val compact = current?.weeklyEligible != true
    val ranking = retain("contribution-ranking:$compact") { host ->
        Loader(host.scope) { force -> loadContributorRanking(owner, name, compact, force) }
            .cached(rankingSlot(owner, name, compact))
    }
    val branch = rememberBrowseLoader("branch-commit-count", repoGroup(owner, name), deferred = true) {
        ContributionStats.branchCommitCount(owner, name, it)
    }
    val allowRanking = current != null && !current.rateLimited &&
        (current.oversized || current.status == ContributionStatus.Ready && current.records.isNotEmpty() && !current.commitPaged)
    val network = androidx.compose.ui.platform.LocalContext.current.getSystemService(android.net.ConnectivityManager::class.java)
    var requestedRanking by retain("contributors-requested") { mutableStateOf(false) }
    LaunchedEffect(current, ranking, requestedRanking) {
        if (!allowRanking) return@LaunchedEffect
        // 大响应仅在非计费网络自动读，用户仍可显式拉取。缓存不受网络类型限制。
        val auto = current.weeklyEligible || current.oversized && network?.isActiveNetworkMetered == false
        if (auto || requestedRanking) ranking.startIfNeeded()
        else if (!ranking.started) {
            val slot = rankingSlot(owner, name, compact)
            val cached = slot?.peek() ?: slot?.takeIf { it.mayHaveSnapshot() }?.read()
            if (cached != null && slot != null && !slot.stale(cached) && !ranking.started) ranking.accept(cached.data, persist = false)
        }
        if (current.oversized) branch.startIfNeeded()
    }
    // 直接从详情列表回填父页，不再为同一个仓库额外请求 per_page=3。
    val rankingPreview = ranking.data.takeIf { current?.oversized == true && allowRanking }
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
        if (allowRanking && ranking.started && !ranking.loading && !ranking.silentRefreshing) ranking.refresh()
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
    val ranked = remember(current, ranking.data) {
        ranking.data?.takeIf { data -> allowRanking && (compact || data.covers(current)) }
    }
    val rankedAuthors = remember(ranked) {
        ranked?.records.orEmpty().filter { !it.author?.login.isNullOrBlank() }.associateBy { it.author!!.login.lowercase(Locale.ROOT) }
    }
    var choice by rememberSaveable(owner, name) { mutableStateOf<Boolean?>(null) }
    val listState = rememberEntryLazyListState("contributors-list")
    val rankState = rememberEntryLazyListState("contributors-ranking")
    LaunchedEffect(ranked, compact) {
        if (ranked != null && choice == null) {
            choice = (!compact || current?.records.isNullOrEmpty()) && needle.isEmpty() && !listState.canScrollBackward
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
    val baseSnapshot = if (useRanking) ranked else pagedList ?: preview.data?.takeIf { loader.error == null }
    val stale = loader.error != null || loader.silentErrorMessage != null
    val range = if (baseSnapshot?.source == ContributionSource.ContributorList) ContributionRange.All
        else ContributionRange.entries.getOrElse(selected) { ContributionRange.All }
    val totals = if (range == ContributionRange.All && current?.status == ContributionStatus.Ready && !current.oversized) preview.data else null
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
            onClick = { refresh() }, enabled = !loader.loading,
            modifier = Modifier.semantics { contentDescription = tr("刷新贡献统计") },
        ) { Oc(R.drawable.oc_sync, g.fgMuted, 20.dp) }
    }) { pad ->
        when {
            snapshot == null && loader.error != null -> ErrorState(loader.error!!, Modifier.padding(pad).fillMaxSize()) { refresh() }
            snapshot == null -> Column(
                Modifier.padding(pad).fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Loading(Modifier.fillMaxWidth().height(48.dp))
                Text(tr("正在加载贡献统计…"), color = g.fgMuted, fontSize = 13.sp)
                Text(tr("GitHub 首次计算可能需要一些时间"), Modifier.padding(16.dp), color = g.fgMuted, fontSize = 12.sp)
            }
            else -> PullToRefreshBox(
                isRefreshing = loader.refreshing, onRefresh = { refresh(fromPull = true) },
                modifier = Modifier.padding(pad).fillMaxSize(),
            ) {
                ScrollbarLazyColumn(Modifier.fillMaxSize(), state = activeList) {
                    if (allowRanking && (compact || current.truncated || ranking.error != null || ranked == null || !useRanking)) item {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (current.oversized) {
                                branch.data?.let { Text(trf("仓库默认分支 · {0} 次提交", contributionCount(it)), color = g.fg,
                                    fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
                            }
                            if (ranked != null) Segmented(
                                listOf(if (current.commitPaged) tr("最近活跃") else tr("贡献者列表"), tr("贡献排名")),
                                if (useRanking) 1 else 0, Modifier.fillMaxWidth(),
                            ) { choice = it == 1; lookup = null }
                            if (!ranking.started && compact) {
                                SectionActionChip(tr("加载贡献排名和周趋势")) { requestedRanking = true }
                            } else if (!ranking.started || ranking.loading || ranking.silentRefreshing) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = g.accent)
                                    Text(tr("正在后台加载贡献排名…"), color = g.fgMuted, fontSize = 12.sp)
                                }
                            } else if (ranking.error != null || ranking.silentErrorMessage != null || ranked == null) {
                                Text(ranking.error ?: ranking.silentErrorMessage ?: tr("GitHub 返回的周统计不完整，已改用贡献者列表。"),
                                    color = g.fgMuted, fontSize = 12.sp)
                                SectionActionChip(tr("重新获取统计")) { ranking.refresh() }
                            }
                            if (commitPaged) Text(tr("仅统计已加载的最近提交，包含合并提交。"), color = g.fgMuted, fontSize = 12.sp)
                            if (useRanking && compact) Text(trf("GitHub 返回 {0} 位作者，未覆盖完整名单。趋势显示最近 52 周。", snapshot.records.size),
                                color = g.fgMuted, fontSize = 12.sp)
                        }
                    }
                    if (snapshot.commitPaged && !allowRanking) item {
                        MutedText(tr("仅统计已加载的最近提交，包含合并提交。"))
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
                                if (stale) add(trf("显示上次加载的统计。{0}", loader.error ?: loader.silentErrorMessage ?: current?.message.orEmpty()))
                                else current?.message?.let { add(it) }
                            }.joinToString("\n"), loader.loading,
                        ) { refresh() }
                    }
                    if (range == ContributionRange.Custom && dates.error != null) {
                        item { ContributionEmpty(tr("请修正日期范围"), tr("日期需要有效，且结束日期不能晚于今天（UTC）。")) }
                        return@ScrollbarLazyColumn
                    }
                    if (summary == null) {
                        item { Loading(Modifier.fillMaxWidth().height(48.dp)) }
                        return@ScrollbarLazyColumn
                    }
                    // 大仓库的列表模式直接从排名开始，不展示统计汇总卡片
                    if (snapshot.source == ContributionSource.Statistics) item { ContributionOverview(summary, range, snapshot) }
                    when {
                        snapshot.records.isEmpty() -> {
                            item {
                                ContributionEmpty(
                                    when (snapshot.status) {
                                        ContributionStatus.Pending -> tr("周统计仍在生成")
                                        ContributionStatus.Empty -> tr("GitHub 未返回贡献统计")
                                        else -> tr("暂无可用的贡献者数据")
                                    },
                                    if (snapshot.status == ContributionStatus.Empty) tr("仓库可能为空，或统计尚无数据。可稍后刷新。")
                                    else tr("稍后刷新可重新请求统计。"), loader.loading,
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
                                tr("该日期范围没有可用的周数据"),
                                if (snapshot.source == ContributionSource.ContributorList)
                                    tr("当前仅有累计提交数；请选择「全部提交」，或稍后重试周统计。")
                                else tr("请选择已返回的日期范围。累计提交数可在「全部提交」查看。"),
                            )
                        }
                        summary.contributors.isEmpty() -> item {
                            ContributionEmpty(tr("该范围内没有贡献"), tr("所选整周没有记录到提交或行数变化。"))
                        }
                        else -> {
                            contributorSearchField(query) { query = it; lookup = null }
                            if (needle.isNotEmpty() && !commitPaged && !useRanking && lookup == null) item {
                                ContributorScanStatus(pagingState, visible.size,
                                    onStop = { pager.stopScan() }, onResume = { pager.resume() })
                            }
                            item {
                                Text(
                                    trf("{0}（{1} 位贡献者）", when {
                                        commitPaged -> tr("最近活跃作者")
                                        range == ContributionRange.All -> tr("累计提交排名")
                                        else -> tr("所选整周提交排名")
                                    }, visible.size),
                                    Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                    color = g.fgMuted, fontSize = 12.sp,
                                )
                            }
                            if (visible.isEmpty()) {
                                item {
                                    ContributionEmpty(tr("已加载的贡献者中没有匹配项"),
                                        if (pagingState.scanPhase == ContributorScanPhase.Scanning) tr("仍在检索其余贡献者，匹配项会陆续出现。")
                                        else if (commitPaged) tr("继续下滑会读取更早的提交；也可以输入完整登录名，在整个仓库中查找。")
                                        else tr("可以输入完整登录名，在整个仓库中查找。"))
                                }
                            }
                            exactLoginLookup(owner, name, needle, lookup, showButton = commitPaged || snapshot.partialRanking || visible.isEmpty()) { lookup = it }
                            items(visible, key = { it.value.key }) { (index, contributor) ->
                                val author = contributor.author?.login?.takeIf { it.isNotBlank() }
                                val nav = LocalNav.current
                                ContributorDetailCard(
                                    index + 1, contributor, range, snapshot.truncated,
                                    owner = owner, name = name,
                                    listOnly = snapshot.source == ContributionSource.ContributorList,
                                    commitPaged = commitPaged,
                                    rankedTotal = if (commitPaged) rankedAuthors[author?.lowercase(Locale.ROOT)]?.takeIf {
                                        val id = contributor.author?.id ?: 0L
                                        id == 0L || it.author?.id == id
                                    }?.total else null,
                                    onViewCommits = if (author != null && (range != ContributionRange.Custom || dates.error == null)) ({
                                        val requested = summary.requestedDates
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
                    item {
                        Text(
                            if (snapshot.source == ContributionSource.Statistics)
                                tr("累计提交按默认分支统计。周趋势不含合并提交和空提交，可能与累计数不同。")
                            else if (snapshot.commitPaged) tr("下滑加载更多，点开某人查看周趋势。")
                            else tr("备用列表只提供累计提交数，不提供增删行数。点开某人可查看其最近一年的周提交趋势。"),
                            Modifier.padding(16.dp), color = g.fgMuted, fontSize = 11.sp,
                        )
                        Spacer(Modifier.height(16.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun ContributionNotice(message: String, loading: Boolean, retry: () -> Unit) {
    val g = Gh.c
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).clip(RoundedCornerShape(8.dp))
        .background(g.attentionSubtle).padding(12.dp)) {
        Text(message, color = g.fg, fontSize = 12.sp)
        SectionActionChip(if (loading) tr("正在重试…") else tr("重新获取统计"), enabled = !loading, onClick = retry)
    }
}

@Composable
private fun ContributionOverview(summary: ContributionSummary, range: ContributionRange, snapshot: ContributionSnapshot) {
    val g = Gh.c
    Card(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(range.label, color = g.fg, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            summary.requestedDates?.let { MutedText(trf("请求日期：{0}（UTC）", dateLabel(it))) }
            summary.availableDates?.let { MutedText(trf("返回周数据：{0}（UTC）", dateLabel(it))) }
            if (range == ContributionRange.All) {
                MutedText(if (snapshot.partialRanking) tr("仅汇总榜内作者，统计不含合并提交和空提交。")
                    else tr("提交数使用 GitHub 的累计总数。周趋势与行数仅覆盖返回的周数据。"))
            } else if (!summary.rangeUnavailable) {
                summary.includedDates?.let { MutedText(trf("计入整周：{0}（UTC）", dateLabel(it))) }
                if (summary.includedDates != null && summary.includedDates == summary.availableDates) {
                    MutedText(tr("所选范围已覆盖 GitHub 返回的全部周数据，各时间范围的数值会相同。"), g.attention)
                }
                if (summary.boundaryWeeksIncluded) MutedText(tr("包含与日期范围重叠的完整周，边界提交无法精确到天。"), g.attention)
                if (summary.partialCoverage) MutedText(tr("所选日期未被返回数据完整覆盖，仅汇总可用整周。"), g.attention)
            }
            HDivider()
            val linesLabel = if (range == ContributionRange.All && !summary.linesCoverAllCommits) tr("返回周数据") else tr("所选统计")
            ContributionMetricGrid(buildList {
                add(ContributionMetric(if (snapshot.partialRanking) tr("榜内作者") else tr("贡献者"), if (summary.rangeUnavailable ||
                    (snapshot.records.isEmpty() && snapshot.status != ContributionStatus.Empty)) null else summary.contributors.size.toLong(), g.fg))
                add(ContributionMetric(if (range == ContributionRange.All) tr("累计提交") else tr("整周提交"), summary.commits, g.accent))
                if (summary.additions != null || summary.deletions != null) {
                    add(ContributionMetric(trf("新增行（{0}）", linesLabel), summary.additions, g.success, "+"))
                    add(ContributionMetric(trf("删除行（{0}）", linesLabel), summary.deletions, g.danger, "−"))
                }
            })
            if ((summary.additions == null) != (summary.deletions == null)) {
                MutedText(tr("— 表示数据不可用。大仓库可能不提供增删行数；未返回的指标不会显示为零。"))
            }
            if (snapshot.source == ContributionSource.Statistics && summary.weekly.isNotEmpty() && !summary.rangeUnavailable) {
                HDivider()
                WeeklyContributionGraph(summary.weekly, height = 90.dp)
            } else {
                MutedText(tr("周趋势暂无可用数据"))
            }
        }
    }
}

private data class ContributionMetric(val label: String, val count: Long?, val color: Color, val prefix: String = "")

@Composable
private fun ContributionMetricGrid(metrics: List<ContributionMetric>) {
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (maxWidth < 260.dp || fontScale > 1.4f) 1 else 2
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            metrics.chunked(columns).forEach { group ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    group.forEach { metric ->
                        Column(Modifier.weight(1f)) {
                            Text(metric.label, color = Gh.c.fgMuted, fontSize = 11.sp)
                            Text(
                                if (metric.count == null) "—" else metric.prefix + contributionCount(metric.count),
                                color = metric.color, fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ContributorDetailCard(
    rank: Int,
    contributor: ContributorContribution,
    range: ContributionRange,
    truncated: Boolean,
    owner: String,
    name: String,
    listOnly: Boolean,
    commitPaged: Boolean,
    rankedTotal: Long?,
    onViewCommits: (() -> Unit)? = null,
) {
    val g = Gh.c
    val nav = LocalNav.current
    val login = contributor.author?.login.orEmpty()
    val displayName = login.ifBlank { contributor.author?.name?.takeIf { it.isNotBlank() } ?: tr("未关联账号的贡献者") }
    // 备用列表没有周数据：周趋势只在展开时针对这一个人单独加载
    var expanded by rememberSaveable(owner, name, login) { mutableStateOf(false) }
    Card(Modifier.padding(horizontal = 16.dp, vertical = 5.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
                    .clickable(enabled = login.isNotBlank()) { nav.push(Screen.Profile(login)) }
                    .padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val author = contributor.author
                if (!author?.avatarUrl.isNullOrBlank()) {
                    Avatar(author.avatarUrl, 36.dp, square = author.type == "Organization")
                } else {
                    Box(Modifier.size(36.dp).clip(RoundedCornerShape(8.dp)).background(g.canvasSubtle), contentAlignment = Alignment.Center) {
                        Oc(R.drawable.oc_people, g.fgMuted, 20.dp)
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(displayName, color = g.fg, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("#$rank${if (login.isNotBlank()) tr("  查看个人主页") else tr("  未关联 GitHub 账号")}", color = g.fgMuted, fontSize = 11.sp)
                }
            }
            val commitsMetric = ContributionMetric(when {
                commitPaged -> tr("已加载提交")
                range == ContributionRange.All -> tr("累计提交")
                else -> tr("整周提交")
            }, contributor.commits, g.fg)
            ContributionMetricGrid(buildList {
                add(commitsMetric)
                if (rankedTotal != null) add(ContributionMetric(tr("累计非合并贡献"), rankedTotal, g.accent))
                if (!listOnly) {
                    add(ContributionMetric(tr("活跃周（返回数据）"), contributor.activeWeeks?.toLong(), g.accent))
                    if (contributor.additions != null || contributor.deletions != null) {
                        add(ContributionMetric(tr("新增行（返回周数据）"), contributor.additions, g.success, "+"))
                        add(ContributionMetric(tr("删除行（返回周数据）"), contributor.deletions, g.danger, "−"))
                    }
                }
            })
            val share = contributor.share
            MutedText("${if (truncated) tr("已加载列表提交占比") else tr("返回贡献者提交占比")}：${share?.let { String.format(Locale.getDefault(), "%.1f%%", it * 100) } ?: "—"}")
            Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)).background(g.borderMuted)) {
                if (share != null && share > 0) Box(Modifier.fillMaxWidth(share.toFloat().coerceIn(0f, 1f))
                    .height(5.dp).background(g.success))
            }
            if (listOnly) {
                if (login.isBlank()) MutedText(tr("未关联账号的贡献者无法查询周趋势。"))
                else {
                    ContributionAction(
                        if (expanded) tr("收起周趋势") else tr("展开查看周趋势（默认最近 3 周）"),
                        R.drawable.oc_graph, if (expanded) R.drawable.oc_chevron_down else R.drawable.oc_chevron_right,
                    ) { expanded = !expanded }
                    if (expanded) PersonActivitySection(owner, name, login)
                }
            } else if (contributor.weekly.isNotEmpty()) {
                WeeklyContributionGraph(contributor.weekly, height = 42.dp)
                if (contributor.firstActiveWeek != null) {
                    MutedText(trf("已知首次活跃周：{0}", contributor.firstActiveWeek))
                    MutedText(trf("已知最近活跃周：{0}", contributor.lastActiveWeek))
                } else MutedText(if (contributor.activeWeeks == null) tr("活跃周数据不完整") else tr("返回周数据中暂无活跃提交"))
                if (range == ContributionRange.All && !contributor.linesCoverAllCommits) {
                    MutedText(tr("周趋势及增删行数不代表全部提交历史。"))
                }
            } else MutedText(tr("GitHub 未提供该贡献者的周趋势或增删行数。"))
            if (onViewCommits != null) {
                ContributionAction(tr("查看逐笔提交"), R.drawable.oc_git_commit, R.drawable.oc_chevron_right, onViewCommits)
            }
        }
    }
}

@Composable
private fun ContributionAction(label: String, icon: Int, trailing: Int? = null, onClick: () -> Unit) {
    val palette = Gh.c
    val shape = RoundedCornerShape(8.dp)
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
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Gh.c.fgMuted)
                MutedText(tr("正在读取更早的提交…"))
            }
        } else if (hasEarlier) {
            MutedText(trf("已显示最近 {0} 周", shown.weekly.size))
            ContributionAction(tr("往回加载更早 3 周"), R.drawable.oc_history) {
                weeksCount = (displayed + 3).coerceAtMost(52)
            }
        } else if (shown.truncated) {
            MutedText(tr("提交非常多，只读到了最近的一部分；更早的周显示为缺失。"))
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
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Gh.c.fgMuted)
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
                    Text(if (loader.data?.indexed == true) trf("搜索索引收录 {0} 次提交", contributionCount(count))
                        else trf("默认分支共 {0} 次提交", contributionCount(count)), color = g.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    SectionActionChip(tr("查看逐笔提交")) { nav.push(Screen.Commits(owner, name, null, author = login)) }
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
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = g.fgMuted)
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
            label = { Text(tr("搜索登录名或姓名")) },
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
    val progress = trf("已检索 {0} 人，找到 {1} 位", scanned, matches)
    Column(Modifier.padding(horizontal = 16.dp, vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        when (state.scanPhase) {
            ContributorScanPhase.Scanning -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = g.fgMuted)
                Text(progress, Modifier.weight(1f), color = g.fgMuted, fontSize = 12.sp)
                SectionActionChip(tr("停止检索"), onClick = onStop)
            }
            ContributorScanPhase.Complete -> Text(trf("已检索全部 {0} 人，找到 {1} 位", scanned, matches), color = g.fgMuted, fontSize = 12.sp)
            ContributorScanPhase.Stopped -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(trf("已停止检索：已检索 {0} 人，找到 {1} 位", scanned, matches), Modifier.weight(1f), color = g.fgMuted, fontSize = 12.sp)
                SectionActionChip(tr("继续检索"), onClick = onResume)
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
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = g.fgMuted)
                MutedText(tr("正在加载更多贡献者…"))
            }
            error != null -> {
                MutedText(error, g.danger)
                SectionActionChip(tr("重试"), onClick = onRetry)
            }
            else -> GhButton(trf("加载更多贡献者（已加载 {0} 人）", state.records.size), onClick = onLoad)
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
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = g.fgMuted)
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
                            Text(if (snapshot.commitPaged) trf("最近提交中有 {0} 次", number) else trf("{0} 次累计提交", number), color = g.accent,
                                fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
                MutedText(when {
                    snapshot.commitPaged -> tr("仅统计已加载的最近提交，点「详细统计」可查看累计排名。")
                    snapshot.partialRanking -> tr("仅汇总榜内作者，统计不含合并提交和空提交。")
                    else -> tr("按累计提交数排序。GitHub 缓存的数据可能有延迟。")
                })
            }
        }
    }
}
