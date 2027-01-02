package com.mobilegh.ui.screens

import com.mobilegh.ui.theme.Mono
import androidx.compose.foundation.layout.Arrangement
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import androidx.compose.foundation.ExperimentalFoundationApi
import com.mobilegh.ui.components.Skeleton
import com.mobilegh.ui.components.verticalScrollWithBar
import com.mobilegh.ui.components.ScrollbarLazyColumn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.runtime.LaunchedEffect
import com.mobilegh.nav.Loader
import com.mobilegh.nav.retain
import com.mobilegh.ui.components.addLinkActions
import com.mobilegh.ui.components.CompactSearchField
import com.mobilegh.ui.components.FieldAction
import com.mobilegh.ui.components.LineFocus
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import com.mobilegh.ui.components.groupItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.GitHub
import com.mobilegh.data.GitLfs
import com.mobilegh.data.LfsDownloadAction
import com.mobilegh.data.LfsPointer
import com.mobilegh.data.Branch
import com.mobilegh.data.Repo
import com.mobilegh.data.canRenameBranch
import com.mobilegh.data.canSyncFork
import com.mobilegh.nav.sameAccount
import com.mobilegh.data.Api
import com.mobilegh.data.BrowseCache
import com.mobilegh.data.Net
import com.mobilegh.data.BrowseCodec
import com.mobilegh.data.Commit
import com.mobilegh.data.Content
import com.mobilegh.data.DirectoryCommits
import com.mobilegh.data.browseKey
import com.mobilegh.data.repoGroup
import com.mobilegh.data.Session
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.Entry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.act
import com.mobilegh.ui.components.GhDialog
import com.mobilegh.ui.components.TypeToConfirmDialog
import com.mobilegh.ui.components.GhField
import com.mobilegh.ui.components.toast
import com.mobilegh.nav.Screen
import com.mobilegh.nav.rememberBrowsePager
import com.mobilegh.nav.OnRepoChanged
import com.mobilegh.data.RepoWrite
import com.mobilegh.data.repoFileDownloadUrl
import androidx.compose.runtime.remember
import com.mobilegh.ui.components.Avatar
import com.mobilegh.ui.components.Loading
import com.mobilegh.ui.components.RefreshBox
import com.mobilegh.ui.components.ErrorState
import com.mobilegh.ui.components.Chips
import com.mobilegh.ui.components.CodeView
import com.mobilegh.ui.components.SearchMatch
import com.mobilegh.ui.components.findSearchMatches
import com.mobilegh.ui.components.EmptyState
import com.mobilegh.ui.components.emptyItem
import com.mobilegh.ui.components.GhButton
import com.mobilegh.ui.components.HDivider
import com.mobilegh.ui.components.HtmlView
import com.mobilegh.ui.components.LoadBox
import com.mobilegh.ui.components.MenuAction
import com.mobilegh.ui.components.MoreMenu
import com.mobilegh.ui.components.TranslationMoreMenu
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.OcButton
import com.mobilegh.ui.components.openHtmlLink
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.Pill
import com.mobilegh.ui.components.ReadmeZoomResetPill
import com.mobilegh.ui.components.ZoomImage
import com.mobilegh.ui.components.copy
import com.mobilegh.ui.components.copySource
import com.mobilegh.ui.components.fmtDateTime
import com.mobilegh.ui.components.fmtSize
import com.mobilegh.ui.components.highlightLines
import com.mobilegh.ui.components.downloadFile
import com.mobilegh.ui.components.relTime
import com.mobilegh.ui.components.rememberCtx
import com.mobilegh.ui.screens.readingPositionKey
import com.mobilegh.ui.screens.rememberEntryLazyListState
import com.mobilegh.ui.screens.rememberEntryScrollState
import com.mobilegh.ui.components.share
import com.mobilegh.ui.components.syntaxColors
import com.mobilegh.ui.components.MdText
import com.mobilegh.ui.screens.RichFileFormat
import com.mobilegh.ui.screens.RichFilePreview
import com.mobilegh.ui.screens.classifyFileFormat
import com.mobilegh.ui.theme.Gh
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trc
import com.mobilegh.i18n.trf

internal val IMAGE_EXT = setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "ico", "avif")
private val MARKDOWN_EXT = setOf("md", "markdown", "mdown", "mkd")
private val MD_EXT = MARKDOWN_EXT + setOf("rst", "adoc", "asciidoc", "org", "textile", "mdx", "mediawiki", "rdoc", "pod", "creole")
internal fun ext(path: String) = path.substringAfterLast('/').substringAfterLast('.', "").lowercase()

private fun isReadmeFile(path: String) =
    path.substringAfterLast('/').substringBefore('.').equals("README", ignoreCase = true)

internal fun isZoomableMarkdown(path: String) = ext(path) in MARKDOWN_EXT

internal fun fileCommitMessage(commit: com.mobilegh.data.Commit?): String =
    commit?.commit?.message?.lineSequence()?.firstOrNull()?.trim().orEmpty()

internal fun fileCommitDate(commit: com.mobilegh.data.Commit?): String? =
    commit?.commit?.author?.date ?: commit?.commit?.committer?.date

internal fun fileEntryKind(content: com.mobilegh.data.Content): String = when (content.type) {
    "dir" -> tr("文件夹")
    "submodule" -> tr("子模块")
    "symlink" -> tr("符号链接")
    else -> tr("文件")
}

internal fun fileEntrySize(content: com.mobilegh.data.Content): String =
    if (content.type == "dir") tr("文件夹") else fmtSize(content.size)

internal fun fileEntryCommitTime(iso: String?): String {
    if (iso.isNullOrBlank()) return ""
    val formatted = fmtDateTime(iso)
    val rel = relTime(iso)
    return when {
        rel.isNotEmpty() && formatted.isNotEmpty() -> "$rel ($formatted)"
        formatted.isNotEmpty() -> formatted
        rel.isNotEmpty() -> rel
        else -> iso
    }
}

@Composable
private fun FileEntryDetailsDialog(
    content: com.mobilegh.data.Content,
    commit: com.mobilegh.data.Commit?,
    owner: String,
    name: String,
    ref: String?,
    canDelete: Boolean = false,
    onDelete: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    onOpenCommit: (String) -> Unit,
) {
    val commitMessage = fileCommitMessage(commit)
    val commitDate = fileCommitDate(commit)
    GhDialog(
        tr("文件详情"), onDismiss,
        confirm = tr("查看提交"), confirmPrimary = false,
        confirmEnabled = !commit?.sha.isNullOrBlank(),
        dismissText = tr("关闭"),
        onConfirm = { commit?.sha?.let(onOpenCommit) },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(content.name, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Gh.c.fg)
            Text(fileEntryKind(content), fontSize = 13.sp, color = Gh.c.fgMuted)
            Text(trf("路径：{0}", content.path), fontSize = 13.sp, color = Gh.c.fgMuted)
            if (content.type == "file") Text(trf("大小：{0}", fileEntrySize(content)), fontSize = 13.sp, color = Gh.c.fgMuted)
            if (content.sha.isNotBlank()) Text(trf("SHA：{0}", content.sha.take(12)), fontSize = 12.sp, color = Gh.c.fgMuted)
            if (commitMessage.isNotBlank()) Text(trf("最近提交：{0}", commitMessage), fontSize = 13.sp, color = Gh.c.fg)
            (commit?.author?.login ?: commit?.commit?.author?.name)?.takeIf { it.isNotBlank() }?.let {
                Text(trf("提交人：{0}", it), fontSize = 13.sp, color = Gh.c.fgMuted)
            }
            commitDate?.let { Text(trf("提交时间：{0}", fileEntryCommitTime(it)), fontSize = 13.sp, color = Gh.c.fgMuted) }
            if (canDelete && onDelete != null) {
                Spacer(Modifier.height(4.dp))
                GhButton(
                    if (content.type == "dir") tr("删除文件夹") else tr("删除文件"),
                    Modifier.fillMaxWidth(),
                    danger = true,
                    icon = R.drawable.oc_trash,
                    onClick = onDelete,
                )
            }
        }
    }
}

internal class DirectoryListing(
    private val entry: Entry,
    private val owner: String,
    private val name: String,
    private val path: String,
    private val ref: String?,
) {
    private val group = repoGroup(owner, name)
    private val slot = BrowseCache.slot<List<Content>>(group, browseKey("dir", ref, path), 20_000)
    private val version = slot?.version()
    private val opened = kotlinx.coroutines.CompletableDeferred<Unit>()
    val pageSize = if (Session.token == null) DirectoryCommits.GUEST_BATCH_SIZE else DirectoryCommits.BATCH_SIZE
    private data class CommitPage(
        val rows: List<Content>,
        val revision: Int,
        val loader: Loader<Map<String, Commit>>,
        val fallback: Map<String, Commit>,
    )
    data class Snapshot(
        val allRows: List<Content>,
        val rows: List<Content>,
        val commits: Map<String, Commit>,
        val revision: Int,
        val pending: Boolean,
    ) {
        val hasMore get() = !pending && rows.size < allRows.size
    }
    private val pages = mutableMapOf<Int, CommitPage>()
    private var requestedPages by mutableIntStateOf(1)
    private var pullRevision by mutableIntStateOf(-1)
    var snapshot by mutableStateOf<Snapshot?>(null)
        private set
    val refreshing get() = items.refreshing || (pullRevision == items.successVersion && snapshot?.revision != pullRevision)
    val items = Loader(entry.scope) { force ->
        GitHub.contents(owner, name, path, ref, force)
            .sortedWith(compareBy<Content> { it.type != "dir" }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }.cached(slot).also { it.load() }

    init {
        entry.scope.launch(start = CoroutineStart.UNDISPATCHED) {
            snapshotFlow { Triple(items.data, items.successVersion, requestedPages) }.collectLatest { (rows, revision, count) ->
                if (rows == null || entry.generation != Session.generation || slot?.current() == false) {
                    snapshot = null
                    return@collectLatest
                }
                val visible = rows.take(count * pageSize)
                val prior = snapshot?.takeIf { it.revision != revision }
                val unchanged = prior?.let { DirectoryCommits.unchanged(it.rows, visible, it.commits) }.orEmpty()
                val batches = visible.chunked(pageSize).mapIndexed { number, batch ->
                    page(batch, number, revision, unchanged)
                }
                pages.keys.removeAll { it >= batches.size }
                snapshotFlow {
                    if (batches.any { it.loader.loading || (prior != null && it.loader.silentRefreshing) }) null
                    else batches.map { it.loader.data ?: it.fallback }
                }.collectLatest publish@{ results ->
                    // 快速响应时一起展示。只让冷启动先行，翻页和刷新仍保留上一批完整内容。
                    if (results == null) {
                        if (snapshot != null && snapshot?.pending != true) return@publish
                        delay(250)
                    }
                    if (entry.generation != Session.generation || slot?.current() == false ||
                        items.successVersion != revision || items.data == null) return@publish
                    val commits = buildMap { results?.forEach { putAll(it) } }
                    snapshot = Snapshot(rows, visible, commits, revision, pending = results == null)
                }
            }
        }
    }

    fun reusable(): Boolean = items.error == null && entry.generation == Session.generation &&
        slot?.current() == true && slot.version() == version &&
        (items.loading || items.silentRefreshing || slot.peek()?.let { !slot.stale(it) && it.data == items.data } == true)

    fun open() {
        opened.complete(Unit)
        pages.values.forEach { if (it.loader.error != null) it.loader.refresh() }
    }

    fun loadMore() {
        val current = snapshot ?: return
        if (current.hasMore && current.revision == items.successVersion) {
            requestedPages = current.rows.size / pageSize + 1
        }
    }

    private fun page(rows: List<Content>, number: Int, revision: Int, unchanged: Map<String, Commit>): CommitPage {
        val previous = pages[number]
        if (previous?.rows == rows) {
            if (previous.revision == revision) return previous
            if (!previous.loader.loading && !previous.loader.silentRefreshing) previous.loader.refresh()
            return previous.copy(revision = revision).also { pages[number] = it }
        }
        val paths = buildList {
            if (number == 0) add(path)
            rows.forEach { add(it.path) }
        }
        val cacheKey = browseKey("directory-commits", ref, path, number, rows.joinToString("") { browseKey(it.path, it.sha) })
        val cache = BrowseCache.slot<Map<String, Commit>>(group, cacheKey, 20_000)
        val retained = buildMap { rows.forEach { row -> unchanged[row.path]?.let { put(row.path, it) } } }
        val loader = Loader(entry.scope) { force ->
            DirectoryCommits.load(owner, name, ref, paths, force, opened, retained + cache?.peek()?.data.orEmpty())
        }.cached(cache)
        loader.load(force = previous != null)
        return CommitPage(rows, revision, loader, retained).also { pages[number] = it }
    }

    fun refresh(fromPull: Boolean = false) {
        pullRevision = if (fromPull) items.successVersion + 1 else -1
        items.refresh(fromPull)
    }
}

internal fun directoryKey(owner: String, name: String, path: String, ref: String?) =
    browseKey("directory", owner, name, path, ref, Api.BASE)

@Composable
fun FilesScreen(owner: String, name: String, path: String, ref: String?) {
    val nav = LocalNav.current
    val current = LocalEntry.current
    val g = Gh.c
    val ctx = rememberCtx()
    val directory = retain("directory") { entry ->
        val parent = nav.stack.getOrNull(nav.stack.indexOf(entry) - 1)
        val warm = parent?.bag?.get(directoryKey(owner, name, path, ref)) as? DirectoryListing
        val listing = warm?.takeIf { it.reusable() } ?: DirectoryListing(entry, owner, name, path, ref)
        listing.apply { open() }
    }
    var showSizes by remember(directory) { mutableStateOf(false) }
    var deletingCurrentDir by remember(directory) { mutableStateOf(false) }
    var deletingEntry by remember(directory) { mutableStateOf<Content?>(null) }
    val items = directory.items
    val repo = rememberRepoInfo(owner, name)
    val canPush = repo.data?.let { it.permissions?.push == true && !it.archived } == true
    fun refreshDirectory(fromPull: Boolean = false) {
        directory.refresh(fromPull)
        repo.refresh()
    }
    OnRepoChanged(owner, name) { refreshDirectory() }
    if (deletingCurrentDir && path.isNotEmpty()) {
        DeleteDirectoryDialog(owner, name, path, ref, onDismiss = { deletingCurrentDir = false })
    }
    Page(
        if (path.isEmpty()) name else path.substringAfterLast('/'),
        subtitle = listOfNotNull(ref, path.takeIf { it.isNotEmpty() }?.let { "/$it" }).joinToString("  ").ifEmpty { "$owner/$name" },
        actions = {
            if (directory.snapshot != null && items.data != null) {
                OcButton(R.drawable.oc_graph, { showSizes = true }, description = tr("目录空间分布"))
            }
            OcButton(R.drawable.oc_history, { nav.push(Screen.Commits(owner, name, ref, path.ifEmpty { null })) })
            MoreMenu(buildList {
                add(MenuAction(tr("刷新")) { refreshDirectory() })
                if (canPush) {
                    add(MenuAction(tr("新建文件")) { nav.push(Screen.EditFile(owner, name, ref, null, path)) })
                    // 当前目录就是上传的目标目录，选文件夹时会在下面再建一层
                    add(MenuAction(tr("上传文件")) { nav.push(Screen.UploadFiles(owner, name, ref, path)) })
                }
                add(MenuAction(tr("复制路径")) { ctx.copy(path.ifEmpty { "/" }) })
                add(MenuAction(tr("查找仓库文件")) { nav.push(Screen.FileFinder(owner, name, ref)) })
                addLinkActions(ctx, "https://github.com/$owner/$name/tree/${ref ?: "HEAD"}/$path")
                if (canPush && path.isNotEmpty()) {
                    add(MenuAction(tr("删除当前文件夹"), danger = true, icon = R.drawable.oc_trash) { deletingCurrentDir = true })
                }
            })
        },
    ) { pad ->
        val body = Modifier.padding(pad).fillMaxSize()
        val snapshot = directory.snapshot
        if (snapshot == null || items.data == null) {
            val error = items.error
            if (error == null) Loading(body, Skeleton.File) else ErrorState(error, body) { refreshDirectory() }
            return@Page
        }
        if (showSizes) DirectorySizeSheet(snapshot.allRows, onDismiss = { showSizes = false }) { file ->
            showSizes = false
            nav.push(Screen.FileView(owner, name, file.path, ref))
        }
        RefreshBox(directory.refreshing, { refreshDirectory(fromPull = true) }, body, items.error) {
            var details by remember { mutableStateOf<Content?>(null) }
            val list = snapshot.rows
            val last = snapshot.commits[path]
            val hasLast = last != null || snapshot.pending
            val hasUp = path.isNotEmpty()
            val upIdx = if (hasLast) 1 else 0
            val base = upIdx + if (hasUp) 1 else 0
            fun box(i: Int) = Modifier.groupItem(
                first = i == 0, last = i == base + list.lastIndex,
                border = g.border, bg = if (i == 0 && hasLast) g.canvasSubtle else g.canvas,
            )
            val listState = rememberEntryLazyListState(readingPositionKey("DIRECTORY", owner, name, "${readingPositionRef(ref)}:$path"))
            LaunchedEffect(directory, snapshot.revision, base) {
                if (Session.token == null || list.none { it.type == "dir" }) return@LaunchedEffect
                delay(250)
                if (nav.top !== current || current.generation != Session.generation || listState.isScrollInProgress) return@LaunchedEffect
                listState.layoutInfo.visibleItemsInfo.asSequence()
                    .mapNotNull { list.getOrNull(it.index - base) }
                    .filter { it.type == "dir" }
                    .take(2)
                    .forEach { child ->
                        val key = directoryKey(owner, name, child.path, ref)
                        if (key !in current.bag && RepoPrefetch.allowNetwork(ctx, directory = true)) {
                            current.bag[key] = DirectoryListing(current, owner, name, child.path, ref)
                        }
                    }
            }
            LaunchedEffect(directory, snapshot.revision, list.size, base, snapshot.hasMore) {
                if (!snapshot.hasMore) return@LaunchedEffect
                val ahead = if (Session.token == null) 0 else directory.pageSize * 2 / 5
                snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
                    .first { it >= base + list.lastIndex - ahead }
                directory.loadMore()
            }
            ScrollbarLazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 16.dp)) {
                if (snapshot.pending) item {
                    Row(box(0).fillMaxWidth().height(40.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Oc(R.drawable.oc_history, g.fgMuted, 16.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(tr("正在加载提交记录…"), color = g.fgMuted, fontSize = 13.sp)
                    }
                }
                last?.let { c ->
                    item {
                        Row(
                            box(0).fillMaxWidth().clickable { nav.push(Screen.CommitDetail(owner, name, c.sha)) }.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Avatar(c.author?.avatarUrl, 20.dp)
                            Spacer(Modifier.width(8.dp))
                            Text(c.author?.login ?: c.commit.author?.name ?: "", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = g.fg)
                            Spacer(Modifier.width(6.dp))
                            MdText(c.commit.message.lineSequence().first(), Modifier.weight(1f), fontSize = 13.sp, color = g.fgMuted, maxLines = 1)
                            Spacer(Modifier.width(6.dp))
                            Text(relTime(c.commit.author?.date), fontSize = 12.sp, color = g.fgMuted)
                        }
                    }
                }
                if (hasUp) item {
                    Row(box(upIdx).fillMaxWidth().clickable { nav.parentFiles(owner, name, path, ref) }.padding(12.dp)) {
                        Oc(R.drawable.oc_file_directory_fill, g.folder)
                        Spacer(Modifier.width(12.dp))
                        Text("..", color = g.fg, fontSize = 14.sp)
                    }
                }
                itemsIndexed(list, key = { _, it -> it.path }) { idx, c ->
                    val commit = snapshot.commits[c.path]
                    Row(
                        box(base + idx).fillMaxWidth().combinedClickable(
                            onClick = {
                            when (c.type) {
                                "dir" -> nav.push(Screen.Files(owner, name, c.path, ref))
                                "submodule" -> {
                                    val u = c.htmlUrl
                                    if (u != null) openHtmlLink(ctx, nav, u, c.name)
                                    else ctx.toast(tr("该子模块未提供目标地址"))
                                }
                                else -> nav.push(Screen.FileView(owner, name, c.path, ref))
                            }
                            },
                            onLongClick = { details = c },
                        ).padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        when (c.type) {
                            "dir" -> Oc(R.drawable.oc_file_directory_fill, g.folder)
                            "submodule" -> Oc(R.drawable.oc_file_submodule, g.fgMuted)
                            "symlink" -> Oc(R.drawable.oc_link, g.fgMuted)
                            else -> Oc(if (ext(c.name) in IMAGE_EXT) R.drawable.oc_file_media else R.drawable.oc_file, g.fgMuted)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(c.name, color = g.fg, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val message = fileCommitMessage(commit)
                            val date = fileCommitDate(commit)
                            if (message.isNotBlank() || date != null) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        message,
                                        Modifier.weight(1f), color = g.fgMuted, fontSize = 12.sp,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                    date?.let {
                                        Spacer(Modifier.width(8.dp))
                                        Text(relTime(it), color = g.fgMuted, fontSize = 11.sp, maxLines = 1)
                                    }
                                }
                            } else if (snapshot.pending) {
                                androidx.compose.foundation.layout.Box(Modifier.height(16.dp), contentAlignment = Alignment.CenterStart) {
                                    Spacer(Modifier.fillMaxWidth(0.55f).height(6.dp).background(g.neutralMuted, RoundedCornerShape(3.dp)))
                                }
                            } else Text(tr("暂时无法获取提交信息"), color = g.fgMuted, fontSize = 12.sp)
                        }
                        if (c.type == "file") {
                            Spacer(Modifier.width(8.dp))
                            Text(fmtSize(c.size), fontSize = 12.sp, color = g.fgMuted)
                        }
                    }
                }
                if (snapshot.hasMore) item { Loading(Modifier.fillMaxWidth().height(56.dp)) }
                if (list.isEmpty()) emptyItem(listState, tr("空目录"), R.drawable.oc_file_directory)
            }
            details?.let { content ->
                val commit = snapshot.commits[content.path]?.takeIf { content in list }
                val deletable = canPush && (content.type == "dir" || content.type == "file" || content.type == "symlink")
                FileEntryDetailsDialog(
                    content = content,
                    commit = commit,
                    owner = owner,
                    name = name,
                    ref = ref,
                    canDelete = deletable,
                    onDelete = if (deletable) ({ details = null; deletingEntry = content }) else null,
                    onDismiss = { details = null },
                    onOpenCommit = { sha -> details = null; nav.push(Screen.CommitDetail(owner, name, sha)) },
                )
            }
            deletingEntry?.let { target ->
                val afterDelete: () -> Unit = {
                    if (path.isNotEmpty() && snapshot.allRows.size <= 1) nav.parentFiles(owner, name, path, ref)
                    else refreshDirectory()
                }
                if (target.type == "dir") {
                    DeleteDirectoryDialog(owner, name, target.path, ref, onDismiss = { deletingEntry = null }, onDeleted = afterDelete)
                } else {
                    DeleteFileDialog(owner, name, target.path, ref, onDismiss = { deletingEntry = null }, onDeleted = afterDelete)
                }
            }
        }
    }
}

private sealed interface FileBody {
    data class Code(val text: String, val lines: List<AnnotatedString>) : FileBody
    data class Html(val html: String, val raw: String) : FileBody
    data class Image(val pointer: LfsPointer? = null) : FileBody
    data class Lfs(val pointer: LfsPointer, val source: String, val image: Boolean = false) : FileBody
    data class Table(val text: String, val rows: List<List<String>>, val delimiter: Char) : FileBody
    data class Notebook(val text: String, val cells: List<NotebookCell>) : FileBody
    data class Svg(val text: String) : FileBody
    data class Rich(val text: String, val format: RichFileFormat, val force: Boolean = false) : FileBody
}

/** 跳到行的输入校验：只接受 1 到 [total] 之间的整数，其余返回 null（对话框的确认按钮据此禁用）。 */
internal fun parseJumpLine(input: String, total: Int): Int? =
    input.trim().toIntOrNull()?.takeIf { it in 1..total }

/** 分支 / 标签的筛选：空关键词全部保留，否则不区分大小写地做子串匹配。 */
internal fun refMatches(name: String, query: String): Boolean {
    val tokens = com.mobilegh.data.CodeReading.splitQueryTokens(query)
    return com.mobilegh.data.CodeReading.matchesAllTokens(tokens, name)
}

/** 某一行的永久链接（用于长按行号复制），锚点格式与 GitHub 网页一致。 */
internal fun blobPermalink(owner: String, name: String, ref: String?, path: String, line: Int): String =
    "https://github.com/$owner/$name/blob/${ref ?: "HEAD"}/${com.mobilegh.data.Api.encodePath(path)}#L$line"

internal fun immutableBlobPermalink(owner: String, name: String, sha: String, path: String, lines: IntRange? = null): String {
    val anchor = lines?.let { "#L${it.first}" + if (it.last != it.first) "-L${it.last}" else "" }.orEmpty()
    return "https://github.com/$owner/$name/blob/$sha/${com.mobilegh.data.Api.encodePath(path)}$anchor"
}

@Composable
fun FileViewScreen(owner: String, name: String, path: String, ref: String?, lines: IntRange? = null) {
    val positionKey = readingPositionKey("FILE", owner, name, "${readingPositionRef(ref)}:$path")
    key(LocalEntry.current, positionKey) {
        FileViewContent(owner, name, path, ref, lines, positionKey)
    }
}

@Composable
private fun FileViewContent(owner: String, name: String, path: String, ref: String?, lines: IntRange?, positionKey: String) {
    val nav = LocalNav.current
    val ctx = rememberCtx()
    val g = Gh.c
    val sc = syntaxColors(g)
    val e = ext(path)
    val format = remember(path) { classifyFileFormat(path) }
    val repo = rememberRepoInfo(owner, name)
    val rawUrl = "https://raw.githubusercontent.com/$owner/$name/${ref ?: "HEAD"}/${com.mobilegh.data.Api.encodePath(path)}"
    // 私有仓库的 raw 地址需要令牌，浏览器里打不开；改用 github.com 的 /raw/ 入口，靠网页登录态访问
    val rawWebUrl = "https://github.com/$owner/$name/raw/${ref ?: "HEAD"}/${com.mobilegh.data.Api.encodePath(path)}"
    val group = repoGroup(owner, name)
    val body = retain("file:$positionKey:${g.dark}") { entry ->
        fun render(text: String): FileBody = when {
            e == "csv" -> FileBody.Table(text, parseCsv(text), ',')
            e == "tsv" -> FileBody.Table(text, parseTsv(text), '\t')
            e == "ipynb" -> FileBody.Notebook(text, parseNotebook(text))
            e == "svg" -> FileBody.Svg(text)
            e in MD_EXT -> FileBody.Html(text, "")
            format != RichFileFormat.Plain -> FileBody.Rich(text, format)
            text.take(8000).contains('\u0000') -> FileBody.Rich("", RichFileFormat.Binary)
            else -> FileBody.Code(text, highlightLines(text, path, sc))
        }
        val codec = BrowseCodec<FileBody>({ file ->
            val text = when (file) {
                is FileBody.Code -> file.text
                is FileBody.Html -> file.html
                is FileBody.Lfs -> file.source
                is FileBody.Rich -> if (file.format == RichFileFormat.Binary) "\u0000" else file.text
                else -> "\u0000"
            }
            Api.plain.encodeToString(text)
        }, { render(Api.plain.decodeFromString<String>(it)) })
        val slot = if (e in IMAGE_EXT || (format != RichFileFormat.Plain && e !in MD_EXT) || e in setOf("csv", "tsv", "ipynb", "svg")) null
            else BrowseCache.slot(group, browseKey("file", ref, path, g.dark), codec)
        Loader(entry.scope) { force ->
            when {
                e in IMAGE_EXT -> FileBody.Image(GitLfs.parsePointer(GitHub.fileRawPrefix(owner, name, path, ref, force)))
                format.needsBytes -> FileBody.Rich("", format, force)
                else -> {
                    val text = if (e in MD_EXT) GitHub.fileHtml(owner, name, path, ref, force)
                    else GitHub.fileRaw(owner, name, path, ref, force)
                    val pointer = GitLfs.parsePointer(text)
                    if (pointer != null) FileBody.Lfs(pointer, text, image = false) else render(text)
                }
            }
        }.cached(slot).also { it.load() }
    }
    var mdSource by rememberSaveable { mutableStateOf(false) }
    var richRaw by rememberSaveable { mutableStateOf(false) }
    // 当前高亮并滚动到的行：来自链接里的 #L 锚点，或「跳到行」；每次定位都是新对象
    var focus by remember(lines) { mutableStateOf(lines?.let { LineFocus(it) }) }
    var jumpOpen by remember { mutableStateOf(false) }
    var outlineOpen by remember { mutableStateOf(false) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var currentMatchIndex by rememberSaveable { mutableIntStateOf(0) }
    fun toggleMarkdownSource() {
        mdSource = !mdSource
        if (!mdSource) searchOpen = false
    }
    val loadSource = mdSource
    val source = retain("src:$positionKey:$loadSource:${g.dark}") { entry ->
        fun render(text: String) = text to highlightLines(text, "x.txt", sc)
        val codec = BrowseCodec<Pair<String, List<AnnotatedString>>?>(
            { Api.plain.encodeToString(it?.first) },
            { render(Api.plain.decodeFromString<String>(it)) },
        )
        Loader(entry.scope) { force ->
            if (loadSource) render(GitHub.fileRaw(owner, name, path, ref, force)) else null
        }.cached(if (loadSource) BrowseCache.slot(group, browseKey("source", ref, path, g.dark), codec) else null).also { it.load() }
    }
    // 仓库信息除了决定能否写入，下载还要用两样：isPrivate 决定走哪个主机（私有的
    // github.com/…/raw/… 带 Token 实测 404，公开的正常 302，所以私有只能走 raw 主机带凭据），
    // defaultBranch 则在未选分支时给出确定的 ref，而不是赌 raw 主机能不能解析 HEAD
    val canPush = repo.data?.let { it.permissions?.push == true && !it.archived } == true
    fun refreshFile(fromPull: Boolean = false) {
        body.refresh(fromPull)
        if (mdSource) source.refresh(fromPull)
        repo.refresh()
    }
    OnRepoChanged(owner, name) { refreshFile() }
    var deleting by remember { mutableStateOf(false) }
    if (deleting) DeleteFileDialog(owner, name, path, ref, onDismiss = { deleting = false })
    val fileName = path.substringAfterLast('/')
    val downloadRef = ref ?: repo.data?.defaultBranch ?: "HEAD"
    val richRawUrl = "https://raw.githubusercontent.com/$owner/$name/$downloadRef/${com.mobilegh.data.Api.encodePath(path)}"
    val downloadPrivate = repo.data?.isPrivate != false || repo.data?.visibility == "internal" ||
        (repo.successVersion == 0 && Net.visibilityPending(owner, name))
    // 可见性未知时不能猜成公开，否则私有文件地址会被送给公共镜像且不带凭据。
    val downloadReady = repo.data != null
    val zoom = if (body.data is FileBody.Html && !mdSource && isZoomableMarkdown(path)) {
        rememberMarkdownFileZoom(positionKey)
    } else null
    Page(
        fileName, subtitle = "${ref ?: tr("默认分支")}  $path",
        translationInMenu = body.data is FileBody.Html && !mdSource,
        floating = {
            if (zoom != null) ReadmeZoomResetPill(scale = zoom.scale, onReset = zoom::reset)
        },
        actions = {
            val b = body.data
            val editable = canPush && ((b is FileBody.Code && b.text.length <= RepoWrite.MAX_EDIT_BYTES) || b is FileBody.Html)

            val previewSource = when (b) {
                is FileBody.Table -> b.text
                is FileBody.Notebook -> b.text
                is FileBody.Svg -> b.text
                is FileBody.Rich -> b.text.takeIf { it.isNotEmpty() }
                else -> null
            }
            if (previewSource != null) {
                OcButton(if (richRaw) R.drawable.oc_book else R.drawable.oc_code, { richRaw = !richRaw }, tint = if (richRaw) g.accent else g.fg, description = if (richRaw) tr("预览文件") else tr("查看源码"))
            }

            // 1. 搜索按钮（代码与 Markdown 源码/渲染均支持全文检索）
            if (b is FileBody.Code || b is FileBody.Html) {
                OcButton(
                    R.drawable.oc_search,
                    {
                        searchOpen = !searchOpen
                        if (searchOpen && b is FileBody.Html && !mdSource) {
                            mdSource = true
                        }
                    },
                    tint = if (searchOpen) g.accent else g.fg,
                    description = tr("在文件内搜索"),
                )
            }

            // 2. 原始 / 渲染视图切换：直接置于右上角，点击在原本渲染与原始源码间来回切换
            if (b is FileBody.Html) {
                OcButton(
                    if (mdSource) R.drawable.oc_book else R.drawable.oc_code,
                    { toggleMarkdownSource() },
                    tint = if (mdSource) g.accent else g.fg,
                    description = if (mdSource) tr("查看 Markdown 预览") else tr("查看 Markdown 源码"),
                )
            }

            // 3. 自动换行开关：使用专用的文本换行图标，高亮表示开启，无误导性对勾
            if (b is FileBody.Code || (b is FileBody.Html && mdSource)) {
                OcButton(
                    R.drawable.oc_wrap_text,
                    { Session.toggleWrap() },
                    tint = if (Session.codeWrap) g.accent else g.fgMuted,
                    description = if (Session.codeWrap) tr("自动换行（已开启）") else tr("自动换行（已关闭）"),
                )
            }

            // 4. 编辑文件
            if (editable) OcButton(R.drawable.oc_pencil, { nav.push(Screen.EditFile(owner, name, ref, path)) }, description = tr("编辑文件"))

            // 5. 更多操作
            TranslationMoreMenu(buildList {
                add(MenuAction(tr("刷新")) { refreshFile() })
                add(MenuAction(trf("打开仓库 {0}", "$owner/$name"), icon = R.drawable.oc_repo) { nav.push(Screen.Repo(owner, name)) })
                if (b is FileBody.Code || b is FileBody.Html) {
                    add(MenuAction(tr("在文件内搜索"), icon = R.drawable.oc_search) {
                        searchOpen = true
                        if (b is FileBody.Html && !mdSource) mdSource = true
                    })
                }
                if (b is FileBody.Html) {
                    add(MenuAction(if (mdSource) tr("查看 Markdown 预览") else tr("查看 Markdown 源码"), icon = if (mdSource) R.drawable.oc_book else R.drawable.oc_code) {
                        toggleMarkdownSource()
                    })
                }
                if (b is FileBody.Code || (b is FileBody.Html && mdSource)) {
                    add(MenuAction(
                        tr("显示行号"),
                        icon = R.drawable.oc_list_ordered,
                        checked = Session.codeLineNumbers,
                    ) {
                        Session.toggleCodeLineNumbers()
                    })
                    add(MenuAction(
                        if (Session.codeWrap) tr("自动换行（已开启）") else tr("自动换行（已关闭）"),
                        icon = R.drawable.oc_wrap_text,
                    ) {
                        Session.toggleWrap()
                    })
                }
                if (editable) add(MenuAction(tr("编辑文件"), icon = R.drawable.oc_pencil) { nav.push(Screen.EditFile(owner, name, ref, path)) })
                if (previewSource != null) {
                    add(MenuAction(tr("复制全部源码"), icon = R.drawable.oc_copy) { ctx.copySource(previewSource) })
                }
                if (b is FileBody.Code) {
                    add(MenuAction(tr("复制全部内容"), icon = R.drawable.oc_copy) { ctx.copySource(b.text) })
                    add(MenuAction(tr("生成代码分享卡片"), icon = R.drawable.oc_share_android) {
                        val allLines = b.text.lines()
                        val range = focus?.range ?: (1..minOf(24, allLines.size.coerceAtLeast(1)))
                        val start = range.first.coerceIn(1, allLines.size.coerceAtLeast(1))
                        val end = range.last.coerceIn(start, minOf(start + 27, allLines.size.coerceAtLeast(start)))
                        val snippet = allLines.subList(start - 1, end)
                        val face = com.mobilegh.ui.theme.AppFonts.current?.codeFont?.typeface
                            ?: ctx.resources.getFont(R.font.jetbrains_mono_nl_regular)
                        val bmp = com.mobilegh.ui.components.ShareCardRenderer.renderCodeCard(owner, name, path, snippet, start, g.dark, face)
                        com.mobilegh.ui.components.ShareCardRenderer.shareBitmap(ctx, bmp, "code-${name}-${start}-${end}", tr("分享代码卡片"))
                    })
                    add(MenuAction(tr("符号大纲…"), icon = R.drawable.oc_list_unordered) { outlineOpen = true })
                    add(MenuAction(tr("跳到行…"), icon = R.drawable.oc_arrow_down) { jumpOpen = true })
                } else if (b is FileBody.Html && source.data != null) {
                    add(MenuAction(tr("复制全部源码"), icon = R.drawable.oc_copy) { ctx.copySource(source.data!!.first) })
                }
                if (downloadReady) add(MenuAction(tr("下载"), icon = R.drawable.oc_download) {
                    ctx.downloadFile(repoFileDownloadUrl(owner, name, downloadRef, path, downloadPrivate), fileName, downloadPrivate)
                })
                add(MenuAction(tr("文件历史"), icon = R.drawable.oc_history) { nav.push(Screen.Commits(owner, name, ref, path)) })
                add(MenuAction(tr("查看每行的最后修改（Blame）"), icon = R.drawable.oc_people) { nav.push(Screen.Blame(owner, name, path, ref)) })
                add(MenuAction(tr("复制路径"), icon = R.drawable.oc_copy) { ctx.copy(path) })
                addLinkActions(ctx, "https://github.com/$owner/$name/blob/${ref ?: "HEAD"}/$path")
                if (canPush) add(MenuAction(tr("删除文件"), danger = true, icon = R.drawable.oc_trash) { deleting = true })
            })
        },
    ) { pad ->
        LoadBox(
            body, Modifier.padding(pad).fillMaxSize(), { refreshFile(fromPull = true) },
            alsoRefreshing = mdSource && source.refreshing,
            skeleton = Skeleton.Text,
        ) { b ->
            val searchable = when {
                b is FileBody.Code -> b.lines
                b is FileBody.Html && mdSource -> source.data?.second
                else -> null
            }
            val query = searchQuery.trim()
            var searchMatches by remember(searchable, query) { mutableStateOf(emptyList<SearchMatch>()) }
            LaunchedEffect(searchable, query) {
                if (query.isEmpty() || searchable == null) return@LaunchedEffect
                searchMatches = withContext(Dispatchers.Default) {
                    findSearchMatches(searchable, query) { ensureActive() }
                }
            }
            val activeMatch = remember(searchMatches, currentMatchIndex) {
                if (searchMatches.isEmpty()) null
                else searchMatches[currentMatchIndex.coerceIn(0, searchMatches.lastIndex)]
            }
            when (b) {
                is FileBody.Code -> Column(Modifier.fillMaxSize()) {
                    if (searchOpen) {
                        com.mobilegh.ui.components.InFileSearchBar(
                            query = searchQuery,
                            onQueryChange = {
                                searchQuery = it
                                currentMatchIndex = 0
                            },
                            matchCount = searchMatches.size,
                            currentIndex = currentMatchIndex,
                            onPrev = {
                                if (searchMatches.isNotEmpty()) {
                                    currentMatchIndex = (currentMatchIndex - 1 + searchMatches.size) % searchMatches.size
                                }
                            },
                            onNext = {
                                if (searchMatches.isNotEmpty()) {
                                    currentMatchIndex = (currentMatchIndex + 1) % searchMatches.size
                                }
                            },
                            onClose = {
                                searchOpen = false
                                searchQuery = ""
                                currentMatchIndex = 0
                            },
                        )
                    }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(trf("{0} 行  {1}", b.lines.size, fmtSize(b.text.length.toLong())), fontSize = 12.sp, color = g.fgMuted, modifier = Modifier.weight(1f))
                        if (b.text.length > 400_000) Pill(tr("文件太大，只显示前 400 KB"), g.attention)
                    }
                    HDivider()
                    CodeView(
                        b.lines, Session.codeWrap,
                        showLineNumbers = Session.codeLineNumbers,
                        focus = focus,
                        searchQuery = if (searchOpen) searchQuery else null,
                        activeMatch = if (searchOpen) activeMatch else null,
                        // 长按行号复制带 #L 锚点的永久链接
                        onLineLongPress = { n -> ctx.copy(blobPermalink(owner, name, ref, path, n), tr("已复制带行号的链接")) },
                    )
                }
                is FileBody.Html -> Column(Modifier.fillMaxSize()) {
                    if (searchOpen) {
                        com.mobilegh.ui.components.InFileSearchBar(
                            query = searchQuery,
                            onQueryChange = {
                                searchQuery = it
                                currentMatchIndex = 0
                            },
                            matchCount = searchMatches.size,
                            currentIndex = currentMatchIndex,
                            onPrev = {
                                if (searchMatches.isNotEmpty()) {
                                    currentMatchIndex = (currentMatchIndex - 1 + searchMatches.size) % searchMatches.size
                                }
                            },
                            onNext = {
                                if (searchMatches.isNotEmpty()) {
                                    currentMatchIndex = (currentMatchIndex + 1) % searchMatches.size
                                }
                            },
                            onClose = {
                                searchOpen = false
                                searchQuery = ""
                                currentMatchIndex = 0
                            },
                        )
                    }
                    if (mdSource) {
                        val s = source.data
                        when {
                            s != null -> CodeView(s.second, Session.codeWrap, showLineNumbers = Session.codeLineNumbers, focus = focus, searchQuery = if (searchOpen) searchQuery else null, activeMatch = if (searchOpen) activeMatch else null)
                            source.error != null -> ErrorState(source.error!!) { source.refresh() }
                            else -> com.mobilegh.ui.components.Loading()
                        }
                    } else {
                        val baseUrl = "https://github.com/$owner/$name/blob/$downloadRef/${path.split('/').joinToString("/") { android.net.Uri.encode(it) }}"
                        if (zoom != null) {
                            MarkdownFilePreview(b.html, baseUrl, downloadRef, positionKey, zoom, linkedImagesOpenLink = isReadmeFile(path))
                        } else {
                            val scrollState = rememberEntryScrollState(positionKey)
                            val scope = androidx.compose.runtime.rememberCoroutineScope()
                            val density = androidx.compose.ui.platform.LocalDensity.current
                            Column(Modifier.fillMaxSize().verticalScrollWithBar(scrollState).padding(top = 12.dp)) {
                                HtmlView(
                                    b.html,
                                    readingPositionKey = positionKey,
                                    baseUrl = baseUrl,
                                    linkedImagesOpenLink = isReadmeFile(path),
                                    onAnchor = { offset ->
                                        scope.launch { scrollState.animateScrollTo(with(density) { (offset + 12).dp.roundToPx() }) }
                                    },
                                )
                            }
                        }
                    }
                }
                is FileBody.Image -> {
                    if (b.pointer == null) ZoomImage(rawUrl, Modifier.fillMaxSize())
                    else LfsImagePreview(owner, name, b.pointer, rawUrl, Modifier.fillMaxSize())
                }
                is FileBody.Lfs -> LfsPointerCard(owner, name, fileName, b.pointer, b.source, downloadReady, Modifier.fillMaxSize())
                is FileBody.Svg -> if (richRaw) CodeView(highlightLines(b.text, path, sc), Session.codeWrap, showLineNumbers = false) else ZoomImage(rawUrl, Modifier.fillMaxSize())
                is FileBody.Table -> if (richRaw) CodeView(highlightLines(b.text, path, sc), Session.codeWrap, showLineNumbers = false) else TablePreview(b.rows)
                is FileBody.Notebook -> if (richRaw) CodeView(highlightLines(b.text, path, sc), Session.codeWrap, showLineNumbers = false) else NotebookPreview(b.cells)
                is FileBody.Rich -> if (richRaw) CodeView(highlightLines(b.text, path, sc), Session.codeWrap, showLineNumbers = false)
                else RichFilePreview(
                    format = b.format,
                    source = b.text,
                    modifier = Modifier.fillMaxSize(),
                    rawUrl = richRawUrl,
                    isPrivate = downloadPrivate,
                    onDownload = {
                        ctx.downloadFile(repoFileDownloadUrl(owner, name, downloadRef, path, downloadPrivate), fileName, downloadPrivate)
                    },
                    loadBytes = remember(owner, name, path, ref, body.successVersion) {
                        { maxBytes -> GitHub.fileRawBytes(owner, name, path, ref, maxBytes,
                            allowPrefix = b.format == RichFileFormat.Binary, force = b.force) }
                    },
                    lfs = { pointer, text ->
                        LfsPointerCard(owner, name, fileName, pointer, text, downloadReady, Modifier.fillMaxSize())
                    },
                )
            }
        }
    }
    if (jumpOpen) {
        JumpToLineDialog(total = (body.data as? FileBody.Code)?.lines?.size ?: 0, onDismiss = { jumpOpen = false }) { line ->
            focus = LineFocus(line..line)
            jumpOpen = false
        }
    }
    if (outlineOpen) {
        val codeText = (body.data as? FileBody.Code)?.text.orEmpty()
        CodeOutlineDialog(path = path, text = codeText, onDismiss = { outlineOpen = false }) { line ->
            focus = LineFocus(line..line)
            outlineOpen = false
        }
    }
}

@Composable
private fun LfsImagePreview(owner: String, name: String, pointer: LfsPointer, fallback: String, modifier: Modifier) {
    var action by remember(pointer) { mutableStateOf<LfsDownloadAction?>(null) }
    LaunchedEffect(pointer) { action = runCatching { GitLfs.resolveDownload(owner, name, pointer) }.getOrNull() }
    val href = action?.href
    if (href == null) {
        Loading(modifier)
    } else {
        // The signed URL is already scoped by GitHub. ImageFetch never receives
        // the GitHub token, so object storage cannot learn the account token.
        ZoomImage(href, modifier)
    }
}

@Composable
private fun LfsPointerCard(
    owner: String,
    name: String,
    filename: String,
    pointer: LfsPointer,
    source: String,
    downloadReady: Boolean,
    modifier: Modifier = Modifier,
) {
    var showPointer by rememberSaveable { mutableStateOf(false) }
    var action by remember(pointer) { mutableStateOf<LfsDownloadAction?>(null) }
    LaunchedEffect(pointer) { action = runCatching { GitLfs.resolveDownload(owner, name, pointer) }.getOrNull() }
    val ctx = rememberCtx()
    Column(modifier.verticalScrollWithBar().padding(24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(tr("Git LFS 文件"), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Gh.c.fg)
        Text(filename, color = Gh.c.fgMuted)
        Text(trf("大小：{0}", fmtSize(pointer.size)), color = Gh.c.fgMuted)
        Text(trf("SHA-256：{0}", pointer.oid), color = Gh.c.fgMuted, fontFamily = Mono, fontSize = 12.sp)
        GhButton(if (showPointer) tr("隐藏指针原文") else tr("查看指针原文"), Modifier.fillMaxWidth()) { showPointer = !showPointer }
        if (showPointer) Text(source, fontFamily = Mono, fontSize = 12.sp, color = Gh.c.fgMuted)
        Text(tr("原文件通过 GitHub 提供的 LFS 签名链接下载。"), color = Gh.c.fgMuted, fontSize = 12.sp)
        // A pointer itself is safe to download even if the object resolution is
        // unavailable. The real-object action is resolved on image preview.
        GhButton(tr("下载原文件"), Modifier.fillMaxWidth(), enabled = downloadReady && action != null, icon = R.drawable.oc_download) {
            action?.href?.let { ctx.downloadFile(it, filename, false) }
        }
    }
}

@Composable
private fun CodeOutlineDialog(path: String, text: String, onDismiss: () -> Unit, onSelect: (Int) -> Unit) {
    val g = Gh.c
    var filter by rememberSaveable { mutableStateOf("") }
    val symbols = remember(path, text) { CodeOutline.extract(path, text) }
    val filtered = remember(symbols, filter) {
        if (filter.isBlank()) symbols else symbols.filter { it.name.contains(filter.trim(), ignoreCase = true) }
    }
    GhDialog(tr("符号大纲"), onDismiss, confirm = tr("关闭"), onConfirm = onDismiss) {
        Column(Modifier.heightIn(max = 420.dp)) {
            if (symbols.isEmpty()) {
                Text(tr("没有找到类、函数或标题。"), fontSize = 13.sp, color = g.fgMuted)
            } else {
                GhField(filter, { filter = it }, tr("筛选符号…"))
                Spacer(Modifier.height(8.dp))
                ScrollbarLazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                    items(filtered, key = { "${it.line}:${it.name}" }) { sym ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onSelect(sym.line) }
                                .padding(start = (sym.depth * 12).dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                sym.kind, fontSize = 11.sp, fontFamily = Mono, color = g.accent,
                                modifier = Modifier.background(g.accentSubtle, RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(sym.name, Modifier.weight(1f), fontSize = 13.sp, color = g.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("L${sym.line}", fontSize = 12.sp, fontFamily = Mono, color = g.fgMuted)
                        }
                    }
                    if (filtered.isEmpty()) {
                        item { Text(tr("没有匹配的符号。"), fontSize = 13.sp, color = g.fgMuted, modifier = Modifier.padding(vertical = 8.dp)) }
                    }
                }
            }
        }
    }
}

/** 「跳到行」：输入行号后滚动到该行并高亮。 */
@Composable
private fun JumpToLineDialog(total: Int, onDismiss: () -> Unit, onJump: (Int) -> Unit) {
    var input by rememberSaveable { mutableStateOf("") }
    val line = parseJumpLine(input, total)
    GhDialog(
        tr("跳到行"), onDismiss = onDismiss, confirm = tr("跳转"),
        confirmEnabled = line != null,
        onConfirm = { line?.let(onJump) },
    ) {
        GhField(
            input, { input = it.filter(Char::isDigit) }, tr("行号"),
            placeholder = trf("输入 1 到 {0} 之间的行号", total),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BranchesScreen(owner: String, name: String) {
    val nav = LocalNav.current
    val entry = LocalEntry.current
    val ctx = rememberCtx()
    val g = Gh.c
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var q by rememberSaveable { mutableStateOf("") }
    val repo = rememberRepoInfo(owner, name)
    val branches = rememberBrowsePager("branches", repoGroup(owner, name), 100) { p, f -> GitHub.branches(owner, name, p, f) }
    val tags = rememberBrowsePager("tags", repoGroup(owner, name), 100) { p, f -> GitHub.tags(owner, name, p, f) }
    OnRepoChanged(owner, name) {
        repo.refresh()
        branches.refresh()
        tags.refresh()
    }
    // 筛选只作用于已加载的条目：有关键词时把剩余页全部读完，否则结果会漏掉后面页的分支。
    // 出错后不自动重试（error 不为空时跳过），避免失败的请求被循环触发。
    LaunchedEffect(q, branches.canLoadMore) { if (q.isNotBlank() && branches.canLoadMore && branches.error == null) branches.loadAll() }
    LaunchedEffect(q, tags.canLoadMore) { if (q.isNotBlank() && tags.canLoadMore && tags.error == null) tags.loadAll() }
    val r = repo.data
    val canPush = r?.permissions?.push == true && !r.archived
    // 新建分支的来源；null 表示弹窗关闭
    var creatingFrom by remember { mutableStateOf<String?>(null) }
    var createTag by remember { mutableStateOf(false) }
    var deleteTag by remember { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf<Pair<Repo, Branch>?>(null) }
    var syncing by remember { mutableStateOf<Pair<Repo, String>?>(null) }
    var deleting by remember { mutableStateOf<com.mobilegh.data.Branch?>(null) }
    Page(
        tr("分支与标签"), subtitle = "$owner/$name",
        actions = {
            if (canPush) OcButton(R.drawable.oc_plus, {
                if (tab == 1) createTag = true else creatingFrom = r.defaultBranch
            }, description = if (tab == 1) tr("创建 Git 标签") else tr("新建分支"))
        },
    ) { pad ->
        Column(Modifier.padding(pad)) {
            Chips(listOf(tr("分支"), trc("标签", "git")), tab) { tab = it }
            HDivider()
            CompactSearchField(
                q, { q = it }, tr("筛选"), Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                trailing = if (q.isEmpty()) null else { { FieldAction(R.drawable.oc_x, tr("清空筛选关键词")) { q = "" } } },
            )
            if (tab == 0) {
                com.mobilegh.ui.components.PagedList(
                    branches, itemFilter = { refMatches(it.name, q) }, autoLoad = q.isBlank(), filteredEmpty = tr("无匹配结果"),
                ) { b ->
                    val isDefault = b.name == r?.defaultBranch
                    Row(
                        // 长按显示完整分支名：名字过长时即使折成两行也可能被截断
                        Modifier.fillMaxWidth()
                            .combinedClickable(onClick = { nav.push(Screen.Files(owner, name, "", b.name)) }, onLongClick = { ctx.toast(b.name) })
                            .padding(start = 16.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Oc(R.drawable.oc_git_branch, g.fgMuted)
                        Spacer(Modifier.width(10.dp))
                        Text(b.name, color = g.fg, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (isDefault) { Spacer(Modifier.width(6.dp)); Pill(tr("默认"), g.accent) }
                        if (b.protected) {
                            Spacer(Modifier.width(6.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Oc(R.drawable.oc_shield_lock, g.attention, 12.dp)
                                Spacer(Modifier.width(2.dp))
                                Pill(tr("受保护"), g.attention)
                            }
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(b.commit.sha.take(7), fontSize = 12.sp, color = g.fgMuted, fontFamily = Mono,
                            modifier = Modifier.clickable { nav.push(Screen.CommitDetail(owner, name, b.commit.sha)) })
                        MoreMenu(buildList {
                            add(MenuAction(tr("浏览代码")) { nav.push(Screen.Files(owner, name, "", b.name)) })
                            add(MenuAction(tr("提交历史")) { nav.push(Screen.Commits(owner, name, b.name)) })
                            if (canPush) add(MenuAction(tr("从此分支新建分支")) { creatingFrom = b.name })
                            if (r != null && entry.sameAccount()) {
                                if (r.canSyncFork()) add(MenuAction(tr("同步上游")) { syncing = r to b.name })
                                if (r.canRenameBranch(b)) add(MenuAction(tr("重命名分支")) { renaming = r to b })
                            }
                            if (!isDefault && r != null) add(MenuAction(trf("与 {0} 比较", r.defaultBranch)) { nav.push(Screen.Compare(owner, name, r.defaultBranch, b.name)) })
                            if (!isDefault && r != null && canPush) add(MenuAction(tr("发起拉取请求")) { nav.push(Screen.NewPull(owner, name, b.name, r.defaultBranch, b.name)) })
                            add(MenuAction(tr("复制分支名")) { ctx.copy(b.name) })
                            if (canPush && !isDefault) add(MenuAction(tr("删除分支"), danger = true) { deleting = b })
                        }, g.fgMuted)
                    }
                }
            } else {
                com.mobilegh.ui.components.PagedList(
                    tags, empty = tr("没有标签"), itemFilter = { refMatches(it.name, q) }, autoLoad = q.isBlank(), filteredEmpty = tr("无匹配结果"),
                ) { t ->
                    Row(
                        Modifier.fillMaxWidth().clickable { nav.push(Screen.Files(owner, name, "", t.name)) }.padding(start = 16.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Oc(R.drawable.oc_tag, g.fgMuted)
                        Spacer(Modifier.width(10.dp))
                        Text(t.name, color = g.fg, fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(t.commit.sha.take(7), fontSize = 12.sp, color = g.fgMuted, fontFamily = Mono)
                        MoreMenu(buildList {
                            add(MenuAction(tr("浏览代码")) { nav.push(Screen.Files(owner, name, "", t.name)) })
                            if (canPush) add(MenuAction(tr("从此标签新建分支")) { creatingFrom = t.name })
                            add(MenuAction(tr("复制标签名")) { ctx.copy(t.name) })
                            if (canPush) add(MenuAction(tr("删除标签"), danger = true) { deleteTag = t.name })
                        }, g.fgMuted)
                    }
                }
            }
        }
    }
    if (createTag && canPush) NewBranchDialog(owner, name, r.defaultBranch, onDismiss = { createTag = false }, tag = true) {
        createTag = false
        q = ""
        ctx.toast(trf("已创建标签 {0}", it))
    }
    deleteTag?.takeIf { canPush }?.let { tag ->
        var busy by remember(tag) { mutableStateOf(false) }
        GhDialog(tr("删除标签"), { if (!busy) deleteTag = null }, confirm = tr("删除"), danger = true,
            confirmEnabled = !busy, onConfirm = {
                busy = true
                entry.act({ busy = false; ctx.toast(it) }) {
                    GitHub.deleteTag(owner, name, tag)
                    deleteTag = null
                    tags.update { it.removeAll { row -> row.name == tag } }
                    ctx.toast(trf("已删除标签 {0}", tag))
                }
            }) { Text(trf("删除 {0}/{1} 的标签「{2}」？", owner, name, tag), color = g.fg) }
    }
    creatingFrom?.let { from ->
        NewBranchDialog(owner, name, from, onDismiss = { creatingFrom = null }) { created ->
            creatingFrom = null
            tab = 0
            ctx.toast(trf("已创建分支 {0}", created))
        }
    }
    syncing?.let { (fork, target) ->
        ForkSyncDialog(owner, name, fork, target) { syncing = null }
    }
    renaming?.let { (snapshot, branch) ->
        RenameBranchDialog(owner, name, snapshot, branch, branches.items, onDismiss = { renaming = null }) { renamed ->
            renaming = null
            q = ""
            branches.update { rows ->
                val index = rows.indexOfFirst { it.name == branch.name }
                if (index >= 0) rows[index] = branch.copy(name = renamed)
            }
            if (snapshot.defaultBranch == branch.name) {
                repo.accept(snapshot.copy(defaultBranch = renamed), persist = false)
            }
            nav.stack.forEach { page ->
                val screen = page.screen as? Screen.Repo ?: return@forEach
                if (page.sameAccount() && screen.owner.equals(owner, true) && screen.name.equals(name, true)) {
                    (page.bag["ref"] as? RepoRefSelection)?.renamed(branch.name, renamed)
                }
            }
            ctx.toast(trf("已改名为 {0}。GitHub 可能要稍后才会显示新名称", renamed))
        }
    }
    deleting?.let { b ->
        DeleteBranchDialog(owner, name, b, onDismiss = { deleting = null }) {
            deleting = null
            branches.update { list -> list.removeAll { it.name == b.name } }
            ctx.toast(trf("已删除分支 {0}", b.name))
        }
    }
}

@Composable
internal fun NewBranchDialog(
    owner: String, name: String, initialSource: String, onDismiss: () -> Unit,
    tag: Boolean = false, issueNode: String? = null, onCreated: (String) -> Unit,
) {
    val g = Gh.c
    val entry = LocalEntry.current
    var branch by rememberSaveable { mutableStateOf("") }
    var source by rememberSaveable { mutableStateOf(initialSource) }
    var picking by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val nameOk = if (tag) com.mobilegh.data.validTagName(branch.trim()) else RepoWrite.validBranch(branch.trim())
    GhDialog(
        if (tag) tr("创建 Git 标签") else if (issueNode != null) tr("新建关联分支") else tr("新建分支"), onDismiss = { if (!busy) onDismiss() },
        confirm = if (busy) tr("创建中…") else tr("创建"), confirmEnabled = nameOk && source.isNotBlank() && !busy,
        onConfirm = {
            busy = true
            error = null
            entry.act({ busy = false; error = if (!tag && it.contains("already exists", true)) trf("分支 {0} 已存在", branch.trim()) else it }) {
                if (issueNode != null) {
                    GitHub.createLinkedBranch(owner, name, issueNode, branch.trim(), source.trim())
                } else {
                    val sha = GitHub.resolveSha(owner, name, source.trim())
                    if (tag) GitHub.createTag(owner, name, branch.trim(), sha)
                    else {
                        GitHub.createBranch(owner, name, branch.trim(), sha)
                        RepoWrite.changed(owner, name)
                    }
                }
                busy = false
                onCreated(branch.trim())
            }
        },
    ) {
        Column {
            GhField(branch, { branch = it }, if (tag) tr("标签名") else tr("分支名称"), enabled = !busy, placeholder = if (tag) "v1.0.0" else tr("例如 feature/login"))
            if (branch.isNotBlank() && !nameOk) Text(if (tag) tr("标签名无效") else tr("分支名称无效：不能包含空格、..、~ ^ : ? * [ 等字符"), fontSize = 12.sp, color = g.danger)
            Spacer(Modifier.height(8.dp))
            GhField(
                source, { source = it }, tr("来源（分支、标签或提交 SHA）"), enabled = !busy,
                trailing = { OcButton(R.drawable.oc_git_branch, { picking = true }, g.fgMuted, enabled = !busy) },
            )
            Text(if (tag) tr("新标签会指向所选版本的提交") else tr("新分支会从所选版本的提交开始"), Modifier.padding(top = 4.dp), fontSize = 12.sp, color = g.fgMuted)
            error?.let { com.mobilegh.ui.components.InlineError(it) }
        }
    }
    if (picking) BranchPicker(owner, name, source, onDismiss = { picking = false }) { source = it; picking = false }
}

@Composable
internal fun DeleteBranchDialog(owner: String, name: String, b: com.mobilegh.data.Branch, onDismiss: () -> Unit, onDeleted: () -> Unit) {
    val g = Gh.c
    val entry = LocalEntry.current
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // 删除分支会关闭以它为来源的 PR，要求输入分支名确认
    TypeToConfirmDialog(
        title = tr("删除分支"), expected = b.name, ignoreCase = false,
        hint = tr("输入下面的分支名以确认："), fieldLabel = tr("分支名称"), confirm = tr("删除"),
        busy = busy, onDismiss = onDismiss,
        onConfirm = {
            busy = true
            error = null
            entry.act({ busy = false; error = it }) {
                GitHub.deleteBranch(owner, name, b.name)
                RepoWrite.changed(owner, name)
                busy = false
                onDeleted()
            }
        },
    ) {
        Column {
            Text(trf("确定删除分支 {0} 吗？", b.name), fontSize = 14.sp, color = g.fg)
            Spacer(Modifier.height(6.dp))
            Text(
                if (b.commit.sha.isBlank()) tr("删除后，此分支独有的提交只能凭 SHA 找回。从此分支发起的拉取请求都会关闭。")
                else trf("最新提交为 {0}。删除后，此分支独有的提交只能凭 SHA 找回。从此分支发起的拉取请求都会关闭。", b.commit.sha.take(7)),
                fontSize = 13.sp, color = g.fgMuted,
            )
            if (b.protected) {
                Spacer(Modifier.height(6.dp))
                Text(tr("该分支受保护，GitHub 可能拒绝删除。"), fontSize = 13.sp, color = g.attention)
            }
            error?.let { com.mobilegh.ui.components.InlineError(it) }
        }
    }
}
