package com.mobilegh.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.ContribDay
import com.mobilegh.data.ContribWeek
import com.mobilegh.data.Contributions
import com.mobilegh.data.GitHub
import com.mobilegh.data.RepoWrite
import com.mobilegh.i18n.I18n
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Screen
import com.mobilegh.nav.rememberBrowseLoader
import com.mobilegh.nav.rememberBrowsePager
import com.mobilegh.ui.theme.Gh
import com.mobilegh.ui.theme.GhColors
import com.mobilegh.ui.theme.LightGh
import androidx.compose.ui.platform.LocalLocale

fun weekdayName(weekday: Int): String = when (weekday) {
    0 -> tr("周日")
    1 -> tr("周一")
    2 -> tr("周二")
    3 -> tr("周三")
    4 -> tr("周四")
    5 -> tr("周五")
    6 -> tr("周六")
    else -> ""
}

enum class ContribDetailMode { Day, Week }

@Composable
fun ContributionDayScreen(screen: Screen.ContributionDay) {
    val g = Gh.c
    val nav = LocalNav.current
    val login = screen.login
    var mode by rememberSaveable(screen) { mutableStateOf(ContribDetailMode.Day) }
    var date by rememberSaveable(screen) { mutableStateOf(screen.day.date) }
    val weekDays = remember(screen.week) { screen.week.contributionDays.sortedBy { it.date } }
    val currentDay = weekDays.firstOrNull { it.date == date } ?: screen.day
    val weekStart = weekDays.firstOrNull()?.date ?: currentDay.date
    val weekEnd = weekDays.lastOrNull()?.date ?: currentDay.date
    val weekTotal = weekDays.sumOf { it.contributionCount }

    // 读取当前所选模式对应日期范围的数据
    val fromDate = if (mode == ContribDetailMode.Day) currentDay.date else weekStart
    val toDate = if (mode == ContribDetailMode.Day) currentDay.date else weekEnd

    val loader = rememberBrowseLoader("contributions:$login:$fromDate:$toDate", RepoWrite.SOCIAL) {
        GitHub.contributionsRange(login, fromDate, toDate)
    }
    val details = loader.data
    val dayEvents = if (mode == ContribDetailMode.Day && currentDay.contributionCount > 0) {
        val events = rememberBrowsePager("events:$login", "events") { page, force -> GitHub.userEvents(login, page, force) }
        remember(events.items.toList(), date) { events.items.filter { it.createdAt?.startsWith(date) == true } }
    } else emptyList()

    Page(tr("贡献明细"), subtitle = "@$login") { padding ->
        Column(
            Modifier.fillMaxWidth().padding(padding).verticalScrollWithBar()
                .padding(horizontal = 16.dp).padding(top = 12.dp, bottom = 28.dp),
        ) {
            Segmented(
                listOf(tr("当天贡献"), trf("所在周（{0} 次）", weekTotal)),
                selected = mode.ordinal,
                modifier = Modifier.fillMaxWidth(),
            ) { mode = ContribDetailMode.entries[it] }

            Spacer(Modifier.height(14.dp))

            if (mode == ContribDetailMode.Day) {
                // 单日头部
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "${currentDay.date}  ${weekdayName(currentDay.weekday)}",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = g.fg,
                        )
                        Text(
                            if (currentDay.contributionCount == 0) tr("无贡献记录")
                            else trf("{0} 次贡献", currentDay.contributionCount),
                            fontSize = 13.sp,
                            color = if (currentDay.contributionCount > 0) g.success else g.fgMuted,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                    Box(
                        Modifier
                            .size(24.dp)
                            .background(g.heat[levelOf(currentDay)], RoundedCornerShape(4.dp))
                            .border(1.dp, g.border, RoundedCornerShape(4.dp)),
                    )
                }
            } else {
                // 所在周头部
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            trf("{0} 至 {1}", weekStart, weekEnd),
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            color = g.fg,
                        )
                        Text(
                            trf("{0} 次贡献", weekTotal),
                            fontSize = 13.sp,
                            color = if (weekTotal > 0) g.success else g.fgMuted,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                // 一周 7 天迷你柱状分布
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(g.canvasSubtle)
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    weekDays.forEach { wd ->
                        val isCurrent = wd.date == currentDay.date
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(6.dp))
                                .clickable {
                                    date = wd.date
                                    mode = ContribDetailMode.Day
                                }
                                .padding(vertical = 2.dp),
                        ) {
                            Text(
                                weekdayName(wd.weekday).removePrefix("周"),
                                fontSize = 11.sp,
                                color = if (isCurrent) g.accent else g.fgMuted,
                                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                            )
                            Spacer(Modifier.height(4.dp))
                            Box(
                                Modifier
                                    .size(16.dp)
                                    .background(g.heat[levelOf(wd)], RoundedCornerShape(3.dp))
                                    .border(
                                        if (isCurrent) 1.5.dp else 1.dp,
                                        if (isCurrent) g.accent else g.border,
                                        RoundedCornerShape(3.dp),
                                    ),
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(
                                "${wd.contributionCount}",
                                fontSize = 10.sp,
                                color = if (isCurrent) g.fg else g.fgMuted,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            HDivider()
            Spacer(Modifier.height(12.dp))

            when {
                loader.loading && details == null -> {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = g.fgMuted)
                        Spacer(Modifier.width(10.dp))
                        Text(tr("正在读取贡献明细…"), fontSize = 13.sp, color = g.fgMuted)
                    }
                }
                loader.error != null && details == null -> {
                    InlineError(loader.error.orEmpty()) { loader.refresh() }
                }
                details != null -> {
                    val count = if (mode == ContribDetailMode.Day) currentDay.contributionCount else weekTotal
                    if (details.breakdownTotal == 0 && details.restrictedContributionsCount == 0 && count == 0) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Oc(R.drawable.oc_calendar, g.fgMuted, 36.dp)
                            Spacer(Modifier.height(8.dp))
                            Text(tr("暂无贡献记录"), fontSize = 14.sp, color = g.fgMuted)
                            Text(tr("未产生公开提交、拉取请求、评审或议题。"), fontSize = 12.sp, color = g.fgMuted, modifier = Modifier.padding(top = 4.dp))
                        }
                    } else {
                        ContributionBreakdown(login, details, fromDate = fromDate, toDate = toDate)
                        if (details.restrictedContributionsCount > 0) {
                            Text(
                                trf("另有 {0} 次私有贡献（受隐私设置保护）", details.restrictedContributionsCount),
                                fontSize = 12.sp,
                                color = g.fgMuted,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }

                        if (details.commitContributionsByRepository.isNotEmpty()) {
                            Spacer(Modifier.height(14.dp))
                            Text(tr("参与贡献的仓库"), fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = g.fg)
                            Spacer(Modifier.height(4.dp))
                            val max = details.commitContributionsByRepository.maxOfOrNull { it.contributions.totalCount } ?: 1
                            details.commitContributionsByRepository.forEach { rc ->
                                val name = rc.repository.nameWithOwner
                                Box(Modifier.clip(RoundedCornerShape(6.dp)).clickable {
                                    val parts = name.split('/')
                                    if (parts.size >= 2) {
                                        nav.push(Screen.Repo(parts[0], parts[1]))
                                    }
                                }) {
                                    RatioRow(name, rc.contributions.totalCount, max, g.success, badge = { VisibilityBadge(rc.repository.isPrivate) })
                                }
                            }
                        }

                        if (dayEvents.isNotEmpty()) {
                            Spacer(Modifier.height(14.dp))
                            Text(tr("该日动态明细"), fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = g.fg)
                            Spacer(Modifier.height(6.dp))
                            dayEvents.forEach { ev ->
                                EventItem(ev)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ContributionWeekdayScreen(screen: Screen.ContributionWeekday) {
    val g = Gh.c
    val nav = LocalNav.current
    val title = weekdayName(screen.weekday)
    val period = screen.year?.let { trf("{0} 年", it) } ?: tr("最近一年")
    val loader = rememberBrowseLoader("contributions:${screen.login}:${screen.year}", RepoWrite.SOCIAL) {
        GitHub.contributions(screen.login, screen.year)
    }
    Page(trf("{0}活跃分布与构成", title), subtitle = "@${screen.login}  /  $period") { padding ->
        val body = Modifier.padding(padding).fillMaxSize()
        val calendar = loader.data?.contributionCalendar
        if (calendar == null) {
            val error = loader.error
            if (error == null) Loading(body) else ErrorState(error, body) { loader.refresh() }
            return@Page
        }
        val rows = remember(calendar, screen.weekday) {
            calendar.weeks.mapNotNull { week ->
                week.contributionDays.firstOrNull { it.weekday == screen.weekday }?.let { it to week }
            }.sortedWith(
                compareByDescending<Pair<ContribDay, ContribWeek>> { it.first.contributionCount > 0 }
                    .thenByDescending { it.first.date },
            )
        }
        if (rows.isEmpty()) {
            EmptyState(tr("暂无贡献记录"), modifier = body)
            return@Page
        }
        ScrollbarLazyColumn(body, contentPadding = PaddingValues(16.dp)) {
            item {
                val total = rows.sumOf { it.first.contributionCount }
                val active = rows.count { it.first.contributionCount > 0 }
                val best = rows.maxOf { it.first.contributionCount }
                val percent = total * 100f / calendar.totalContributions.coerceAtLeast(1)
                Text(trf("{0} 次贡献", total), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = g.fg)
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    StatCell(trf("{0} / {1} 周", active, rows.size), tr("活跃周数"), Modifier.weight(1f))
                    StatCell(String.format(LocalLocale.current.platformLocale, "%.1f", total.toFloat() / rows.size), tr("平均贡献/周"), Modifier.weight(1f))
                    StatCell(String.format(LocalLocale.current.platformLocale, "%.1f%%", percent), tr("贡献占比"), Modifier.weight(1f))
                    StatCell("$best", tr("最高单日"), Modifier.weight(1f))
                }
                Text(tr("点按任意一天可直接查看该日的具体构成"), fontSize = 12.sp, color = g.fgMuted, modifier = Modifier.padding(bottom = 8.dp))
            }
            items(rows.size, key = { rows[it].first.date }) { index ->
                val (day, week) = rows[index]
                HDivider()
                Row(
                    Modifier.fillMaxWidth()
                        .clickable { nav.push(Screen.ContributionDay(screen.login, day, week)) }
                        .padding(horizontal = 8.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(14.dp).background(g.heat[levelOf(day)], RoundedCornerShape(3.dp)))
                    Spacer(Modifier.width(10.dp))
                    Text(day.date, fontSize = 14.sp, color = g.fg, modifier = Modifier.weight(1f))
                    Text(
                        if (day.contributionCount == 0) tr("无贡献") else trf("{0} 次贡献", day.contributionCount),
                        fontSize = 13.sp,
                        color = if (day.contributionCount > 0) g.success else g.fgMuted,
                    )
                    Spacer(Modifier.width(6.dp))
                    Oc(R.drawable.oc_chevron_right, g.fgMuted, 14.dp)
                }
            }
        }
    }
}

/**
 * 构造统一的贡献分类饼图扇区数据
 */
fun buildContributionSlices(
    commits: Int,
    prs: Int,
    reviews: Int,
    issues: Int,
    repos: Int,
    g: GhColors = LightGh,
): List<PieSlice> {
    return listOf(
        PieSlice(
            label = tr("提交 Commits"),
            value = commits,
            color = g.success,
            description = tr("在默认或其它分支上提交的代码版本记录"),
        ),
        PieSlice(
            label = tr("拉取请求 Pull Requests"),
            value = prs,
            color = g.accent,
            description = tr("向代码仓库发起的拉取与合并请求"),
        ),
        PieSlice(
            label = tr("代码审查 Review"),
            value = reviews,
            color = g.done,
            description = tr("对其他协作者提交 PR 的评审与反馈"),
        ),
        PieSlice(
            label = tr("议题 Issues"),
            value = issues,
            color = g.attention,
            description = tr("在仓库中创建的问题报告、功能建议或讨论"),
        ),
        PieSlice(
            label = tr("新建仓库"),
            value = repos,
            color = g.fgMuted,
            description = tr("主持或创建的全新开源与私有代码仓库"),
        ),
    )
}

private val Contributions.breakdownTotal: Int
    get() = totalCommitContributions + totalPullRequestContributions + totalPullRequestReviewContributions +
        totalIssueContributions + totalRepositoryContributions

private fun Screen.ContributionPie.slices(colors: GhColors) =
    buildContributionSlices(commits, prs, reviews, issues, repos, colors)

@Composable
internal fun ContributionBreakdown(
    login: String,
    details: Contributions,
    year: Int? = null,
    fromDate: String? = null,
    toDate: String? = null,
) {
    val nav = LocalNav.current
    val destination = Screen.ContributionPie(
        login, details.totalCommitContributions, details.totalPullRequestContributions,
        details.totalPullRequestReviewContributions, details.totalIssueContributions,
        details.totalRepositoryContributions, details.restrictedContributionsCount, year, fromDate, toDate,
    )
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(tr("贡献构成"), fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = Gh.c.fg, modifier = Modifier.weight(1f))
        SectionActionChip(
            text = tr("饼状图"),
            tooltip = tr("查看饼状图构成分析"),
            onClick = { nav.push(destination) },
        )
    }
    Spacer(Modifier.height(6.dp))
    destination.slices(Gh.c).forEachIndexed { index, slice ->
        if (fromDate == null || slice.value > 0) {
            RatioRow(
                slice.label, slice.value, details.breakdownTotal, slice.color,
                onClick = if (slice.value > 0) ({ nav.push(destination.copy(selected = index)) }) else null,
            )
        }
    }
}

@Composable
fun ContributionPieScreen(screen: Screen.ContributionPie) {
    val g = Gh.c
    val slices = remember(screen, g, I18n.isEnglish) { screen.slices(g) }
    val total = slices.sumOf { it.value }
    val restrictedCount = screen.restrictedCount
    val period = when {
        screen.fromDate == null -> screen.year?.let { trf("{0} 年", it) } ?: tr("最近一年")
        screen.toDate == null || screen.fromDate == screen.toDate -> screen.fromDate
        else -> trf("{0} 至 {1}", screen.fromDate, screen.toDate)
    }
    var selectedIndex by rememberSaveable(screen) {
        mutableIntStateOf(screen.selected.takeIf { (slices.getOrNull(it)?.value ?: 0) > 0 } ?: -1)
    }
    val toggle: (Int) -> Unit = { index -> selectedIndex = if (selectedIndex == index) -1 else index }
    val fontScale = LocalDensity.current.fontScale

    Page(tr("贡献构成分析"), subtitle = "@${screen.login}  /  $period") { padding ->
        Column(
            Modifier.fillMaxWidth().padding(padding).testTag("contribution-page").verticalScrollWithBar()
                .padding(horizontal = 16.dp).padding(bottom = 28.dp),
        ) {
            BoxWithConstraints(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 20.dp),
                contentAlignment = Alignment.Center,
            ) {
                val diameter = minOf(maxWidth, 208.dp * fontScale.coerceIn(1f, 1.3f))
                val centerWidth = (diameter - 80.dp).coerceAtLeast(0.dp)
                PieChart(
                    slices = slices,
                    modifier = Modifier.size(diameter).testTag("contribution-ring"),
                    selectedSlice = selectedIndex,
                    onSelectSlice = toggle,
                    centerContent = {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.widthIn(max = centerWidth),
                        ) {
                            val sel = slices.getOrNull(selectedIndex)
                            val value = "${sel?.value ?: total}"
                            val numberSize = centerWidth.value / (fontScale * value.length * 0.68f)
                            Text(
                                value,
                                fontSize = numberSize.coerceIn(10f, 24f).sp,
                                fontWeight = FontWeight.Bold,
                                color = sel?.color ?: g.fg,
                                maxLines = 1,
                            )
                            Text(
                                if (sel != null) String.format(LocalLocale.current.platformLocale, "%.1f%%", sel.value * 100f / total)
                                else tr("公开贡献"),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = g.fg,
                                maxLines = 1,
                            )
                            Text(
                                when {
                                    sel != null -> if (I18n.isEnglish) sel.label else sel.label.substringBefore(' ')
                                    total == 0 -> tr("暂无贡献数据")
                                    else -> tr("点按扇区查看")
                                },
                                fontSize = 11.sp,
                                color = g.fgMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                )
            }

            HDivider()
            Spacer(Modifier.height(14.dp))

            Text(
                tr("各成分占比与说明"),
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = g.fg,
            )
            Spacer(Modifier.height(8.dp))

            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                slices.forEachIndexed { idx, s ->
                    val isSelected = idx == selectedIndex
                    val pct = if (total > 0) (s.value * 100f / total) else 0f
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isSelected) g.canvasSubtle else g.canvasSubtle.copy(alpha = 0.5f))
                            .border(
                                width = if (isSelected) 1.5.dp else 1.dp,
                                color = if (isSelected) s.color else g.border,
                                shape = RoundedCornerShape(8.dp),
                            )
                            .selectable(selected = isSelected, enabled = s.value > 0) { toggle(idx) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier
                                    .size(10.dp)
                                    .background(s.color, CircleShape),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                s.label,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = g.fg,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                trf("{0} 次", s.value),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = g.fg,
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                String.format(LocalLocale.current.platformLocale, "%.1f%%", pct),
                                fontSize = 12.sp,
                                color = g.fgMuted,
                            )
                        }

                        // 迷你进度条
                        Spacer(Modifier.height(6.dp))
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(g.neutralMuted),
                        ) {
                            val f = if (total == 0) 0f else s.value.toFloat() / total
                            if (f > 0f) {
                                Box(
                                    Modifier
                                        .fillMaxWidth(f)
                                        .height(4.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(s.color),
                                )
                            }
                        }

                        if (s.description.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                s.description,
                                fontSize = 12.sp,
                                color = g.fgMuted,
                            )
                        }
                    }
                }
            }

            if (restrictedCount > 0) {
                Spacer(Modifier.height(10.dp))
                Text(
                    trf("另有 {0} 次私有仓库贡献，因隐私设置未纳入上方公开成分。", restrictedCount),
                    fontSize = 12.sp,
                    color = g.fgMuted,
                )
            }
        }
    }
}
