package com.mobilegh.ui.screens

import androidx.compose.foundation.background
import com.mobilegh.ui.components.ScrollbarLazyColumn
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.Commit
import com.mobilegh.data.CommitFile
import com.mobilegh.data.GitHub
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
import com.mobilegh.ui.components.MdText
import com.mobilegh.ui.theme.Gh
import com.mobilegh.ui.theme.GhColors
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trc
import com.mobilegh.i18n.trf

@Composable
fun CommitsScreen(owner: String, name: String, ref: String?, path: String?, author: String? = null, since: String? = null, until: String? = null) {
    val nav = LocalNav.current
    var tree by rememberSaveable { mutableStateOf(true) }
    var selectedRef by rememberSaveable(ref) { mutableStateOf(ref) }
    var picking by remember { mutableStateOf(false) }
    val currentRef = selectedRef
    val historyKey = browseKey("commits", currentRef, path, author, since, until)
    val pager = rememberBrowsePager(historyKey, repoGroup(owner, name), verifyCached = author != null) { page, force ->
        GitHub.commits(owner, name, currentRef, path, page, force || (author != null && page == 1), author, since, until)
    }
    val branches = rememberBranchRefs(owner, name)
    val tags = rememberTagRefs(owner, name)
    if (tags.canLoadMore && tags.error == null && tags.committedPages < pager.committedPages + 1) {
        LaunchedEffect(tags, tags.committedPages) { tags.loadMore() }
    }
    val branchNames = remember(branches.items.toList()) { branches.items.groupBy({ it.second }, { it.first }) }
    val tagNames = remember(tags.items.toList()) { tags.items.groupBy({ it.second }, { it.first }) }
    val filtered = path != null || author != null || since != null || until != null
    val commits = pager.items.toList()
    val branch = currentRef ?: if (filtered) null else branchNames[commits.firstOrNull()?.sha]?.singleOrNull()
    val graph = remember(commits, pager.end, filtered) { CommitGraph(commits, !filtered && !pager.end) }
    fun refreshRefs() {
        branches.refresh()
        tags.refresh()
    }
    Page(
        tr("提交历史"),
        subtitle = listOfNotNull("$owner/$name", path, author).joinToString(" / "),
        onSubtitleClick = { nav.push(Screen.Repo(owner, name)) },
        actions = {
            com.mobilegh.ui.components.OcButton(R.drawable.oc_repo, { nav.push(Screen.Repo(owner, name)) }, description = tr("打开仓库"))
            MoreMenu(listOf(MenuAction(tr("刷新")) { pager.refresh(); refreshRefs() }))
        },
    ) { pad ->
        Column(Modifier.padding(pad)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(Gh.c.btnBg)
                        .border(1.dp, Gh.c.border, RoundedCornerShape(8.dp))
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
            HDivider()
            PagedList(
                pager, Modifier.weight(1f), state = rememberEntryLazyListState(historyKey),
                itemKey = { it.sha }, boxed = !tree, divider = false, onRefresh = ::refreshRefs,
                itemSort = if (tree) graph.order else null,
                header = {
                    if (since != null || until != null) item {
                        Text(trf("{0} 至 {1}（按提交时间筛选，UTC）", since?.take(10) ?: tr("不限"), until?.take(10) ?: tr("不限")),
                            Modifier.padding(16.dp), fontSize = 12.sp, color = Gh.c.fgMuted)
                    }
                },
            ) { commit ->
                val row = graph.rows[commit.sha]
                val commitBranches = branchNames[commit.sha].orEmpty()
                val commitTags = tagNames[commit.sha].orEmpty()
                if (tree && row != null) {
                    GraphCommitRow(row, graph.laneCount, commit, commitBranches, commitTags) {
                        nav.push(Screen.CommitDetail(owner, name, commit.sha))
                    }
                } else CommitRow(owner, name, commit, commitBranches, commitTags)
            }
        }
    }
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

@Composable
internal fun CommitSummary(commit: Commit, branches: List<String> = emptyList(), tags: List<String> = emptyList(), lane: Int = 0) {
    val colors = Gh.c
    val hasRefs = branches.isNotEmpty() || tags.isNotEmpty()
    val author = commit.author?.login.orEmpty().ifBlank { commit.commit.author?.name.orEmpty() }
    MdText(commit.commit.message.lineSequence().first(), fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 2)
    Spacer(Modifier.height(6.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        val avatar = commit.author?.avatarUrl
        if (avatar.isNullOrBlank()) Oc(R.drawable.oc_person, colors.fgMuted, 18.dp) else Avatar(avatar, 18.dp)
        Spacer(Modifier.width(6.dp))
        Text(
            trf("{0} 提交于 {1}", author, relTime(commit.commit.author?.date)),
            fontSize = 12.sp, color = colors.fgMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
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
    Text(
        sha.take(7),
        Modifier.background(Gh.c.neutralMuted, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
        fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = Gh.c.fg, maxLines = 1,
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

@Composable
fun CommitDetailScreen(owner: String, name: String, sha: String) {
    val ctx = rememberCtx()
    val nav = LocalNav.current
    val g = Gh.c
    val data = rememberBrowseLoader("commit", repoGroup(owner, name), "commit:$sha") { GitHub.commit(owner, name, sha, it) }
    val collapsed = retain("collapsed") { mutableStateMapOf<String, Boolean>() }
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
                addLinkActions(ctx, "https://github.com/$owner/$name/commit/$sha")
            })
        },
    ) { pad ->
        LoadBox(data, Modifier.padding(pad).fillMaxSize()) { c ->
            val files = remember(c) { c.files.orEmpty().map { ParsedFile(it) } }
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
                                    Text(rest, fontSize = 13.sp, fontFamily = FontFamily.Monospace, color = g.fgMuted)
                                }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val authorLogin = c.author?.login
                            Avatar(c.author?.avatarUrl, 22.dp, if (authorLogin != null) Modifier.clickable { nav.push(Screen.Profile(authorLogin)) } else Modifier)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                trf("{0} 于 {1} 提交", c.author?.login ?: c.commit.author?.name, fmtDateTime(c.commit.author?.date)),
                                fontSize = 13.sp, color = g.fgMuted,
                            )
                        }
                        if (c.committer?.login != null && c.committer.login != c.author?.login) {
                            Text(trf("{0} 于 {1} 合入", c.committer.login, fmtDateTime(c.commit.committer?.date)), fontSize = 12.sp, color = g.fgMuted, modifier = Modifier.padding(top = 4.dp))
                        }
                        Spacer(Modifier.height(8.dp))
                        Text("SHA  $sha", fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = g.fgMuted, modifier = Modifier.clickable { ctx.copy(sha) })
                        c.parents.forEach { p ->
                            Text(
                                trf("父提交  {0}", p.sha.take(7)), fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = g.accent,
                                modifier = Modifier.padding(top = 2.dp).clickable { nav.push(Screen.CommitDetail(owner, name, p.sha)) },
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        c.stats?.let { s ->
                            Row {
                                Text(trf("{0} 个文件变更 ", fileCount), fontSize = 13.sp, color = g.fg)
                                Text("+${s.additions} ", fontSize = 13.sp, color = g.success, fontWeight = FontWeight.SemiBold)
                                Text("−${s.deletions}", fontSize = 13.sp, color = g.danger, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    HDivider()
                }
                item { Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.End) { DiffModeToggle() } }
                fileDiffs(files, collapsed, g) { file -> nav.push(Screen.FileView(owner, name, file.filename, sha)) }
                item { Spacer(Modifier.height(32.dp)) }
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
        item(key = "h:${f.filename}") {
            FileDiffHeader(f, isCollapsed, { collapsed[f.filename] = !isCollapsed }, { onOpen(f) })
        }
        if (!isCollapsed) {
            if (pf.lines.isEmpty()) {
                item(key = "e:${f.filename}") {
                    Text(
                        if (f.status == "renamed") tr("文件已重命名（无内容变化）") else tr("二进制文件或变更过大，无法显示 diff"),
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
                Text(f.filename, fontSize = 13.sp, fontFamily = FontFamily.Monospace, color = if (viewed == true) g.fgMuted else g.fg, maxLines = 2, overflow = TextOverflow.Ellipsis)
                f.previousFilename?.let { Text(trf("重命名自 {0}", it), fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = g.fgMuted, maxLines = 1) }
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
