package com.mobilegh.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.SEARCH_LANGUAGES
import com.mobilegh.data.SearchFilterCodec
import com.mobilegh.data.SearchFilters
import com.mobilegh.data.SearchType
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.ui.components.ChoicePicker
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.SectionActionChip
import com.mobilegh.ui.theme.Dimens
import com.mobilegh.ui.theme.Gh

internal val SearchFiltersSaver = Saver<SearchFilters, String>({ SearchFilterCodec.encode(it) }, SearchFilterCodec::decode)

internal class SearchField(
    val key: String,
    val label: String,
    val icon: Int,
    val active: Boolean,
    val picker: (((SearchFilters) -> Unit) -> FilterChoices)? = null,
    val editor: @Composable ((SearchFilters) -> Unit) -> Unit,
) {
    fun clear(type: Int, filters: SearchFilters) = if (key == "labels") filters.copy(labels = "") else filters.remove(type, key)
}

internal fun searchFields(type: Int, filters: SearchFilters, scoped: Boolean = false): List<SearchField> = buildList {
    fun text(key: String, title: String, icon: Int, value: String, hint: String, change: (String) -> SearchFilters) {
        add(SearchField(key, title, icon, value.isNotBlank()) { apply -> FilterField(title, value, { apply(change(it)) }, hint) })
    }
    fun language(key: String, value: String, change: (String) -> SearchFilters) {
        val title = tr("语言")
        val current = value.takeIf { it.isNotBlank() }
        val options = if (current != null && current !in SEARCH_LANGUAGES) listOf(current) + SEARCH_LANGUAGES else SEARCH_LANGUAGES
        add(SearchField(key, title, R.drawable.oc_code, value.isNotBlank(), picker = { apply ->
            FilterChoices(title, R.drawable.oc_code, options, current, all = tr("不限")) { apply(change(it.orEmpty())) }
        }) { apply ->
            val all = tr("不限")
            PickerRow(title, current ?: all, listOf(all) + options) { apply(change(options.getOrNull(it - 1).orEmpty())) }
        })
    }
    fun options(
        key: String, title: String, icon: Int, selected: Int, choices: List<String>, change: (Int) -> SearchFilters,
        editor: @Composable ((Int) -> Unit) -> Unit,
    ) {
        add(SearchField(key, title, icon, selected > 0, picker = { apply ->
            FilterChoices(title, icon, choices, choices.getOrNull(selected)) { apply(change(choices.indexOf(it).coerceAtLeast(0))) }
        }) { apply -> editor { apply(change(it)) } })
    }
    fun number(key: String, title: String, icon: Int, value: Int, steps: List<Int>, unit: String = tr("以上"), change: (Int) -> SearchFilters) {
        val choices = steps.map { if (it == 0) tr("不限") else "$it $unit" }
        val selected = steps.indexOf(value).coerceAtLeast(0)
        options(key, title, icon, selected, choices, { change(steps[it]) }) { select -> PickerRow(title, choices[selected], choices, select) }
    }
    fun choice(key: String, title: String, icon: Int, value: Int, choices: List<String>, change: (Int) -> SearchFilters) {
        options(key, title, icon, value, choices, change) { select -> ChoicePicker(title, choices, value, select) }
    }
    val owner = tr("仓库所属用户或组织")
    val ownerHint = tr("留空仓库名时才生效")
    when (type) {
        SearchType.COMMIT -> {
            text("repo", tr("仓库"), R.drawable.oc_repo, filters.commitRepo, "owner/name") { filters.copy(commitRepo = it) }
            text("author", tr("作者"), R.drawable.oc_person, filters.commitAuthor, tr("GitHub 用户名或邮箱")) { filters.copy(commitAuthor = it) }
            text("committer", tr("提交者"), R.drawable.oc_git_commit, filters.committer, tr("GitHub 用户名或邮箱")) { filters.copy(committer = it) }
            choice("mergeMode", tr("合并提交"), R.drawable.oc_git_merge, filters.mergeMode, listOf(tr("不限"), tr("仅合并提交"), tr("排除合并提交"))) { filters.copy(mergeMode = it) }
        }
        SearchType.DISCUSSION -> {
            text("repo", tr("仓库"), R.drawable.oc_repo, filters.discussionRepo, "owner/name") { filters.copy(discussionRepo = it) }
            text("author", tr("作者"), R.drawable.oc_person, filters.discussionAuthor, tr("GitHub 用户名")) { filters.copy(discussionAuthor = it) }
            choice("answered", tr("回答状态"), R.drawable.oc_comment, filters.answered, listOf(tr("不限"), tr("已回答"), tr("未回答"))) { filters.copy(answered = it) }
        }
        SearchType.TOPIC -> choice("featured", tr("主题标签（Topics）"), R.drawable.oc_tag, filters.topicFeatured, listOf(tr("不限"), tr("精选主题"))) { filters.copy(topicFeatured = it) }
        SearchType.REPO -> {
            language("language", filters.repoLanguage) { filters.copy(repoLanguage = it) }
            number("stars", tr("最少 Star 数"), R.drawable.oc_star, filters.minStars, listOf(0, 10, 100, 500, 1000, 5000, 10000)) { filters.copy(minStars = it) }
            number("forks", tr("最少 Fork 数"), R.drawable.oc_repo_forked, filters.minForks, listOf(0, 10, 50, 100, 500, 1000)) { filters.copy(minForks = it) }
            text("topic", "Topic", R.drawable.oc_tag, filters.topic, tr("填写一个主题，如 android")) { filters.copy(topic = it) }
            text("owner", owner, R.drawable.oc_organization, filters.repoOwner, tr("如 JetBrains")) { filters.copy(repoOwner = it) }
            choice("archived", tr("归档状态"), R.drawable.oc_archive, filters.archived, listOf(tr("不限"), tr("仅归档"), tr("排除归档"))) { filters.copy(archived = it) }
        }
        SearchType.USER -> {
            choice("userType", tr("账号类型"), R.drawable.oc_person, filters.userType, listOf(tr("不限"), tr("用户"), tr("组织"))) { filters.copy(userType = it) }
            text("location", tr("所在地"), R.drawable.oc_location, filters.location, tr("如 China / Tokyo")) { filters.copy(location = it) }
            language("userLanguage", filters.userLanguage) { filters.copy(userLanguage = it) }
            number("followers", tr("最少关注者人数"), R.drawable.oc_people, filters.minFollowers, listOf(0, 10, 50, 100, 1000)) { filters.copy(minFollowers = it) }
        }
        SearchType.CODE -> {
            if (!scoped) {
                text("repo", tr("仓库"), R.drawable.oc_repo, filters.codeRepo, tr("owner/name，留空可跨仓库搜索")) { filters.copy(codeRepo = it) }
                text("codeOwner", owner, R.drawable.oc_organization, filters.codeOwner, ownerHint) { filters.copy(codeOwner = it) }
            }
            language("codeLanguage", filters.codeLanguage) { filters.copy(codeLanguage = it) }
            text("path", tr("路径"), R.drawable.oc_file_directory, filters.path, tr("如 src/main")) { filters.copy(path = it) }
            text("filename", tr("文件名"), R.drawable.oc_file, filters.filename, tr("如 build.gradle")) { filters.copy(filename = it) }
        }
        else -> {
            choice("state", tr("状态"), R.drawable.oc_issue_opened, filters.state, listOf(tr("不限"), tr("开放"), tr("已关闭"))) { filters.copy(state = it) }
            text("repo", tr("仓库"), R.drawable.oc_repo, filters.issueRepo, "owner/name") { filters.copy(issueRepo = it) }
            text("author", tr("作者"), R.drawable.oc_person, filters.author, tr("GitHub 用户名")) { filters.copy(author = it) }
            text("labels", tr("标签"), R.drawable.oc_tag, filters.labels, tr("多个标签用英文逗号分隔")) { filters.copy(labels = it) }
            text("issueOwner", owner, R.drawable.oc_organization, filters.issueOwner, ownerHint) { filters.copy(issueOwner = it) }
            language("issueLanguage", filters.issueLanguage) { filters.copy(issueLanguage = it) }
            number("comments", tr("最少评论数"), R.drawable.oc_comment, filters.minComments, listOf(0, 5, 10, 20, 50)) { filters.copy(minComments = it) }
            number("updated", tr("更新时间"), R.drawable.oc_clock, filters.updatedDays, listOf(0, 7, 30, 90, 365), tr("天内")) { filters.copy(updatedDays = it) }
        }
    }
}

internal fun SearchFilters.displayChips(type: Int, scoped: Boolean = false): Map<String, String> {
    val chips = activeChips(type).toMap()
    return chips.filterKeys { key ->
        when (key) {
            "repo" -> !scoped
            "codeOwner", "issueOwner" -> !scoped && "repo" !in chips
            else -> true
        }
    }.mapValues { (key, value) ->
        when (key) {
            "path" -> tr("路径") + " " + value.removePrefix("path:")
            "filename" -> tr("文件名") + " " + value.removePrefix("filename:")
            "topic" -> "Topic " + value.removePrefix("topic:")
            else -> value
        }
    }
}

private data class SearchTag(val field: SearchField, val label: String, val removeKey: String? = null)

@Composable
internal fun SearchTags(
    type: Int, filters: SearchFilters, compact: Boolean, scoped: Boolean = false,
    onEdit: (String) -> Unit, onRemove: (String) -> Unit, onClear: () -> Unit,
) {
    val colors = Gh.c
    val active = filters.displayChips(type, scoped)
    val fields = searchFields(type, filters, scoped).flatMap { field ->
        val matches = if (field.key == "labels") active.filterKeys { it.startsWith("label:") }
            else active.filterKeys { it == field.key }
        matches.map { (key, label) -> SearchTag(field, label, key) }.ifEmpty { listOf(SearchTag(field, field.label)) }
    }
    val clear: @Composable () -> Unit = { if (active.isNotEmpty()) SectionActionChip(tr("全部清除"), onClick = onClear) }
    val tags: @Composable () -> Unit = {
        for ((field, label, removeKey) in fields) {
            if (compact && active.isNotEmpty() && removeKey == null) continue
            val selected = removeKey != null
            val tint = if (selected) colors.accent else colors.fgMuted
            val shape = RoundedCornerShape(Dimens.radius)
            Row(
                Modifier.padding(vertical = 4.dp).clip(shape)
                    .background(if (selected) colors.accentSubtle else colors.canvas)
                    .border(1.dp, if (selected) colors.accent.copy(alpha = 0.4f) else colors.border, shape),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier.widthIn(max = 226.dp).heightIn(min = 38.dp)
                        .clickable(role = Role.Button) { onEdit(field.key) }
                        .semantics { contentDescription = trf("编辑筛选条件 {0}", label) }
                        .padding(start = 11.dp, end = if (selected) 2.dp else 10.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Oc(field.icon, tint, 15.dp)
                    Text(label, Modifier.weight(1f, fill = false), color = if (selected) tint else colors.fg,
                        fontWeight = FontWeight.Medium, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!selected) Oc(R.drawable.oc_chevron_down, tint, 11.dp)
                }
                if (removeKey != null) Oc(R.drawable.oc_x, tint, 14.dp, Modifier.clickable(role = Role.Button) { onRemove(removeKey) }
                    .padding(12.dp), contentDescription = trf("移除筛选条件 {0}", label))
            }
        }
    }
    val spacing = Arrangement.spacedBy(8.dp)
    if (compact) {
        val scroll = rememberScrollState()
        LaunchedEffect(type, active) { scroll.scrollTo(0) }
        Row(Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = spacing, verticalAlignment = Alignment.CenterVertically) {
            tags()
            clear()
        }
    } else {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("快速筛选"), Modifier.weight(1f), color = colors.fg, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                clear()
            }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = spacing, itemVerticalAlignment = Alignment.CenterVertically) { tags() }
        }
    }
}
