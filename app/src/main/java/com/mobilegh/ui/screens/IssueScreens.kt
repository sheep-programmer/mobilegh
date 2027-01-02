package com.mobilegh.ui.screens

import androidx.activity.compose.BackHandler
import com.mobilegh.ui.components.Skeleton
import com.mobilegh.ui.components.InlineError
import com.mobilegh.ui.components.Loading
import com.mobilegh.ui.components.verticalScrollWithBar
import com.mobilegh.ui.components.ScrollbarLazyColumn
import com.mobilegh.data.ContentEdits
import com.mobilegh.data.WebSessionMissing
import com.mobilegh.ui.components.GitHubWebLogin
import com.mobilegh.ui.components.attachmentMarkdown
import com.mobilegh.ui.components.insertAtCursor
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import com.mobilegh.ui.components.HtmlParser
import androidx.compose.foundation.layout.Box
import com.mobilegh.ui.components.SelectionContainer
import androidx.compose.ui.draw.clipToBounds
import com.mobilegh.data.commentWarmupWindow
import com.mobilegh.data.shouldSeekComment
import com.mobilegh.nav.Loader
import com.mobilegh.nav.Pager
import com.mobilegh.ui.components.SectionActionChip
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import androidx.compose.ui.text.input.TextFieldValue
import com.mobilegh.data.CommentAttachments
import com.mobilegh.data.RepoGovernance
import com.mobilegh.data.mergeMethods
import com.mobilegh.data.Api
import com.mobilegh.data.Checks
import com.mobilegh.data.Comment
import com.mobilegh.data.CommentWrites
import com.mobilegh.data.IssueLocalChanges
import com.mobilegh.data.PullReviewer
import com.mobilegh.nav.PagerPage
import com.mobilegh.data.IssueTimelineEntry
import com.mobilegh.data.mergeIssueTimeline
import com.mobilegh.data.toggleTasklistCheckbox
import com.mobilegh.data.MergeQueues
import com.mobilegh.data.CopilotAssign
import com.mobilegh.data.Session
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import com.mobilegh.ui.components.MarkdownEditor
import com.mobilegh.ui.components.editorValue
import com.mobilegh.data.GitHub
import com.mobilegh.data.DraftController
import com.mobilegh.data.DraftValue
import com.mobilegh.data.Drafts
import com.mobilegh.nav.refreshRetained
import com.mobilegh.ui.components.rememberDraft
import com.mobilegh.ui.components.DraftBinding
import com.mobilegh.data.Issue
import com.mobilegh.data.IssueHierarchy
import com.mobilegh.data.LinkedBranch
import com.mobilegh.nav.rememberLoader
import com.mobilegh.data.IssueTransfer
import com.mobilegh.data.IssueDependencies
import com.mobilegh.data.IssueDependency
import com.mobilegh.data.IssueQuery
import com.mobilegh.data.relatedIssueLabel
import com.mobilegh.data.relatedIssueRepo
import com.mobilegh.data.PendingReview
import com.mobilegh.data.Pull
import com.mobilegh.data.Review
import com.mobilegh.data.ReviewApi
import com.mobilegh.data.ThreadAccess
import com.mobilegh.data.User
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.guarded
import com.mobilegh.nav.sameAccount
import com.mobilegh.nav.write
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Screen
import com.mobilegh.nav.act
import com.mobilegh.data.repoGroup
import com.mobilegh.data.RepoWrite
import com.mobilegh.nav.rememberBrowseLoader
import com.mobilegh.nav.rememberBrowsePager
import com.mobilegh.nav.retain
import com.mobilegh.ui.components.Avatar
import com.mobilegh.ui.components.Chips
import com.mobilegh.ui.components.GhButton
import com.mobilegh.ui.components.ButtonRowAdaptive
import com.mobilegh.ui.components.GhDialog
import com.mobilegh.ui.components.RadioRow
import com.mobilegh.ui.components.GhField
import com.mobilegh.ui.components.HDivider
import com.mobilegh.ui.components.HtmlView
import com.mobilegh.ui.components.IssueItem
import com.mobilegh.ui.components.LabelChip
import com.mobilegh.ui.components.LoadBox
import com.mobilegh.ui.components.MenuAction
import com.mobilegh.ui.components.MoreMenu
import com.mobilegh.ui.components.TranslationMoreMenu
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.rememberCommentAttachments
import com.mobilegh.ui.components.OcButton
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.PagedList
import com.mobilegh.ui.components.PullItem
import com.mobilegh.ui.components.StateBadge
import com.mobilegh.ui.components.copy
import com.mobilegh.ui.components.escapeHtml
import com.mobilegh.ui.components.issueState
import com.mobilegh.ui.components.addLinkActions
import com.mobilegh.ui.components.addNumberAction
import com.mobilegh.ui.components.ExternalLinkDialog
import com.mobilegh.ui.components.parsePatch
import com.mobilegh.ui.components.relTime
import com.mobilegh.ui.components.rememberCtx
import com.mobilegh.ui.components.sizedAvatar
import com.mobilegh.ui.components.toast
import com.mobilegh.ui.components.MdText
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import com.mobilegh.nav.friendly
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trc
import com.mobilegh.i18n.trf

@Composable
fun IssuesScreen(owner: String, name: String, pulls: Boolean, preset: IssueQuery? = null) {
    val nav = LocalNav.current
    val query = rememberIssueQuery((preset ?: IssueQuery()).copy(pulls = pulls, repo = "$owner/$name"))
    var saving by remember { mutableStateOf(false) }
    val q = query.value
    val snackbar = rememberIssueSnackbar()
    val repo = rememberRepoInfo(owner, name)
    val canEdit = Session.token != null && !Session.authExpired && repo.data?.let {
        ThreadAccess.of(it.permissions, it.archived || it.disabled || (!pulls && !it.hasIssues), null, null).editMeta
    } == true
    var selection by retain("issue-batch") { mutableStateOf<IssueBatchSelection?>(null) }
    val batch = selection?.takeIf { canEdit || it.running }
    LaunchedEffect(canEdit, batch?.running) {
        if (!canEdit && batch?.running != true) selection = null
    }
    fun exitBatch() {
        if (batch?.running != true) selection = null
    }
    BackHandler(enabled = batch != null) { exitBatch() }
    // 归档或关闭了 Issues 的仓库不能新建；仓库信息未读到时照常显示
    val canOpenIssue = repo.data?.let { !it.archived && it.hasIssues } ?: true
    Page(
        if (batch != null) trf("已选择 {0} 条", batch.selected.size) else if (pulls) "Pull Requests" else "Issues", subtitle = "$owner/$name",
        onBack = if (batch != null) ::exitBatch else null,
        snackbar = snackbar,
        actions = {
            if (batch != null) IssueBatchActions(owner, name, pulls, batch) { selection = null }
            else MoreMenu(buildList {
                if (canEdit) add(MenuAction(tr("批量编辑"), icon = R.drawable.oc_checklist) { selection = IssueBatchSelection() })
                add(MenuAction(tr("管理标签"), icon = R.drawable.oc_tag) { nav.push(Screen.IssueCatalog(owner, name, pulls = pulls)) })
                add(MenuAction(tr("里程碑"), icon = R.drawable.oc_milestone) { nav.push(Screen.IssueCatalog(owner, name, true, pulls)) })
                add(MenuAction(tr("保存到首页…")) { saving = true })
                if (q.hasFilters) add(MenuAction(tr("清除筛选")) { query.value = q.cleared() })
            })
        },
        floating = {
            if (batch == null && !pulls && canOpenIssue) FloatingActionButton({ nav.push(Screen.NewIssue(owner, name)) }, containerColor = Gh.c.btnPrimary, contentColor = Color.White) {
                Oc(R.drawable.oc_plus, Color.White, 20.dp)
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad)) {
            if (batch == null) IssueFilterBar(q, { query.value = it.normalized() }, owner, name)
            IssueResults(q, { query.value = it.normalized() }, owner, name, snackbar, batch)
        }
    }
    if (saving) SaveSearchDialog(q, "$name ${if (pulls) "PR" else "Issues"}") { saving = false }
}

class IssueThread(val issue: Issue, val pull: Pull?, val reviews: List<Review>, val checks: Checks? = null)

/** 关闭 / 重新开启 Issue 或 PR 前的确认内容；action 执行真正的写入 */
private class StateChange(
    val title: String,
    val confirm: String,
    val message: String,
    val danger: Boolean,
    val action: suspend () -> Unit,
)

/**
 * 在本地检出 PR 的命令（GitHub 的 pull/<n>/head 引用）。把 PR 拉成本地分支 pr-<n>，不做远程检出。
 */
internal fun prCheckoutCommand(number: Int): String = "git fetch origin pull/$number/head:pr-$number && git checkout pr-$number"

internal fun newIssueCardExpansion() = mutableStateOf(false)

internal class IssueCardVisibility(
    hierarchy: IssueHierarchy?, related: List<Issue>?,
    blockedBy: List<IssueDependency>?, blocking: List<IssueDependency>?, canEdit: Boolean,
) {
    val showHierarchy = hierarchy != null && (canEdit || hierarchy.parent != null ||
        hierarchy.subIssues.isNotEmpty() || (hierarchy.summary?.total ?: 0) > 0)
    val showRelated = related != null && (canEdit || related.isNotEmpty())
    val showDependencies = (blockedBy != null || blocking != null) &&
        (canEdit || !blockedBy.isNullOrEmpty() || !blocking.isNullOrEmpty())
}

/** 标题、元数据、间距、正文之前仅计算实际展示的增强卡片，保证评论深链定位准确。 */
internal fun threadTimelineOffset(
    isPull: Boolean,
    hasHierarchy: Boolean,
    hasRelated: Boolean,
    hasDependencies: Boolean = false,
    hasClosingIssues: Boolean = false,
    hasDevelopment: Boolean = false,
): Int =
    4 + (if (!isPull && hasHierarchy) 1 else 0) +
        (if (!isPull && hasRelated) 1 else 0) +
        (if (!isPull && hasDependencies) 1 else 0) +
        (if (!isPull && hasDevelopment) 1 else 0) +
        (if (isPull && hasClosingIssues) 1 else 0)

@Composable
fun IssueDetailScreen(owner: String, name: String, number: Int, isPull: Boolean, commentId: Long? = null) {
    val g = Gh.c
    val nav = LocalNav.current
    val entry = LocalEntry.current
    val ctx = rememberCtx()
    val listState = rememberLazyListState()
    val group = repoGroup(owner, name, RepoWrite.ISSUES)
    val issueLoader = rememberBrowseLoader("thread:issue", group, "issue:$number") { GitHub.issue(owner, name, number, it) }
    val loadedIssue = issueLoader.data?.let { IssueLocalChanges.apply(it, owner, name) }
    val effectiveIsPull = isPull || loadedIssue?.pullRequest != null
    val confirmedIssue = loadedIssue != null && !effectiveIsPull
    val reviewData = rememberPullReviewData(owner, name, number, effectiveIsPull)
    val pullLoader = reviewData.pull
    val reviewsLoader = reviewData.reviews
    val commentWrites = retain("thread:edits") { CommentWrites() }
    val commentsLoader = rememberBrowsePager("thread:comments", group, GitHub.COMMENT_PAGE_SIZE, "comments-v2:$number",
        cacheFirstPageOnly = true, independentPages = true, fetchPage = { page, force ->
            val raw = GitHub.issueCommentsPage(owner, name, number, page, force)
            PagerPage(commentWrites.merge(raw, page == 1), hasMore = raw.size >= GitHub.COMMENT_PAGE_SIZE)
        })
    val timelineLoader = rememberBrowsePager("thread:timeline", group, 100, "timeline-v2:$number",
        cacheFirstPageOnly = true) { page, force -> GitHub.issueTimeline(owner, name, number, page, force) }
    val comments = commentsLoader.threadSnapshot()
    val reviews = reviewsLoader.threadSnapshot()
    val events = timelineLoader.threadSnapshot()
    var postedId by retain("thread:posted-id") { mutableStateOf<Long?>(null) }
    var located by rememberSaveable(commentId) { mutableStateOf(false) }
    if (commentId != null && !located && loadedIssue != null) {
        // Search only conversation pages, never the separate timeline endpoint. Stop at the first hit.
        LaunchedEffect(commentId, commentsLoader.loading, commentsLoader.silentRefreshing, commentsLoader.contentVersion,
            reviewsLoader, reviewsLoader.loading, reviewsLoader.silentRefreshing, reviewsLoader.successVersion) {
            if (commentsLoader.loading || reviewsLoader.loading || commentsLoader.silentRefreshing || reviewsLoader.silentRefreshing) return@LaunchedEffect
            if (!shouldSeekComment(commentId, comments, reviews)) return@LaunchedEffect
            when {
                commentsLoader.canLoadMore && commentsLoader.error == null -> commentsLoader.loadMore()
                reviewsLoader.canLoadMore && reviewsLoader.error == null -> reviewsLoader.loadMore()
            }
        }
    }
    val headSha = pullLoader.data?.head?.sha
    val checksLoader = rememberBrowseLoader("thread:checks:$headSha", group, "checks:$headSha") { force ->
        if (headSha.isNullOrBlank()) null else GitHub.checks(owner, name, headSha, force)
    }
    val draft = rememberDraft("comment:${owner.lowercase()}/${name.lowercase()}:$number")
    // 审查意见按 PR 保存草稿，关闭对话框或离开页面后再打开仍在
    val reviewDraft = rememberDraft("review:${owner.lowercase()}/${name.lowercase()}:$number")
    var comment by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(editorValue(draft.initial.body)) }
    var previewComment by remember { mutableStateOf(false) }
    var replyQuote by retain("thread:reply-quote") { mutableStateOf<ReplyQuote?>(null) }
    var openComposerSignal by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    var highlightedCard by remember { mutableStateOf<String?>(null) }
    val uiScope = rememberCoroutineScope()
    LaunchedEffect(highlightedCard) {
        if (highlightedCard != null) {
            kotlinx.coroutines.delay(1600)
            highlightedCard = null
        }
    }
    var sending by retain("thread:sending") { mutableStateOf(false) }
    var mergeDialog by remember { mutableStateOf(false) }
    var autoMergeDialog by remember { mutableStateOf(false) }
    var reviewDialog by remember { mutableStateOf(false) }
    /** 待确认的关闭 / 重新开启操作；null 表示没有待确认的操作 */
    var stateChange by remember { mutableStateOf<StateChange?>(null) }
    var transfer by rememberSaveable { mutableStateOf(false) }
    var metaKind by remember { mutableStateOf<String?>(null) }
    /** 正在编辑的评论：id=null 表示编辑 Issue/PR 正文 */
    var editing by remember { mutableStateOf<Pair<Long?, String>?>(null) }
    /** 编辑记录：非空时打开对话框，值为 (GraphQL 节点 id, 标题) */
    var revisionsOf by remember { mutableStateOf<Pair<String, String>?>(null) }
    revisionsOf?.let { (id, title) -> EditHistoryDialog(id, title) { revisionsOf = null } }
    /** 标题栏就地编辑；null 表示未进入编辑 */
    var editTitle by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<Long?>(null) }
    var lockTarget by remember { mutableStateOf<Boolean?>(null) }
    var dismissingReview by remember { mutableStateOf<Review?>(null) }
    var pickingTeam by remember { mutableStateOf(false) }
    var copilotConfirm by remember { mutableStateOf(false) }
    var copilotBusy by remember { mutableStateOf(false) }
    var copilotUnavailable by remember { mutableStateOf(false) }
    var writing by retain("thread:writing") { mutableStateOf(false) }
    val url = "https://github.com/$owner/$name/${if (effectiveIsPull) "pull" else "issues"}/$number"
    val t = remember(loadedIssue, pullLoader.data, reviewsLoader, reviewsLoader.contentVersion, checksLoader.data) {
        loadedIssue?.let { IssueThread(it, pullLoader.data, reviews, checksLoader.data) }
    }
    val repo = reviewData.repo
    val mergeQueue = rememberBrowseLoader("issue-merge-queue:$effectiveIsPull", repoGroup(owner, name), "merge-queue:$effectiveIsPull") { if (effectiveIsPull) MergeQueues.load(owner, name) else null }
    // Issue 是否已置顶到仓库（PR 不能置顶）；读取失败时不显示置顶操作
    val pinned = rememberBrowseLoader("issue-pinned:$confirmedIssue", group, "pinned-v2:$number:$confirmedIssue") { if (!confirmedIssue) null else GitHub.issuePinned(owner, name, number) }
    val readOnly = repo.data?.archived == true || repo.data?.disabled == true || Session.token == null || Session.authExpired
    val access = ThreadAccess.of(repo.data?.permissions, readOnly, t?.issue?.user?.login, Session.login)
    // 先插入 GitHub 网页版同款上传占位符，上传完原地替换并保持光标稳定，不打断继续打字
    val attachLauncher = rememberCommentAttachments(
        repoId = repo.data?.id,
        onTransformText = { transform -> comment = transform(comment) },
    )
    /** 相关议题（网页版 Issue 侧栏的 Relationships）；接口不可用时整块隐藏，不影响正文 */
    val related = rememberBrowseLoader("related:$confirmedIssue", group, "related-v2:$number:$confirmedIssue") { if (confirmedIssue) GitHub.relatedIssues(owner, name, number, it) else null }
    // Issue Type 只存在 GraphQL 中，单独加载；部分 Token 无权限时不能阻塞整个详情
    val issueType = rememberBrowseLoader("issue-type:$confirmedIssue", group, "type-v2:$number:$confirmedIssue") { if (!confirmedIssue) null else GitHub.issueType(owner, name, number) }
    // 父子层级单独失败时不影响 Issue 正文、评论或类型编辑
    val hierarchy = rememberBrowseLoader("hierarchy:$confirmedIssue", group, "hierarchy-v2:$number:$confirmedIssue") { f -> if (!confirmedIssue) null else GitHub.issueHierarchy(owner, name, number, f) }
    // PR 的关闭关联只读；空列表不展示卡片，失败不影响正文
    val closing = rememberBrowseLoader("closing-issues:$effectiveIsPull", group, "closing:$number:$effectiveIsPull") { f -> if (effectiveIsPull) GitHub.closingIssues(owner, name, number, f) else null }
    val blockedBy = rememberBrowseLoader("blocked-by:$confirmedIssue", group, "blocked-by-v2:$number:$confirmedIssue") { f -> if (!confirmedIssue) null else IssueDependencies.blockedBy(owner, name, number, f) }
    val blocking = rememberBrowseLoader("blocking:$confirmedIssue", group, "blocking-v2:$number:$confirmedIssue") { f -> if (!confirmedIssue) null else IssueDependencies.blocking(owner, name, number, f) }
    val node = (if (effectiveIsPull) t?.pull?.nodeId else t?.issue?.nodeId)?.takeIf { it.isNotBlank() }
    val subscription = if (node != null && Session.token != null && !Session.authExpired) {
        rememberLoader("subscription:$node") { GitHub.threadSubscription(node) }
    } else null
    val linked = if (!effectiveIsPull && node != null && Session.token != null) {
        rememberLoader("branches:$node") { GitHub.linkedBranches(node) }
    } else null
    val branches = linked?.data.orEmpty()
    val showDevelopment = !effectiveIsPull && (branches.isNotEmpty() || (access.triage && linked?.data != null))
    val cards = IssueCardVisibility(hierarchy.data, related.data, blockedBy.data, blocking.data, access.triage)
    val timelineOffset = threadTimelineOffset(
        isPull = effectiveIsPull,
        hasHierarchy = cards.showHierarchy,
        hasRelated = cards.showRelated,
        hasDependencies = cards.showDependencies,
        hasClosingIssues = !closing.data.isNullOrEmpty(),
        hasDevelopment = showDevelopment,
    )
    var timelineEntries by retain("thread:merged") {
        mutableStateOf(emptyList<IssueTimelineEntry>(), androidx.compose.runtime.referentialEqualityPolicy())
    }
    LaunchedEffect(commentsLoader.contentVersion, reviewsLoader, reviewsLoader.contentVersion, timelineLoader.contentVersion) {
        timelineEntries = withContext(Dispatchers.Default) { mergeIssueTimeline(comments, reviews, events) }
    }
    fun jumpToThreadCard(listIndex: Int, key: String) {
        highlightedCard = key
        uiScope.launch { listState.animateScrollToItem(listIndex.coerceAtLeast(0)) }
    }
    var creatingBranch by remember { mutableStateOf(false) }
    var deletingIssue by remember { mutableStateOf(false) }
    val canDeleteIssue = !effectiveIsPull && !readOnly && repo.data?.permissions?.admin == true && node != null
    var relatedPicker by remember { mutableStateOf(false) }
    var dependencyPicker by remember { mutableStateOf(false) }
    var childPicker by remember { mutableStateOf(false) }
    var parentPicker by remember { mutableStateOf(false) }
    var changingBase by remember { mutableStateOf(false) }

    fun reload(fromPull: Boolean = false) {
        // 写操作后的 reload 必须替换旧请求，手动下拉只补充空闲的附属区块。
        fun Loader<*>.refreshSection() {
            if (fromPull) refreshIfIdle() else refresh()
        }
        fun Pager<*>.refreshSection() {
            if (!fromPull || (!loading && !silentRefreshing)) refresh()
        }
        issueLoader.refresh(fromPull)
        if (effectiveIsPull) {
            pullLoader.refresh(fromPull)
            reviewsLoader.refreshSection()
            reviewData.latest?.refreshSection()
            if (!pullLoader.data?.head?.sha.isNullOrBlank()) checksLoader.refreshSection()
        }
        if (fromPull) commentsLoader.pullRefresh(keepPages = true) else commentsLoader.refresh()
        timelineLoader.refreshSection()
        related.refreshSection()
        linked?.refreshSection()
        subscription?.refreshSection()
        pinned.refreshSection()
        issueType.refreshSection()
        hierarchy.refreshSection()
        closing.refreshSection()
        blockedBy.refreshSection()
        blocking.refreshSection()
    }

    /** 写入成功后刷新导航栈里同一仓库的列表（状态、新建会改变列表内容） */
    fun refreshIssueList() = nav.refreshRetained { s -> s is Screen.Issues && s.owner.equals(owner, true) && s.name.equals(name, true) }

    val ownIssueWrite = retain("issue-own-write") { intArrayOf(0) }
    com.mobilegh.nav.OnRepoChanged(owner, name, com.mobilegh.data.RepoWrite.ISSUES, canRefresh = {
        nav.top === entry && !issueLoader.loading && !writing && !sending
    }) {
        if (com.mobilegh.data.RepoChanges.version(owner, name, com.mobilegh.data.RepoWrite.ISSUES) != ownIssueWrite[0]) {
            issueLoader.refreshSilently()
            if (effectiveIsPull) {
                pullLoader.refreshSilently()
                reviewsLoader.refreshSilently()
                reviewData.latest?.refreshSilently()
                checksLoader.refreshSilently()
            }
            commentsLoader.refreshSilently()
        }
    }
    com.mobilegh.nav.OnReturnSilentRefresh(
        key = "issue-detail:$owner/$name:$number",
        minIntervalMs = 4_000L,
        canRefresh = { !issueLoader.loading && !issueLoader.silentRefreshing && !writing && !sending && issueLoader.data != null },
    ) {
        issueLoader.refreshSilently()
        if (effectiveIsPull) {
            if (!pullLoader.loading && !pullLoader.silentRefreshing) pullLoader.refreshSilently()
            if (!reviewsLoader.loading && !reviewsLoader.silentRefreshing) reviewsLoader.refreshSilently()
        }
        if (commentsLoader.loadedOnce && !commentsLoader.loading && !commentsLoader.silentRefreshing) commentsLoader.refreshSilently()
    }

    fun applyComment(id: Long, value: Comment?, countDelta: Int) {
        if (!entry.sameAccount()) return
        ownIssueWrite[0] = com.mobilegh.data.RepoChanges.version(owner, name, RepoWrite.ISSUES)
        commentWrites.record(id, value?.withDisplayBody(), added = countDelta > 0)
        commentsLoader.update { rows ->
            val updated = commentWrites.merge(rows, true)
            rows.clear()
            rows.addAll(updated)
        }
        if (countDelta > 0) postedId = id
        issueLoader.data?.let { raw ->
            val current = IssueLocalChanges.apply(raw, owner, name)
            val count = (current.comments + countDelta).coerceAtLeast(0)
            IssueLocalChanges.recordComments(owner, name, number, count)
            issueLoader.accept(current.copy(comments = count))
        }
        issueLoader.refreshSilently()
        // Deletion shifts page boundaries. A post/edit does not invalidate the entire comment window.
        if (!commentsLoader.loadedOnce || commentsLoader.committedPages == 0) commentsLoader.refresh()
        else if (countDelta < 0 || commentsLoader.committedPages == 1) commentsLoader.refreshSilently()
        timelineLoader.refreshSilently()
    }

    fun write(onSuccess: () -> Unit = {}, reloadThread: Boolean = true, block: suspend () -> Unit) {
        if (writing) return
        writing = true
        entry.scope.launch {
            try {
                entry.guarded(block)
                ownIssueWrite[0] = com.mobilegh.data.RepoChanges.version(owner, name, com.mobilegh.data.RepoWrite.ISSUES)
                onSuccess()
                if (reloadThread) reload()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                ctx.toast(e.friendly())
            } finally {
                writing = false
            }
        }
    }

    fun setDraft(draft: Boolean) {
        val id = t?.pull?.nodeId
        if (id.isNullOrBlank()) return
        write {
            GitHub.setPullDraft(id, draft)
            com.mobilegh.data.RepoWrite.changed(owner, name, com.mobilegh.data.RepoWrite.ISSUES)
            ctx.toast(if (draft) tr("已转为草稿") else tr("已标记为可评审"))
        }
    }

    /** 添加相关议题后同时刷新议题正文（write 会刷新）与相关列表 */
    fun addRelated(issue: Issue) {
        if (writing) return
        write(onSuccess = {
            relatedPicker = false
            ctx.toast(tr("已关联 Issue"))
            related.load(true)
        }) { GitHub.addRelatedIssue(owner, name, number, issue.id) }
    }

    fun removeRelated(issue: Issue) {
        if (writing) return
        write(onSuccess = {
            ctx.toast(tr("已取消 Issue 关联"))
            related.load(true)
        }) { GitHub.removeRelatedIssue(owner, name, number, issue.id) }
    }

    fun addChild(issue: com.mobilegh.data.IssueRef) {
        val current = t?.issue?.nodeId ?: return
        write(onSuccess = { childPicker = false; ctx.toast(tr("已添加子 Issue")); refreshIssueList() }) {
            IssueHierarchy.addSubIssue(current, issue.nodeId)
        }
    }

    fun removeChild(issue: com.mobilegh.data.IssueRef) {
        val current = t?.issue?.nodeId ?: return
        write(onSuccess = { ctx.toast(tr("已移除子 Issue")); refreshIssueList() }) {
            IssueHierarchyActions.removeChild(current, issue.nodeId).getOrThrow()
        }
    }

    fun replaceParent(issue: com.mobilegh.data.IssueRef) {
        val current = t?.issue?.nodeId ?: return
        write(onSuccess = { parentPicker = false; ctx.toast(tr("已更新父 Issue")); refreshIssueList() }) {
            IssueHierarchyActions.replaceParent(current, issue.nodeId).getOrThrow()
        }
    }

    fun removeParent() {
        val current = t?.issue?.nodeId ?: return
        val parent = hierarchy.data?.parent ?: return
        write(onSuccess = { ctx.toast(tr("已移除父 Issue")); refreshIssueList() }) {
            IssueHierarchyActions.removeParent(parent.nodeId, current).getOrThrow()
        }
    }

    val transferable = !effectiveIsPull && t != null && t.issue.number == number && t.issue.pullRequest == null &&
        t.issue.state == "open" && !t.issue.nodeId.isNullOrBlank() && access.triage
    if (transfer && transferable) {
        var target by rememberSaveable { mutableStateOf("") }
        var confirmed by rememberSaveable { mutableStateOf(false) }
        var failure by remember { mutableStateOf<String?>(null) }
        val destination = IssueTransfer.targetName(owner, name, target)
        GhDialog(tr("转移 Issue"), { if (!writing) transfer = false },
            confirm = if (confirmed) tr("确认转移") else tr("下一步"), danger = confirmed,
            confirmEnabled = destination != null && !writing, dismissEnabled = !writing,
            onConfirm = {
                if (writing || destination == null) return@GhDialog
                if (!confirmed) {
                    confirmed = true
                    return@GhDialog
                }
                val issueId = t.issue.nodeId
                writing = true
                failure = null
                entry.write(onError = { writing = false; confirmed = false; failure = it }, onDone = { moved ->
                    writing = false
                    transfer = false
                    if (nav.top === entry) nav.replace(Screen.IssueDetail(moved.owner, moved.name, moved.number, false))
                }) {
                    val moved = IssueTransfer.transfer(owner, name, number, issueId, destination,
                        current = { entry.sameAccount() && !Session.authExpired })
                    RepoWrite.changed(owner, name, RepoWrite.ISSUES)
                    RepoWrite.changed(moved.owner, moved.name, RepoWrite.ISSUES)
                    moved
                }
            }) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (confirmed) {
                    Text("$owner/$name#$number  →  $owner/$destination", fontWeight = FontWeight.SemiBold)
                    Text(tr("转移后，Issue 会获得新编号，原链接会跳转到新地址。评论会保留。目标仓库中没有对应项的标签和里程碑会丢失。"))
                    if (comment.text.isNotBlank()) Text(tr("未发送的评论草稿会留在原 Issue 下。"), color = g.attention)
                } else {
                    GhField(target, { target = it; failure = null }, tr("目标仓库"), Modifier.fillMaxWidth(), placeholder = "$owner/repo")
                    Text(trf("输入 {0} 名下另一个仓库的名称或完整路径", owner), color = g.fgMuted, fontSize = 13.sp)
                }
                failure?.let { InlineError(it) }
            }
        }
    }
    lockTarget?.let { lock ->
        if (access.triage && t != null && lock != t.issue.locked) LockConversationDialog(lock, writing, { lockTarget = null }) { reason ->
            write(onSuccess = {
                lockTarget = null
                issueLoader.accept(t.issue.copy(locked = lock))
            }) { com.mobilegh.data.IssueCatalog.setLocked(owner, name, number, lock, reason) }
        }
    }
    dismissingReview?.let { review ->
        var message by rememberSaveable(review.id) { mutableStateOf("") }
        val latest = t?.reviews?.firstOrNull { it.id == review.id }
        val valid = latest != null && ReviewApi.canDismiss(latest, access.write, t.pull?.state == "open")
        GhDialog(tr("驳回审查"), { if (!writing) dismissingReview = null }, confirm = tr("确认驳回"), danger = true,
            confirmEnabled = valid && !writing && message.isNotBlank(), dismissEnabled = !writing, onConfirm = {
                val reason = message.trim()
                write(onSuccess = { dismissingReview = null }) { ReviewApi.dismiss(owner, name, number, review, reason) }
            }) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(trf("驳回后，{0} 的审查将不再影响合并。受保护的分支可能需要额外权限。", review.user?.login ?: "ghost"))
                GhField(message, { message = it }, tr("驳回原因"), singleLine = false, minLines = 2, enabled = !writing, allowEmoji = true)
            }
        }
    }
    if (creatingBranch && access.triage && node != null) {
        NewBranchDialog(owner, name, repo.data?.defaultBranch.orEmpty(), { creatingBranch = false }, issueNode = node) {
            creatingBranch = false
            linked?.load(true)
            ctx.toast(trf("已创建分支 {0}", it))
        }
    }
    if (changingBase && t?.pull != null) {
        val current = t.pull.base.ref
        BranchPicker(owner, name, current, onDismiss = { changingBase = false }) { target ->
            changingBase = false
            if (target != current) write {
                GitHub.updatePull(owner, name, number, base = target)
                ctx.toast(tr("基准分支已更新"))
            }
        }
    }
    if (deletingIssue && canDeleteIssue) {
        GhDialog(tr("删除 Issue"), { if (!writing) deletingIssue = false }, danger = true, confirm = tr("删除"),
            confirmEnabled = !writing, onConfirm = {
                writing = true
                entry.act({ writing = false; ctx.toast(it) }) {
                    GitHub.deleteIssue(owner, name, node)
                    deletingIssue = false
                    writing = false
                    refreshIssueList()
                    if (nav.top === entry) nav.pop()
                }
            }) {
            Text(trf("永久删除 {0}/{1} 的 Issue #{2} 及所有评论？此操作无法撤销。", owner, name, number), color = g.fg)
        }
    }
    Page(
        "#$number", subtitle = "$owner/$name",
        translationInMenu = t != null,
        actions = {
            TranslationMoreMenu(buildList {
                add(MenuAction(tr("刷新")) { reload() })
                if (node != null) subscription?.data?.let { subscribed ->
                    add(MenuAction(if (subscribed) tr("取消订阅此对话") else tr("订阅此对话"), enabled = !writing) {
                        writing = true
                        entry.act({ writing = false; ctx.toast(it) }) {
                            subscription.accept(GitHub.updateSubscription(node, !subscribed))
                            writing = false
                            ctx.toast(if (subscribed) tr("已取消订阅此对话") else tr("已订阅此对话"))
                        }
                    })
                }
                if (canDeleteIssue) add(MenuAction(tr("删除 Issue"), danger = true, enabled = !writing && !sending) { deletingIssue = true })
                if (t != null) {
                    val open = t.issue.state == "open"
                    val isLocked = t.issue.locked
                    if (transferable) add(MenuAction(tr("转移 Issue"), icon = R.drawable.oc_arrow_switch,
                        enabled = !writing && !sending) { transfer = true })
                    if (access.triage) add(MenuAction(if (isLocked) tr("解锁对话") else tr("锁定对话"),
                        icon = if (isLocked) R.drawable.oc_unlock else R.drawable.oc_lock, enabled = !writing) { lockTarget = !isLocked })
                    if (effectiveIsPull) {
                        val pr = t.pull
                        val isMerged = pr?.merged == true
                        val headMissing = pr != null && pr.head.repo == null
                        val canReopen = access.canReopen(isLocked, isMerged || headMissing)
                        val canClose = access.canClose(isLocked, isMerged)
                        if (open && pr != null && !pr.merged) {
                            if (pr.draft) { if (access.toggleDraft) add(MenuAction(tr("标记为可评审")) { setDraft(false) }) }
                            else if (access.merge) add(MenuAction(tr("合并 Pull Request…")) { mergeDialog = true })
                            if ((access.merge || access.author) && pr.head.repo != null) {
                                add(MenuAction(tr("更新分支"), enabled = !writing) {
                                    write {
                                        GitHub.updatePullBranch(owner, name, number, pr.head.sha)
                                        ctx.toast(tr("已请求更新分支"))
                                    }
                                })
                            }
                            // 自动合并：草稿不能开启；取消时作者本人也可以操作
                            if (!pr.draft && access.merge && pr.autoMerge == null && repo.data?.allowAutoMerge != false) {
                                add(MenuAction(tr("开启自动合并…")) { autoMergeDialog = true })
                            }
                            if (pr.autoMerge != null && (access.merge || access.author)) {
                                add(MenuAction(tr("取消自动合并")) {
                                    write { RepoGovernance.setAutoMerge(pr.nodeId, null) }
                                })
                            }
                            // 不能审查自己的 PR
                            if (!access.author) add(MenuAction(tr("提交审查…")) { reviewDialog = true })
                            if (access.editMeta) add(MenuAction(tr("请求审查…")) { metaKind = "reviewers" })
                            if (access.editMeta && (repo.data?.owner?.type == "Organization" || pr.requestedTeams.isNotEmpty())) {
                                add(MenuAction(trf("团队审查 ({0})", pr.requestedTeams.size), enabled = !writing) { pickingTeam = true })
                            }
                            if (access.editTitle) add(MenuAction(tr("更改基准分支"), enabled = !writing) { changingBase = true })
                            if (access.author && pr.head.repo != null) add(MenuAction(
                                if (pr.maintainerCanModify == true) tr("禁止维护者编辑") else tr("允许维护者编辑"), enabled = !writing,
                            ) {
                                write { GitHub.updatePull(owner, name, number, maintainerCanModify = pr.maintainerCanModify != true) }
                            })
                            if (access.write && mergeQueue.data?.enabled == true && pr.nodeId.isNotBlank()) {
                                val queued = mergeQueue.data?.entries?.any { it.pullRequest?.number == number } == true
                                add(MenuAction(if (queued) tr("移出合并队列") else tr("加入合并队列"), enabled = !writing) {
                                    write {
                                        if (queued) MergeQueues.dequeuePullRequest(pr.nodeId, owner, name) else MergeQueues.enqueuePullRequest(pr.nodeId, owner, name)
                                        mergeQueue.refresh()
                                        ctx.toast(if (queued) tr("已移出合并队列") else tr("已加入合并队列"))
                                    }
                                })
                            }
                            if (!pr.draft && access.toggleDraft) add(MenuAction(tr("转为草稿")) { setDraft(true) })
                            if (access.changeState) {
                                add(MenuAction(tr("关闭 Pull Request"), danger = true, enabled = canClose) {
                                    stateChange = StateChange(
                                        tr("关闭 Pull Request？"), tr("关闭"), tr("关闭后仍可重新开启。"), danger = true,
                                    ) { GitHub.setPullState(owner, name, number, false) }
                                })
                            }
                        } else if (pr != null) {
                            add(MenuAction(trc("重新开启", "action"), enabled = canReopen) {
                                stateChange = StateChange(tr("重新开启 Pull Request？"), trc("重新开启", "action"), tr("重新开启后会再次出现在开放列表中。"), danger = false) {
                                    GitHub.setPullState(owner, name, number, true)
                                }
                            })
                        }
                        add(MenuAction(tr("查看文件变更")) { nav.push(Screen.PullFiles(owner, name, number)) })
                        add(MenuAction(tr("提交历史"), icon = R.drawable.oc_git_commit) { nav.push(Screen.PullCommits(owner, name, number)) })
                        add(MenuAction(tr("复制检出命令")) { ctx.copy(prCheckoutCommand(number), tr("检出命令已复制")) })
                    } else {
                        // 置顶到仓库 Issue 列表顶部（网页版的 Pin issue），需要写权限
                        val isPinned = pinned.data
                        val nodeId = t.issue.nodeId
                        if (access.write && isPinned != null && nodeId != null) {
                            add(MenuAction(if (isPinned) tr("取消置顶") else tr("置顶到仓库")) {
                                write(onSuccess = {
                                    pinned.accept(!isPinned)
                                    ctx.toast(if (isPinned) tr("已取消置顶") else tr("已置顶到仓库的 Issue 列表"))
                                }) { GitHub.setIssuePinned(owner, name, nodeId, !isPinned) }
                            })
                        }
                        val canReopen = access.canReopen(
                            locked = isLocked,
                            stateReason = t.issue.stateReason,
                            closedByLogin = t.issue.closedBy?.login,
                            me = Session.login,
                        )
                        val canClose = access.canClose(isLocked)
                        if (open) {
                            if (access.changeState) {
                                add(MenuAction(tr("关闭（已完成）"), danger = true, enabled = canClose) {
                                    stateChange = StateChange(tr("将 Issue 标为已完成并关闭？"), tr("关闭"), tr("关闭后仍可重新开启。"), danger = true) {
                                        GitHub.setIssueState(owner, name, number, false, "completed")
                                    }
                                })
                                add(MenuAction(tr("关闭（不计划处理）"), danger = true, enabled = canClose) {
                                    stateChange = StateChange(tr("以「不计划处理」为由关闭 Issue？"), tr("关闭"), tr("关闭后仍可重新开启。"), danger = true) {
                                        GitHub.setIssueState(owner, name, number, false, "not_planned")
                                    }
                                })
                            }
                        } else {
                            add(MenuAction(trc("重新开启", "action"), enabled = canReopen) {
                                stateChange = StateChange(tr("重新开启 Issue？"), trc("重新开启", "action"), tr("重新开启后会再次出现在开放列表中。"), danger = false) {
                                    GitHub.setIssueState(owner, name, number, true, "reopened")
                                }
                            })
                        }
                    }
                }
                if (t != null) {
                    val savedId = "issue:$owner/$name#$number"
                    val isSaved = com.mobilegh.data.SavedItems.isSaved(savedId)
                    add(MenuAction(if (isSaved) tr("移出稍后阅读") else tr("保存到稍后阅读")) {
                        com.mobilegh.data.SavedItems.toggle(
                            com.mobilegh.data.SavedItem(
                                id = savedId,
                                kind = if (effectiveIsPull) com.mobilegh.data.SavedKind.PullRequest else com.mobilegh.data.SavedKind.Issue,
                                owner = owner,
                                name = name,
                                number = number,
                                title = t.issue.title,
                                state = t.issue.state,
                            )
                        )
                        ctx.toast(if (isSaved) tr("已移出稍后阅读") else tr("已保存到稍后阅读"))
                    })
                }
                addNumberAction(ctx, number)
                addLinkActions(ctx, url)
            })
        },
        bottomBar = {
            if (t != null && (!t.issue.locked || access.write) && !readOnly) {
                CommentComposerBar(
                    comment, { comment = it }, previewComment, { previewComment = it },
                    "$owner/$name", sending, draft,
                    onAttach = if (!effectiveIsPull || access.write || access.triage || access.author) ({ attachLauncher.pick() }) else null,
                    uploading = attachLauncher.uploading,
                    quote = replyQuote,
                    onClearQuote = { replyQuote = null },
                    onQuoteClick = replyQuote?.let { q ->
                        {
                            val targetIdx = if (q.targetId == null) {
                                (timelineOffset - 1) to "body"
                            } else {
                                timelineEntries.indexOfFirst { e ->
                                    e is IssueTimelineEntry.Comment && e.value.id == q.targetId
                                }.takeIf { it >= 0 }?.let { (timelineOffset + it) to "c${q.targetId}" }
                            }
                            if (targetIdx != null) jumpToThreadCard(targetIdx.first, targetIdx.second)
                        }
                    },
                    openEditorSignal = openComposerSignal,
                    onSend = {
                        if (comment.text.isBlank() || sending) return@CommentComposerBar
                        sending = true
                        val submitted = DraftValue(body = comment.text)
                        val activeQuote = replyQuote
                        val payload = composeReplyWithQuote(submitted.body, activeQuote)
                        draft.update(submitted)
                        // 不跟随页面的作用域：离开页面时请求照常完成。若仍绑定页面，离开会取消请求，
                        // 而服务器可能已经写入，用户再发一次就会重复。草稿只在服务器确认后清除。
                        Drafts.scope.launch {
                            try {
                                val added = entry.guarded { GitHub.addComment(owner, name, number, payload) }
                                withContext(Dispatchers.Main.immediate) {
                                    draft.submitted(submitted)
                                    if (comment.text == submitted.body) comment = TextFieldValue()
                                    if (replyQuote == activeQuote) replyQuote = null
                                    previewComment = false
                                    ctx.toast(tr("评论已发布"))
                                    applyComment(added.id, added, 1)
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Throwable) {
                                withContext(Dispatchers.Main.immediate) { ctx.toast(e.friendly()) }
                            } finally {
                                withContext(Dispatchers.Main.immediate) { sending = false }
                            }
                        }
                    },
                )
            }
        },

    ) { pad ->
        LoadBox(
            issueLoader, Modifier.padding(pad).fillMaxSize(), { reload(fromPull = true) },
            alsoRefreshing = pullLoader.refreshing || commentsLoader.refreshing,
            refreshError = issueLoader.error ?: pullLoader.error ?: commentsLoader.error,
            skeleton = Skeleton.Thread,
        ) {
            val th = t ?: return@LoadBox
            val ids = remember(commentsLoader.contentVersion, comments.size) { comments.mapNotNull { it.nodeId } }
            val moderation = rememberModeration(ids, access.triage, commentsLoader.windowVersion)
            val reviewers = reviewData.model()
            val baseUrl = "https://github.com/$owner/$name/"
            val description = th.issue.bodyHtml ?: th.pull?.bodyHtml
            val isPublicRepo = repo.data?.let { !it.isPrivate && it.visibility == "public" } == true ||
                com.mobilegh.data.Net.isConfirmedPublic(owner, name)
            LaunchedEffect(repo.data) {
                repo.data?.let(com.mobilegh.data.Net::trackRepoVisibility)
            }
            // 只要用户打开并阅读了这个 Issue / PR（无论从通知、仓库还是链接进入），立即同步将关联通知标记为已读。
            val latestViewedAt = remember(th.issue.updatedAt, th.pull?.updatedAt, commentsLoader.contentVersion, reviewsLoader.contentVersion) {
                var stamp = com.mobilegh.data.latestNotificationTimestamp(th.issue.updatedAt, th.pull?.updatedAt)
                comments.forEach { c ->
                    stamp = com.mobilegh.data.latestNotificationTimestamp(stamp, c.updatedAt ?: c.createdAt)
                }
                reviews.forEach { r ->
                    stamp = com.mobilegh.data.latestNotificationTimestamp(stamp, r.submittedAt)
                }
                stamp
            }
            LaunchedEffect(owner, name, number, latestViewedAt, entry.login) {
                val login = entry.login?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
                val keys = setOf(
                    com.mobilegh.data.threadKeyForWebUrl(owner, name, "issues", number),
                    com.mobilegh.data.threadKeyForWebUrl(owner, name, "pull", number),
                )
                val unreadThreads = withContext(Dispatchers.IO) {
                    com.mobilegh.data.NotificationStore.markViewedThreadsRead(login, keys, latestViewedAt)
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
            LaunchedEffect(isPublicRepo, description, commentsLoader.contentVersion, reviewsLoader.contentVersion) {
                if (!isPublicRepo) return@LaunchedEffect
                withContext(Dispatchers.Default) {
                    com.mobilegh.data.ImageFetch.rememberPublicAttachments(description)
                    comments.forEach { com.mobilegh.data.ImageFetch.rememberPublicAttachments(it.bodyHtml) }
                    reviews.forEach { com.mobilegh.data.ImageFetch.rememberPublicAttachments(it.bodyHtml) }
                }
            }
            // GitHub 给 Issue/评论里的图片分配的 private-user-images JWT 只有 5 分钟有效期；
            // 从本地缓存恢复时如果链接已过期，立即静默刷新接口换取新链接，避免一直显示 404 裂图。
            val issueTokenChecked = retain("thread:issue-token") { intArrayOf(-1) }
            LaunchedEffect(issueLoader.data, issueLoader.successVersion) {
                val html = issueLoader.data?.bodyHtml ?: return@LaunchedEffect
                if (issueTokenChecked[0] == issueLoader.successVersion || issueLoader.loading || issueLoader.silentRefreshing) return@LaunchedEffect
                val version = issueLoader.successVersion
                val expired = withContext(Dispatchers.Default) { com.mobilegh.data.MediaProxy.hasExpiredToken(html) }
                issueTokenChecked[0] = version
                if (expired && issueLoader.successVersion == version && !issueLoader.silentRefreshing) issueLoader.refreshSilently()
            }
            val pullTokenChecked = retain("thread:pull-token") { intArrayOf(-1) }
            LaunchedEffect(pullLoader.data, pullLoader.successVersion) {
                val html = pullLoader.data?.bodyHtml ?: return@LaunchedEffect
                if (pullTokenChecked[0] == pullLoader.successVersion || pullLoader.loading || pullLoader.silentRefreshing) return@LaunchedEffect
                val version = pullLoader.successVersion
                val expired = withContext(Dispatchers.Default) { com.mobilegh.data.MediaProxy.hasExpiredToken(html) }
                pullTokenChecked[0] = version
                if (expired && pullLoader.successVersion == version && !pullLoader.silentRefreshing) pullLoader.refreshSilently()
            }
            val commentsTokenChecked = retain("thread:comments-token") { intArrayOf(-1) }
            LaunchedEffect(commentsLoader.contentVersion, commentsLoader.successVersion) {
                if (comments.isEmpty() || commentsTokenChecked[0] == commentsLoader.successVersion ||
                    commentsLoader.loading || commentsLoader.silentRefreshing) return@LaunchedEffect
                val version = commentsLoader.successVersion
                val snapshot = comments.toList()
                val expired = withContext(Dispatchers.Default) {
                    snapshot.any { it.bodyHtml != null && com.mobilegh.data.MediaProxy.hasExpiredToken(it.bodyHtml) }
                }
                commentsTokenChecked[0] = version
                if (expired && commentsLoader.successVersion == version && !commentsLoader.silentRefreshing) commentsLoader.refreshSilently()
            }
            val prewarmWidth = remember(ctx) {
                val dm = ctx.resources.displayMetrics
                com.mobilegh.ui.components.Images.readmePrewarmWidth(dm.widthPixels, dm.density)
            }
            LaunchedEffect(description, isPublicRepo, prewarmWidth) {
                description?.let {
                    if (isPublicRepo) com.mobilegh.data.ImageFetch.rememberPublicAttachments(it)
                    // Issue 正文通常把截图放在首屏。按屏幕宽度桶预先解码前排图片，避免页面打开后再做第二轮解码。
                    HtmlParser.prewarm(
                        listOf(it),
                        baseUrl,
                        imageBudget = 12,
                        decodeImages = true,
                        skipQuotes = true,
                        imageMaxDim = prewarmWidth,
                    )
                }
            }
            PrewarmComments(comments, commentsLoader.windowVersion, baseUrl, prewarmWidth)
            // 评论深链的偏移和列表渲染共用同一份卡片状态。
            val currentNodeId = th.issue.nodeId.orEmpty()
            val h = hierarchy.data
            val rel = related.data
            val blockers = blockedBy.data
            val dependents = blocking.data
            val anchorIndex = (postedId ?: commentId?.takeUnless { located })?.let { id ->
                timelineEntries.indexOfFirst { e ->
                    when (e) {
                        is IssueTimelineEntry.Comment -> e.value.id == id
                        is IssueTimelineEntry.Review -> e.value.id == id
                        is IssueTimelineEntry.Event -> false
                    }
                }.takeIf { it >= 0 }?.let { timelineOffset + it }
            }
            LaunchedEffect(anchorIndex) {
                anchorIndex?.let {
                    listState.scrollToItem(it)
                    postedId = null
                    located = true
                }
            }
            ScrollbarLazyColumn(Modifier.fillMaxSize(), state = listState) {
                item(key = "title", contentType = "title") {
                    ThreadHeader(
                        owner, name, th,
                        editable = (!effectiveIsPull || th.pull != null) && access.editTitle,
                        canUpdateBranch = th.pull?.let { it.state == "open" && !it.merged && it.head.repo != null && (access.merge || access.author) } == true,
                        onEditTitle = { editTitle = th.issue.title },
                        onReady = { setDraft(false) },
                        onUpdateBranch = {
                            val pr = th.pull ?: return@ThreadHeader
                            write {
                                GitHub.updatePullBranch(owner, name, number, pr.head.sha)
                                ctx.toast(tr("已请求更新分支"))
                            }
                        },
                    )
                }
                val copilot = if (!effectiveIsPull && th.issue.state == "open" && access.write) CopilotAction(copilotBusy) { copilotConfirm = true } else null
                item(key = "meta", contentType = "meta") {
                    MetaBlock(
                        th.issue,
                        reviewers = reviewers,
                        reviewersLoading = reviewData.active.loading && !reviewData.active.loadedOnce,
                        onViewReviewers = if (reviewers != null && (reviewers.total > 0 || !reviewData.active.end)) ({
                            nav.push(Screen.PullReviewers(owner, name, number))
                        }) else null,
                        copilot = copilot,
                        issueType = issueType.data,
                        showIssueType = !effectiveIsPull,
                        issueTypeLoading = !effectiveIsPull && issueType.loading,
                        issueTypeError = if (effectiveIsPull) null else issueType.error,
                        onIssueTypeRetry = { issueType.load(true) },
                        onRerequestReview = if (effectiveIsPull && access.triage) { login ->
                            write {
                                GitHub.requestReviewers(owner, name, number, listOf(login))
                                ctx.toast(tr("已重新请求审查"))
                            }
                        } else null,
                        onEdit = if (access.editMeta) ({ metaKind = it }) else null,
                    )
                }
                // 层级与相关议题分别加载，任何增强接口失败都不遮挡 Issue 正文
                if (!effectiveIsPull && cards.showHierarchy && h != null) {
                    item(key = "hierarchy") {
                        IssueHierarchyCard(
                            owner, name, number, currentNodeId, h,
                            canEdit = access.triage && currentNodeId.isNotBlank(), busy = writing,
                            onAdd = { childPicker = true },
                            onChangeParent = { parentPicker = true },
                            onRemoveParent = ::removeParent,
                            onRemoveChild = ::removeChild,
                        )
                    }
                }
                if (!effectiveIsPull && cards.showRelated && rel != null) {
                    item(key = "related") {
                        RelatedCard(
                            owner = owner, name = name, number = number, issues = rel,
                            canEdit = access.triage, busy = writing,
                            onAdd = { relatedPicker = true },
                            onRemove = ::removeRelated,
                        )
                    }
                }
                if (!effectiveIsPull && cards.showDependencies) {
                    item(key = "dependencies") {
                        IssueDependenciesCard(
                            owner = owner,
                            name = name,
                            number = number,
                            blockedBy = blockers.orEmpty(),
                            blocking = dependents.orEmpty(),
                            canEdit = access.triage,
                            busy = writing,
                            onAdd = { dependencyPicker = true },
                            onRemove = { dependency ->
                                write(onSuccess = {
                                    blockedBy.load(true)
                                    ctx.toast(tr("已移除 Issue 依赖"))
                                }) {
                                    IssueDependencies.removeBlockedBy(owner, name, number, dependency.id)
                                }
                            },
                        )
                    }
                }
                if (showDevelopment) item(key = "development") {
                    LinkedBranchesCard(owner, name, number, branches, access.triage) { creatingBranch = true }
                }
                // PR 只读展示合并后将关闭的 Issue；没有写操作，也不与 Issue 的相关议题混用
                val closingIssues = closing.data
                if (effectiveIsPull && !closingIssues.isNullOrEmpty()) {
                    item(key = "closing-issues") { ClosingIssuesCard(closingIssues) }
                }
                item { Spacer(Modifier.height(8.dp)) }
                val base = "https://github.com/$owner/$name/"
                val me = Session.login
                val bodyListIndex = (timelineOffset - 1).coerceAtLeast(0)
                val bodyCandidate = QuotedSourceCandidate(
                    key = "body",
                    listIndex = bodyListIndex,
                    author = th.issue.user?.login,
                    rawText = th.issue.body ?: th.pull?.body,
                    html = th.issue.bodyHtml ?: th.pull?.bodyHtml,
                    commentId = null,
                    isBody = true,
                )
                fun quote(login: String?, text: String?, sourceUrl: String?, targetId: Long?) {
                    replyQuote = buildReplyQuote(login, text, sourceUrl, targetId)
                    previewComment = false
                    openComposerSignal++
                    ctx.toast(tr("已添加引用"))
                }
                item(key = "body", contentType = "body") {
                    val body = th.issue.body ?: th.pull?.body
                    TimelineCard(
                        th.issue.user, th.issue.createdAt, assoc(th.issue.authorAssociation), th.issue.bodyHtml ?: th.pull?.bodyHtml, base,
                        compactQuotes = true,
                        highlighted = highlightedCard == "body",
                        onTasklistToggle = if (access.editTitle && body != null) { index ->
                            if (!writing) {
                                toggleTasklistCheckbox(body, index)?.let { updated ->
                                    write {
                                        if (effectiveIsPull) GitHub.updatePull(owner, name, number, body = updated)
                                        else GitHub.editIssue(owner, name, number, th.issue.title, updated)
                                    }
                                }
                            }
                        } else null,
                        menu = buildList {
                            add(MenuAction(tr("引用回复")) { quote(th.issue.user?.login, body, url, null) })
                            th.issue.nodeId?.takeIf { th.issue.updatedAt != null && th.issue.updatedAt != th.issue.createdAt }
                                ?.let { id -> add(MenuAction(tr("编辑记录")) { revisionsOf = id to tr("正文编辑记录") }) }
                            // 这里只编辑正文；标题改由标题旁的铅笔直接编辑（见 ThreadHeader）
                            if (th.issue.user?.login == me) add(MenuAction(tr("编辑正文")) { editing = null to body.orEmpty() })
                            add(MenuAction(tr("复制链接")) { ctx.copy(url) })
                        },
                    ) {
                        ReactionBar(th.issue.reactions) { GitHub.toggleReaction(owner, name, number, null, it) }
                    }
                }
                val entries = timelineEntries
                val allQuoteCandidates = buildList {
                    add(bodyCandidate)
                    entries.forEachIndexed { entryIdx, entryItem ->
                        when (entryItem) {
                            is IssueTimelineEntry.Comment -> add(
                                QuotedSourceCandidate(
                                    key = "c${entryItem.value.id}",
                                    listIndex = timelineOffset + entryIdx,
                                    author = entryItem.value.user?.login,
                                    rawText = entryItem.value.body,
                                    html = entryItem.value.bodyHtml,
                                    commentId = entryItem.value.id,
                                ),
                            )
                            is IssueTimelineEntry.Review -> if (!entryItem.value.bodyHtml.isNullOrBlank()) add(
                                QuotedSourceCandidate(
                                    key = "r${entryItem.value.id}",
                                    listIndex = timelineOffset + entryIdx,
                                    author = entryItem.value.user?.login,
                                    rawText = entryItem.value.body,
                                    html = entryItem.value.bodyHtml,
                                    commentId = entryItem.value.id,
                                ),
                            )
                            is IssueTimelineEntry.Event -> Unit
                        }
                    }
                }
                items(entries.size, key = { i ->
                    when (val e = entries[i]) {
                        is IssueTimelineEntry.Comment -> "c${e.value.id}"
                        is IssueTimelineEntry.Review -> "r${e.value.id}"
                        is IssueTimelineEntry.Event -> if (e.value.id != 0L) "e${e.value.id}" else "event:${e.ordinal}"
                    }
                }, contentType = { entries[it].javaClass }) { idx ->
                    val currentListIdx = timelineOffset + idx
                    val priorCandidates = remember(allQuoteCandidates, currentListIdx) {
                        allQuoteCandidates.filter { it.listIndex < currentListIdx }
                    }
                    val quoteResolver = remember(priorCandidates, number) {
                        { quote: com.mobilegh.ui.components.QuoteInfo ->
                            resolveThreadQuoteTarget(quote, priorCandidates, number)?.let { target ->
                                { jumpToThreadCard(target.listIndex, target.key) }
                            }
                        }
                    }
                    TimelineEntryFrame(first = idx == 0, last = idx == entries.lastIndex) {
                        when (val e = entries[idx]) {
                            is IssueTimelineEntry.Comment -> TimelineCard(
                                e.value.user, e.value.createdAt, assoc(e.value.authorAssociation), e.value.bodyHtml, base,
                                commentId = e.value.nodeId, visibility = e.value.nodeId?.let(moderation.comments::get),
                                compactQuotes = true,
                                resolveQuoteJump = quoteResolver,
                                highlighted = highlightedCard == "c${e.value.id}",
                                menu = buildList {
                                    moderation.action(e.value.nodeId)?.let { add(it) }
                                    add(MenuAction(tr("引用回复")) {
                                        quote(e.value.user?.login, e.value.body, e.value.htmlUrl.ifBlank { "$url#issuecomment-${e.value.id}" }, e.value.id)
                                    })
                                    if (e.value.user?.login == me) {
                                        add(MenuAction(tr("编辑")) { editing = e.value.id to e.value.body.orEmpty() })
                                        add(MenuAction(tr("删除"), danger = true) { deleting = e.value.id })
                                    }
                                    e.value.nodeId?.takeIf { e.value.updatedAt != null && e.value.updatedAt != e.value.createdAt }
                                        ?.let { id -> add(MenuAction(tr("编辑记录")) { revisionsOf = id to tr("评论编辑记录") }) }
                                    add(MenuAction(tr("复制链接")) { ctx.copy(e.value.htmlUrl) })
                                },
                            ) {
                                ReactionBar(e.value.reactions) { GitHub.toggleReaction(owner, name, number, e.value.id, it) }
                            }
                            is IssueTimelineEntry.Review -> {
                                val (label, color) = when (e.value.state) {
                                    "APPROVED" -> tr("批准了这些更改") to g.success
                                    "CHANGES_REQUESTED" -> tr("请求修改") to g.danger
                                    "DISMISSED" -> tr("的审查已被驳回") to g.fgMuted
                                    else -> tr("审查了代码") to g.fgMuted
                                }
                                val menu = if (ReviewApi.canDismiss(e.value, access.write, th.pull?.state == "open")) {
                                    listOf(MenuAction(tr("驳回审查"), danger = true, enabled = !writing) { dismissingReview = e.value })
                                } else emptyList()
                                if (!e.value.bodyHtml.isNullOrBlank()) TimelineCard(
                                    e.value.user, e.value.submittedAt, label, e.value.bodyHtml, base, menu = menu,
                                    compactQuotes = true,
                                    resolveQuoteJump = quoteResolver,
                                    highlighted = highlightedCard == "r${e.value.id}",
                                )
                                else {
                                    val icon = when (e.value.state) {
                                        "APPROVED" -> R.drawable.oc_check_circle
                                        "CHANGES_REQUESTED" -> R.drawable.oc_file_diff
                                        else -> R.drawable.oc_eye
                                    }
                                    TimelineAction(icon, color, e.value.user, label, e.value.submittedAt, menu = menu)
                                }
                            }
                            is IssueTimelineEntry.Event -> TimelineEventRow(e.value, owner, name, th.issue, effectiveIsPull)
                        }
                    }
                }
                item(key = "conversation-pages", contentType = "pages") {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        ThreadNextPage(commentsLoader, tr("加载更多评论"))
                        if (effectiveIsPull) ThreadNextPage(reviewsLoader, tr("加载更多审查"))
                        ThreadNextPage(timelineLoader, tr("加载更多时间线事件"))
                    }
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }

    metaKind?.let { k ->
        t?.let { th ->
            MetaDialog(
                k, owner, name, number, th.issue, pull = th.pull, issueType = issueType.data,
                onDismiss = { metaKind = null }, onSaved = ::reload,
            )
        }
    }
    editing?.let { (cid, text) ->
        key(cid) {
            EditDialog(
                if (cid == null) trf("编辑 {0}", if (effectiveIsPull) "Pull Request" else "Issue") else tr("编辑评论"),
                if (cid == null) t?.issue?.title else null, text, "$owner/$name",
                onDismiss = { editing = null }, busy = writing,
            ) { newTitle, newBody ->
                write(onSuccess = { editing = null }, reloadThread = cid == null) {
                    // 只编辑正文时新标题为空，必须沿用原标题，否则会把标题清空
                    if (cid == null) GitHub.editIssue(owner, name, number, newTitle.ifBlank { t?.issue?.title.orEmpty() }, newBody)
                    else applyComment(cid, GitHub.editComment(owner, name, cid, newBody), 0)
                    ctx.toast(tr("已保存"))
                }
            }
        }
    }
    // 标题栏直接编辑：只改标题时不动正文，避免把已有正文再次提交
    editTitle?.let { initial ->
        var value by remember { mutableStateOf(initial) }
        GhDialog(
            tr("编辑标题"), { if (!writing) editTitle = null }, confirm = if (writing) tr("保存中…") else tr("保存"),
            confirmEnabled = !writing && value.isNotBlank() && value.trim() != t?.issue?.title,
            onConfirm = {
                val title = value.trim()
                write(onSuccess = { editTitle = null }) {
                    Api.exec("PATCH", "/repos/$owner/$name/issues/$number", buildJsonObject { put("title", title) })
                    IssueLocalChanges.recordTitle(owner, name, number, title)
                    RepoWrite.changed(owner, name, RepoWrite.ISSUES)
                    ctx.toast(tr("标题已更新"))
                }
            },
        ) {
            GhField(value, { if (!writing) value = it }, tr("标题"), allowEmoji = true)
        }
    }
    if (copilotConfirm) GhDialog(tr("指派给 Copilot"), { copilotConfirm = false }, confirm = tr("指派"), onConfirm = {
        copilotConfirm = false
        copilotBusy = true
        entry.act({ copilotBusy = false; ctx.toast(it) }) {
            when (CopilotAssign.assign(owner, name, number)) {
                CopilotAssign.Result.Assigned -> { ctx.toast(tr("已指派给 Copilot。它会创建分支并提交 PR。")); reload() }
                CopilotAssign.Result.AlreadyAssigned -> ctx.toast(tr("这个 Issue 已指派给 Copilot"))
                CopilotAssign.Result.Unavailable -> copilotUnavailable = true
            }
            copilotBusy = false
        }
    }) {
        Row(verticalAlignment = Alignment.Top) {
            Oc(R.drawable.oc_copilot, g.fg, 20.dp)
            Spacer(Modifier.width(10.dp))
            Text(tr("Copilot 会根据这个 Issue 修改代码，提交 PR 请你审查。任务会消耗 Copilot 额度，可能产生费用。"), fontSize = 14.sp, color = g.fg)
        }
    }
    if (copilotUnavailable) GhDialog(tr("无法指派给 Copilot"), { copilotUnavailable = false }, confirm = tr("查看文档"), onConfirm = {
        copilotUnavailable = false
        ExternalLinkDialog.show(CopilotAssign.DOCS_URL)
    }) {
        Text(
            tr("仓库未启用 Copilot 编程助手，或你的账号没有使用权限。你需要订阅 Copilot Pro、Pro+、Business 或 Enterprise。组织仓库还需要管理员在组织策略中启用此功能。"),
            fontSize = 14.sp, color = g.fg,
        )
    }
    deleting?.let { cid ->
        GhDialog(tr("删除评论"), { if (!writing) deleting = null }, confirm = if (writing) tr("删除中…") else tr("删除"), danger = true, confirmEnabled = !writing, onConfirm = {
            write(onSuccess = { deleting = null }, reloadThread = false) {
                GitHub.deleteComment(owner, name, cid)
                applyComment(cid, null, -1)
                ctx.toast(tr("已删除"))
            }
        }) { Text(tr("删除后无法恢复。"), color = g.fg) }
    }
    t?.issue?.nodeId?.let { currentNodeId ->
        if (childPicker) IssueHierarchyPicker(
            owner, name, currentNodeId, hierarchy.data?.subIssues.orEmpty(), tr("添加子 Issue"), writing,
            onDismiss = { if (!writing) childPicker = false }, onPick = ::addChild,
        )
        if (parentPicker) IssueHierarchyPicker(
            owner, name, currentNodeId, hierarchy.data?.subIssues.orEmpty(), tr("设置父 Issue"), writing,
            onDismiss = { if (!writing) parentPicker = false }, onPick = ::replaceParent,
        )
    }
    if (relatedPicker) RelatedIssuePicker(
        owner, name, number, related.data.orEmpty(), busy = writing,
        onDismiss = { if (!writing) relatedPicker = false },
        onPick = ::addRelated,
    )
    if (dependencyPicker) RelatedIssuePicker(
        owner, name, number, (blockedBy.data.orEmpty() + blocking.data.orEmpty()).map { dependency ->
            Issue(
                id = dependency.id,
                number = dependency.number,
                title = dependency.title,
                state = dependency.state,
                htmlUrl = dependency.htmlUrl,
                repositoryUrl = dependency.repositoryUrl,
            )
        },
        busy = writing,
        onDismiss = { if (!writing) dependencyPicker = false },
        onPick = { issue ->
            write(onSuccess = {
                dependencyPicker = false
                blockedBy.load(true)
                ctx.toast(tr("已添加阻塞依赖"))
            }) {
                IssueDependencies.addBlockedBy(owner, name, number, issue.id)
            }
        },
    )
    stateChange?.let { change ->
        GhDialog(
            change.title, { if (!writing) stateChange = null }, confirm = if (writing) tr("处理中…") else change.confirm,
            danger = change.danger, confirmEnabled = !writing,
            onConfirm = {
                write(onSuccess = { stateChange = null }) {
                    change.action()
                    refreshIssueList()
                }
            },
        ) { Text(change.message, color = g.fg) }
    }

    val pr = t?.pull
    if (pickingTeam && pr != null && pr.state == "open" && access.editMeta) {
        TeamReviewDialog(owner, name, pr.requestedTeams, writing, { pickingTeam = false }) { slug, add ->
            write(onSuccess = { pickingTeam = false; ctx.toast(tr("已更新")) }) {
                ReviewApi.requestTeam(owner, name, number, slug, add)
            }
        }
    }
    if (mergeDialog && pr != null) MergeDialog(pr, repo.data ?: pr.base.repo, busy = writing, onDismiss = { mergeDialog = false }) { m ->
        write {
            GitHub.merge(owner, name, number, m.method, m.title, m.message, pr.head.sha)
            mergeDialog = false
            val repo = pr.head.repo
            if (m.deleteBranch && repo != null) {
                val err = try {
                    GitHub.deleteBranch(repo.owner.login, repo.name, pr.head.ref)
                    null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    e
                }
                ctx.toast(if (err == null) trf("已合并并删除分支 {0}", pr.head.ref) else trf("已合并，但删除分支失败：{0}", err.message))
            } else {
                ctx.toast(tr("已合并"))
            }
        }
    }
    if (autoMergeDialog && pr != null) AutoMergeDialog(busy = writing, methods = (repo.data ?: pr.base.repo).mergeMethods(), onDismiss = { autoMergeDialog = false }) { method ->
        autoMergeDialog = false
        write {
            RepoGovernance.setAutoMerge(pr.nodeId, method)
            ctx.toast(tr("已开启自动合并"))
        }
    }
    if (reviewDialog) ReviewDialog(
        owner, name, number, busy = writing, draft = reviewDraft,
        onDismiss = { reviewDialog = false },
        onDiscard = {
            write(onSuccess = { reviewDialog = false }) {
                GitHub.discardPendingReview(owner, name, number)
                ctx.toast(tr("已放弃待提交审查"))
            }
        },
    ) { ev, body ->
        write(onSuccess = {
            reviewDialog = false
            // 只有提交成功后才清除草稿
            reviewDraft.submitted(DraftValue(body = body))
        }) { GitHub.submitReview(owner, name, number, ev, body); ctx.toast(tr("审查已提交")) }
    }
}

@Composable
private fun LinkedBranchesCard(
    owner: String, name: String, number: Int, branches: List<LinkedBranch>, canCreate: Boolean, create: () -> Unit,
) {
    val g = Gh.c
    val nav = LocalNav.current
    var expanded by rememberSaveable(owner, name, number) { mutableStateOf(branches.isNotEmpty()) }
    val shape = RoundedCornerShape(6.dp)
    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().clip(shape).border(1.dp, g.border, shape)) {
        Row(Modifier.fillMaxWidth().background(g.canvasSubtle).clickable { expanded = !expanded }.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Oc(R.drawable.oc_git_branch, g.fgMuted)
            Text(tr("开发"), Modifier.weight(1f), color = g.fg, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            if (branches.isNotEmpty()) Text(branches.size.toString(), color = g.fgMuted, fontSize = 12.sp)
            Oc(if (expanded) R.drawable.oc_chevron_down else R.drawable.oc_chevron_right, g.fgMuted)
        }
        if (expanded) {
            branches.forEach { branch ->
                Text("${branch.owner}/${branch.repo} · ${branch.ref}", Modifier.fillMaxWidth().clickable {
                    nav.push(Screen.Files(branch.owner, branch.repo, "", branch.ref))
                }.padding(12.dp), color = g.accent, fontSize = 13.sp)
            }
            if (canCreate) com.mobilegh.ui.components.SectionActionChip(tr("新建关联分支"), Modifier.padding(12.dp), onClick = create)
        }
    }
}

/**
 * Issue 侧栏的「相关」卡片：列出与当前议题关联的议题，可跳转、添加、移除。
 * 跨仓库的关联显示 owner/name#123（与 GitHub 网页一致）。
 */
@Composable
private fun RelatedCard(
    owner: String,
    name: String,
    number: Int,
    issues: List<Issue>,
    canEdit: Boolean,
    busy: Boolean,
    onAdd: () -> Unit,
    onRemove: (Issue) -> Unit,
) {
    val g = Gh.c
    val nav = LocalNav.current
    val shape = RoundedCornerShape(6.dp)
    var expanded by rememberSaveable(owner, name, number, init = ::newIssueCardExpansion)
    Column(
        Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth()
            .animateContentSize()
            .clip(shape)
            .background(g.canvas, shape)
            .border(1.dp, g.border, shape),
    ) {
        Row(
            Modifier.fillMaxWidth()
                .background(g.canvasSubtle)
                .clickable { expanded = !expanded }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Oc(R.drawable.oc_link, g.fgMuted, 16.dp)
            Spacer(Modifier.width(8.dp))
            Text(tr("相关 Issue"), fontSize = 13.sp, color = g.fg, fontWeight = FontWeight.SemiBold)
            if (!expanded && issues.isNotEmpty()) {
                Spacer(Modifier.width(8.dp))
                Text(trf("{0} 项", issues.size), fontSize = 12.sp, color = g.fgMuted)
            }
            Spacer(Modifier.weight(1f))
            if (expanded && canEdit) {
                com.mobilegh.ui.components.SectionActionChip(tr("添加"), enabled = !busy, onClick = onAdd)
                Spacer(Modifier.width(8.dp))
            }
            Oc(if (expanded) R.drawable.oc_chevron_down else R.drawable.oc_chevron_right, g.fgMuted, 16.dp)
        }
        if (expanded) {
            HDivider()
            if (issues.isEmpty()) {
                Text(
                    tr("还没有关联的 Issue"),
                    Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    fontSize = 13.sp, color = g.fgMuted,
                )
            } else {
                issues.forEachIndexed { index, issue ->
                    if (index > 0) HDivider(Modifier.padding(start = 12.dp))
                    val open = issue.state == "open"
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            val (o, n) = relatedIssueRepo(issue, owner, name)
                            nav.push(Screen.IssueDetail(o, n, issue.number, issue.pullRequest != null))
                        }.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Oc(if (open) R.drawable.oc_issue_opened else R.drawable.oc_issue_closed, if (open) g.success else g.done, 16.dp)
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                relatedIssueLabel(issue, owner, name),
                                fontSize = 12.sp, color = g.fgMuted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            Text(issue.title, fontSize = 14.sp, color = g.fg, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        if (canEdit) {
                            Spacer(Modifier.width(4.dp))
                            OcButton(
                                R.drawable.oc_x_circle, { onRemove(issue) },
                                tint = g.fgMuted, enabled = !busy, description = tr("取消关联此 Issue"),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 选择要关联的议题：只在当前仓库内搜索，排除当前议题与已经关联的条目 */
@Composable
private fun RelatedIssuePicker(
    owner: String,
    name: String,
    current: Int,
    existing: List<Issue>,
    busy: Boolean,
    onDismiss: () -> Unit,
    onPick: (Issue) -> Unit,
) {
    val g = Gh.c
    val ctx = rememberCtx()
    val scope = LocalEntry.current.scope
    var text by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Issue>?>(null) }
    var searching by remember { mutableStateOf(false) }

    fun search() {
        if (searching) return
        searching = true
        scope.launch {
            try {
                val query = "repo:$owner/$name ${text.trim()} is:issue".trim()
                results = GitHub.searchIssues(query, 1).items
                    .filter { it.number != current && existing.none { e -> e.id == it.id } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                ctx.toast(e.friendly())
            } finally {
                searching = false
            }
        }
    }

    GhDialog(
        tr("关联 Issue"), { if (!busy) onDismiss() },
        confirm = if (searching) tr("搜索中…") else tr("搜索"),
        confirmEnabled = !searching && !busy,
        onConfirm = { search() },
    ) {
        Column(Modifier.heightIn(max = 420.dp)) {
            GhField(text, { text = it }, tr("搜索仓库内的 Issue"), enabled = !busy)
            Spacer(Modifier.height(8.dp))
            val found = results
            when {
                searching -> Text(tr("搜索中…"), fontSize = 13.sp, color = g.fgMuted)
                found == null -> Text(tr("输入关键词搜索，或留空查看可关联的 Issue"), fontSize = 13.sp, color = g.fgMuted)
                found.isEmpty() -> Text(tr("没有可添加的 Issue"), fontSize = 13.sp, color = g.fgMuted)
                else -> ScrollbarLazyColumn(Modifier.heightIn(max = 340.dp)) {
                    items(found, key = { it.id }) { issue ->
                        val open = issue.state == "open"
                        Row(
                            Modifier.fillMaxWidth().clickable(enabled = !busy) { onPick(issue) }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Oc(if (open) R.drawable.oc_issue_opened else R.drawable.oc_issue_closed, if (open) g.success else g.done, 16.dp)
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text("#${issue.number}", fontSize = 12.sp, color = g.fgMuted)
                                Text(issue.title, fontSize = 14.sp, color = g.fg, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ThreadHeader(
    owner: String, name: String, th: IssueThread,
    editable: Boolean, canUpdateBranch: Boolean,
    onEditTitle: () -> Unit, onReady: () -> Unit, onUpdateBranch: () -> Unit,
) {
    val g = Gh.c
    val nav = LocalNav.current
    val i = th.issue
    val pr = th.pull
    val st = issueState(i.state, i.stateReason, pr != null || i.pullRequest != null, pr?.merged == true || i.pullRequest?.mergedAt != null, pr?.draft ?: i.draft)
    Column(Modifier.fillMaxWidth().padding(16.dp)) {
        Text(
            "$owner/$name", fontSize = 13.sp, color = g.fgMuted,
            modifier = Modifier.clickable { nav.push(Screen.Repo(owner, name)) },
        )
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.Top) {
            SelectionContainer(Modifier.weight(1f).clipToBounds()) {
                MdText(i.title, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, linkLongPress = false)
            }
            if (editable) OcButton(R.drawable.oc_pencil, onEditTitle, description = tr("编辑标题和正文"))
        }
        Spacer(Modifier.height(10.dp))
        com.mobilegh.ui.components.MetadataRow {
            StateBadge(st)
            Text(trf("{0} 开启于 {1}", i.user?.login ?: "", relTime(i.createdAt)), fontSize = 13.sp)
            com.mobilegh.ui.components.IconText(R.drawable.oc_comment, trf("{0} 条评论", i.comments))
        }
        if (pr != null) {
            Spacer(Modifier.height(12.dp))
            Column(
                Modifier.fillMaxWidth().background(g.canvasSubtle, RoundedCornerShape(6.dp)).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    trf("{0} 个提交：{1} → {2}", pr.commits, pr.head.label, pr.base.ref),
                    fontSize = 13.sp, fontFamily = FontFamily.Monospace, color = g.accent,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(trf("{0} 个文件  ", pr.changedFiles), fontSize = 13.sp, color = g.fg)
                    Text("+${pr.additions} ", fontSize = 13.sp, color = g.success, fontWeight = FontWeight.SemiBold)
                    Text("−${pr.deletions}", fontSize = 13.sp, color = g.danger, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.weight(1f))
                    // 本机记录的「已查看」文件数（文件页里逐个勾选）
                    val viewed = remember(Session.viewedRevision, Session.login) { Session.viewedFiles(owner, name, pr.number).size }
                    if (pr.changedFiles > 0) Text(
                        trf("{0}/{1} 个文件已查看", viewed.coerceAtMost(pr.changedFiles), pr.changedFiles),
                        fontSize = 12.sp, color = if (viewed >= pr.changedFiles) g.success else g.fgMuted,
                    )
                }
                th.checks?.let { c ->
                    ChecksSummaryRow(c) { nav.push(Screen.PullChecks(owner, name, pr.number, pr.head.sha)) }
                }
                if (pr.state == "open") {
                    val (txt, c, icon) = when (pr.mergeableState) {
                        "clean" -> Triple(tr("可以合并"), g.success, R.drawable.oc_check)
                        "dirty" -> Triple(tr("请先解决冲突再合并"), g.danger, R.drawable.oc_x)
                        "blocked" -> Triple(tr("分支保护规则要求先通过审查或检查"), g.attention, R.drawable.oc_circle_slash)
                        "behind" -> Triple(tr("落后于目标分支"), g.attention, R.drawable.oc_git_branch)
                        "unstable" -> Triple(tr("有检查未通过"), g.attention, R.drawable.oc_alert)
                        "draft" -> Triple(tr("草稿状态"), g.fgMuted, R.drawable.oc_git_pull_request_draft)
                        else -> Triple(tr("正在检查合并状态…"), g.fgMuted, R.drawable.oc_clock)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Oc(icon, c, 14.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(txt, fontSize = 13.sp, color = c, fontWeight = FontWeight.Medium)
                    }
                    if (pr.mergeableState == "behind" && canUpdateBranch) {
                        GhButton(tr("更新分支"), Modifier.fillMaxWidth(), icon = R.drawable.oc_git_branch, onClick = onUpdateBranch)
                    }
                } else if (pr.merged) {
                    Text(trf("已由 {0} 于 {1} 合并", pr.mergedBy?.login ?: "", relTime(pr.mergedAt)), fontSize = 13.sp, color = g.done)
                }
                if (pr.draft && pr.state == "open") {
                    Text(tr("草稿 PR 需先标记为可评审才能合并。标记后，审查者会收到通知。"), fontSize = 12.sp, color = g.fgMuted)
                    GhButton(tr("标记为可评审"), Modifier.fillMaxWidth(), primary = true, icon = R.drawable.oc_eye, onClick = onReady)
                }
                ButtonRowAdaptive {
                    GhButton(tr("文件变更"), icon = R.drawable.oc_file_diff) { nav.push(Screen.PullFiles(owner, name, pr.number)) }
                    GhButton(trf("提交 ({0})", pr.commits), icon = R.drawable.oc_git_commit) { nav.push(Screen.PullCommits(owner, name, pr.number)) }
                    GhButton(tr("浏览分支"), icon = R.drawable.oc_code) {
                        val repo = pr.head.repo
                        if (repo != null) nav.push(Screen.Files(repo.owner.login, repo.name, "", pr.head.ref))
                    }
                }
            }
        }
    }
    HDivider()
}

private fun assoc(a: String?): String? = when (a) {
    "OWNER" -> tr("所有者")
    "MEMBER" -> tr("成员")
    "COLLABORATOR" -> tr("协作者")
    "CONTRIBUTOR" -> tr("贡献者")
    "FIRST_TIME_CONTRIBUTOR" -> tr("首次贡献")
    else -> null
}

private class MergeRequest(val method: String, val title: String, val message: String, val deleteBranch: Boolean)

/** 合并：方式 + 提交标题/说明（变基合并不生成合并提交，故不显示）+ 合并后删除分支 */
@Composable
private fun MergeDialog(pr: Pull, base: com.mobilegh.data.Repo?, busy: Boolean, onDismiss: () -> Unit, onMerge: (MergeRequest) -> Unit) {
    val g = Gh.c
    val methods = base.mergeMethods()
    var method by remember(methods) { mutableStateOf(methods.firstOrNull()?.lowercase().orEmpty()) }
    fun defaultTitle(m: String) = when (m) {
        "squash" -> "${pr.title} (#${pr.number})"
        else -> "Merge pull request #${pr.number} from ${pr.head.label.replaceFirst(':', '/')}"
    }
    fun defaultMessage(m: String) = if (m == "squash") "" else pr.title
    var title by remember(methods) { mutableStateOf(defaultTitle(method)) }
    var message by remember(methods) { mutableStateOf(defaultMessage(method)) }
    var edited by remember { mutableStateOf(false) }
    // 只有分支在同一仓库、或在自己的 Fork 里时才能删除
    val repo = pr.head.repo
    val sameRepo = repo != null && repo.fullName.equals(base?.fullName, true)
    val canDelete = repo != null && !(sameRepo && base?.deleteBranchOnMerge == true) && (sameRepo || repo.owner.login.equals(Session.login, true)) &&
        pr.head.ref != repo.defaultBranch
    var deleteBranch by remember { mutableStateOf(false) }
    GhDialog(
        trf("合并 #{0}", pr.number), { if (!busy) onDismiss() }, confirm = if (busy) tr("合并中…") else tr("确认合并"),
        confirmEnabled = !busy && method.isNotEmpty() && (method == "rebase" || title.isNotBlank()),
        onConfirm = { onMerge(MergeRequest(method, if (method == "rebase") "" else title.trim(), if (method == "rebase") "" else message, deleteBranch && canDelete)) },
    ) {
        Column(Modifier.heightIn(max = 480.dp).verticalScrollWithBar()) {
            listOf("merge" to tr("创建合并提交"), "squash" to tr("压缩合并（Squash）"), "rebase" to tr("变基合并（Rebase）")).forEach { (k, v) ->
                if (k.uppercase() in methods) RadioRow(method == k, v, enabled = !busy) {
                    method = k
                    if (!edited) {
                        title = defaultTitle(k)
                        message = defaultMessage(k)
                    }
                }
            }
            if (method != "rebase") {
                Spacer(Modifier.height(8.dp))
                GhField(title, { if (!busy) { title = it; edited = true } }, tr("提交标题"), allowEmoji = true)
                Spacer(Modifier.height(8.dp))
                GhField(message, { if (!busy) { message = it; edited = true } }, tr("提交说明（可选）"), singleLine = false, minLines = 2, allowEmoji = true)
            } else {
                Text(tr("变基合并会把每个提交依次应用到目标分支，不生成合并提交。"), fontSize = 12.sp, color = g.fgMuted, modifier = Modifier.padding(top = 4.dp))
            }
            if (canDelete) {
                Spacer(Modifier.height(4.dp))
                Row(Modifier.fillMaxWidth().clickable(enabled = !busy) { deleteBranch = !deleteBranch }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(deleteBranch, { deleteBranch = it }, enabled = !busy)
                    Column {
                        Text(tr("合并后删除分支"), fontSize = 14.sp, color = g.fg)
                        Text(pr.head.ref, fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = g.fgMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (pr.mergeableState == "dirty") Text(tr("仍有冲突，合并可能失败"), color = g.danger, fontSize = 13.sp)
        }
    }
}

/** 审查者及其最新状态：已请求但未审查的为 null */
internal fun reviewerStates(pr: Pull, reviews: List<Review>): List<Pair<User, String?>> {
    val latest = LinkedHashMap<String, Pair<User, String?>>()
    // The reviews endpoint returns chronological pages.
    reviews.asSequence().filter {
        it.state != "PENDING" && it.user != null && it.user.login.isNotBlank() && !it.user.login.equals(pr.user?.login, true)
    }
        .forEach { r ->
            // 「仅评论」不覆盖之前的批准/请求修改，与 GitHub 侧栏一致
            val key = r.user!!.login.lowercase()
            val prev = latest[key]?.second
            if (r.state != "COMMENTED" || prev == null || prev == "COMMENTED") latest[key] = r.user to r.state
        }
    pr.requestedReviewers.forEach { u ->
        if (u.login.isNotBlank() && !u.login.equals(pr.user?.login, true)) latest[u.login.lowercase()] = u to null
    }
    return latest.values.toList()
}

internal fun mergePullReviewers(pr: Pull, paged: List<PullReviewer>): List<Pair<User, String?>> {
    val byLogin = LinkedHashMap<String, Pair<User, String?>>()
    paged.forEach { entry ->
        if (entry.user.login.isNotBlank() && !entry.user.login.equals(pr.user?.login, true)) {
            byLogin[entry.user.login.lowercase()] = entry.user to entry.state
        }
    }
    pr.requestedReviewers.forEach { u ->
        if (u.login.isNotBlank() && !u.login.equals(pr.user?.login, true)) {
            byLogin[u.login.lowercase()] = u to null
        }
    }
    return byLogin.values.toList()
}

@Composable
private fun ReviewDialog(
    owner: String, name: String, number: Int,
    busy: Boolean, draft: DraftController,
    onDismiss: () -> Unit, onDiscard: () -> Unit, onSubmit: (String, String) -> Unit,
) {
    val g = Gh.c
    var ev by remember { mutableStateOf("APPROVE") }
    var body by remember { mutableStateOf(draft.initial.body) }
    // 当前用户的待提交审查：提交时其中的行内评论会一并发布。读取失败时不显示提示行
    var pending by remember { mutableStateOf<PendingReview?>(null) }
    var confirmDiscard by remember { mutableStateOf(false) }
    LaunchedEffect(owner, name, number) {
        pending = try {
            GitHub.pendingReview(owner, name, number)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            null
        }
    }
    GhDialog(
        tr("提交审查"), { if (!busy) onDismiss() }, confirm = if (busy) tr("提交中…") else tr("提交"),
        confirmEnabled = !busy && (ev == "APPROVE" || body.isNotBlank()),
        onConfirm = { onSubmit(ev, body) },
    ) {
        Column {
            pending?.let { p ->
                PendingReviewLine(p.commentCount) { if (!busy) confirmDiscard = true }
                Spacer(Modifier.height(8.dp))
            }
            GhField(body, { if (!busy) body = it }, tr("审查意见"), singleLine = false, minLines = 3, allowEmoji = true)
            DraftBinding(draft, DraftValue(body = body))
            Spacer(Modifier.height(8.dp))
            listOf("APPROVE" to tr("批准"), "REQUEST_CHANGES" to tr("要求修改"), "COMMENT" to tr("仅评论")).forEach { (k, v) ->
                Row(Modifier.fillMaxWidth().clickable(enabled = !busy) { ev = k }, verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(ev == k, { ev = k }, enabled = !busy)
                    Text(v, color = g.fg)
                }
            }
        }
    }
    if (confirmDiscard) DiscardPendingReviewDialog(
        onDismiss = { confirmDiscard = false },
        onConfirm = {
            confirmDiscard = false
            pending = null
            onDiscard()
        },
    )
}

/** 编辑记录：列出正文 / 评论的历史版本，最新在前；内容与网页版 "Viewing edit" 一致 */
@Composable
private fun EditHistoryDialog(nodeId: String, title: String, onDismiss: () -> Unit) {
    val g = Gh.c
    val scope = rememberCoroutineScope()
    var result by remember(nodeId) { mutableStateOf<Result<List<ContentEdits.Revision>>?>(null) }
    var pendingDelete by remember { mutableStateOf<ContentEdits.Revision?>(null) }
    var deleting by remember { mutableStateOf(false) }
    var deleteError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(nodeId) { result = runCatching { ContentEdits.load(nodeId) } }
    val loaded = result

    pendingDelete?.let { target ->
        GhDialog(
            title = tr("删除历史版本？"),
            onDismiss = { if (!deleting) pendingDelete = null },
            confirm = if (deleting) tr("删除中…") else tr("删除"),
            danger = true,
            confirmEnabled = !deleting,
            onConfirm = {
                deleting = true
                deleteError = null
                scope.launch {
                    try {
                        ContentEdits.delete(target.id)
                        result = Result.success(ContentEdits.applyLocalDelete(result?.getOrNull().orEmpty(), target.id, Session.login ?: "mobilegh"))
                        pendingDelete = null
                    } catch (_: WebSessionMissing) {
                        deleteError = tr("验证当前账号后，请再次确认删除。")
                        GitHubWebLogin.verify { deleteError = null }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        deleteError = e.message ?: tr("删除失败")
                    } finally {
                        deleting = false
                    }
                }
            },
        ) {
            Column(Modifier.fillMaxWidth()) {
                Text(tr("这个版本的正文会被永久删除，无法恢复。编辑者和编辑时间会保留。"), fontSize = 13.sp, color = g.fg)
                deleteError?.let { err ->
                    Spacer(Modifier.height(8.dp))
                    Text(err, fontSize = 12.sp, color = g.danger)
                }
            }
        }
    }

    GhDialog(title, onDismiss, confirm = tr("关闭"), onConfirm = onDismiss) {
        when {
            loaded == null -> Loading(Modifier.fillMaxWidth().heightIn(min = 80.dp))
            loaded.isFailure -> Text(loaded.exceptionOrNull()?.message ?: tr("加载失败"), fontSize = 13.sp, color = g.danger)
            loaded.getOrNull().isNullOrEmpty() -> Text(tr("没有编辑记录"), fontSize = 13.sp, color = g.fgMuted)
            else -> Column(Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScrollWithBar()) {
                val list = loaded.getOrThrow()
                list.forEachIndexed { i, r ->
                    if (i > 0) HDivider()
                    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val timeText = when {
                                r.isDeleted -> trf("{0} 编辑于 {1}（已删除）", r.editor ?: "—", relTime(r.createdAt))
                                i == 0 -> trf("{0} 编辑于 {1}（最新）", r.editor ?: "—", relTime(r.createdAt))
                                else -> trf("{0} 编辑于 {1}", r.editor ?: "—", relTime(r.createdAt))
                            }
                            Text(timeText, fontSize = 12.sp, color = g.fgMuted)

                            if (!r.isDeleted && i > 0 && r.id.isNotBlank() && (r.editor.isNullOrBlank() || r.editor.equals(Session.login, ignoreCase = true))) {
                                Text(
                                    tr("删除此版本"),
                                    Modifier.clickable { pendingDelete = r }.padding(start = 8.dp, top = 2.dp, bottom = 2.dp),
                                    fontSize = 12.sp,
                                    color = g.danger,
                                )
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        if (r.isDeleted) {
                            Text(
                                tr("这个版本的正文已删除"),
                                fontSize = 13.sp,
                                fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                                color = g.fgMuted,
                            )
                        } else {
                            MdText(r.body.orEmpty(), fontSize = 14.sp, lineHeight = 20.sp, color = g.fg)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun IssueDependenciesCard(
    owner: String,
    name: String,
    number: Int,
    blockedBy: List<IssueDependency>,
    blocking: List<IssueDependency>,
    canEdit: Boolean,
    busy: Boolean,
    onAdd: () -> Unit,
    onRemove: (IssueDependency) -> Unit,
) {
    val g = Gh.c
    val nav = LocalNav.current
    val shape = RoundedCornerShape(6.dp)
    var expanded by rememberSaveable(owner, name, number, init = ::newIssueCardExpansion)
    val depTotal = blockedBy.size + blocking.size
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            .animateContentSize()
            .clip(shape)
            .background(g.canvas, shape)
            .border(1.dp, g.border, shape),
    ) {
        Row(
            Modifier.fillMaxWidth()
                .background(g.canvasSubtle)
                .clickable { expanded = !expanded }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Oc(R.drawable.oc_git_branch, g.fgMuted, 16.dp)
            Spacer(Modifier.width(8.dp))
            Text(tr("Issue 依赖"), fontSize = 13.sp, color = g.fg, fontWeight = FontWeight.SemiBold)
            if (!expanded && depTotal > 0) {
                Spacer(Modifier.width(8.dp))
                Text(trf("{0} 项", depTotal), fontSize = 12.sp, color = g.fgMuted)
            }
            Spacer(Modifier.weight(1f))
            if (expanded && canEdit) {
                com.mobilegh.ui.components.SectionActionChip(tr("添加阻塞"), enabled = !busy, onClick = onAdd)
                Spacer(Modifier.width(8.dp))
            }
            Oc(if (expanded) R.drawable.oc_chevron_down else R.drawable.oc_chevron_right, g.fgMuted, 16.dp)
        }
        if (expanded) {
            HDivider()
            DependencyRows(
                label = tr("被以下 Issue 阻塞"),
                items = blockedBy,
                owner = owner,
                name = name,
                canEdit = canEdit,
                busy = busy,
                onRemove = onRemove,
                onOpen = { dependency ->
                    val (targetOwner, targetName) = relatedIssueRepo(
                        Issue(repositoryUrl = dependency.repositoryUrl), owner, name,
                    )
                    nav.push(Screen.IssueDetail(targetOwner, targetName, dependency.number, false))
                },
            )
            DependencyRows(
                label = tr("阻塞以下 Issue"),
                items = blocking,
                owner = owner,
                name = name,
                canEdit = false,
                busy = busy,
                onRemove = {},
                onOpen = { dependency ->
                    val (targetOwner, targetName) = relatedIssueRepo(
                        Issue(repositoryUrl = dependency.repositoryUrl), owner, name,
                    )
                    nav.push(Screen.IssueDetail(targetOwner, targetName, dependency.number, false))
                },
            )
        }
    }
}

@Composable
private fun DependencyRows(
    label: String,
    items: List<IssueDependency>,
    owner: String,
    name: String,
    canEdit: Boolean,
    busy: Boolean,
    onRemove: (IssueDependency) -> Unit,
    onOpen: (IssueDependency) -> Unit,
) {
    val g = Gh.c
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        Text(label, fontSize = 12.sp, color = g.fgMuted)
        if (items.isEmpty()) {
            Text(tr("暂无"), Modifier.padding(vertical = 6.dp), fontSize = 13.sp, color = g.fgMuted)
        } else {
            items.forEachIndexed { index, dependency ->
                if (index > 0) HDivider()
                Row(
                    Modifier.fillMaxWidth().clickable { onOpen(dependency) }.padding(vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Oc(
                        if (dependency.state == "open") R.drawable.oc_issue_opened else R.drawable.oc_issue_closed,
                        if (dependency.state == "open") g.attention else g.done,
                        15.dp,
                    )
                    Spacer(Modifier.width(7.dp))
                    Column(Modifier.weight(1f)) {
                        Text("#${dependency.number}", fontSize = 12.sp, color = g.fgMuted)
                        Text(dependency.title, fontSize = 13.sp, color = g.fg, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    if (canEdit) {
                        OcButton(
                            R.drawable.oc_x_circle,
                            { onRemove(dependency) },
                            tint = g.fgMuted,
                            enabled = !busy,
                            description = tr("移除 Issue 依赖"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun <T> Pager<T>.threadSnapshot(): List<T> =
    remember(this, contentVersion, items.size) { items.toList() }

@Composable
internal fun ThreadNextPage(pager: Pager<*>, label: String) {
    when {
        pager.error != null -> InlineError("$label · ${pager.error}", Modifier.padding(16.dp)) { pager.retry() }
        pager.loading -> Loading(Modifier.fillMaxWidth().height(48.dp))
        pager.canLoadMore -> Box(Modifier.padding(vertical = 8.dp)) {
            SectionActionChip(label) { pager.loadMore() }
        }
    }
}

internal fun Comment.withDisplayBody(): Comment =
    if (!bodyHtml.isNullOrBlank() || body.isNullOrBlank()) this
    else copy(bodyHtml = "<p>" + com.mobilegh.ui.components.escapeHtml(body).replace("\n", "<br>") + "</p>")

@Composable
internal fun PrewarmComments(rows: List<Comment>, version: Int, baseUrl: String, imageMaxDim: Int = 1024) {
    val warmed = remember(version) { intArrayOf(0) }
    LaunchedEffect(version, rows.size, imageMaxDim) {
        val window = commentWarmupWindow(rows, warmed[0])
        warmed[0] = rows.size
        // 评论里的截图也常常出现在打开详情后的第一屏，按目标宽度桶预解码可直接命中内存缓存；跳过引用块中的重复图片。
        HtmlParser.prewarm(
            window,
            baseUrl,
            imageBudget = 12,
            decodeImages = true,
            skipQuotes = true,
            imageMaxDim = imageMaxDim,
        )
    }
}
