package com.mobilegh.ui.screens

import androidx.compose.foundation.background
import com.mobilegh.ui.components.Skeleton
import com.mobilegh.ui.components.codeSelectionChunkCount
import com.mobilegh.ui.components.codeSelectionChunkRange
import com.mobilegh.ui.components.verticalScrollWithBar
import com.mobilegh.ui.components.ScrollbarLazyColumn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.DisableSelection
import com.mobilegh.ui.components.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.Comment
import com.mobilegh.data.DraftValue
import com.mobilegh.data.Gist
import com.mobilegh.data.Api
import com.mobilegh.data.BrowseCache
import com.mobilegh.data.BrowseCodec
import com.mobilegh.data.GistDraftFile
import com.mobilegh.data.GistSource
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.mobilegh.data.GitHub
import com.mobilegh.data.Session
import com.mobilegh.data.gistCreatePayload
import com.mobilegh.data.gistDraftFiles
import com.mobilegh.data.gistFilesError
import com.mobilegh.data.gistPatchPayload
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Screen
import com.mobilegh.nav.refreshRetained
import com.mobilegh.nav.rememberLoader
import com.mobilegh.nav.rememberBrowsePager
import com.mobilegh.nav.rememberBrowseLoader
import com.mobilegh.nav.Loader
import com.mobilegh.nav.retain
import com.mobilegh.nav.write
import com.mobilegh.ui.components.Avatar
import com.mobilegh.ui.components.MetadataRow
import com.mobilegh.ui.components.Card
import com.mobilegh.ui.components.GhButton
import com.mobilegh.ui.components.GhDialog
import com.mobilegh.ui.components.GhField
import com.mobilegh.ui.components.HDivider
import com.mobilegh.ui.components.InlineError
import com.mobilegh.ui.components.LoadBox
import com.mobilegh.ui.components.Loading
import com.mobilegh.ui.components.MdText
import com.mobilegh.ui.components.MenuAction
import com.mobilegh.ui.components.TranslationMoreMenu
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.OcButton
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.PagedList
import com.mobilegh.ui.components.Pill
import com.mobilegh.ui.components.RadioRow
import com.mobilegh.ui.components.SectionTitle
import com.mobilegh.ui.components.Segmented
import com.mobilegh.ui.components.copy
import com.mobilegh.ui.components.escapeHtml
import com.mobilegh.ui.components.HtmlView
import com.mobilegh.ui.components.fmtDateTime
import com.mobilegh.ui.components.highlightLines
import com.mobilegh.ui.components.addLinkActions
import com.mobilegh.ui.components.rememberCtx
import com.mobilegh.ui.components.rememberDraft
import com.mobilegh.ui.components.editorValue
import com.mobilegh.ui.components.relTime
import com.mobilegh.ui.components.syntaxColors
import com.mobilegh.ui.components.toast
import com.mobilegh.ui.theme.CodeStyle
import com.mobilegh.ui.theme.Gh
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf

// ======================= Gist 列表 =======================

@Composable
fun GistsScreen(login: String?) {
    val nav = LocalNav.current
    // 自己的 Gist：login 为空，或链接里打开的正好是当前账号
    val own = login == null || login.equals(Session.login, ignoreCase = true)
    var tab by rememberSaveable { mutableIntStateOf(0) }
    // 自己的列表走 /gists，才能包含私密 Gist
    val active = when {
        own && tab == 1 -> rememberBrowsePager("gists:starred", "gists") { p, f -> GitHub.starredGists(p, f) }
        own && tab == 2 -> rememberBrowsePager("gists:public", "gists") { p, f -> GitHub.publicGists(p, f) }
        else -> rememberBrowsePager("gists:$login", "gists", cacheKey = "list:$login:$own") { p, f ->
            GitHub.gists(if (own) null else login, p, f)
        }
    }
    Page(
        "Gists", subtitle = login ?: Session.login,
        actions = {
            if (own && Session.token != null) OcButton(R.drawable.oc_plus, { nav.push(Screen.GistEditor()) })
        },
    ) { pad ->
        Column(Modifier.padding(pad)) {
            if (own) {
                Segmented(listOf(tr("我的"), tr("已加星标"), tr("公开")), tab, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) { tab = it }
            }
            val showStarred = own && tab == 1
            val showPublic = own && tab == 2
            PagedList(
                active, itemKey = { it.id },
                empty = when { showStarred -> tr("还没有加星标的 Gist"); showPublic -> tr("没有公开 Gist"); else -> tr("没有 Gist") },
                emptyIcon = if (showStarred) R.drawable.oc_star else R.drawable.oc_code_square,
                emptyAction = if (!showStarred && !showPublic && own && Session.token != null) tr("新建 Gist") else tr("刷新"),
                onEmptyAction = if (!showStarred && !showPublic && own && Session.token != null) ({ nav.push(Screen.GistEditor()) }) else null,
                skeleton = Skeleton.Issue,
            ) { gist ->
                GistRow(gist) { nav.push(Screen.GistDetail(gist.id)) }
            }
        }
    }
}

@Composable
private fun GistRow(g0: Gist, onClick: () -> Unit) {
    val g = Gh.c
    val first = g0.files.keys.firstOrNull() ?: g0.id
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(g0.owner?.avatarUrl, 18.dp)
            Spacer(Modifier.width(8.dp))
            Text("${g0.owner?.login ?: ""} / ", color = g.fgMuted, fontSize = 14.sp)
            Text(first, fontWeight = FontWeight.SemiBold, color = g.fg, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, false))
            Spacer(Modifier.width(6.dp))
            if (!g0.public) com.mobilegh.ui.components.VisibilityBadge(true, label = tr("私密"))
        }
        if (!g0.description.isNullOrBlank()) {
            MdText(g0.description, Modifier.padding(top = 4.dp), fontSize = 13.sp, color = g.fgMuted, maxLines = 2)
        }
        MetadataRow(Modifier.padding(top = 4.dp)) {
            Text(trf("{0} 个文件", g0.files.size))
            Text(trf("{0} 条评论", g0.comments))
            Text(trf("更新于 {0}", relTime(g0.updatedAt)))
        }
    }
}

// ======================= Gist 详情 =======================

/** 写入后让列表页（返回时）重新加载 */
private fun com.mobilegh.nav.Navigator.refreshGistLists() = refreshRetained { it is Screen.Gists }

@Composable
fun GistDetailScreen(id: String) {
    val g = Gh.c
    val nav = LocalNav.current
    val entry = LocalEntry.current
    val ctx = rememberCtx()
    val sc = syntaxColors(g)
    val gist = retain("gist:${g.dark}") { current ->
        fun render(value: Gist) = value to value.files.values.map { file ->
            file.filename to highlightLines(file.content.orEmpty(), file.filename, sc)
        }
        val codec = BrowseCodec<Pair<Gist, List<Pair<String, List<AnnotatedString>>>>>(
            { Api.plain.encodeToString(it.first) },
            { render(Api.plain.decodeFromString<Gist>(it)) },
        )
        Loader(current.scope) { force -> render(GitHub.gist(id, force)) }
            .cached(BrowseCache.slot("gists", "gist:$id:${g.dark}", codec)).also { it.load() }
    }
    val signedIn = Session.token != null
    val starState = rememberBrowseLoader("gist:star", "gists", "star:$id") { if (Session.token == null) false else GitHub.isGistStarred(id) }
    val writes = retain("gist:comment-writes") { com.mobilegh.data.CommentWrites() }
    val comments = rememberBrowsePager("gist:comments", "gists", GitHub.COMMENT_PAGE_SIZE, "comments-v2:$id",
        cacheFirstPageOnly = true, independentPages = true, fetchPage = { page, force ->
            val raw = GitHub.gistComments(id, force, page)
            com.mobilegh.nav.PagerPage(writes.merge(raw.map { it.withDisplayBody() }, page == 1),
                hasMore = raw.size >= GitHub.COMMENT_PAGE_SIZE)
        })
    val rows = remember(comments.contentVersion) { comments.items.distinctBy { it.id } }
    PrewarmComments(rows, comments.windowVersion, "https://gist.github.com/")
    fun applyComment(commentId: Long, value: Comment?, added: Boolean = false) {
        writes.record(commentId, value?.withDisplayBody(), added)
        comments.update { existing ->
            val next = writes.merge(existing, true)
            existing.clear()
            existing.addAll(next)
        }
        if (comments.committedPages <= 1 || value == null) comments.refresh()
        gist.refreshSilently()
    }
    var starred by remember { mutableStateOf<Boolean?>(null) }
    var starBusy by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Comment?>(null) }
    var deleting by remember { mutableStateOf<Comment?>(null) }
    var previewFile by rememberSaveable { mutableStateOf<String?>(null) }
    var showHistory by remember { mutableStateOf(false) }
    var showForks by remember { mutableStateOf(false) }

    val draft = rememberDraft("gist-comment:$id")
    var comment by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(editorValue(draft.initial.body)) }
    var previewComment by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }

    val d = gist.data?.first
    val isStarred = starred ?: starState.data
    val me = Session.login
    val mine = d != null && me != null && d.owner?.login.equals(me, ignoreCase = true)
    val url = d?.htmlUrl?.takeIf { it.isNotBlank() } ?: "https://gist.github.com/$id"

    Page(
        d?.files?.keys?.firstOrNull() ?: "Gist", subtitle = d?.owner?.login,
        translationInMenu = d != null,
        actions = {
            if (signedIn) {
                OcButton(
                    if (isStarred == true) R.drawable.oc_star_fill else R.drawable.oc_star,
                    {
                        val on = isStarred != true
                        starred = on
                        starBusy = true
                        entry.write({ starred = !on; starBusy = false; ctx.toast(it) }, {
                            starBusy = false
                            ctx.toast(if (on) tr("已加星标") else tr("已取消星标"))
                            nav.refreshGistLists()
                        }) { GitHub.starGist(id, on) }
                    },
                    if (isStarred == true) g.attention else g.fg,
                    enabled = isStarred != null && !starBusy,
                )
            }
            TranslationMoreMenu(buildList {
                if (d != null && signedIn) {
                    if (mine) {
                        add(MenuAction(tr("编辑")) { nav.push(Screen.GistEditor(id)) })
                    } else {
                        add(MenuAction(tr("Fork 到我的 Gist"), enabled = !busy) {
                            if (busy) return@MenuAction
                            busy = true
                            entry.write<Gist>({ busy = false; ctx.toast(it) }, { fork ->
                                busy = false
                                ctx.toast(tr("已 Fork"))
                                nav.refreshGistLists()
                                nav.push(Screen.GistDetail(fork.id))
                            }) { GitHub.forkGist(id) }
                        })
                    }
                }
                add(MenuAction(tr("刷新")) { gist.refresh(); starState.load(true); comments.refresh() })
                add(MenuAction(tr("修订记录")) { showHistory = true })
                add(MenuAction(tr("Forks")) { showForks = true })
                addLinkActions(ctx, url)
                if (mine) add(MenuAction(tr("删除 Gist"), danger = true) { confirmDelete = true })
            })
        },
        bottomBar = {
            if (d != null && signedIn) {
                CommentComposerBar(comment, { comment = it }, previewComment, { previewComment = it }, null, sending, draft, onSend = {
                    if (comment.text.isBlank() || sending) return@CommentComposerBar
                    sending = true
                    val submitted = DraftValue(body = comment.text)
                    draft.update(submitted)
                    entry.write({ sending = false; ctx.toast(it) }, {
                        draft.submitted(submitted)
                        if (comment.text == submitted.body) comment = TextFieldValue()
                        previewComment = false
                        sending = false
                        ctx.toast(tr("评论已发布"))
                        applyComment(it.id, it, true)
                        nav.refreshGistLists()
                    }) { GitHub.addGistComment(id, submitted.body.trim()) }
                })
            }
        },
    ) { pad ->
        LoadBox(gist, Modifier.padding(pad).fillMaxSize(), { gist.refresh(true); comments.pullRefresh(); starState.refreshSilently() }, skeleton = Skeleton.Text) { (d, files) ->
            ScrollbarLazyColumn(Modifier.fillMaxSize()) {
                item {
                    SelectionContainer {
                        Column(Modifier.padding(16.dp)) {
                            if (!d.description.isNullOrBlank()) com.mobilegh.ui.components.TranslatableText(d.description, fontSize = 16.sp, color = g.fg)
                            MetadataRow(Modifier.padding(top = 4.dp)) {
                                Text(trf("创建于 {0}", fmtDateTime(d.createdAt)))
                                Text(if (d.public) tr("公开") else tr("私密"))
                                Text(trf("{0} 个文件", d.files.size))
                            }
                        }
                    }
                }
                files.forEach { (fname, lines) ->
                    item(key = "h:$fname", contentType = "file-header") {
                        HDivider()
                        Row(Modifier.fillMaxWidth().background(g.canvasSubtle).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Oc(R.drawable.oc_file_code, g.fgMuted)
                            Spacer(Modifier.width(8.dp))
                            Text(fname, fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = g.fg, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            if (fname.substringAfterLast('.', "").equals("md", true)) OcButton(R.drawable.oc_book, { previewFile = previewFile.takeUnless { it == fname } }, g.fgMuted, description = tr("Markdown 预览效果"))
                            OcButton(R.drawable.oc_copy, { ctx.copy(d.files[fname]?.content.orEmpty()) }, g.fgMuted)
                        }
                        HDivider()
                    }
                    if (previewFile == fname) item(key = "preview:$fname") {
                        val html = remember(fname, d.files[fname]?.content) { d.files[fname]?.content?.let { "<p>${escapeHtml(it).replace("\n", "<br>")}</p>" } }
                        html?.let { HtmlView(it, baseUrl = "https://gist.github.com/$id") }
                    }
                    val chunkCount = codeSelectionChunkCount(lines.size)
                    items(chunkCount, contentType = { "code-chunk" }, key = { chunkIdx -> "$fname:chunk:$chunkIdx" }) { chunkIdx ->
                        val chunkRange = codeSelectionChunkRange(chunkIdx, lines.size)
                        key(chunkRange) {
                            SelectionContainer {
                                Column(Modifier.fillMaxWidth()) {
                                    for (i in chunkRange) GistLine(i, lines[i])
                                }
                            }
                        }
                    }
                }
                item(key = "comments:title") {
                    HDivider()
                    SectionTitle(trf("评论 {0}", if (comments.end) rows.size else maxOf(rows.size, d.comments)))
                }
                when {
                    rows.isEmpty() && comments.end -> item(key = "comments:empty") {
                        Text(
                            if (signedIn) tr("还没有评论。可以在下方留言。") else tr("还没有评论"),
                            Modifier.padding(horizontal = 16.dp, vertical = 8.dp), fontSize = 13.sp, color = g.fgMuted,
                        )
                    }
                    else -> items(rows, key = { "c${it.id}" }, contentType = { "comment" }) { c ->
                        val own = me != null && c.user?.login.equals(me, ignoreCase = true)
                        TimelineCard(
                            c.user, c.createdAt, if (c.user?.login != null && c.user.login == d.owner?.login) tr("作者") else null,
                            c.bodyHtml, "https://gist.github.com/",
                            menu = buildList {
                                if (own && signedIn) {
                                    add(MenuAction(tr("编辑")) { editing = c })
                                    add(MenuAction(tr("删除"), danger = true) { deleting = c })
                                }
                                add(MenuAction(tr("复制内容")) { ctx.copy(c.body.orEmpty()) })
                            },
                        )
                    }
                }
                item(key = "comments:more") { ThreadNextPage(comments, tr("加载更多评论")) }
                item { Spacer(Modifier.height(32.dp)) }
            }
        }
    }

    editing?.let { c ->
        EditDialog(tr("编辑评论"), null, c.body.orEmpty(), null, onDismiss = { editing = null }) { _, body ->
            editing = null
            entry.write({ ctx.toast(it) }, { ctx.toast(tr("已保存")); applyComment(c.id, it) }) { GitHub.editGistComment(id, c.id, body) }
        }
    }
    deleting?.let { c ->
        GhDialog(tr("删除评论"), { deleting = null }, confirm = tr("删除"), danger = true, onConfirm = {
            deleting = null
            entry.write({ ctx.toast(it) }, { ctx.toast(tr("已删除")); applyComment(c.id, null); nav.refreshGistLists() }) { GitHub.deleteGistComment(id, c.id) }
        }) { Text(tr("删除后无法恢复。"), color = g.fg) }
    }
    if (confirmDelete) {
        GhDialog(
            tr("删除 Gist"), { if (!busy) confirmDelete = false }, confirm = if (busy) tr("删除中…") else tr("删除"), danger = true, confirmEnabled = !busy,
            onConfirm = {
                busy = true
                entry.write({ busy = false; confirmDelete = false; ctx.toast(it) }, {
                    busy = false
                    confirmDelete = false
                    ctx.toast(tr("已删除"))
                    nav.refreshGistLists()
                    nav.pop()
                }) { GitHub.deleteGist(id) }
            },
        ) { Text(tr("将永久删除这个 Gist 及其全部文件、评论和修订历史，无法恢复。"), color = g.fg) }
    }
    if (showHistory) GhDialog(tr("修订记录"), { showHistory = false }) {
        val history = rememberBrowseLoader("gist-history:$id", "gists") { GitHub.gistCommits(id, it) }
        Column(Modifier.verticalScroll(rememberScrollState())) {
            history.data.orEmpty().forEach { commit -> Text(commit.toString(), color = g.fg, fontFamily = FontFamily.Monospace, fontSize = 11.sp, modifier = Modifier.padding(vertical = 6.dp)) }
            if (history.loading) Loading()
        }
    }
    if (showForks) GhDialog(tr("Forks"), { showForks = false }) {
        val forks = rememberBrowseLoader("gist-forks:$id", "gists") { GitHub.gistForks(id, it) }
        Column(Modifier.verticalScroll(rememberScrollState())) { forks.data.orEmpty().forEach { fork -> Text(fork.owner?.login.orEmpty(), color = g.accent, modifier = Modifier.padding(vertical = 7.dp).clickable { showForks = false; nav.push(Screen.GistDetail(fork.id)) }) } }
    }
}

@Composable
private fun GistLine(i: Int, line: AnnotatedString) {
    val g = Gh.c
    Row(Modifier.fillMaxWidth()) {
        DisableSelection {
            Text("${i + 1}", Modifier.width(40.dp).padding(end = 8.dp), style = CodeStyle, color = g.fgMuted.copy(alpha = 0.7f), textAlign = TextAlign.End)
        }
        Text(line, Modifier.weight(1f).padding(end = 8.dp), style = CodeStyle, color = g.fg)
    }
}

// ======================= 新建 / 编辑 Gist =======================

/** 编辑中的状态保存在页面条目上，切到其他页面再返回不会丢失 */
private class GistEditorState {
    var ready by mutableStateOf(false)
    var description by mutableStateOf("")
    var public by mutableStateOf(false)
    var originalDescription: String? = null
    val files = mutableStateListOf<GistDraftFile>()
    /** 已移除的原文件名 */
    val removed = mutableStateListOf<String>()

    fun init(gist: Gist?) {
        if (ready) return
        if (gist == null) {
            files.add(GistDraftFile())
        } else {
            description = gist.description.orEmpty()
            originalDescription = gist.description
            public = gist.public
            files.addAll(gistDraftFiles(gist.files))
        }
        ready = true
    }

    fun remove(index: Int) {
        val f = files.removeAt(index)
        if (f.original != null) removed.add(f.original)
    }
}

@Composable
fun GistEditorScreen(id: String?) {
    val nav = LocalNav.current
    val entry = LocalEntry.current
    val ctx = rememberCtx()
    val g = Gh.c
    val state = retain("gist-editor:state") { GistEditorState() }
    // 编辑时总是取最新内容，避免用缓存覆盖别处的修改
    val source = rememberLoader("gist-editor:source") { listOfNotNull(id?.let { GitHub.gist(it, true) }) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmLeave by remember { mutableStateOf(false) }
    var askRemoval by remember { mutableStateOf(false) }
    val dirty = state.ready && !busy && (
        if (id == null) state.description.isNotBlank() || state.files.any { it.filename.isNotBlank() || it.content.isNotBlank() }
        else gistPatchPayload(state.originalDescription, state.description, state.files, state.removed) != null
    )
    androidx.activity.compose.BackHandler(enabled = dirty) { confirmLeave = true }
    if (confirmLeave) {
        GhDialog(tr("放弃修改？"), { confirmLeave = false }, confirm = tr("放弃"), danger = true, onConfirm = {
            confirmLeave = false
            nav.pop()
        }) { Text(if (id == null) tr("离开后，刚填写的 Gist 内容不会保存。") else tr("未保存的修改将会丢失。"), color = g.fg) }
    }

    Page(
        if (id == null) tr("新建 Gist") else tr("编辑 Gist"), subtitle = Session.login,
        onBack = { if (dirty) confirmLeave = true else nav.pop() },
    ) { pad ->
        LoadBox(source, Modifier.padding(pad).fillMaxSize()) { loaded ->
            LaunchedEffect(loaded) { state.init(loaded.firstOrNull()) }
            if (!state.ready) return@LoadBox
            // 保存逻辑抽成函数：删除已有文件时先经过确认弹窗，确认后调用同一段提交代码
            fun submit() {
                error = null
                if (id == null) {
                    val payload = runCatching { gistCreatePayload(state.description, state.public, state.files) }
                        .getOrElse { error = it.message; return }
                    busy = true
                    entry.write<Gist>({ busy = false; error = it }, { created ->
                        busy = false
                        ctx.toast(tr("Gist 已创建"))
                        nav.refreshGistLists()
                        nav.replace(Screen.GistDetail(created.id))
                    }) { GitHub.createGist(payload) }
                } else {
                    val payload = gistPatchPayload(state.originalDescription, state.description, state.files, state.removed)
                    if (payload == null) {
                        ctx.toast(tr("没有修改"))
                        nav.pop()
                        return
                    }
                    busy = true
                    entry.write<Gist>({ busy = false; error = it }, {
                        busy = false
                        ctx.toast(tr("已保存"))
                        nav.refreshRetained { s -> s == Screen.GistDetail(id) || s is Screen.Gists }
                        nav.pop()
                    }) { GitHub.editGist(id, payload) }
                }
            }
            val validation = gistFilesError(state.files, state.removed)
            Column(Modifier.fillMaxSize().imePadding().verticalScrollWithBar().padding(vertical = 12.dp)) {
                GhField(
                    state.description, { if (!busy) state.description = it }, tr("描述（可选）"),
                    Modifier.padding(horizontal = 16.dp), placeholder = tr("简单介绍一下这个 Gist"), enabled = !busy, allowEmoji = true,
                )
                if (id == null) {
                    SectionTitle(tr("可见性"))
                    Column(Modifier.padding(horizontal = 16.dp)) {
                        RadioRow(!state.public, tr("私密（Secret）"), tr("任何拿到链接的人都能查看。不会出现在搜索结果或你的主页上。"), enabled = !busy) { state.public = false }
                        RadioRow(state.public, tr("公开"), tr("所有人都能查看，也能在搜索结果和你的主页上找到。"), enabled = !busy) { state.public = true }
                    }
                } else {
                    Text(
                        trf("当前可见性为「{0}」。如需更改，请在 GitHub 网页上操作。", if (state.public) tr("公开") else tr("私密")),
                        Modifier.padding(horizontal = 16.dp, vertical = 8.dp), fontSize = 12.sp, color = g.fgMuted,
                    )
                }
                SectionTitle(trf("文件（{0}）", state.files.size))
                state.files.forEachIndexed { i, f ->
                    GistFileEditor(
                        f, loaded.firstOrNull(), enabled = !busy, removable = state.files.size > 1,
                        onChange = { state.files[i] = it },
                        onRemove = { state.remove(i) },
                    )
                    Spacer(Modifier.height(12.dp))
                }
                if (state.removed.isNotEmpty()) {
                    Text(
                        tr("将删除：") + state.removed.joinToString("、"),
                        Modifier.padding(horizontal = 16.dp), fontSize = 12.sp, color = g.danger,
                    )
                    Spacer(Modifier.height(8.dp))
                }
                GhButton(tr("添加文件"), Modifier.padding(horizontal = 16.dp), icon = R.drawable.oc_plus, enabled = !busy) {
                    state.files.add(GistDraftFile())
                }
                Spacer(Modifier.height(16.dp))
                val shownError = error ?: validation
                if (shownError != null) {
                    Text(shownError, Modifier.padding(horizontal = 16.dp), fontSize = 13.sp, color = if (error != null) g.danger else g.fgMuted)
                    Spacer(Modifier.height(8.dp))
                }
                GhButton(
                    when {
                        busy -> if (id == null) tr("创建中…") else tr("保存中…")
                        id != null -> tr("保存修改")
                        state.public -> tr("创建公开 Gist")
                        else -> tr("创建私密 Gist")
                    },
                    Modifier.padding(horizontal = 16.dp).fillMaxWidth(), primary = true,
                    enabled = !busy && validation == null && Session.token != null,
                ) {
                    if (id != null && state.removed.isNotEmpty()) { askRemoval = true } else { submit() }
                }
                if (askRemoval) GhDialog(tr("删除 Gist 中的文件？"), { askRemoval = false }, confirm = tr("保存并删除"), danger = true, onConfirm = {
                    askRemoval = false
                    submit()
                }) { Text(trf("保存后这些文件将从 Gist 中删除：{0}。", state.removed.joinToString("、")), color = g.fg) }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun GistFileEditor(
    file: GistDraftFile,
    gist: Gist?,
    enabled: Boolean,
    removable: Boolean,
    onChange: (GistDraftFile) -> Unit,
    onRemove: () -> Unit,
) {
    val g = Gh.c
    Card(Modifier.padding(horizontal = 16.dp)) {
        Column {
            Row(
                Modifier.fillMaxWidth().background(g.canvasSubtle, RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                    .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) {
                    GhField(
                        file.filename, { if (enabled) onChange(file.copy(filename = it)) }, tr("文件名（含扩展名）"),
                        placeholder = tr("例如 hello.py"),
                    )
                }
                OcButton(R.drawable.oc_trash, onRemove, g.danger, enabled = enabled && removable)
            }
            HDivider()
            val source = gist?.files?.get(file.original)
            if (file.truncated || source?.truncated == true) {
                key(file.original) {
                    if (gist != null && source != null && source.size in 1L..GistSource.LIMIT.toLong()) {
                        LargeGistFile(file, enabled, { GistSource.read(gist, source) }, onChange)
                    } else {
                        Text(tr("仅支持加载 10 MB 以内的文本。仍可改名或删除文件。"),
                            Modifier.padding(12.dp), fontSize = 13.sp, color = g.fgMuted)
                    }
                }
            } else {
                OutlinedTextField(
                    file.content, { if (enabled) onChange(file.copy(content = it)) },
                    Modifier.fillMaxWidth().heightIn(min = 160.dp).padding(8.dp),
                    textStyle = CodeStyle.copy(color = g.fg),
                    placeholder = { Text(tr("文件内容"), color = g.fgMuted, fontSize = 13.sp) },
                    minLines = 8,
                    shape = RoundedCornerShape(6.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default, autoCorrectEnabled = false),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = g.accent, unfocusedBorderColor = g.border,
                        focusedContainerColor = g.canvas, unfocusedContainerColor = g.canvas, cursorColor = g.accent,
                    ),
                )
            }
            if (file.original != null && file.filename.trim() != file.original) {
                Text(trf("原文件名：{0}", file.original), Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp), fontSize = 12.sp, color = g.fgMuted)
            }
        }
    }
}

/** Edit one bounded slice at a time. Only a complete, explicitly applied draft reaches PATCH. */
@Composable
internal fun LargeGistFile(file: GistDraftFile, enabled: Boolean, load: suspend () -> String, onChange: (GistDraftFile) -> Unit) {
    val g = Gh.c
    val scope = rememberCoroutineScope()
    var reading by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf(false) }
    var original by remember { mutableStateOf<String?>(null) }
    val parts = remember { mutableStateListOf<String>() }
    var index by remember { mutableIntStateOf(0) }

    Column(Modifier.padding(12.dp)) {
        if (failure) Text(tr("无法载入完整文本。可以重试，或只改名和删除文件。"), color = g.danger, fontSize = 13.sp)
        GhButton(if (reading) tr("加载中…") else if (file.truncated) tr("加载完整文件并编辑") else tr("分段编辑"),
            enabled = enabled && !reading) {
            reading = true
            failure = false
            scope.launch {
                try {
                    val text = if (file.truncated) load() else file.content
                    val slices = withContext(Dispatchers.Default) { GistSource.parts(text) }
                    check(slices.isNotEmpty())
                    original = if (file.truncated) text else file.originalContent
                    index = 0
                    parts.addAll(slices)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    failure = true
                } finally {
                    reading = false
                }
            }
        }
    }
    if (parts.isEmpty()) return
    fun close() {
        parts.clear()
        original = null
    }
    GhDialog(file.filename, ::close, confirm = tr("应用修改"), confirmEnabled = enabled,
        dismissOnClickOutside = false, onConfirm = {
            val draft = parts.joinToString("")
            onChange(file.copy(truncated = false, originalContent = original, content = draft))
            close()
        }) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GhButton(tr("上一段"), enabled = index > 0) { index-- }
                Text("${index + 1} / ${parts.size}", Modifier.weight(1f), fontSize = 13.sp,
                    color = g.fgMuted, textAlign = TextAlign.Center)
                GhButton(tr("下一段"), enabled = index < parts.lastIndex) { index++ }
            }
            key(index) {
                OutlinedTextField(parts[index], { parts[index] = it }, Modifier.fillMaxWidth().padding(top = 8.dp),
                    textStyle = CodeStyle.copy(color = g.fg), minLines = 4, maxLines = 12,
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false))
            }
        }
    }
}
