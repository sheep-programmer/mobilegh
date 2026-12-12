package com.mobilegh.ui.screens

import androidx.compose.foundation.Canvas
import com.mobilegh.ui.components.ScrollbarLazyColumn
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.ContributionDates
import com.mobilegh.data.ContributionPoint
import com.mobilegh.data.ContributionRange
import com.mobilegh.data.ContributionSnapshot
import com.mobilegh.data.ContributionSource
import com.mobilegh.data.ContributionStats
import com.mobilegh.data.ContributionStatus
import com.mobilegh.data.ContributionSummary
import com.mobilegh.data.ContributorContribution
import com.mobilegh.data.ContributorListState
import com.mobilegh.data.ContributorPager
import com.mobilegh.data.ContributorScanPhase
import com.mobilegh.data.PersonActivity
import com.mobilegh.data.aggregateContributions
import com.mobilegh.data.contributorMatches
import com.mobilegh.data.normalizeContributorQuery
import com.mobilegh.data.validateContributionDates
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Screen
import com.mobilegh.nav.friendly
import com.mobilegh.data.repoGroup
import com.mobilegh.nav.rememberBrowseLoader
import com.mobilegh.ui.components.ChartBubbleSpace
import com.mobilegh.ui.components.drawValueBubble
import com.mobilegh.ui.components.Avatar
import com.mobilegh.ui.components.Card
import com.mobilegh.ui.components.Chips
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
fun ContributorsScreen(owner: String, name: String) {
    val g = Gh.c
    val loader = rememberBrowseLoader("contributionDetails:$owner/$name", repoGroup(owner, name)) { ContributionStats.load(owner, name, it) }
    var selected by rememberSaveable(owner, name) { mutableIntStateOf(0) }
    val today = Instant.now().atOffset(ZoneOffset.UTC).toLocalDate()
    var startDate by rememberSaveable(owner, name) { mutableStateOf(today.minusDays(29).toString()) }
    var endDate by rememberSaveable(owner, name) { mutableStateOf(today.toString()) }
    var query by rememberSaveable(owner, name) { mutableStateOf("") }
    // 搜索不到已加载的人时，只有用户点按才去仓库里查这个登录名，避免每敲一个字就发一次请求
    var lookup by rememberSaveable(owner, name) { mutableStateOf<String?>(null) }
    val dates = remember(startDate, endDate, today) { validateContributionDates(startDate, endDate, today) }
    // Keep usable statistics visible if a later refresh finds the server rebuilding its cache.
    var lastStatistics by remember(owner, name) { mutableStateOf<ContributionSnapshot?>(null) }
    val current = loader.data
    LaunchedEffect(current) {
        if (current?.status == ContributionStatus.Ready && current.source == ContributionSource.Statistics) {
            lastStatistics = current
        }
    }
    // The loader supplies page 1 of the contributor list; further pages are appended by the pager below.
    val scope = rememberCoroutineScope()
    // 超大仓库（commitPaged）没有贡献者列表：每页读一段最近的提交并按作者合并，只在滚到底时请求下一页
    val commitPaged = current?.commitPaged == true
    val pager = remember(current, owner, name) {
        // 已列出的登录名：每批读提交时据此判断新作者够不够 30 位
        val known = HashSet<String>().apply {
            current?.records?.forEach { r -> r.author?.login?.takeIf { it.isNotBlank() }?.let { add(it.lowercase(Locale.ROOT)) } }
        }
        ContributorPager(
            scope,
            ContributorListState(records = current?.records.orEmpty(), nextPage = current?.nextPage, mergeByLogin = commitPaged),
            if (commitPaged) { page ->
                ContributionStats.commitAuthorPage(owner, name, page, known = known).also { result ->
                    result.records.forEach { r -> r.author?.login?.takeIf { it.isNotBlank() }?.let { known.add(it.lowercase(Locale.ROOT)) } }
                }
            } else { page -> ContributionStats.contributorPage(owner, name, page) },
        )
    }
    DisposableEffect(pager) { onDispose { pager.close() } }
    val pagingState by pager.state.collectAsState()
    val showingList = current?.source == ContributionSource.ContributorList && lastStatistics == null
    val needle = normalizeContributorQuery(query)
    // Searching scans the remaining pages in the background; the scan stops when the list is not on screen.
    // 超大仓库不做后台全量检索（那等于把整个提交历史读一遍）：搜索只过滤已加载的作者，往下滚会继续加载更早的提交
    LaunchedEffect(pager, needle, showingList) { pager.setQuery(if (showingList && !commitPaged) needle else "") }
    val listState = rememberLazyListState()
    // Load the next page only when the user scrolls within a few items of the loaded end.
    LaunchedEffect(pager) {
        snapshotFlow {
            val info = listState.layoutInfo
            info.totalItemsCount - (info.visibleItemsInfo.lastOrNull()?.index ?: 0)
        }.collect { remaining -> if (remaining in 1..LOAD_AHEAD_ITEMS) pager.loadNext() }
    }
    val pagedList = remember(current, showingList, pagingState.records, pagingState.nextPage) {
        if (showingList && current != null) current.copy(records = pagingState.records, truncated = pagingState.nextPage != null,
            nextPage = pagingState.nextPage) else null
    }
    val snapshot = when {
        current?.source == ContributionSource.ContributorList && lastStatistics != null -> lastStatistics
        showingList -> pagedList
        else -> current
    }
    // A paged copy of the list is the current data, not a stale fallback.
    val stale = (snapshot !== current && !showingList) || loader.error != null
    // 列表模式只有累计提交数：忽略之前在统计模式里选过的时间范围
    val range = if (snapshot?.source == ContributionSource.ContributorList) ContributionRange.All
        else ContributionRange.entries.getOrElse(selected) { ContributionRange.All }
    val summary = remember(snapshot, range, dates.dates, today) {
        snapshot?.let { aggregateContributions(it, range, dates.dates, today.atStartOfDay(ZoneOffset.UTC).toInstant(), keepOrder = it.commitPaged) }
    }

    Page(tr("贡献者"), subtitle = "$owner/$name", actions = {
        IconButton(
            onClick = { loader.refresh() }, enabled = !loader.loading,
            modifier = Modifier.semantics { contentDescription = tr("刷新贡献统计") },
        ) { Oc(R.drawable.oc_sync, g.fgMuted, 20.dp) }
    }) { pad ->
        when {
            snapshot == null && loader.error != null -> ErrorState(loader.error!!, Modifier.padding(pad).fillMaxSize()) { loader.load(true) }
            snapshot == null || summary == null -> Column(
                Modifier.padding(pad).fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Loading(Modifier.fillMaxWidth().height(48.dp))
                Text(tr("正在加载贡献统计…"), color = g.fgMuted, fontSize = 13.sp)
                Text(tr("GitHub 首次计算可能需要一些时间"), Modifier.padding(16.dp), color = g.fgMuted, fontSize = 12.sp)
            }
            else -> PullToRefreshBox(
                isRefreshing = loader.refreshing, onRefresh = { loader.refresh(fromPull = true) },
                modifier = Modifier.padding(pad).fillMaxSize(),
            ) {
                ScrollbarLazyColumn(Modifier.fillMaxSize(), state = listState) {
                    item {
                        // 备用列表只有累计提交数，不提供时间筛选，所以只在周统计可用时显示筛选项
                        val weeklyAvailable = snapshot.source == ContributionSource.Statistics
                        if (weeklyAvailable) Chips(ContributionRange.entries.map { it.label }, range.ordinal) { selected = it }
                        if (weeklyAvailable && range == ContributionRange.Custom) {
                            Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    startDate, { startDate = it }, label = { Text(tr("开始日期（UTC）")) },
                                    placeholder = { Text("YYYY-MM-DD") }, singleLine = true,
                                    isError = dates.error != null, modifier = Modifier.fillMaxWidth(),
                                )
                                OutlinedTextField(
                                    endDate, { endDate = it }, label = { Text(tr("结束日期（UTC，含当天）")) },
                                    placeholder = { Text("YYYY-MM-DD") }, singleLine = true,
                                    isError = dates.error != null, modifier = Modifier.fillMaxWidth(),
                                )
                                dates.error?.let { Text(it, color = g.danger, fontSize = 12.sp) }
                            }
                        }
                    }
                    if (stale || current?.message != null || snapshot.truncated) item {
                        ContributionNotice(
                            buildList {
                                if (stale) add(trf("显示上次加载的统计。{0}", loader.error ?: current?.message.orEmpty()))
                                else current?.message?.let { add(it) }
                                if (snapshot.truncated && !snapshot.commitPaged) add(tr("仅汇总已加载的贡献者；占比以此列表为分母"))
                            }.joinToString("\n"), loader.loading,
                        ) { loader.refresh() }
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
                                ) { loader.refresh() }
                            }
                            // The list is unavailable (too large, timed out), but an exact login can still be looked up in the repository.
                            if (snapshot.source == ContributionSource.ContributorList && snapshot.status != ContributionStatus.Empty) {
                                contributorSearchField(query) { query = it; lookup = null }
                                exactLoginLookup(owner, name, query, lookup, showButton = true) { lookup = it }
                            }
                        }
                        range == ContributionRange.Custom && dates.error != null -> item {
                            ContributionEmpty(tr("请修正日期范围"), tr("日期需要有效，且结束日期不能晚于今天（UTC）。"))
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
                            val visible = summary.contributors.withIndex().filter { (_, contributor) ->
                                contributorMatches(contributor.author, needle)
                            }
                            contributorSearchField(query) { query = it; lookup = null }
                            if (needle.isNotEmpty() && !commitPaged) item {
                                ContributorScanStatus(pagingState, visible.size,
                                    onStop = { pager.stopScan() }, onResume = { pager.resume() })
                            }
                            item {
                                Text(
                                    trf("{0} · {1} 位贡献者", if (range == ContributionRange.All) tr("累计提交排名") else tr("所选整周提交排名"), visible.size),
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
                            exactLoginLookup(owner, name, query, lookup, showButton = visible.isEmpty()) { lookup = it }
                            items(visible, key = { it.value.key }) { (index, contributor) ->
                                val author = contributor.author?.login?.takeIf { it.isNotBlank() }
                                val nav = LocalNav.current
                                ContributorDetailCard(
                                    index + 1, contributor, range, snapshot.truncated,
                                    owner = owner, name = name,
                                    listOnly = snapshot.source == ContributionSource.ContributorList,
                                    onViewCommits = if (author != null && (range != ContributionRange.Custom || dates.error == null)) ({
                                        val requested = summary.requestedDates
                                        nav.push(Screen.Commits(owner, name, null, author = author,
                                            since = requested?.start?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toString(),
                                            until = requested?.end?.plusDays(1)?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.minusSeconds(1)?.toString()))
                                    }) else null,
                                )
                            }
                            if ((needle.isEmpty() || commitPaged) && pagingState.nextPage != null) item {
                                ContributorLoadMore(pagingState, onLoad = { pager.loadNext() }, onRetry = { pager.resume() })
                            }
                        }
                    }
                    item {
                        Text(
                            if (snapshot.source == ContributionSource.Statistics)
                                tr("统计基于默认分支，排除合并提交与空提交。占比按返回的贡献者提交数计算；未关联账号的贡献可能不在统计中。GitHub 缓存可能延迟更新。")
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
                MutedText(tr("提交数使用 GitHub 的累计总数。周趋势与行数仅覆盖返回的周数据。"))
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
            ContributionMetricGrid(listOf(
                ContributionMetric(tr("贡献者"), if (summary.rangeUnavailable ||
                    (snapshot.records.isEmpty() && snapshot.status != ContributionStatus.Empty)) null else summary.contributors.size.toLong(), g.fg),
                ContributionMetric(if (range == ContributionRange.All) tr("累计提交") else tr("整周提交"), summary.commits, g.accent),
                ContributionMetric(trf("新增行 · {0}", linesLabel), summary.additions, g.success, "+"),
                ContributionMetric(trf("删除行 · {0}", linesLabel), summary.deletions, g.danger, "−"),
            ))
            if (summary.additions == null || summary.deletions == null) {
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
                    Text("#$rank${if (login.isNotBlank()) tr(" · 查看个人主页") else tr(" · 未关联 GitHub 账号")}", color = g.fgMuted, fontSize = 11.sp)
                }
            }
            val commitsMetric = ContributionMetric(if (range == ContributionRange.All) tr("累计提交") else tr("整周提交"), contributor.commits, g.fg)
            ContributionMetricGrid(if (listOnly) listOf(commitsMetric) else listOf(
                commitsMetric,
                ContributionMetric(tr("活跃周 · 返回数据"), contributor.activeWeeks?.toLong(), g.accent),
                ContributionMetric(tr("新增行 · 返回周数据"), contributor.additions, g.success, "+"),
                ContributionMetric(tr("删除行 · 返回周数据"), contributor.deletions, g.danger, "−"),
            ))
            val share = contributor.share
            MutedText("${if (truncated) tr("已加载列表提交占比") else tr("返回贡献者提交占比")}：${share?.let { String.format(Locale.getDefault(), "%.1f%%", it * 100) } ?: "—"}")
            Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)).background(g.borderMuted)) {
                if (share != null && share > 0) Box(Modifier.fillMaxWidth(share.toFloat().coerceIn(0f, 1f))
                    .height(5.dp).background(g.success))
            }
            if (listOnly) {
                if (login.isBlank()) MutedText(tr("未关联账号的贡献者无法查询周趋势。"))
                else {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).clickable { expanded = !expanded }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(if (expanded) tr("收起周趋势") else tr("展开查看周趋势（默认最近 3 周）"), Modifier.weight(1f),
                            color = g.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Oc(R.drawable.oc_chevron_right, g.accent, 14.dp)
                    }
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
                HDivider()
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).clickable(onClick = onViewCommits)
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Oc(R.drawable.oc_git_commit, g.accent, 16.dp)
                    Spacer(Modifier.size(8.dp))
                    Text(tr("查看逐笔提交"), Modifier.weight(1f), color = g.accent, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Oc(R.drawable.oc_chevron_right, g.fgMuted, 14.dp)
                }
            }
        }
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
    // 已读到的周提交：往回翻时只请求新的 3 周，已经加载的部分不重新请求
    val history = remember(owner, name, login) { com.mobilegh.data.PersonHistory() }
    LaunchedEffect(owner, name, login, attempt, weeksCount) {
        loading = true
        error = null
        try {
            while (history.loadedWeeks < weeksCount) {
                activity = ContributionStats.personActivityMore(
                    owner, name, login, history,
                    addWeeks = minOf(3, weeksCount - history.loadedWeeks),
                    onProgress = { activity = it },
                )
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
        val hasEarlier = weeksCount < 52
        WeeklyContributionGraph(
            shown.weekly,
            height = 42.dp,
            hasEarlier = hasEarlier,
            onLoadEarlier = {
                if (hasEarlier && !loading) {
                    weeksCount = (weeksCount + 3).coerceAtMost(52)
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
            Row(
                Modifier.fillMaxWidth().padding(top = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MutedText(trf("已显示最近 {0} 周", shown.weekly.size))
                SectionActionChip(tr("往回加载更早 3 周")) {
                    if (!loading) weeksCount = (weeksCount + 3).coerceAtMost(52)
                }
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
    val loader = rememberBrowseLoader("authorLookup:$login", repoGroup(owner, name)) { ContributionStats.authorCommits(owner, name, login, it) }
    val count = loader.data
    Card(Modifier.padding(horizontal = 16.dp, vertical = 5.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("@$login", color = g.fg, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            when {
                count == 0L -> MutedText(tr("默认分支上没有这个作者的提交。"))
                count != null -> {
                    Text(trf("默认分支共 {0} 次提交", contributionCount(count)), color = g.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium)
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
    if (showButton && LOGIN_PATTERN.matches(query.trim())) item {
        GhButton(
            trf("在整个仓库中查找 @{0}", query.trim()),
            modifier = Modifier.padding(horizontal = 16.dp),
            onClick = { onLookup(query.trim()) },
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
internal fun WeeklyContributionGraph(
    points: List<ContributionPoint>,
    height: Dp,
    hasEarlier: Boolean = false,
    onLoadEarlier: (() -> Unit)? = null,
) {
    val g = Gh.c
    val visible = remember(points) { points.takeLast(52) }
    if (visible.isEmpty()) {
        MutedText(tr("周趋势暂无可用数据"))
        return
    }
    if (visible.size == 1) {
        val point = visible.single()
        MutedText(trf("{0}（周起始，UTC） · {1}", point.start, point.commits?.let { trf("{0} 次提交", contributionCount(it)) } ?: tr("数据缺失")))
        return
    }
    val peak = visible.mapNotNull { it.commits }.maxOrNull()
    val peakLabel = peak?.let { contributionCount(it) } ?: "—"
    val missing = visible.count { it.commits == null }
    val description = trf("{0} 至 {1} 的每周提交，已知最高 {2} 次，{3} 周数据缺失", visible.first().start, visible.last().start, peakLabel, missing)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    // 保留稀疏数据的数字；先测量，才能给大字体和长数字留足空间。
    val labels = remember(visible, measurer, density, g.fgMuted) {
        visible.map { point -> point.commits?.let {
            measurer.measure(contributionCount(it), TextStyle(fontSize = 11.sp, color = g.fgMuted))
        } }
    }
    val labelHeight = with(density) { (labels.filterNotNull().maxOfOrNull { it.size.height } ?: 0).toDp() }
    // 选中的周：默认不选中；点按选中某一周，再点一次同一周取消选中；亦可左右拖动或前后切换
    var selected by remember(visible) { mutableStateOf<Int?>(visible.lastIndex) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        MutedText(trf("每周提交{0} · 已知最高 {1}", if (points.size > 52) tr(" · 最近 52 个返回周") else trf(" · {0} 周", visible.size), peakLabel))
        Canvas(
            Modifier.fillMaxWidth().height(height + labelHeight + 4.dp + ChartBubbleSpace).semantics { contentDescription = description }
                .pointerInput(visible) {
                    detectTapGestures { o ->
                        val tapped = (o.x / (size.width.toFloat() / visible.size)).toInt().coerceIn(0, visible.lastIndex)
                        selected = if (selected == tapped) null else tapped
                    }
                }
                .pointerInput(visible) {
                    detectHorizontalDragGestures { change, _ ->
                        selected = (change.position.x / (size.width.toFloat() / visible.size)).toInt().coerceIn(0, visible.lastIndex)
                    }
                },
        ) {
            val slot = size.width / visible.size
            val barWidth = minOf((slot - 2.dp.toPx()).coerceAtLeast(0f), 24.dp.toPx())
            val chartHeight = height.toPx()
            val showLabels = visible.size <= 8 && labels.filterNotNull().all { it.size.width + 4.dp.toPx() <= slot }
            drawLine(g.borderMuted, Offset(0f, size.height), Offset(size.width, size.height))
            selected?.let { sel ->
                drawRoundRect(g.accentSubtle, Offset(sel * slot, 0f), Size(slot, size.height), CornerRadius(3.dp.toPx()))
            }
            visible.forEachIndexed { index, point ->
                val count = point.commits
                if (count == null) {
                    drawLine(g.fgMuted.copy(alpha = 0.35f), Offset((index + 0.5f) * slot, size.height - chartHeight),
                        Offset((index + 0.5f) * slot, size.height), strokeWidth = 1.dp.toPx())
                } else {
                    val barHeight = if (count > 0) (chartHeight * (count.toDouble() / (peak ?: 1L).coerceAtLeast(1L))).toFloat()
                        .coerceIn(minOf(2.dp.toPx(), chartHeight), chartHeight) else 0f
                    val barColor = when {
                        selected == null -> g.accent
                        index == selected -> g.accent
                        else -> g.accent.copy(alpha = 0.55f)
                    }
                    if (count > 0 && barWidth > 0) drawRoundRect(barColor,
                        Offset(index * slot + (slot - barWidth) / 2, size.height - barHeight),
                        Size(barWidth, barHeight), CornerRadius(1.dp.toPx()))
                    if (showLabels) labels[index]?.let { layout ->
                        drawText(layout, topLeft = Offset(index * slot + (slot - layout.size.width) / 2,
                            size.height - barHeight - layout.size.height - 2.dp.toPx()))
                    }
                }
            }
            selected?.let { sel ->
                val selectedPoint = visible[sel]
                val selectedBar = selectedPoint.commits?.takeIf { it > 0 }?.let {
                    (chartHeight * (it.toDouble() / (peak ?: 1L).coerceAtLeast(1L))).toFloat().coerceIn(minOf(2.dp.toPx(), chartHeight), chartHeight)
                } ?: 0f
                drawValueBubble(
                    measurer,
                    listOf(selectedPoint.commits?.let { trf("{0} 次提交", contributionCount(it)) } ?: tr("数据缺失"), trf("{0} 起的一周", selectedPoint.start)),
                    (sel + 0.5f) * slot, size.height - selectedBar,
                    g.canvas, g.fg, borderColor = g.border,
                )
            }
        }
        selected?.let { sel ->
            val point = visible[sel]
            val canGoLeft = sel > 0 || (hasEarlier && onLoadEarlier != null)
            val canGoRight = sel < visible.lastIndex
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(g.canvasSubtle).padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = {
                        if (sel > 0) selected = sel - 1
                        else if (hasEarlier && onLoadEarlier != null) onLoadEarlier()
                    },
                    enabled = canGoLeft,
                ) {
                    Oc(R.drawable.oc_arrow_left, if (canGoLeft) g.fg else g.borderMuted, 16.dp)
                }
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(6.dp)).clickable { selected = null },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        point.commits?.let { trf("{0} 次提交", contributionCount(it)) } ?: tr("数据缺失"),
                        color = g.fg, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                    )
                    MutedText(trf("{0} 起的一周（UTC） · 点按关闭", point.start))
                }
                IconButton({ selected = (sel + 1).coerceAtMost(visible.lastIndex) }, enabled = canGoRight) {
                    Oc(R.drawable.oc_arrow_right, if (canGoRight) g.fg else g.borderMuted, 16.dp)
                }
            }
        }
        val recent = visible.takeLast(12).mapNotNull { it.commits }
        MutedText(trf("点按或左右拖动图表查看某一周 · 最近 {0} 周共 {1} 次 · {2} 至 {3}", visible.takeLast(12).size, contributionCount(recent.sum()), visible.first().start, visible.last().start))
        if (missing > 0) MutedText(tr("灰色竖线表示缺失周数据；零提交周留空。"))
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
internal fun ContributorPreview(owner: String, name: String, loader: com.mobilegh.nav.Loader<ContributionSnapshot>) {
    val g = Gh.c
    val nav = LocalNav.current
    LaunchedEffect(loader) {
        if (loader.data == null && loader.error == null && !loader.loading) loader.load()
    }
    val snapshot = loader.data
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
                if (snapshot.status == ContributionStatus.Pending) {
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
                            Text(trf("{0} 次累计提交", record.total?.let { contributionCount(it) } ?: "—"), color = g.accent,
                                fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
                // 只说明数据来源，不写「最多」：展示的已是提交数最多的三位
                MutedText(tr("按累计提交数排序 · 数据来自 GitHub，缓存可能延迟。"))
            }
        }
    }
}
