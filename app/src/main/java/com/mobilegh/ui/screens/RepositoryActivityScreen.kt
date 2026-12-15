package com.mobilegh.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.ActivityFilter
import com.mobilegh.data.Api
import com.mobilegh.data.CodeReading
import com.mobilegh.data.CommunityProfile
import com.mobilegh.data.RepositoryActivity
import com.mobilegh.data.repoGroup
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trc
import com.mobilegh.i18n.trf
import com.mobilegh.nav.*
import com.mobilegh.ui.components.*
import com.mobilegh.ui.theme.Gh

@Composable
internal fun RepositoryActivityScreen(owner: String, name: String) {
    val nav = LocalNav.current
    var filter by retain("activity-filter") { mutableStateOf(ActivityFilter()) }
    var editing by rememberSaveable { mutableStateOf(false) }
    val periods = listOf(tr("不限"), tr("最近一天"), tr("最近一周"), tr("最近一个月"), tr("最近三个月"), tr("最近一年"))
    val types = listOf(tr("不限"), tr("推送"), tr("强制推送"), tr("创建分支"), tr("删除分支"), tr("合并 PR"), tr("合并队列"))
    val current = filter
    val chips = buildList {
        if (current.branch.isNotEmpty()) add("branch" to current.branch)
        if (current.actor.isNotEmpty()) add("actor" to "@${current.actor}")
        if (current.period != 0) add("period" to periods[current.period])
        if (current.type != 0) add("type" to types[current.type])
    }
    val key = current.path(owner, name, null)
    val pager = rememberBrowsePager(key, repoGroup(owner, name), verifyCached = true, fetchAfter = { cursor, force ->
        val (events, next) = RepositoryActivity.page(current.path(owner, name, cursor), cursor, force)
        PagerPage(events, hasMore = next != null, metadata = PageMetadata(nextCursor = next))
    })
    OnRepoChanged(owner, name) { pager.refresh() }
    Page(tr("仓库活动"), subtitle = "$owner/$name", onSubtitleClick = { nav.toRepoHome(owner, name) }, actions = {
        FilterEntry(chips.size) { editing = true }
        MoreMenu(listOf(
            MenuAction(tr("刷新")) { pager.refresh() },
            MenuAction(tr("最近推送")) { nav.push(Screen.Pushes(owner, name)) },
            MenuAction(tr("社区健康度")) { nav.push(Screen.Community(owner, name)) },
        ))
    }) { padding ->
        Column(Modifier.padding(padding)) {
            if (chips.isNotEmpty()) ActiveFilterChips(chips, { key ->
                filter = when (key) {
                    "branch" -> filter.copy(branch = "")
                    "actor" -> filter.copy(actor = "")
                    "period" -> filter.copy(period = 0)
                    else -> filter.copy(type = 0)
                }
            }, { filter = ActivityFilter() })
            PagedList(pager, state = rememberEntryLazyListState(key), itemKey = { it.id }, emptyIcon = R.drawable.oc_pulse) { event ->
                val actor = event.actor
                val before = event.previous
                val after = event.current
                val revision = after ?: before
                val kind = types.getOrNull(ActivityFilter.types.indexOf(event.activityType)) ?: event.activityType
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Avatar(actor?.avatarUrl, 32.dp, if (actor == null) Modifier else Modifier.clickable { nav.push(Screen.Profile(actor.login)) })
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        MetadataRow {
                            Text(actor?.login ?: "ghost", fontWeight = FontWeight.SemiBold, color = Gh.c.fg, fontSize = 14.sp)
                            Text(kind, color = if (event.activityType == "force_push") Gh.c.attention else Gh.c.fgMuted)
                            Text(fmtDateTime(event.timestamp))
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Oc(R.drawable.oc_git_branch, Gh.c.fgMuted, 15.dp)
                            Text(event.branch, Modifier.clickable { filter = filter.copy(branch = event.branch) }, fontSize = 13.sp,
                                color = Gh.c.accent, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        if (revision != null) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(revision.take(7), Modifier.weight(1f).clickable { nav.push(Screen.CommitDetail(owner, name, revision)) }
                                .padding(vertical = 8.dp), fontFamily = FontFamily.Monospace, color = Gh.c.accent, fontSize = 13.sp)
                            if (before != null && after != null && before != after) {
                                SectionActionChip(tr("比较变更")) { nav.push(Screen.Compare(owner, name, before, after)) }
                            }
                        }
                    }
                }
            }
        }
    }
    if (editing) {
        var draft by remember { mutableStateOf(current) }
        FilterSheet(tr("筛选仓库活动"), "$owner/$name", tr("关闭筛选"), { editing = false }, footer = {
            GhButton(tr("重置"), Modifier.weight(1f)) { draft = ActivityFilter() }
            GhButton(tr("取消"), Modifier.weight(1f)) { editing = false }
            GhButton(trc("应用", "action"), Modifier.weight(1f), primary = true) {
                filter = draft.copy(actor = draft.actor.trim().removePrefix("@"), branch = draft.branch.trim())
                editing = false
            }
        }) {
            GhField(draft.branch, { draft = draft.copy(branch = it) }, tr("分支"), placeholder = tr("所有分支"))
            GhField(draft.actor, { draft = draft.copy(actor = it) }, tr("操作者"), placeholder = tr("GitHub 用户名"))
            ChoicePicker(tr("时间范围"), periods, draft.period) { draft = draft.copy(period = it) }
            ChoicePicker(tr("活动类型"), types, draft.type) { draft = draft.copy(type = it) }
        }
    }
}

@Composable
internal fun CommunityScreen(owner: String, name: String) {
    val nav = LocalNav.current
    val profile = rememberBrowseLoader<CommunityProfile>("community", repoGroup(owner, name), verifyCached = true) { force ->
        Api.get("${CodeReading.repoPath(owner, name)}/community/profile", force)
    }
    Page(tr("社区健康度"), subtitle = "$owner/$name", onSubtitleClick = { nav.toRepoHome(owner, name) }, actions = {
        MoreMenu(listOf(MenuAction(tr("刷新")) { profile.refresh() }))
    }) { padding ->
        LoadBox(profile, Modifier.padding(padding).fillMaxSize()) { data ->
            Column(Modifier.fillMaxSize().verticalScrollWithBar().padding(vertical = 10.dp)) {
                data.healthPercentage?.let { value ->
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(trf("社区标准完成度 {0}%", value), color = Gh.c.fg, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                        LinearProgressIndicator(progress = { value.coerceIn(0, 100) / 100f }, Modifier.fillMaxWidth(), color = Gh.c.success, trackColor = Gh.c.neutralMuted)
                        data.updatedAt?.let { Text(fmtDateTime(it), color = Gh.c.fgMuted, fontSize = 12.sp) }
                    }
                }
                val standards = listOf("readme" to "README", "license" to tr("许可证"), "code_of_conduct_file" to tr("行为准则"),
                    "contributing" to tr("贡献指南"), "issue_template" to tr("Issue 模板"), "pull_request_template" to tr("PR 模板"))
                standards.forEach { (key, title) ->
                    val file = data.files[key] ?: if (key == "code_of_conduct_file") data.files["code_of_conduct"] else null
                    val target = file?.htmlUrl?.let { Links.route(it) } as? Screen.Blob
                    Row(Modifier.fillMaxWidth().clickable(enabled = target != null) { target?.let { nav.push(it) } }
                        .padding(horizontal = 16.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (file == null) Oc(R.drawable.oc_circle_slash, Gh.c.fgMuted) else Oc(R.drawable.oc_check_circle, Gh.c.success)
                        Text(title, Modifier.weight(1f), fontWeight = FontWeight.Medium, color = Gh.c.fg)
                        if (file == null) Text(tr("未检测到"), fontSize = 12.sp, color = Gh.c.fgMuted)
                        if (target != null) Oc(R.drawable.oc_chevron_right, Gh.c.fgMuted, 14.dp)
                    }
                    HDivider()
                }
            }
        }
    }
}
