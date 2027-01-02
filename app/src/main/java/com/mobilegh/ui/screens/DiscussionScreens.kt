package com.mobilegh.ui.screens

import androidx.compose.foundation.border
import com.mobilegh.ui.components.Skeleton
import com.mobilegh.ui.components.verticalScrollWithBar
import com.mobilegh.ui.components.ScrollbarLazyColumn
import androidx.compose.foundation.background
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.TextFieldValue
import com.mobilegh.data.User
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.Navigator
import com.mobilegh.nav.guarded
import com.mobilegh.nav.write
import com.mobilegh.ui.components.addLinkActions
import com.mobilegh.ui.components.addNumberAction
import com.mobilegh.ui.components.MarkdownEditor
import com.mobilegh.ui.components.editorValue
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.SectionTitle
import com.mobilegh.ui.components.SectionActionChip
import com.mobilegh.ui.components.ChoicePicker
import com.mobilegh.ui.components.copy
import com.mobilegh.ui.components.toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.data.Discussion
import com.mobilegh.data.DiscussionAuthor
import com.mobilegh.data.DiscussionCategory
import com.mobilegh.data.GitHubEmoji
import com.mobilegh.data.DiscussionComment
import com.mobilegh.data.DiscussionPage
import com.mobilegh.data.DiscussionWindow
import com.mobilegh.data.Discussions
import com.mobilegh.data.DiscussionsClient
import com.mobilegh.data.Session
import com.mobilegh.data.BrowseCache
import com.mobilegh.data.BrowseSlot
import com.mobilegh.data.RepoWrite
import com.mobilegh.data.browseKey
import com.mobilegh.data.repoGroup
import com.mobilegh.data.DraftValue
import com.mobilegh.ui.components.rememberDraft
import com.mobilegh.ui.components.DraftBinding
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Screen
import com.mobilegh.nav.friendly
import com.mobilegh.nav.rememberBrowseLoader
import com.mobilegh.nav.retain
import com.mobilegh.ui.components.InlineError
import com.mobilegh.ui.components.Chips
import com.mobilegh.ui.components.Dropdown
import com.mobilegh.R
import com.mobilegh.ui.components.EmptyState
import com.mobilegh.ui.components.emptyItem
import com.mobilegh.ui.components.GhButton
import com.mobilegh.ui.components.GhDialog
import com.mobilegh.ui.components.GhField
import com.mobilegh.ui.components.HDivider
import com.mobilegh.ui.components.LoadBox
import com.mobilegh.ui.components.Loading
import com.mobilegh.ui.components.MenuAction
import com.mobilegh.ui.components.MoreMenu
import com.mobilegh.ui.components.TranslationMoreMenu
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.relTime
import com.mobilegh.ui.components.rememberCtx
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trc
import com.mobilegh.i18n.trf
import com.mobilegh.ui.components.CompactSearchField
import com.mobilegh.ui.components.Avatar
import com.mobilegh.ui.components.IconText
import com.mobilegh.ui.components.MetadataRow

/** One retained pager per connection; filter changes replace its window and cancel old requests. */
internal class DiscussionCursorPager<T>(
    private val scope: CoroutineScope,
    private val limit: Int,
    private val id: (T) -> String,
) {
    var items by mutableStateOf<List<T>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var refreshing by mutableStateOf(false)
        private set
    var loaded by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var hasMore by mutableStateOf(true)
        private set
    var limited by mutableStateOf(false)
        private set
    var totalCount by mutableIntStateOf(0)
        private set
    private var window = DiscussionWindow(limit, id)
    private var fetch: (suspend (String?) -> DiscussionPage<T>)? = null
    private var job: Job? = null
    private var generation = 0
    private enum class Trigger { Default, Pull, Retry }
    private var replaceOnRetry = false
    private val account = Session.generation
    private var cache: BrowseSlot<List<DiscussionPage<T>>>? = null
    private var pages = emptyList<DiscussionPage<T>>()
    private var initial: DiscussionPage<T>? = null
    private var moreRequested = false

    fun restart(
        source: suspend (String?) -> DiscussionPage<T>,
        seed: DiscussionPage<T>? = null,
        slot: BrowseSlot<List<DiscussionPage<T>>>? = null,
        expand: Boolean = false,
        refreshSeed: Boolean = false,
    ) {
        if (account != Session.generation) return
        if (slot != null && cache?.key == slot.key && initial == seed && (loaded || loading)) {
            if (refreshSeed && pages.size > 1) {
                stop()
                request(replace = true, first = seed)
            } else if (expand && pages.size <= 1) loadMore()
            return
        }
        if (slot != null && cache?.key == slot.key && seed != null && pages.size > 1) {
            stop()
            fetch = source
            initial = seed
            request(replace = true, first = seed)
            return
        }
        stop()
        fetch = source
        initial = seed
        cache = slot
        pages = emptyList()
        window = DiscussionWindow(limit, id)
        items = emptyList()
        loaded = false
        error = null
        limited = false
        hasMore = true
        totalCount = 0
        if (seed != null) publish(listOf(seed))
        if (slot == null) {
            if (seed == null || expand) loadMore()
            return
        }
        val version = generation
        val memory = slot.peek()
        fun restore(saved: com.mobilegh.data.BrowseValue<List<DiscussionPage<T>>>?) {
            if (version != generation || account != Session.generation) return
            loading = false
            job = null
            if (saved != null && saved.data.isNotEmpty() && (seed == null || saved.data.first() == seed)) {
                publish(saved.data)
                if (slot.stale(saved)) request(replace = true, first = seed)
                else if (moreRequested) loadMore()
            } else if (seed == null || expand || moreRequested) {
                loadMore()
            }
        }
        if (memory != null || !slot.mayHaveSnapshot()) restore(memory)
        else {
            loading = seed == null
            job = scope.launch { restore(slot.read()) }
        }
    }

    fun stop() {
        generation++
        job?.cancel()
        job = null
        moreRequested = false
        loading = false
        refreshing = false
    }

    fun loadMore() {
        if (loading || !hasMore) return
        moreRequested = job?.isActive == true
        if (!moreRequested) request(replace = false)
    }

    fun refresh(fromPull: Boolean = false) {
        if (fromPull && refreshing) return
        stop()
        request(replace = true, trigger = if (fromPull) Trigger.Pull else Trigger.Default)
    }

    fun refreshSilently() {
        if (!loaded || loading || refreshing || pages.isEmpty()) return
        stop()
        request(replace = true, trigger = Trigger.Default)
    }

    fun retry() {
        if (!loading && !refreshing) request(replaceOnRetry, trigger = Trigger.Retry)
    }

    private fun request(replace: Boolean, first: DiscussionPage<T>? = null, trigger: Trigger = Trigger.Default) {
        if (account != Session.generation) return
        val source = fetch ?: return
        val cursor = if (replace) null else window.endCursor
        val version = ++generation
        val slot = cache
        val revision = slot?.version()
        val silent = trigger == Trigger.Default && slot != null && replace && pages.isNotEmpty()
        val depth = if (replace) pages.size.coerceAtLeast(1) else 1
        replaceOnRetry = replace
        refreshing = trigger == Trigger.Pull
        loading = !silent && !refreshing
        error = null
        job = scope.launch {
            try {
                val result = withContext(Dispatchers.Default) {
                    val fetched = mutableListOf<DiscussionPage<T>>()
                    var after = cursor
                    for (index in 0 until depth) {
                        if (account != Session.generation) throw CancellationException("Account changed")
                        val page = if (index == 0 && first != null) first else source(after)
                        fetched += page
                        if (!page.hasNextPage || page.endCursor == null || page.endCursor == after) break
                        after = page.endCursor
                    }
                    fetched
                }
                if (version != generation || account != Session.generation || (loaded && revision != slot?.version())) return@launch
                publish(result, replace)
                if (revision != null) slot.save(pages, revision)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (version == generation && account == Session.generation && slot?.version() == revision) {
                    val removed = slot?.discardIfGone(e) == true
                    if (removed) {
                        publish(listOf(DiscussionPage(emptyList(), null, false, 0)))
                        replaceOnRetry = true
                    }
                    if (!silent || removed) error = e.friendly()
                }
            } finally {
                // An older cancelled request must never clear a newer request's loading state.
                if (version == generation) {
                    job = null
                    loading = false
                    refreshing = false
                    loaded = true
                    if (moreRequested && error == null) loadMore()
                }
            }
        }
    }

    private fun publish(result: List<DiscussionPage<T>>, replace: Boolean = true) {
        pages = if (replace) result else pages + result
        result.forEachIndexed { index, page -> window.accept(page, replace = replace && index == 0) }
        items = window.items
        hasMore = window.hasNextPage
        limited = window.limited
        totalCount = window.totalCount
        loaded = true
    }
}

@Composable
fun DiscussionsScreen(
    owner: String,
    name: String,
    canWrite: Boolean = Session.token != null && !Session.authExpired,
) {
    val nav = LocalNav.current
    val entry = LocalEntry.current
    val g = Gh.c
    val group = repoGroup(owner, name, RepoWrite.DISCUSSIONS)
    val repository = rememberBrowseLoader("discussions:repository", group) { Discussions.repository(owner, name) }
    var categoryId by rememberSaveable { mutableStateOf<String?>(null) }
    var answeredFilter by rememberSaveable { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var composing by rememberSaveable { mutableStateOf(false) }

    val categories = retain("discussions:categories") { current ->
        DiscussionCursorPager<DiscussionCategory>(current.scope, DiscussionsClient.MAX_CATEGORIES) { it.id }
    }
    val discussions = retain("discussions:list") { current ->
        DiscussionCursorPager<Discussion>(current.scope, DiscussionsClient.MAX_DISCUSSIONS) { it.id }
    }
    fun refreshAll(fromPull: Boolean = false) {
        repository.refresh(fromPull)
        categories.refresh(fromPull)
        discussions.refresh(fromPull)
    }
    com.mobilegh.nav.OnReturnSilentRefresh(
        key = "$owner/$name",
        minIntervalMs = 3_000L,
        canRefresh = { discussions.loaded && !discussions.loading && !discussions.refreshing },
    ) {
        discussions.refreshSilently()
    }
    val initialContentReady = repository.data?.enabled == false ||
        (repository.data != null && categories.loaded && discussions.loaded)
    Page("Discussions", subtitle = "$owner/$name", actions = {
        if (initialContentReady) MoreMenu(listOf(MenuAction(tr("刷新")) { refreshAll() }))
    }) { padding ->
        LoadBox(
            repository, Modifier.padding(padding).fillMaxSize(), { refreshAll(fromPull = true) },
            alsoRefreshing = categories.refreshing || discussions.refreshing,
            refreshError = repository.error ?: discussions.error ?: categories.error,
            skeleton = Skeleton.Issue,
        ) { repo ->
            LaunchedEffect(repo.enabled, categories) {
                if (repo.enabled) {
                    categories.restart({ cursor -> Discussions.categories(owner, name, cursor) },
                        slot = BrowseCache.slot<List<DiscussionPage<DiscussionCategory>>>(group, "categories"))
                }
            }
            LaunchedEffect(repo.enabled, categoryId, answeredFilter) {
                if (repo.enabled) {
                    val answered = when (answeredFilter) { 1 -> false; 2 -> true; else -> null }
                    val category = categoryId
                    discussions.restart({ cursor -> Discussions.list(owner, name, cursor, category, answered) },
                        slot = BrowseCache.slot<List<DiscussionPage<Discussion>>>(group, browseKey("list", category, answered)))
                }
            }
            if (!repo.enabled) {
                EmptyState(tr("此仓库未启用 Discussions"), R.drawable.oc_comment_discussion)
            } else if (!categories.loaded || !discussions.loaded) {
                // Categories and the first discussion page are part of the initial layout.
                // Do not draw the filter/action row first and then move it when those requests finish.
                Loading(Modifier.fillMaxSize(), Skeleton.Issue)
            } else {
                val allowed = repo.canWrite(canWrite && Session.token != null && !Session.authExpired)
                val loaded = discussions.items
                val shown = remember(loaded, query) { if (query.isBlank()) loaded else loaded.filter { it.matches(query) } }
                val listState = rememberLazyListState()
                ScrollbarLazyColumn(Modifier.fillMaxSize(), state = listState) {
                    item {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Dropdown(
                                    categories.items.find { it.id == categoryId }?.label ?: tr("全部分类"),
                                    listOf(tr("全部分类")) + categories.items.map { it.label },
                                    { index -> categoryId = categories.items.getOrNull(index - 1)?.id },
                                    Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(8.dp))
                                GhButton(tr("发起讨论"), enabled = allowed && categories.items.isNotEmpty()) { composing = true }
                            }
                            CursorFooter(categories, tr("加载更多分类"), tr("分类"))
                            CompactSearchField(query, { query = it }, tr("搜索已加载的讨论"), hint = tr("搜索标题、作者、分类或编号"))
                            if (!allowed) Text(if (repo.archived) tr("仓库已归档，只能查看讨论") else tr("你的账号只能查看讨论"), color = g.fgMuted, fontSize = 12.sp)
                        }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Chips(listOf(tr("全部"), tr("未解答"), tr("已解答")), answeredFilter, Modifier.weight(1f)) { answeredFilter = it }
                            if (discussions.loaded) {
                                val counter = when {
                                    query.isNotBlank() -> trf("匹配 {0}/{1}", shown.size, loaded.size)
                                    discussions.totalCount > loaded.size -> trf("已加载 {0}/{1}", loaded.size, discussions.totalCount)
                                    else -> trf("共 {0} 条", loaded.size)
                                }
                                Text(counter, Modifier.padding(end = 16.dp), fontSize = 12.sp, color = g.fgMuted)
                            }
                        }
                        HDivider(Modifier.padding(top = 12.dp))
                    }
                    items(shown, key = { it.id }) { discussion ->
                        DiscussionRow(discussion) {
                            nav.push(Screen.DiscussionDetail(owner, name, discussion.number))
                        }
                        HDivider()
                    }
                    if (shown.isEmpty() && discussions.loaded && discussions.error == null && !discussions.loading) {
                        if (query.isNotBlank()) emptyItem(listState, tr("已加载的讨论里没有匹配的结果"), R.drawable.oc_search, tr("清除搜索")) { query = "" }
                        else if (allowed && categories.items.isNotEmpty()) emptyItem(listState, tr("已加载的讨论里没有符合条件的内容"), R.drawable.oc_comment_discussion, tr("发起新讨论")) { composing = true }
                        else emptyItem(listState, tr("已加载的讨论里没有符合条件的内容"), R.drawable.oc_comment_discussion)
                    }
                    item { CursorFooter(discussions, tr("加载更多讨论"), tr("讨论"), Modifier.padding(12.dp)) }
                    item { Spacer(Modifier.height(24.dp)) }
                }
                if (composing) {
                    DiscussionComposeDialog(
                        draftKey = "new-discussion:${owner.lowercase()}/${name.lowercase()}",
                        title = tr("发起讨论"), categories = categories.items, initialCategory = categoryId,
                        enabled = allowed, onDismiss = { composing = false },
                        contextRepo = "$owner/$name",
                        onSubmit = { category, title, body ->
                            val created = entry.guarded {
                                Discussions.create(repo, category!!, title, body, allowed && Session.token != null && !Session.authExpired)
                            }
                            com.mobilegh.data.RepoWrite.changed(owner, name, com.mobilegh.data.RepoWrite.DISCUSSIONS)
                            composing = false
                            discussions.refresh()
                            nav.push(Screen.DiscussionDetail(owner, name, created.number))
                        },
                    )
                }
            }
        }
    }
}

/** 返回列表后能看到最新状态：刷新导航栈里同一仓库的讨论列表 */
private fun Navigator.refreshDiscussionList(owner: String, name: String) {
    stack.forEach { e ->
        if (e != top && e.screen == Screen.Discussions(owner, name)) {
            (e.bag["discussions:list"] as? DiscussionCursorPager<*>)?.refresh()
        }
    }
}

private fun DiscussionAuthor.asUser() = User(login = login, avatarUrl = avatarUrl.orEmpty())

@Composable
fun DiscussionDetailScreen(
    owner: String,
    name: String,
    number: Int,
    canWrite: Boolean = Session.token != null && !Session.authExpired,
) {
    val g = Gh.c
    val ctx = rememberCtx()
    val nav = LocalNav.current
    val entry = LocalEntry.current
    val group = repoGroup(owner, name, RepoWrite.DISCUSSIONS)
    val thread = rememberBrowseLoader("discussion:thread", group, "thread:$number") { Discussions.detail(owner, name, number) }
    val comments = retain("discussion:comments") { e ->
        DiscussionCursorPager<DiscussionComment>(e.scope, DiscussionsClient.MAX_COMMENTS) { it.id }
    }
    val replies = retain("discussion:replies") { e ->
        DiscussionCursorPager<DiscussionComment>(e.scope, DiscussionsClient.MAX_REPLIES) { it.id }
    }
    /** 已展开全部回复的顶层评论；其余评论只显示随正文返回的第一页回复 */
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    var composing by rememberSaveable { mutableStateOf(false) }
    var replyTo by remember { mutableStateOf<DiscussionComment?>(null) }
    /** 点赞的本地状态（subjectId → 点赞数, 是否已点赞），重新加载后清空 */
    val upvotes = remember { mutableStateMapOf<String, Pair<Int, Boolean>>() }
    val upvoting = remember { mutableStateMapOf<String, Boolean>() }
    var editingDiscussion by remember { mutableStateOf(false) }
    var editingComment by remember { mutableStateOf<DiscussionComment?>(null) }
    var deletingComment by remember { mutableStateOf<DiscussionComment?>(null) }
    var deletingDiscussion by remember { mutableStateOf(false) }
    var stateTarget by remember { mutableStateOf<Boolean?>(null) }
    var busy by remember { mutableStateOf(false) }
    val t = thread.data
    val canChangeState = t != null && t.repository.canWrite(canWrite && Session.token != null && !Session.authExpired) &&
        (if (t.discussion.closed) t.discussion.viewerCanReopen else t.discussion.viewerCanClose)
    val seenThread = retain("discussion:seen") { intArrayOf(thread.successVersion) }
    var repliesFor by remember(replies) { mutableStateOf<String?>(null) }
    LaunchedEffect(t?.comments, thread.successVersion) {
        val first = t?.comments ?: return@LaunchedEffect
        val refreshed = seenThread[0] != thread.successVersion
        seenThread[0] = thread.successVersion
        comments.restart({ cursor -> Discussions.comments(owner, name, number, cursor) }, first,
            BrowseCache.slot<List<DiscussionPage<DiscussionComment>>>(group, "comments:$number"), refreshSeed = refreshed)
        if (refreshed) upvotes.keys.toList().filterNot { upvoting[it] == true }.forEach { upvotes.remove(it) }
    }
    val warmed = remember(comments, thread.successVersion) { intArrayOf(0) }
    val tokenChecked = retain("discussion:token") { intArrayOf(-1) }
    LaunchedEffect(t, comments.items.size, thread.successVersion) {
        val current = t ?: return@LaunchedEffect
        val isPublic = com.mobilegh.data.Net.isConfirmedPublic(owner, name)
        if (isPublic) {
            withContext(Dispatchers.Default) {
                com.mobilegh.data.ImageFetch.rememberPublicAttachments(current.discussion.bodyHtml)
                comments.items.forEach { com.mobilegh.data.ImageFetch.rememberPublicAttachments(it.bodyHtml) }
            }
        }
        if (tokenChecked[0] == thread.successVersion || thread.loading || thread.silentRefreshing) return@LaunchedEffect
        val version = thread.successVersion
        val bodyHtml = current.discussion.bodyHtml
        val commentHtmls = comments.items.map { it.bodyHtml }
        val expired = withContext(Dispatchers.Default) {
            (!bodyHtml.isNullOrBlank() && com.mobilegh.data.MediaProxy.hasExpiredToken(bodyHtml)) ||
                commentHtmls.any { !it.isNullOrBlank() && com.mobilegh.data.MediaProxy.hasExpiredToken(it) }
        }
        tokenChecked[0] = version
        if (expired && thread.successVersion == version && !thread.silentRefreshing) thread.refreshSilently()
    }
    val prewarmWidth = remember(ctx) {
        val dm = ctx.resources.displayMetrics
        com.mobilegh.ui.components.Images.readmePrewarmWidth(dm.widthPixels, dm.density)
    }
    LaunchedEffect(t?.discussion?.bodyHtml, t?.discussion?.url, thread.successVersion, prewarmWidth) {
        val disc = t?.discussion ?: return@LaunchedEffect
        val bodyHtml = disc.bodyHtml?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        if (com.mobilegh.data.Net.isConfirmedPublic(owner, name)) {
            com.mobilegh.data.ImageFetch.rememberPublicAttachments(bodyHtml)
        }
        com.mobilegh.ui.components.HtmlParser.prewarm(
            listOf(bodyHtml),
            disc.url.ifBlank { "https://github.com/$owner/$name/discussions/$number" },
            imageBudget = 12,
            decodeImages = true,
            skipQuotes = true,
            imageMaxDim = prewarmWidth,
        )
    }
    LaunchedEffect(comments.items.size, thread.successVersion, prewarmWidth) {
        val rows = comments.items
        val start = warmed[0].coerceAtMost(rows.size)
        warmed[0] = rows.size
        val visibleRows = (start until minOf(rows.size, start + 20))
            .map { rows[it] }
            .filterNot { it.isMinimized }
        if (visibleRows.isEmpty()) return@LaunchedEffect
        val isPublic = com.mobilegh.data.Net.isConfirmedPublic(owner, name)
        val imageUrls = withContext(Dispatchers.Default) {
            val urls = LinkedHashSet<String>()
            // Resolve relative URLs with the same base as TimelineCard.
            for (row in visibleRows) {
                if (isPublic) com.mobilegh.data.ImageFetch.rememberPublicAttachments(row.bodyHtml)
                val parsed = com.mobilegh.ui.components.HtmlParser.parseCached(row.bodyHtml, row.url)
                if (urls.size < 8) {
                    com.mobilegh.ui.components.HtmlParser.extractImageUrls(
                        parsed.blocks,
                        limit = 8 - urls.size,
                        skipQuotes = true,
                    ).filter {
                        !(com.mobilegh.data.MediaProxy.hasExpiredToken(it) &&
                            !com.mobilegh.data.ImageFetch.hasPublicAttachmentFallback(it))
                    }.forEach { urls.add(it) }
                }
            }
            urls.toList()
        }
        for (imgUrl in imageUrls) {
            launch(Dispatchers.IO) { com.mobilegh.ui.components.Images.prepareReadmeImage(imgUrl, prewarmWidth) }
        }
    }
    LaunchedEffect(expanded, comments.items) {
        val comment = comments.items.firstOrNull { it.id == expanded } ?: return@LaunchedEffect
        replies.restart({ cursor -> Discussions.replies(comment.id, cursor) }, comment.replies,
            BrowseCache.slot<List<DiscussionPage<DiscussionComment>>>(group, "replies:${comment.id}"), expand = true)
        repliesFor = comment.id
    }
    val url = t?.discussion?.url ?: "https://github.com/$owner/$name/discussions/$number"

    fun reload(fromPull: Boolean = false) {
        thread.refresh(fromPull)
        if (expanded != null) replies.refresh(fromPull)
    }
    com.mobilegh.nav.OnReturnSilentRefresh(
        key = "discussion-detail:$owner/$name:$number",
        minIntervalMs = 4_000L,
        canRefresh = { !thread.loading && !thread.silentRefreshing && thread.data != null },
    ) {
        thread.refreshSilently()
    }

    fun afterWrite() {
        BrowseCache.expire(group, RepoWrite.DISCUSSIONS)
        com.mobilegh.data.RepoChanges.bump(RepoWrite.ANY, RepoWrite.ANY, RepoWrite.DISCUSSIONS)
        reload()
        nav.refreshDiscussionList(owner, name)
    }

    fun toggleUpvote(id: String, count: Int, on: Boolean) {
        if (upvoting[id] == true) return
        val target = !on
        upvotes[id] = (count + if (target) 1 else -1).coerceAtLeast(0) to target
        upvoting[id] = true
        entry.write<Pair<Int, Boolean>>({ upvotes[id] = count to on; upvoting.remove(id); ctx.toast(it) }, { confirmed ->
            upvotes[id] = confirmed
            upvoting.remove(id)
            afterWrite()
        }) { Discussions.upvote(id, target) }
    }

    fun markAnswer(comment: DiscussionComment, on: Boolean) {
        if (busy) return
        busy = true
        entry.write<Boolean>({ busy = false; ctx.toast(it) }, {
            busy = false
            ctx.toast(if (on) tr("已采纳为答案") else tr("已取消采纳"))
            afterWrite()
        }) { Discussions.markAnswer(comment.id, on) }
    }

    Page(trf("讨论 #{0}", number), subtitle = "$owner/$name", translationInMenu = t != null,
        showTranslateButton = t != null, actions = {
        if (t != null) TranslationMoreMenu(buildList {
            val d = t.discussion
            val savedId = "discussion:$owner/$name#$number"
            val isSaved = com.mobilegh.data.SavedItems.isSaved(savedId)
            add(MenuAction(if (isSaved) tr("移出稍后阅读") else tr("保存到稍后阅读")) {
                com.mobilegh.data.SavedItems.toggle(
                    com.mobilegh.data.SavedItem(
                        id = savedId,
                        kind = com.mobilegh.data.SavedKind.Discussion,
                        owner = owner,
                        name = name,
                        number = number,
                        title = d.title,
                    )
                )
                ctx.toast(if (isSaved) tr("已移出稍后阅读") else tr("已保存到稍后阅读"))
            })
            if (d.viewerCanUpdate) add(MenuAction(tr("编辑讨论")) { editingDiscussion = true })
            if (canChangeState) add(MenuAction(if (d.closed) tr("重新开启讨论") else tr("关闭讨论"),
                enabled = !busy) { stateTarget = !d.closed })
            add(MenuAction(tr("刷新")) { reload() })
            addNumberAction(ctx, number)
            addLinkActions(ctx, url)
            if (d.viewerCanDelete) add(MenuAction(tr("删除讨论"), danger = true) { deletingDiscussion = true })
        })
    }) { padding ->
        LoadBox(
            thread, Modifier.padding(padding).fillMaxSize(), { reload(fromPull = true) },
            alsoRefreshing = replies.refreshing,
            refreshError = thread.error ?: replies.error?.takeIf { expanded != null },
            skeleton = Skeleton.Thread,
        ) { data ->
            val discussion = data.discussion
            val allowed = discussion.canReply(data.repository, canWrite && Session.token != null && !Session.authExpired)
            val answerable = discussion.category.isAnswerable
            fun compose(comment: DiscussionComment? = null) {
                replyTo = comment
                composing = true
            }

            @Composable
            fun Upvote(id: String, count: Int, on: Boolean, can: Boolean) {
                val (shownCount, shownOn) = upvotes[id] ?: (count to on)
                UpvotePill(shownCount, shownOn, enabled = can && upvoting[id] != true) { toggleUpvote(id, shownCount, shownOn) }
            }

            fun menuFor(comment: DiscussionComment, topLevel: Boolean): List<MenuAction> = buildList {
                if (topLevel && allowed) add(MenuAction(tr("回复")) { compose(comment) })
                if (topLevel && answerable && !comment.isAnswer && comment.viewerCanMarkAsAnswer) {
                    add(MenuAction(tr("采纳为答案")) { markAnswer(comment, true) })
                }
                if (comment.isAnswer && comment.viewerCanUnmarkAsAnswer) add(MenuAction(tr("取消采纳答案")) { markAnswer(comment, false) })
                if (comment.viewerCanUpdate && comment.body != null) add(MenuAction(tr("编辑")) { editingComment = comment })
                add(MenuAction(tr("复制链接")) { ctx.copy(comment.url) })
                if (comment.viewerCanDelete) add(MenuAction(tr("删除"), danger = true) { deletingComment = comment })
            }

            val listState = androidx.compose.foundation.lazy.rememberLazyListState()
            val uiScope = androidx.compose.runtime.rememberCoroutineScope()
            var highlightedId by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(highlightedId) {
                if (highlightedId != null) {
                    kotlinx.coroutines.delay(1600)
                    highlightedId = null
                }
            }
            // 阅读讨论详情时，立即同步将关联的未读通知标记为已读。
            val latestDiscussionViewedAt = remember(discussion.updatedAt, comments.items.size, replies.items.size) {
                var stamp = discussion.updatedAt ?: discussion.createdAt
                comments.items.forEach { c ->
                    stamp = com.mobilegh.data.latestNotificationTimestamp(stamp, c.createdAt)
                    c.replies?.items?.forEach { r ->
                        stamp = com.mobilegh.data.latestNotificationTimestamp(stamp, r.createdAt)
                    }
                }
                replies.items.forEach { r ->
                    stamp = com.mobilegh.data.latestNotificationTimestamp(stamp, r.createdAt)
                }
                stamp
            }
            LaunchedEffect(owner, name, number, latestDiscussionViewedAt, entry.login) {
                val login = entry.login?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
                val keys = setOf(com.mobilegh.data.threadKeyForWebUrl(owner, name, "discussions", number))
                val unreadThreads = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    com.mobilegh.data.NotificationStore.markViewedThreadsRead(login, keys, latestDiscussionViewedAt)
                }
                if (unreadThreads.isNotEmpty()) {
                    com.mobilegh.ui.Badges.unread = (com.mobilegh.ui.Badges.unread - unreadThreads.size).coerceAtLeast(0)
                    unreadThreads.forEach { n ->
                        com.mobilegh.service.GitHubNotificationDelivery.cancel(ctx, n.id)
                        entry.scope.launch {
                            runCatching {
                                com.mobilegh.data.OfficialNotifications.markRead(n.id, com.mobilegh.data.notificationThreadKey(n))
                            }
                        }
                    }
                }
            }
            val discussionCandidates = buildList {
                add(
                    QuotedSourceCandidate(
                        key = "body",
                        listIndex = 1,
                        author = discussion.author?.login,
                        rawText = discussion.body,
                        html = discussion.bodyHtml,
                        isBody = true,
                    ),
                )
                val commentAnchorRegex = Regex("""#discussioncomment-(\d+)""")
                var nextIdx = 2
                if (data.answer != null) {
                    nextIdx += 2 // answer-title + answer card
                }
                nextIdx += 1 // comments-title
                comments.items.forEach { item ->
                    val cid = commentAnchorRegex.find(item.url)?.groupValues?.get(1)?.toLongOrNull()
                    add(
                        QuotedSourceCandidate(
                            key = item.id,
                            listIndex = nextIdx++,
                            author = item.author?.login,
                            rawText = item.body,
                            html = item.bodyHtml,
                            commentId = cid,
                        ),
                    )
                    val full = expanded == item.id && repliesFor == item.id
                    val shown = if (full) replies.items else item.replies?.items.orEmpty()
                    shown.forEach { reply ->
                        val rid = commentAnchorRegex.find(reply.url)?.groupValues?.get(1)?.toLongOrNull()
                        add(
                            QuotedSourceCandidate(
                                key = reply.id,
                                listIndex = nextIdx++,
                                author = reply.author?.login,
                                rawText = reply.body,
                                html = reply.bodyHtml,
                                commentId = rid,
                            ),
                        )
                    }
                    val more = if (full) replies.hasMore else item.replies?.hasNextPage ?: (item.replyCount > 0)
                    if (full || more) nextIdx += 1
                }
            }
            @Composable
            fun Comment(comment: DiscussionComment, topLevel: Boolean, modifier: Modifier = Modifier) {
                val answer = comment.isAnswer
                val currentIdx = discussionCandidates.firstOrNull { it.key == comment.id }?.listIndex ?: Int.MAX_VALUE
                val prior = remember(discussionCandidates, currentIdx) {
                    discussionCandidates.filter { it.listIndex < currentIdx }
                }
                val jumpResolver = remember(prior, number) {
                    { quote: com.mobilegh.ui.components.QuoteInfo ->
                        resolveThreadQuoteTarget(quote, prior, number)?.let { target ->
                            {
                                highlightedId = target.key
                                uiScope.launch { listState.animateScrollToItem(target.listIndex) }
                                Unit
                            }
                        }
                    }
                }
                TimelineCard(
                    comment.author?.asUser(), comment.createdAt,
                    when {
                        answer -> tr("已采纳答案")
                        comment.author != null && comment.author.login == discussion.author?.login -> tr("作者")
                        else -> null
                    },
                    if (comment.isMinimized) null else comment.bodyHtml, comment.url,
                    menu = menuFor(comment, topLevel),
                    modifier = modifier,
                    borderColor = if (answer) g.success else g.border,
                    badgeColor = if (answer) g.success else g.fgMuted,
                    emptyText = if (comment.isMinimized) tr("此评论已被折叠") else tr("没有提供内容。"),
                    compactQuotes = true,
                    resolveQuoteJump = jumpResolver,
                    highlighted = highlightedId == comment.id,
                ) {
                    Upvote(comment.id, comment.upvoteCount, comment.viewerHasUpvoted, comment.viewerCanUpvote)
                }
            }

            ScrollbarLazyColumn(Modifier.fillMaxSize(), state = listState) {
                item(key = "header") {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        com.mobilegh.ui.components.SelectionContainer {
                            com.mobilegh.ui.components.TranslatableText(
                                remember(discussion.title) { com.mobilegh.ui.components.limitCombiningMarks(discussion.title) },
                                fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = g.fg,
                            )
                        }
                        DiscussionStats(discussion, detail = true)
                    }
                }
                item(key = "body") {
                    // HTML comes only from GitHub's bodyHTML, never from raw Markdown or errors.
                    TimelineCard(
                        discussion.author?.asUser(), discussion.createdAt, null, discussion.bodyHtml, discussion.url,
                        compactQuotes = true,
                        highlighted = highlightedId == "body",
                        menu = buildList {
                            if (allowed) add(MenuAction(tr("回复讨论")) { compose() })
                            if (discussion.viewerCanUpdate) add(MenuAction(tr("编辑")) { editingDiscussion = true })
                            add(MenuAction(tr("复制链接")) { ctx.copy(url) })
                            if (discussion.viewerCanDelete) add(MenuAction(tr("删除讨论"), danger = true) { deletingDiscussion = true })
                        },
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Upvote(discussion.id, discussion.upvoteCount, discussion.viewerHasUpvoted, discussion.viewerCanUpvote)
                            if (allowed) ActionPill(R.drawable.oc_comment, tr("回复")) { compose() }
                        }
                    }
                    if (!allowed) Text(when {
                        data.repository.archived -> tr("仓库已归档，只能查看讨论")
                        discussion.locked -> tr("讨论已锁定")
                        discussion.closed -> tr("讨论已关闭")
                        else -> tr("你的账号只能查看讨论")
                    }, Modifier.padding(horizontal = 16.dp, vertical = 4.dp), color = g.fgMuted, fontSize = 12.sp)
                }
                val answer = data.answer
                if (answer != null) {
                    item(key = "answer-title") {
                        Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Oc(R.drawable.oc_check_circle_fill, g.success, 16.dp)
                            Spacer(Modifier.width(6.dp))
                            Text(trf("{0} 的回答已被采纳", answer.author?.login ?: "ghost"), color = g.success, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    item(key = "answer:${answer.id}") { Comment(answer, topLevel = false) }
                }
                item(key = "comments-title") {
                    SectionTitle(trf("评论 {0}", comments.totalCount.takeIf { it > 0 } ?: discussion.commentCount))
                }
                comments.items.forEach { comment ->
                    item(key = comment.id, contentType = "comment") { Comment(comment, topLevel = true) }
                    val full = expanded == comment.id && repliesFor == comment.id
                    val shown = if (full) replies.items else comment.replies?.items.orEmpty()
                    items(shown, contentType = { "reply" }, key = { "reply:${comment.id}:${it.id}" }) { reply ->
                        Comment(reply, topLevel = false, modifier = Modifier.padding(start = 24.dp))
                    }
                    val more = if (full) replies.hasMore else comment.replies?.hasNextPage ?: (comment.replyCount > 0)
                    if (full || more) item(key = "replies-more:${comment.id}") {
                        Row(Modifier.fillMaxWidth().padding(start = 40.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            when {
                                full && replies.loading -> Loading(Modifier.fillMaxWidth().height(40.dp))
                                full && replies.error != null -> InlineError(replies.error!!) { replies.retry() }
                                full && replies.limited -> Text(tr("已达到回复加载上限。其余回复请到 GitHub 查看。"), color = g.fgMuted, fontSize = 12.sp)
                                more -> SectionActionChip(trf("查看更多回复（共 {0} 条）", comment.replyCount)) {
                                    if (full) replies.loadMore()
                                    else {
                                        expanded = comment.id
                                    }
                                }
                                else -> SectionActionChip(tr("收起回复")) {
                                    replies.stop()
                                    expanded = null
                                }
                            }
                        }
                    }
                }
                if (comments.loaded && comments.items.isEmpty() && comments.error == null) {
                    item(key = "empty") {
                        Text(
                            if (allowed) tr("还没有评论，点按上方「回复」参与讨论") else tr("还没有评论"),
                            Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = g.fgMuted, fontSize = 13.sp,
                        )
                    }
                }
                item(key = "footer") { CursorFooter(comments, tr("加载更多评论"), trc("评论", "noun"), Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) }
                item { Spacer(Modifier.height(24.dp)) }
            }
            if (composing) {
                DiscussionComposeDialog(
                    draftKey = "discussion:${owner.lowercase()}/${name.lowercase()}:$number:${replyTo?.id ?: "root"}",
                    title = replyTo?.author?.login?.let { trf("回复 @{0}", it) } ?: tr("回复讨论"),
                    enabled = allowed, contextRepo = "$owner/$name", onDismiss = { composing = false },
                    onSubmit = { _, _, body ->
                        entry.guarded {
                            Discussions.reply(data.repository, discussion, body, allowed && Session.token != null && !Session.authExpired, replyTo?.id)
                        }
                        composing = false
                        afterWrite()
                    },
                )
            }
        }
    }

    val d = t?.discussion
    stateTarget?.let { closing ->
        if (canChangeState && d != null && closing != d.closed) {
            var selected by rememberSaveable { mutableIntStateOf(0) }
            val title = if (closing) tr("关闭讨论") else tr("重新开启讨论")
            GhDialog(title, { if (!busy) stateTarget = null }, confirm = title, confirmEnabled = !busy, dismissEnabled = !busy, onConfirm = {
                val reason = if (closing) DiscussionsClient.CloseReason.entries[selected] else null
                busy = true
                entry.write<Unit>({ busy = false; ctx.toast(it) }, {
                    busy = false
                    stateTarget = null
                    afterWrite()
                }) { Discussions.setClosed(d.id, reason) }
            }) {
                if (closing) ChoicePicker(tr("关闭原因"), listOf(tr("已解决"), tr("重复讨论"), tr("已过时")), selected) { selected = it }
                else Text(d.title, color = g.fg)
            }
        }
    }
    if (editingDiscussion && d != null) {
        EditDialog(tr("编辑讨论"), d.title, d.body.orEmpty(), "$owner/$name", onDismiss = { editingDiscussion = false }, busy = busy) { title, body ->
            busy = true
            entry.write<Unit>({ busy = false; ctx.toast(it) }, {
                busy = false
                editingDiscussion = false
                ctx.toast(tr("已保存"))
                afterWrite()
            }) { Discussions.update(d.id, title, body) }
        }
    }
    editingComment?.let { c ->
        EditDialog(tr("编辑评论"), null, c.body.orEmpty(), "$owner/$name", onDismiss = { editingComment = null }, busy = busy) { _, body ->
            busy = true
            entry.write<Unit>({ busy = false; ctx.toast(it) }, {
                busy = false
                editingComment = null
                ctx.toast(tr("已保存"))
                afterWrite()
            }) { Discussions.updateComment(c.id, body) }
        }
    }
    deletingComment?.let { c ->
        GhDialog(
            tr("删除评论"), { if (!busy) deletingComment = null }, confirm = if (busy) tr("删除中…") else tr("删除"), danger = true, confirmEnabled = !busy,
            onConfirm = {
                busy = true
                entry.write<Unit>({ busy = false; deletingComment = null; ctx.toast(it) }, {
                    busy = false
                    deletingComment = null
                    ctx.toast(tr("已删除"))
                    afterWrite()
                }) { Discussions.deleteComment(c.id) }
            },
        ) { Text(if (c.replyCount > 0) trf("评论及其 {0} 条回复将被删除，无法恢复。", c.replyCount) else tr("删除后无法恢复。"), color = g.fg) }
    }
    if (deletingDiscussion && d != null) {
        GhDialog(
            tr("删除讨论"), { if (!busy) deletingDiscussion = false }, confirm = if (busy) tr("删除中…") else tr("删除"), danger = true, confirmEnabled = !busy,
            onConfirm = {
                busy = true
                entry.write<Unit>({ busy = false; deletingDiscussion = false; ctx.toast(it) }, {
                    busy = false
                    deletingDiscussion = false
                    ctx.toast(tr("讨论已删除"))
                    nav.refreshDiscussionList(owner, name)
                    nav.pop()
                }) {
                    Discussions.delete(d.id)
                    com.mobilegh.data.RepoWrite.changed(owner, name, com.mobilegh.data.RepoWrite.DISCUSSIONS)
                    BrowseCache.invalidate(group)
                }
            },
        ) { Text(trf("「{0}」及其全部评论将被永久删除，无法恢复。", d.title), color = g.fg) }
    }
}

/** 紧凑的胶囊开关：向上箭头 + 点赞数；已点赞时为强调色 */
@Composable
private fun UpvotePill(count: Int, on: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val g = Gh.c
    val shape = RoundedCornerShape(50)
    val tint = if (on) g.accent else g.fgMuted
    Row(
        Modifier.clip(shape)
            .background(if (on) g.accentSubtle else g.canvas, shape)
            .border(1.dp, if (on) g.accent.copy(alpha = 0.6f) else g.border, shape)
            .clickable(enabled, role = androidx.compose.ui.semantics.Role.Switch, onClickLabel = if (on) tr("取消点赞") else tr("点赞"), onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Oc(R.drawable.oc_arrow_up, tint, 14.dp)
        Spacer(Modifier.width(4.dp))
        Text(count.toString(), fontSize = 12.sp, color = tint, fontWeight = FontWeight.Medium)
    }
}

/** 与点赞胶囊同尺寸的次要操作 */
@Composable
private fun ActionPill(icon: Int, text: String, onClick: () -> Unit) {
    val g = Gh.c
    val shape = RoundedCornerShape(50)
    Row(
        Modifier.clip(shape).background(g.canvas, shape).border(1.dp, g.border, shape)
            .clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Oc(icon, g.fgMuted, 14.dp)
        Spacer(Modifier.width(4.dp))
        Text(text, fontSize = 12.sp, color = g.fgMuted, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun <T> CursorFooter(pager: DiscussionCursorPager<T>, more: String, noun: String, modifier: Modifier = Modifier) {
    val g = Gh.c
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when {
            pager.loading -> Loading(Modifier.fillMaxWidth().height(48.dp))
            pager.error != null -> InlineError(pager.error!!) { pager.retry() }
            pager.limited -> Text(trf("本页已达到{0}的加载上限。刷新可从头加载，或到 GitHub 查看更多。", noun), color = g.fgMuted, fontSize = 12.sp)
            pager.hasMore -> GhButton(more) { pager.loadMore() }
        }
    }
}

@Composable
private fun DiscussionComposeDialog(
    draftKey: String,
    title: String,
    enabled: Boolean,
    onDismiss: () -> Unit,
    contextRepo: String? = null,
    categories: List<DiscussionCategory>? = null,
    initialCategory: String? = null,
    onSubmit: suspend (categoryId: String?, title: String, body: String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val draft = rememberDraft(draftKey)
    var category by rememberSaveable(draftKey) { mutableStateOf(draft.initial.category?.takeIf { id -> categories?.any { it.id == id } == true } ?: initialCategory ?: categories?.firstOrNull()?.id) }
    var subject by rememberSaveable(draftKey) { mutableStateOf(draft.initial.title) }
    var body by rememberSaveable(draftKey, stateSaver = TextFieldValue.Saver) { mutableStateOf(editorValue(draft.initial.body)) }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val valid = enabled && !sending && body.text.isNotBlank() &&
        (categories == null || (subject.isNotBlank() && categories.any { it.id == category }))
    GhDialog(
        title, onDismiss = { if (!sending) onDismiss() }, confirm = if (sending) tr("发表中…") else tr("发表"),
        confirmEnabled = valid, onConfirm = {
            if (valid) {
                sending = true
                error = null
                val selected = category
                val submittedTitle = subject
                val submittedBody = body.text
                scope.launch {
                    try {
                        val submitted = DraftValue(submittedTitle, submittedBody, selected)
                        draft.update(submitted)
                        onSubmit(selected, submittedTitle, submittedBody)
                        draft.submitted(submitted)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        error = e.friendly()
                    } finally {
                        sending = false
                    }
                }
            }
        },
    ) {
        Column(Modifier.heightIn(max = 480.dp).verticalScrollWithBar(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (categories != null) {
                Dropdown(categories.find { it.id == category }?.label ?: tr("选择分类"), categories.map { it.label }, {
                    if (!sending) category = categories[it].id
                })
                categories.find { it.id == category }?.let { c ->
                    if (c.isAnswerable) Text(tr("这是问答分类，你可以把回复采纳为答案。"), color = Gh.c.fgMuted, fontSize = 12.sp)
                }
                GhField(subject, { if (!sending) subject = it }, tr("标题"), allowEmoji = true)
            }
            MarkdownEditor(
                body, { if (!sending) body = it },
                placeholder = if (categories != null) tr("正文（支持 Markdown）") else tr("回复内容（支持 Markdown）"),
                contextRepo = contextRepo, minLines = 6,
            )
            DraftBinding(draft, DraftValue(subject, body.text, category))
            if (!enabled) Text(tr("暂时无法发表，请检查账号权限或刷新讨论。"), color = Gh.c.fgMuted, fontSize = 12.sp)
            error?.let { Text(it, color = Gh.c.danger, fontSize = 13.sp) }
        }
    }
}

@Composable
private fun DiscussionRow(discussion: Discussion, onClick: () -> Unit) {
    val g = Gh.c
    Column(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        com.mobilegh.ui.components.TranslatableText(discussion.title, color = g.fg, fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis)
        DiscussionStats(discussion, detail = false)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                val author = discussion.author
                if (!author?.avatarUrl.isNullOrBlank()) {
                    Avatar(author.avatarUrl, 18.dp)
                    Spacer(Modifier.width(6.dp))
                }
                Text(author?.login ?: "ghost", Modifier.weight(1f, fill = false), fontSize = 12.sp, color = g.fgMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(relTime(discussion.updatedAt), Modifier.padding(start = 10.dp), fontSize = 12.sp, color = g.fgMuted)
            }
            DiscussionCounts(discussion)
        }
    }
}

private val DiscussionCategory.label: String
    get() {
        val icon = GitHubEmoji.decode(emoji)
        return if (icon.isBlank() || icon.startsWith(':') || name.startsWith(icon)) name else "$icon $name"
    }

@Composable
private fun DiscussionStats(discussion: Discussion, detail: Boolean) {
    val g = Gh.c
    MetadataRow {
        if (!detail) Text("#${discussion.number}")
        Text(discussion.category.label, Modifier.background(g.neutralMuted, RoundedCornerShape(6.dp)).padding(horizontal = 7.dp, vertical = 2.dp),
            fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (discussion.answered) IconText(R.drawable.oc_check_circle, tr("已解答"), g.success)
        if (detail) DiscussionCounts(discussion) else {
            if (discussion.closed) Text(tr("已关闭"))
            if (discussion.locked) IconText(R.drawable.oc_lock, tr("已锁定"))
        }
    }
}

@Composable
private fun DiscussionCounts(discussion: Discussion) {
    IconText(R.drawable.oc_comment, discussion.commentCount.toString())
    IconText(R.drawable.oc_arrow_up, discussion.upvoteCount.toString())
}
