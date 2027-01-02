package com.mobilegh.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import com.mobilegh.R
import com.mobilegh.data.BrowseCache
import com.mobilegh.data.OrgTeam
import com.mobilegh.data.OrgTeamMember
import com.mobilegh.data.OrgTeamPage
import com.mobilegh.data.OrgTeamRole
import com.mobilegh.data.OrgTeamRow
import com.mobilegh.data.OrgTeamsClient
import com.mobilegh.data.Session
import com.mobilegh.data.teamLogin
import com.mobilegh.data.teamWriteScope
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.PageMetadata
import com.mobilegh.nav.rememberBrowsePager
import com.mobilegh.nav.PagerPage
import com.mobilegh.nav.Screen
import com.mobilegh.nav.retain
import com.mobilegh.nav.sameAccount
import com.mobilegh.nav.write
import com.mobilegh.ui.components.*
import com.mobilegh.ui.theme.Gh

private data class TeamEdit(val member: OrgTeamMember? = null, val remove: Boolean = false)

private fun OrgTeamRole.label() = if (this == OrgTeamRole.Maintainer) tr("维护者") else tr("成员")

private fun teamVisibility(secret: Boolean) = if (secret) tr("私密团队") else tr("组织内可见")

@Composable
fun OrgTeamsScreen(org: String, slug: String?) {
    val entry = LocalEntry.current
    val nav = LocalNav.current
    val context = rememberCtx()
    val title = if (slug == null) tr("团队") else tr("团队成员")
    fun active() = entry.sameAccount() && !entry.login.isNullOrBlank() && !Session.authExpired
    if (!active()) {
        Page(title, subtitle = org) { padding ->
            EmptyState(tr("账号已切换或登录已过期，请重新打开页面"), modifier = Modifier.padding(padding).fillMaxSize())
        }
        return
    }
    val client = remember(entry) { OrgTeamsClient(entry.login.orEmpty(), ::active) }
    var inherited by rememberSaveable(org, slug) { mutableStateOf(false) }
    val children = inherited
    val listKey = "org-teams:$org:${slug.orEmpty()}:$children"
    var page by retain("$listKey:page") { mutableStateOf<OrgTeamPage?>(null) }
    val pager = rememberBrowsePager<OrgTeamRow>(listKey, "org-teams:$org", verifyCached = true, fetchAfter = { cursor, _ ->
        val result = client.page(org, slug, cursor, children)
        PagerPage(result.rows, hasMore = result.next != null,
            metadata = PageMetadata(totalCount = result.total, nextCursor = result.next), onCommit = { page = result })
    })
    var edit by retain("team-edit") { mutableStateOf<TeamEdit?>(null) }
    var failure by retain("team-error") { mutableStateOf<String?>(null) }
    var busy by retain("team-busy") { mutableStateOf(false) }
    val current = page
    val team = current?.team
    val add = if (slug == null) tr("新建团队") else tr("添加成员")
    val writable = current?.writable == true && teamWriteScope(Session.grantedScopes)
    fun enabled() = active() && writable && !busy && !pager.loading && !pager.silentRefreshing && pager.error == null && current === page
    fun open(action: TeamEdit) {
        if (!enabled()) return
        failure = null
        edit = action
    }
    fun submit(action: TeamEdit, input: String, description: String, secret: Boolean, role: OrgTeamRole) {
        if (current == null || !enabled() || edit != action) return
        busy = true
        failure = null
        entry.write(onError = { message ->
            busy = false
            if (active()) failure = message
        }, onDone = { result: Pair<String, String?> ->
            busy = false
            edit = null
            if (active()) {
                BrowseCache.invalidate("org-teams:$org")
                pager.refresh()
                if (nav.top === entry) {
                    context.toast(result.first)
                    result.second?.let { nav.push(Screen.OrgTeams(org, it)) }
                }
            }
        }) {
            val member = action.member
            when {
                team == null -> {
                    val created = client.create(current, input, description, secret)
                    trf("已创建 {0}", "@$org/$created") to created
                }
                member != null && action.remove -> {
                    client.remove(current, member)
                    trf("已从团队移除 {0}", "@${member.user.login}") to null
                }
                else -> {
                    val login = member?.user?.login ?: input
                    val result = client.setMember(current, login, role, member?.role)
                    val message = if (result.pending) tr("邀请已发送")
                    else trf("{0} 的团队角色：{1}", "@${teamLogin(login)}", result.role.label())
                    message to null
                }
            }
        }
    }
    Page(team?.name ?: title, subtitle = if (slug == null) org else "@$org/$slug", actions = {
        OcButton(R.drawable.oc_sync, { pager.refresh() }, enabled = !busy && !pager.loading, description = tr("刷新"))
    }) { padding ->
        var query by rememberSaveable(listKey) { mutableStateOf("") }
        val searching = query.isNotBlank()
        val focus = LocalFocusManager.current
        var autoPages by rememberSaveable(listKey, query) { mutableIntStateOf(0) }
        fun matchesRow(row: OrgTeamRow): Boolean {
            val q = query.trim().removePrefix("@")
            if (q.isEmpty()) return true
            return when (row) {
                is OrgTeam -> row.name.contains(q, ignoreCase = true) ||
                    row.slug.contains(q, ignoreCase = true) ||
                    row.description?.contains(q, ignoreCase = true) == true
                is OrgTeamMember -> userMatchesQuery(row.user, q) ||
                    row.role.label().contains(q, ignoreCase = true)
            }
        }
        val matchCount = remember(pager.contentVersion, query) {
            if (!searching) 0 else pager.items.count(::matchesRow)
        }
        LaunchedEffect(pager, query, matchCount, pager.successVersion, pager.canLoadMore, pager.error) {
            if (!searching || !pager.canLoadMore || pager.error != null || matchCount >= 10 || autoPages >= 4) return@LaunchedEffect
            delay(250)
            if (pager.canLoadMore && pager.error == null) {
                autoPages++
                pager.loadMore()
            }
        }
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (slug != null) {
                Segmented(listOf(tr("直接成员"), tr("子团队成员")), if (children) 1 else 0,
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), enabled = !busy) {
                    inherited = it == 1
                }
            }
            CompactSearchField(
                query, { query = it },
                if (slug == null) tr("搜索团队") else tr("搜索用户名或姓名"),
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                onSearch = { focus.clearFocus() },
            ) {
                if (query.isNotEmpty()) FieldAction(R.drawable.oc_x, tr("清空搜索")) { query = "" }
            }
            HDivider()
            PagedList(pager, Modifier.weight(1f).fillMaxWidth(), state = rememberEntryLazyListState(listKey), itemKey = { it.key },
                empty = if (slug == null) tr("暂无可见的团队") else tr("暂无成员"),
                emptyIcon = R.drawable.oc_people,
                emptyAction = if (searching) tr("清空搜索") else tr("刷新"),
                onEmptyAction = if (searching) ({ query = "" }) else null,
                autoLoad = !searching,
                itemFilter = if (searching) ::matchesRow else null,
                filteredEmpty = if (slug == null) tr("无匹配结果") else tr("已加载的用户中没有匹配结果"),
                header = {
                    if (current != null) item {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            team?.description?.takeIf { it.isNotBlank() }?.let {
                                Text(it, fontSize = 14.sp, color = Gh.c.fg)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(if (team == null) trf("{0} 个团队", current.total) else trf("{0} 名成员", current.total),
                                        fontWeight = FontWeight.SemiBold, color = Gh.c.fg, fontSize = 15.sp)
                                    if (team != null) Text(teamVisibility(team.secret), color = Gh.c.fgMuted, fontSize = 12.sp)
                                }
                                if (writable) GhButton(add, icon = R.drawable.oc_plus, enabled = enabled()) { open(TeamEdit()) }
                                else Pill(tr("只读"))
                            }
                        }
                    }
                }, skeleton = Skeleton.User) { row ->
                when (row) {
                    is OrgTeam -> TeamRow(org, row) {
                        if (active() && !busy) nav.push(Screen.OrgTeams(org, row.slug))
                    }
                    is OrgTeamMember -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { UserItem(row.user, subtitle = row.role.label()) }
                        if (writable) MoreMenu(listOf(
                            MenuAction(tr("修改角色"), enabled = enabled()) { open(TeamEdit(row)) },
                            MenuAction(tr("移除成员"), enabled = enabled(), danger = true) { open(TeamEdit(row, remove = true)) },
                        ))
                    }
                }
            }
        }
    }
    edit?.let { action ->
        TeamEditDialog(org, slug, action, busy, enabled(), failure, dismiss = {
            if (!busy) edit = null
        }) { input, description, secret, role ->
            submit(action, input, description, secret, role)
        }
    }
}

@Composable
private fun TeamRow(org: String, team: OrgTeam, open: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = open).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Oc(if (team.secret) R.drawable.oc_lock else R.drawable.oc_people, Gh.c.fgMuted, 20.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(team.name, fontWeight = FontWeight.SemiBold, color = Gh.c.fg, fontSize = 15.sp)
            Text("@$org/${team.slug}", fontSize = 13.sp, color = Gh.c.fgMuted)
            team.description?.takeIf { it.isNotBlank() }?.let {
                Text(it, fontSize = 13.sp, color = Gh.c.fgMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        Oc(R.drawable.oc_chevron_right, Gh.c.fgMuted, 16.dp)
    }
}

@Composable
private fun TeamEditDialog(
    org: String, slug: String?, edit: TeamEdit, busy: Boolean, enabled: Boolean, failure: String?,
    dismiss: () -> Unit, confirm: (String, String, Boolean, OrgTeamRole) -> Unit,
) {
    val member = edit.member
    var input by rememberSaveable { mutableStateOf("") }
    var description by rememberSaveable { mutableStateOf("") }
    var secret by rememberSaveable { mutableStateOf(false) }
    var role by rememberSaveable { mutableStateOf(member?.role ?: OrgTeamRole.Member) }
    val title = when {
        slug == null -> tr("新建团队")
        edit.remove -> tr("移除成员")
        member == null -> tr("添加成员")
        else -> tr("修改角色")
    }
    val valid = when {
        slug == null -> input.isNotBlank()
        member == null -> teamLogin(input) != null
        else -> edit.remove || role != member.role
    }
    val button = when {
        busy -> tr("保存中…")
        slug == null -> tr("创建")
        edit.remove -> tr("移除")
        member == null -> tr("添加")
        else -> tr("保存")
    }
    GhDialog(title, dismiss, confirm = button, danger = edit.remove, dismissEnabled = !busy,
        confirmEnabled = enabled && valid, onConfirm = { confirm(input, description, secret, role) }) {
        Column(Modifier.verticalScrollWithBar(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (slug == null) {
                GhField(input, { input = it }, tr("名称"), Modifier.fillMaxWidth(), enabled = !busy)
                GhField(description, { description = it }, tr("描述"), Modifier.fillMaxWidth(), singleLine = false, enabled = !busy, allowEmoji = true)
                Segmented(listOf(teamVisibility(false), teamVisibility(true)), if (secret) 1 else 0,
                    Modifier.fillMaxWidth(), enabled = !busy) { secret = it == 1 }
            } else if (edit.remove && member != null) {
                Text(trf("确定将 {0} 从 {1} 移除吗？对方可能会失去这个团队授予的仓库访问权限。", "@${member.user.login}", "@$org/$slug"))
            } else {
                if (member == null) {
                    GhField(input, { input = it }, tr("GitHub 用户名"), Modifier.fillMaxWidth(), enabled = !busy)
                    if (input.isNotBlank() && !valid) Text(tr("GitHub 用户名格式无效"), color = Gh.c.danger, fontSize = 13.sp)
                    Text(tr("如果组织所有者添加了组织外的用户，GitHub 会向对方发送邀请。"), color = Gh.c.fgMuted, fontSize = 13.sp)
                } else {
                    Text("@${member.user.login}", fontWeight = FontWeight.SemiBold)
                }
                Segmented(OrgTeamRole.entries.map { it.label() }, role.ordinal,
                    Modifier.fillMaxWidth(), enabled = !busy) { role = OrgTeamRole.entries[it] }
            }
            failure?.let { InlineError(it) }
        }
    }
}
