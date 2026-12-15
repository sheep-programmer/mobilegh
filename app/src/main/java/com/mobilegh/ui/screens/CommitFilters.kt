package com.mobilegh.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mobilegh.data.Commit
import com.mobilegh.data.ContributionDates
import com.mobilegh.data.ContributionRange
import com.mobilegh.data.validateContributionDates
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trc
import com.mobilegh.i18n.trf
import com.mobilegh.ui.components.FilterSheet
import com.mobilegh.ui.components.GhButton
import com.mobilegh.ui.components.GhField
import com.mobilegh.ui.components.SectionActionChip
import java.time.LocalDate
import java.time.ZoneOffset

internal data class CommitFilter(val author: String? = null, val since: String? = null, val until: String? = null) {
    fun chips() = buildList {
        author?.let { add("author" to trf("作者 {0}", it)) }
        if (since != null || until != null) add("date" to trf("{0} 至 {1}（按提交时间筛选，UTC）",
            since?.take(10) ?: tr("不限"), until?.take(10) ?: tr("不限")))
    }
}

internal fun commitFilter(author: String, dates: ContributionDates?) = CommitFilter(
    author.trim().removePrefix("@").takeIf { it.isNotBlank() },
    dates?.start?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toString(),
    dates?.end?.plusDays(1)?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.minusSeconds(1)?.toString(),
)

@Composable
internal fun CommitFilterSheet(initial: CommitFilter, commits: List<Commit>, dismiss: () -> Unit, apply: (CommitFilter) -> Unit) {
    val today = LocalDate.now(ZoneOffset.UTC)
    var author by rememberSaveable { mutableStateOf(initial.author.orEmpty()) }
    var range by rememberSaveable { mutableStateOf(if (initial.since == null && initial.until == null) ContributionRange.All else ContributionRange.Custom) }
    var start by rememberSaveable { mutableStateOf(initial.since?.take(10) ?: today.minusDays(29).toString()) }
    var end by rememberSaveable { mutableStateOf(initial.until?.take(10) ?: today.toString()) }
    val validation = if (range == ContributionRange.Custom) validateContributionDates(start, end, today) else null
    val dates = validation?.dates ?: range.days?.let { ContributionDates(today.minusDays(it - 1), today) }
    val suggestions = remember(commits, author) {
        commits.asSequence().mapNotNull { it.author?.login }.filter { it.isNotBlank() && it.contains(author.trim().removePrefix("@"), true) }
            .distinct().take(12).toList()
    }
    FilterSheet(tr("筛选提交"), null, tr("关闭筛选"), dismiss, footer = {
        GhButton(tr("重置"), Modifier.weight(1f)) { author = ""; range = ContributionRange.All }
        GhButton(tr("取消"), Modifier.weight(1f), onClick = dismiss)
        GhButton(trc("应用", "action"), Modifier.weight(1f), primary = true, enabled = validation?.error == null) {
            apply(commitFilter(author, dates))
        }
    }) {
        GhField(author, { author = it }, tr("作者"), Modifier.fillMaxWidth(), placeholder = tr("GitHub 用户名或邮箱"))
        if (suggestions.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            suggestions.forEach { login -> SectionActionChip("@$login") { author = login } }
        }
        ContributionRangeFilter(range, start, end, today, validation?.error, { range = it }, { start = it }, { end = it })
    }
}
