package com.mobilegh.ui.screens

import com.mobilegh.ui.theme.Mono
import androidx.compose.foundation.background
import com.mobilegh.ui.components.Skeleton
import com.mobilegh.ui.components.ScrollbarLazyColumn
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import com.mobilegh.ui.components.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.Commit
import com.mobilegh.data.CommitFile
import com.mobilegh.data.GitHub
import com.mobilegh.data.ImageFetch
import com.mobilegh.data.RepoWrite
import com.mobilegh.nav.OnRepoChanged
import com.mobilegh.nav.PagerPage
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Screen
import com.mobilegh.nav.rememberBrowseLoader
import com.mobilegh.nav.rememberBrowsePager
import com.mobilegh.data.browseKey
import com.mobilegh.data.repoGroup
import com.mobilegh.nav.retain
import com.mobilegh.ui.components.addLinkActions
import com.mobilegh.ui.components.RegisterScrollTop
import com.mobilegh.ui.components.Avatar
import com.mobilegh.ui.components.ActiveFilterChips
import com.mobilegh.ui.components.CompactSearchField
import com.mobilegh.ui.components.FilterEntry
import com.mobilegh.ui.components.OcButton
import com.mobilegh.ui.components.Pill
import com.mobilegh.ui.components.DiffLine
import com.mobilegh.ui.components.HDivider
import com.mobilegh.ui.components.LoadBox
import com.mobilegh.ui.components.MenuAction
import com.mobilegh.ui.components.MoreMenu
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.PagedList
import com.mobilegh.ui.components.Segmented
import com.mobilegh.ui.components.copy
import com.mobilegh.ui.components.DiffModeToggle
import com.mobilegh.ui.components.diffLines
import com.mobilegh.ui.components.fmtDateTime
import com.mobilegh.ui.components.parsePatch
import com.mobilegh.ui.components.relTime
import com.mobilegh.ui.components.rememberCtx
import com.mobilegh.ui.components.share
import com.mobilegh.ui.components.GhDialog
import com.mobilegh.ui.components.toast
import com.mobilegh.ui.components.verticalScrollWithBar
import com.mobilegh.ui.components.MdText
import com.mobilegh.ui.theme.Gh
import com.mobilegh.ui.theme.GhColors
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trc
import com.mobilegh.i18n.trf

@Composable
fun CommitsScreen(owner: String, name: String, ref: String?, path: String?, author: String? = null, since: String? = null,
    until: String? = null, pullNumber: Int? = null) {
    val nav = LocalNav.current
    var filterOpen by rememberSaveable { mutableStateOf(false) }
    var selectedAuthor by rememberSaveable { mutableStateOf(author) }
    var start by rememberSaveable { mutableStateOf(since) }
    var end by rememberSaveable { mutableStateOf(until) }
    val filter = CommitFilter(selectedAuthor, start, end)
    fun applyFilter(value: CommitFilter) {
        selectedAuthor = value.author
        start = value.since
        end = value.until
        filterOpen = false
    }
    var tree by rememberSaveable { mutableStateOf(true) }
    var selectedRef by rememberSaveable(ref) { mutableStateOf(ref) }
    var picking by remember { mutableStateOf(false) }
    val currentRef = selectedRef
    val historyKey = if (pullNumber != null) "pr-history:$pullNumber" else browseKey("commits", currentRef, path, filter.author, filter.since, filter.until)
    val pager = if (pullNumber != null) rememberBrowsePager(historyKey, repoGroup(owner, name, RepoWrite.ISSUES),
        verifyCached = true, fetchPage = { _, force ->
            PagerPage(GitHub.pullCommits(owner, name, pullNumber, force).reversed(), hasMore = false)
        }) else rememberBrowsePager(historyKey, repoGroup(owner, name), verifyCached = filter.author != null) { page, force ->
        GitHub.commits(owner, name, currentRef, path, page, force || (filter.author != null && page == 1), filter.author, filter.since, filter.until)
    }
    OnRepoChanged(owner, name, if (pullNumber != null) RepoWrite.ISSUES else RepoWrite.CODE) { pager.refresh() }
    val branches = rememberBranchRefs(owner, name)
    val tags = rememberTagRefs(owner, name)
    if (tags.canLoadMore && tags.error == null && tags.committedPages < pager.committedPages + 1) {
        LaunchedEffect(tags, tags.committedPages) { tags.loadMore() }
    }
    val branchNames = remember(branches.items.toList()) { branches.items.groupBy({ it.second }, { it.first }) }
    val tagNames = remember(tags.items.toList()) { tags.items.groupBy({ it.second }, { it.first }) }
    val chips = filter.chips()
    val filtered = path != null || chips.isNotEmpty()
    val commits = pager.items.toList()
    val avatarUrls = remember(commits) { commits.mapNotNull { it.author?.avatarUrl?.takeIf(String::isNotBlank) }.distinct() }
    LaunchedEffect(avatarUrls) { ImageFetch.prefetchAvatars(avatarUrls) }
    val branch = currentRef ?: if (filtered) null else branchNames[commits.firstOrNull()?.sha]?.singleOrNull()
    val graph = remember(commits, pager.end, filtered) { CommitGraph(commits, !filtered && !pager.end) }
    fun refreshRefs() {
        branches.refresh()
        tags.refresh()
    }
    Page(
        tr("提交历史"),
        subtitle = if (pullNumber != null) "$owner/$name #$pullNumber" else listOfNotNull("$owner/$name", path).joinToString(" / "),
        onSubtitleClick = { nav.push(Screen.Repo(owner, name)) },
        actions = {
            com.mobilegh.ui.components.OcButton(R.drawable.oc_repo, { nav.push(Screen.Repo(owner, name)) }, description = tr("打开仓库"))
            if (pullNumber == null) FilterEntry(chips.size) { filterOpen = true }
            MoreMenu(buildList {
                if (pullNumber != null) add(MenuAction(tr("查看文件变更")) { nav.push(Screen.PullFiles(owner, name, pullNumber)) })
                else add(MenuAction(tr("搜索提交")) { nav.push(Screen.Search(com.mobilegh.data.SearchType.COMMIT,
                    filters = com.mobilegh.data.SearchFilters(commitRepo = "$owner/$name", commitAuthor = filter.author.orEmpty()))) })
                add(MenuAction(tr("刷新")) { pager.refresh(); refreshRefs() })
            })
        },
    ) { pad ->
        Column(Modifier.padding(pad)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (pullNumber != null) Text(trf("提交 ({0})", commits.size), Modifier.weight(1f), fontSize = 14.sp, color = Gh.c.fg)
                else Row(
                    Modifier.weight(1f).clip(RoundedCornerShape(6.dp)).background(Gh.c.btnBg)
                        .border(1.dp, Gh.c.border, RoundedCornerShape(6.dp))
                        .clickable(onClickLabel = tr("切换分支 / 标签")) { picking = true }.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Oc(R.drawable.oc_git_branch, Gh.c.fgMuted, 16.dp)
                    Text(branch ?: tr("默认分支"), Modifier.weight(1f), fontSize = 13.sp, fontWeight = FontWeight.Medium,
                        color = Gh.c.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Oc(R.drawable.oc_chevron_down, Gh.c.fgMuted, 12.dp)
                }
                Spacer(Modifier.width(12.dp))
                Segmented(listOf(tr("树图"), trc("列表", "git")), if (tree) 0 else 1, Modifier.width(144.dp)) { tree = it == 0 }
            }
            if (chips.isNotEmpty()) ActiveFilterChips(chips, { key ->
                applyFilter(if (key == "author") filter.copy(author = null) else filter.copy(since = null, until = null))
            }, { applyFilter(CommitFilter()) })
            if (pullNumber != null && commits.size >= 250) {
                Text(tr("GitHub 最多显示每个 PR 的 250 条提交，列表可能不完整。"), Modifier.padding(horizontal = 16.dp, vertical = 6.dp), fontSize = 12.sp, color = Gh.c.attention)
            }
            HDivider()
            PagedList(
                pager, Modifier.weight(1f), state = rememberEntryLazyListState(historyKey),
                itemKey = { it.sha }, boxed = !tree, divider = false, onRefresh = ::refreshRefs,
                itemSort = if (tree) graph.order else null,
                skeleton = Skeleton.Issue,
            ) { commit ->
                val row = graph.rows[commit.sha]
                val commitBranches = branchNames[commit.sha].orEmpty()
                val commitTags = tagNames[commit.sha].orEmpty()
                if (tree && row != null) {
                    GraphCommitRow(row, commit, commitBranches, commitTags) {
                        nav.push(Screen.CommitDetail(owner, name, commit.sha))
                    }
                } else CommitRow(owner, name, commit, commitBranches, commitTags)
            }
        }
    }
    if (filterOpen) CommitFilterSheet(filter, commits, { filterOpen = false }, ::applyFilter)
    if (picking) BranchPicker(owner, name, branch.orEmpty(), onDismiss = { picking = false }) {
        if (it != branch) selectedRef = it
        picking = false
    }
}

@Composable
fun CommitRow(owner: String, name: String, c: Commit, branches: List<String> = emptyList(), tags: List<String> = emptyList()) {
    val nav = LocalNav.current
    // 提交说明独占整行，作者与 SHA 放在下一行：长标题不会被 SHA 徽章挤成窄列
    Column(
        Modifier.fillMaxWidth().clickable { nav.push(Screen.CommitDetail(owner, name, c.sha)) }.padding(horizontal = 16.dp, vertical = 12.dp),
    ) { CommitSummary(c, branches, tags) }
}

internal val Commit.authorName: String
    get() = author?.login.orEmpty().ifBlank { commit.author?.name.orEmpty().trim() }

@Composable
internal fun CommitSummary(
    commit: Commit, branches: List<String>, tags: List<String>, lane: Int = 0, showAvatar: Boolean = true,
) {
    val colors = Gh.c
    val hasRefs = branches.isNotEmpty() || tags.isNotEmpty()
    val author = commit.authorName.ifBlank { tr("未知作者") }
    MdText(commit.commit.message.lineSequence().first(), fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 2)
    Spacer(Modifier.height(6.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (showAvatar) {
            val avatar = commit.author?.avatarUrl
            if (avatar.isNullOrBlank()) Oc(R.drawable.oc_person, colors.fgMuted, 18.dp) else Avatar(avatar, 18.dp)
            Spacer(Modifier.width(6.dp))
        }
        Text(
            trf("{0} 提交于 {1}", author, relTime(commit.commit.author?.date)),
            fontSize = 12.sp, color = colors.fgMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        if (commit.commit.verification?.verified == true) {
            Oc(R.drawable.oc_verified, colors.success, 16.dp, contentDescription = tr("已验证"))
        }
        if (!hasRefs) {
            Spacer(Modifier.width(8.dp))
            CommitSha(commit.sha)
        }
    }
    if (hasRefs) {
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CommitSha(commit.sha)
            CommitRefs(branches, tags, lane, Modifier.weight(1f))
        }
    }
}

@Composable
private fun CommitSha(sha: String) {
    val context = rememberCtx()
    Text(
        sha.take(7),
        Modifier.clip(RoundedCornerShape(6.dp)).background(Gh.c.neutralMuted)
            .clickable(onClickLabel = tr("复制 SHA")) { context.copy(sha) }.padding(horizontal = 6.dp, vertical = 2.dp),
        fontFamily = Mono, fontSize = 12.sp, color = Gh.c.fg, maxLines = 1,
    )
}

/**
 * 一个文件的变更。patch 在 [lines] 第一次被读取（文件第一次展开）时才解析，结果按文件缓存，
 * 没展开的文件不付出解析代价。也可以直接传入已解析好的行。
 */
class ParsedFile private constructor(val file: CommitFile, private val parsed: Lazy<List<DiffLine>>) {
    constructor(file: CommitFile) : this(file, lazy(LazyThreadSafetyMode.SYNCHRONIZED) { file.patch?.let(::parsePatch).orEmpty() })
    constructor(file: CommitFile, lines: List<DiffLine>) : this(file, lazyOf(lines))

    val lines: List<DiffLine> get() = parsed.value
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CommitDetailScreen(owner: String, name: String, sha: String) {
    val ctx = rememberCtx()
    val nav = LocalNav.current
    val g = Gh.c
    val data = rememberBrowseLoader("commit", repoGroup(owner, name), "commit:$sha") { GitHub.commit(owner, name, sha, it) }
    val relatedPulls = rememberBrowseLoader("commit-pulls:$sha", repoGroup(owner, name)) { GitHub.commitPulls(owner, name, sha, it) }
    val relatedBranches = rememberBrowseLoader("commit-branches:$sha", repoGroup(owner, name)) { GitHub.commitBranches(owner, name, sha, it) }
    var patchText by remember { mutableStateOf<String?>(null) }
    OnRepoChanged(owner, name) { data.refreshSilently() }
    val collapsed = retain("collapsed") { mutableStateMapOf<String, Boolean>() }
    var pathFilter by rememberSaveable { mutableStateOf("") }
    // 链接里可能是分支名或 HEAD，加载后统一换成实际 SHA
    val sha = data.data?.sha?.takeIf { it.isNotBlank() } ?: sha
    Page(
        trf("提交 {0}", sha.take(7)),
        subtitle = "$owner/$name",
        onSubtitleClick = { nav.push(Screen.Repo(owner, name)) },
        actions = {
            com.mobilegh.ui.components.OcButton(R.drawable.oc_repo, { nav.push(Screen.Repo(owner, name)) }, description = tr("打开仓库"))
            MoreMenu(buildList {
                add(MenuAction(tr("打开仓库"), icon = R.drawable.oc_repo) { nav.push(Screen.Repo(owner, name)) })
                add(MenuAction(tr("复制 SHA")) { ctx.copy(sha) })
                add(MenuAction(tr("刷新")) { data.refresh() })
                add(MenuAction(tr("浏览此版本的文件")) { nav.push(Screen.Files(owner, name, "", sha)) })
                data.data?.let { commit ->
                    add(MenuAction(trf("提交评论 ({0})", commit.commit.commentCount), icon = R.drawable.oc_comment) {
                        nav.push(Screen.CommitConversation(owner, name, commit.sha))
                    })
                }
                add(MenuAction(tr("检查")) { nav.push(Screen.PullChecks(owner, name, null, sha)) })
                add(MenuAction(tr("查看原始补丁（.patch）")) {
                    kotlinx.coroutines.MainScope().launch { runCatching { GitHub.commitPatch(owner, name, sha) }.onSuccess { patchText = it }.onFailure { ctx.toast(it.message ?: tr("无法加载补丁")) } }
                })
                data.data?.parents?.firstOrNull()?.let { parent ->
                    add(MenuAction(tr("与父提交比较")) { nav.push(Screen.Compare(owner, name, parent.sha, sha)) })
                }
                addLinkActions(ctx, "https://github.com/$owner/$name/commit/$sha")
            })
        },
    ) { pad ->
        LoadBox(data, Modifier.padding(pad).fillMaxSize(), skeleton = Skeleton.Thread) { c ->
            val entry = com.mobilegh.nav.LocalEntry.current
            LaunchedEffect(owner, name, c.sha, entry.login) {
                val login = entry.login?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
                val keys = setOf(
                    com.mobilegh.data.threadKeyForSegment(owner, name, "commits", c.sha),
                    com.mobilegh.data.threadKeyForSegment(owner, name, "commit", c.sha),
                )
                val unread = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    com.mobilegh.data.NotificationStore.markViewedThreadsRead(
                        login,
                        keys,
                        c.commit.committer?.date ?: c.commit.author?.date,
                    )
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
            val files = remember(c) { c.files.orEmpty().map { ParsedFile(it) } }
            val visible = remember(files, pathFilter) {
                if (pathFilter.isBlank()) files else files.filter { it.file.filename.contains(pathFilter.trim(), ignoreCase = true) }
            }
            val fileCount = files.size
            val state = rememberLazyListState()
            RegisterScrollTop(state)
            ScrollbarLazyColumn(Modifier.fillMaxSize(), state = state) {
                item {
                    Column(Modifier.padding(16.dp)) {
                        val msg = c.commit.message
                        SelectionContainer {
                            Column {
                                MdText(msg.lineSequence().first(), fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                                val rest = msg.substringAfter('\n', "").trim()
                                if (rest.isNotEmpty()) {
                                    Spacer(Modifier.height(8.dp))
                                    com.mobilegh.ui.components.TranslatableText(rest, fontSize = 13.sp, fontFamily = Mono, color = g.fgMuted)
                                }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val authorLogin = c.author?.login
                            Avatar(c.author?.avatarUrl, 22.dp, if (authorLogin != null) Modifier.clickable { nav.push(Screen.Profile(authorLogin)) } else Modifier)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                trf("{0} 于 {1} 提交", c.authorName.ifBlank { tr("未知作者") }, fmtDateTime(c.commit.author?.date)),
                                fontSize = 13.sp, color = g.fgMuted,
                            )
                        }
                        c.commit.verification?.let { signature ->
                            if (signature.verified) Pill(tr("已验证"), g.success, Modifier.padding(top = 6.dp))
                            else if (signature.reason != null && signature.reason != "unsigned") {
                                Text(trf("签名未验证：{0}", signature.reason), fontSize = 12.sp, color = g.attention, modifier = Modifier.padding(top = 6.dp))
                            }
                        }
                        if (c.committer?.login != null && c.committer.login != c.author?.login) {
                            Text(trf("{0} 于 {1} 合入", c.committer.login, fmtDateTime(c.commit.committer?.date)), fontSize = 12.sp, color = g.fgMuted, modifier = Modifier.padding(top = 4.dp))
                        }
                        Spacer(Modifier.height(12.dp))
                        val metaShape = RoundedCornerShape(6.dp)
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(metaShape)
                                .background(g.canvasSubtle)
                                .border(1.dp, g.borderMuted, metaShape),
                        ) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { ctx.copy(sha) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Oc(R.drawable.oc_git_commit, g.fgMuted, 14.dp)
                                Text("SHA", fontSize = 12.sp, color = g.fgMuted)
                                Text(
                                    sha,
                                    Modifier.weight(1f),
                                    fontFamily = Mono,
                                    fontSize = 12.sp,
                                    color = g.fg,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Oc(R.drawable.oc_copy, g.fgMuted, 14.dp, contentDescription = tr("复制 SHA"))
                            }
                            if (c.parents.isNotEmpty()) {
                                HDivider()
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(tr("父提交"), fontSize = 12.sp, color = g.fgMuted)
                                    FlowRow(
                                        Modifier.weight(1f),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        c.parents.forEach { p ->
                                            val chipShape = RoundedCornerShape(6.dp)
                                            Row(
                                                Modifier
                                                    .clip(chipShape)
                                                    .background(g.accentSubtle)
                                                    .border(1.dp, g.accent.copy(alpha = 0.35f), chipShape)
                                                    .clickable { nav.push(Screen.CommitDetail(owner, name, p.sha)) }
                                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            ) {
                                                Oc(R.drawable.oc_git_commit, g.accent, 12.dp)
                                                Text(
                                                    p.sha.take(7),
                                                    fontFamily = Mono,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = g.accent,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            c.stats?.let { s ->
                                HDivider()
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Oc(R.drawable.oc_file_diff, g.fgMuted, 14.dp)
                                    Text(trf("{0} 个文件变更", fileCount), Modifier.weight(1f), fontSize = 12.sp, color = g.fg, fontWeight = FontWeight.Medium)
                                    Text("+${s.additions}", fontSize = 12.sp, color = g.success, fontWeight = FontWeight.SemiBold)
                                    Text("−${s.deletions}", fontSize = 12.sp, color = g.danger, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                        relatedPulls.data.orEmpty().takeIf { it.isNotEmpty() }?.let { pulls ->
                            Text(tr("关联的拉取请求"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = g.fg, modifier = Modifier.padding(top = 12.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(top = 6.dp),
                            ) {
                                pulls.forEach { pull ->
                                    val prShape = RoundedCornerShape(50)
                                    Row(
                                        Modifier
                                            .clip(prShape)
                                            .background(g.accentSubtle)
                                            .border(1.dp, g.accent.copy(alpha = 0.35f), prShape)
                                            .clickable { nav.push(Screen.IssueDetail(owner, name, pull.number, true)) }
                                            .padding(horizontal = 9.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Oc(R.drawable.oc_git_pull_request, g.accent, 12.dp)
                                        Text("#${pull.number} ${pull.title.take(24)}", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = g.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                        relatedBranches.data.orEmpty().takeIf { it.isNotEmpty() }?.let { branches ->
                            Text(tr("包含这次提交的分支"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = g.fg, modifier = Modifier.padding(top = 10.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(top = 6.dp),
                            ) {
                                branches.forEach { branch ->
                                    val branchShape = RoundedCornerShape(50)
                                    Row(
                                        Modifier
                                            .clip(branchShape)
                                            .background(g.canvasSubtle)
                                            .border(1.dp, g.borderMuted, branchShape)
                                            .padding(horizontal = 9.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Oc(R.drawable.oc_git_branch, g.fgMuted, 12.dp)
                                        Text(branch.name, fontSize = 12.sp, color = g.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                    HDivider()
                }
                if (fileCount > 1) item {
                    CompactSearchField(
                        pathFilter,
                        { pathFilter = it },
                        tr("筛选变更文件"),
                        Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        trailing = if (pathFilter.isNotBlank()) {
                            { Text("${visible.size}/$fileCount", fontSize = 12.sp, color = g.fgMuted) }
                        } else null,
                    )
                }
                item {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val expand = visible.any { collapsed[it.file.filename] != false }
                        val toggleShape = RoundedCornerShape(6.dp)
                        val toggleEnabled = visible.isNotEmpty()
                        Row(
                            Modifier
                                .heightIn(min = 34.dp)
                                .clip(toggleShape)
                                .background(g.canvasSubtle)
                                .border(1.dp, g.borderMuted, toggleShape)
                                .clickable(enabled = toggleEnabled) {
                                    visible.forEach { collapsed[it.file.filename] = !expand }
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Oc(
                                if (expand) R.drawable.oc_unfold else R.drawable.oc_fold,
                                if (toggleEnabled) g.fg else g.fgMuted.copy(alpha = 0.45f),
                                14.dp,
                            )
                            Text(
                                if (expand) tr("全部展开") else tr("全部折叠"),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (toggleEnabled) g.fg else g.fgMuted.copy(alpha = 0.45f),
                                maxLines = 1,
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        DiffModeToggle()
                    }
                    if (visible.isEmpty() && pathFilter.isNotBlank()) Text(tr("无匹配结果"), Modifier.padding(16.dp), color = g.fgMuted)
                }
                fileDiffs(visible, collapsed, g) { file ->
                    val revision = if (file.status == "removed") c.parents.firstOrNull()?.sha ?: sha else sha
                    nav.push(Screen.FileView(owner, name, file.filename, revision))
                }
                item { Spacer(Modifier.height(32.dp)) }
            }
        }
    }
    patchText?.let { patch ->
        GhDialog(tr("原始补丁（.patch）"), { patchText = null }, confirm = tr("复制"), onConfirm = { ctx.copy(patch); patchText = null }) {
            SelectionContainer {
                Text(
                    patch,
                    fontFamily = Mono,
                    fontSize = 11.sp,
                    color = g.fg,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScrollWithBar(rememberScrollState()).horizontalScroll(rememberScrollState()),
                )
            }
        }
    }
}

/** 文件级 diff 列表（可折叠），提交详情和 PR 文件共用 */
fun LazyListScope.fileDiffs(
    files: List<ParsedFile>,
    collapsed: MutableMap<String, Boolean>,
    g: GhColors,
    onOpen: (CommitFile) -> Unit,
) {
    files.forEach { pf ->
        val f = pf.file
        // 手机端默认只展示文件清单，避免打开提交时被大量裸 diff 淹没；点文件标题再展开代码块。
        val isCollapsed = collapsed[f.filename] ?: true
        item(key = "h:${f.filename}", contentType = "file-header") {
            FileDiffHeader(f, isCollapsed, { collapsed[f.filename] = !isCollapsed }, { onOpen(f) })
        }
        if (!isCollapsed) {
            if (pf.lines.isEmpty()) {
                item(key = "e:${f.filename}", contentType = "empty-diff") {
                    Text(
                        if (f.status == "renamed") tr("只改了文件名，内容未变") else tr("这是二进制文件，或改动太多，无法显示差异"),
                        Modifier.padding(16.dp), fontSize = 13.sp, color = g.fgMuted,
                    )
                }
            } else {
                diffLines(f.filename, pf.lines, g)
            }
        }
    }
}

/**
 * 文件标题行。PR 文件页额外传入：viewed（「已查看」复选框）、comments（行内评论数）与 menu（文件操作），
 * 此时右侧的「查看文件」按钮并入菜单。
 */
@Composable
fun FileDiffHeader(
    f: CommitFile,
    collapsed: Boolean,
    onToggle: () -> Unit,
    onOpen: () -> Unit,
    viewed: Boolean? = null,
    onViewed: (Boolean) -> Unit = {},
    viewedEnabled: Boolean = true,
    comments: Int = 0,
    menu: List<MenuAction>? = null,
) {
    val g = Gh.c
    Column {
        HDivider()
        Row(
            Modifier.fillMaxWidth().background(g.canvasSubtle).clickable(onClick = onToggle)
                .padding(start = 12.dp, end = if (menu != null) 0.dp else 12.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Oc(if (collapsed) R.drawable.oc_chevron_right else R.drawable.oc_chevron_down, g.fgMuted, 14.dp)
            Spacer(Modifier.width(6.dp))
            val (label, color) = when (f.status) {
                "added" -> tr("新增") to g.success
                "removed" -> tr("删除") to g.danger
                "renamed" -> tr("重命名") to g.attention
                else -> tr("修改") to g.fgMuted
            }
            Text(label, fontSize = 11.sp, color = color, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(6.dp))
            Column(Modifier.weight(1f)) {
                Text(f.filename, fontSize = 13.sp, fontFamily = Mono, color = if (viewed == true) g.fgMuted else g.fg, maxLines = 2, overflow = TextOverflow.Ellipsis)
                f.previousFilename?.let { Text(trf("重命名自 {0}", it), fontSize = 11.sp, fontFamily = Mono, color = g.fgMuted, maxLines = 1) }
                if (viewed != null) Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("+${f.additions}", fontSize = 12.sp, color = g.success, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.width(4.dp))
                    Text("−${f.deletions}", fontSize = 12.sp, color = g.danger, fontWeight = FontWeight.SemiBold)
                    if (comments > 0) {
                        Spacer(Modifier.width(10.dp))
                        Oc(R.drawable.oc_comment, g.fgMuted, 12.dp)
                        Spacer(Modifier.width(3.dp))
                        Text("$comments", fontSize = 12.sp, color = g.fgMuted)
                    }
                }
            }
            if (viewed == null) {
                Text("+${f.additions}", fontSize = 12.sp, color = g.success, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(4.dp))
                Text("−${f.deletions}", fontSize = 12.sp, color = g.danger, fontWeight = FontWeight.SemiBold)
            } else {
                Spacer(Modifier.width(6.dp))
                Row(
                    Modifier.clip(RoundedCornerShape(6.dp))
                        .border(1.dp, if (viewed) g.accent.copy(alpha = 0.6f) else g.border, RoundedCornerShape(6.dp))
                        .background(if (viewed) g.accentSubtle else g.canvas, RoundedCornerShape(6.dp))
                        .toggleable(value = viewed, enabled = viewedEnabled, role = Role.Checkbox, onValueChange = onViewed)
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(14.dp)
                            .background(if (viewed) g.accent else g.canvas, RoundedCornerShape(3.dp))
                            .border(1.dp, if (viewed) g.accent else g.fgMuted, RoundedCornerShape(3.dp)),
                        contentAlignment = Alignment.Center,
                    ) { if (viewed) Oc(R.drawable.oc_check, g.canvas, 12.dp) }
                    Spacer(Modifier.width(6.dp))
                    Text(tr("已查看"), fontSize = 12.sp, color = if (viewed) g.accent else g.fg, fontWeight = FontWeight.Medium)
                }
            }
            if (menu != null) MoreMenu(menu, g.fgMuted)
            else if (f.status != "removed") {
                Spacer(Modifier.width(4.dp))
                com.mobilegh.ui.components.OcButton(R.drawable.oc_file_code, onOpen, g.fgMuted)
            }
        }
        HDivider()
    }
}
