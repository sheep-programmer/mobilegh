package com.mobilegh.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.GitHub
import com.mobilegh.data.Pull
import com.mobilegh.data.PullReviewer
import com.mobilegh.data.Repo
import com.mobilegh.data.RepoWrite
import com.mobilegh.data.Review
import com.mobilegh.data.Session
import com.mobilegh.data.ThreadAccess
import com.mobilegh.data.repoGroup
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.nav.Loader
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.PageMetadata
import com.mobilegh.nav.Pager
import com.mobilegh.nav.PagerPage
import com.mobilegh.nav.rememberBrowseLoader
import com.mobilegh.nav.rememberBrowsePager
import com.mobilegh.nav.retain
import com.mobilegh.nav.sameAccount
import com.mobilegh.nav.write
import com.mobilegh.ui.components.CompactSearchField
import com.mobilegh.ui.components.EmptyState
import com.mobilegh.ui.components.FieldAction
import com.mobilegh.ui.components.GhButton
import com.mobilegh.ui.components.HDivider
import com.mobilegh.ui.components.InlineError
import com.mobilegh.ui.components.LoadBox
import com.mobilegh.ui.components.Loading
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.RegisterScrollTop
import com.mobilegh.ui.components.ScrollbarLazyColumn
import com.mobilegh.ui.components.UserItem
import com.mobilegh.ui.components.boxedItems
import com.mobilegh.ui.components.rememberCtx
import com.mobilegh.ui.components.toast
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.delay

private fun canReadLatest(isPull: Boolean) = isPull && Session.token != null && !Session.authExpired

private fun reviewKey(owner: String, name: String, number: Int, isPull: Boolean) =
    "pull-review-data:$owner/$name:$number:$isPull:${canReadLatest(isPull)}"

internal class PullReviewData(
    val pull: Loader<Pull?>,
    val reviews: Pager<Review>,
    val latest: Pager<PullReviewer>?,
    val repo: Loader<Repo>,
) {
    // Fall back to REST on an initial GraphQL failure. Later errors keep the loaded window and cursor.
    val active: Pager<*> get() = latest?.takeIf { it.error == null || it.items.isNotEmpty() } ?: reviews

    @Composable
    fun model(): ReviewerListState? {
        val pr = pull.data ?: return null
        val source = active
        return remember(pr, source, source.contentVersion, source.metadata, source.end) {
            val rows = if (latest != null && source === latest) mergePullReviewers(pr, latest.items)
                else reviewerStates(pr, reviews.items)
            val total = if (source === latest && !source.end) source.metadata.totalCount else null
            reviewerListState(rows, total)
        }
    }
}

@Composable
internal fun rememberPullReviewData(owner: String, name: String, number: Int, effectiveIsPull: Boolean): PullReviewData {
    val group = repoGroup(owner, name, RepoWrite.ISSUES)
    val pullLoader = rememberBrowseLoader("thread:pull:$effectiveIsPull", group, "pull:$number:$effectiveIsPull") { f ->
        if (effectiveIsPull) GitHub.pull(owner, name, number, f) else null
    }
    val reviewsLoader = rememberBrowsePager("thread:reviews:$effectiveIsPull", group, 100, "reviews-v2:$number:$effectiveIsPull",
        cacheFirstPageOnly = true) { page, force ->
        if (effectiveIsPull) GitHub.pullReviews(owner, name, number, force, page) else emptyList()
    }
    val useGraphqlReviewers = canReadLatest(effectiveIsPull)
    // Only the first page includes pending review requests. Retain its count on later pages.
    val firstTotal = retain("thread:reviewer-total") { intArrayOf(0) }
    val reviewersPager = if (!useGraphqlReviewers) null else rememberBrowsePager<PullReviewer>(
        key = "thread:reviewers:$useGraphqlReviewers",
        group = group,
        pageSize = 50,
        cacheKey = "reviewers-v1:$number:$useGraphqlReviewers",
        cacheFirstPageOnly = true,
        fetchAfter = { cursor, force ->
            val page = GitHub.pullReviewersPage(owner, name, number, cursor, force)
            PagerPage(
                items = page.items,
                hasMore = page.hasNextPage,
                metadata = PageMetadata(
                    totalCount = if (cursor == null) page.totalCount else maxOf(page.totalCount, firstTotal[0]),
                    nextCursor = page.endCursor,
                ),
                onCommit = { if (cursor == null) firstTotal[0] = page.totalCount },
            )
        },
    )
    if (reviewersPager != null && reviewersPager.committedPages == 1) {
        val count = reviewersPager.metadata.totalCount
        SideEffect { firstTotal[0] = count }
    }
    val repo = rememberRepoInfo(owner, name)
    return retain(reviewKey(owner, name, number, effectiveIsPull)) { PullReviewData(pullLoader, reviewsLoader, reviewersPager, repo) }
}

@Composable
internal fun PullReviewersScreen(owner: String, name: String, number: Int) {
    val nav = LocalNav.current
    val entry = LocalEntry.current
    val ctx = rememberCtx()
    // When opened from a PR, keep its exact loaded pages. A restored route can also start on its own.
    val key = reviewKey(owner, name, number, true)
    val parentData = remember(entry, key) {
        val parent = nav.stack.getOrNull(nav.stack.indexOf(entry) - 1)
        parent?.takeIf { it.generation == entry.generation }?.bag?.get(key) as? PullReviewData
    }
    val data = parentData ?: rememberPullReviewData(owner, name, number, true)
    val model = data.model()
    val pager = data.active
    val repo = data.repo.data
    val canRequest = entry.sameAccount() && !Session.authExpired && repo != null &&
        ThreadAccess.of(repo.permissions, repo.archived || repo.disabled, null, null).triage
    var writing by retain("reviewers:writing") { mutableStateOf(false) }
    val request: ((String) -> Unit)? = if (!canRequest) null else { login ->
        if (!writing && entry.sameAccount() && !Session.authExpired) {
            writing = true
            entry.write(onError = { writing = false; ctx.toast(it) }, onDone = {
                writing = false
                data.pull.refresh()
                data.latest?.refresh()
                if (pager === data.reviews) data.reviews.refresh()
                ctx.toast(tr("已重新请求审查"))
            }) { GitHub.requestReviewers(owner, name, number, listOf(login)) }
        }
    }

    Page(
        title = if (model == null || (model.total == 0 && pager.loading)) tr("审查者") else trf("审查者（{0}）", model.total),
        subtitle = "$owner/$name #$number",
    ) { pad ->
        LoadBox(
            data.pull,
            Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad).imePadding(),
            onRefresh = {
                data.pull.refresh(fromPull = true)
                pager.pullRefresh(keepPages = true)
            },
            alsoRefreshing = pager.refreshing,
            refreshError = data.pull.error ?: pager.error,
        ) {
            if (model != null) ReviewerDirectory(model, pager, request, writing)
        }
    }
}

@Composable
internal fun ReviewerDirectory(model: ReviewerListState, pager: Pager<*>, request: ((String) -> Unit)?, writing: Boolean) {
    var input by rememberSaveable { mutableStateOf("") }
    // A previous match can move to the end of the unfiltered list. Anchor a new query at its first row.
    val state = key(input) { rememberLazyListState() }
    RegisterScrollTop(state)
    val matches = remember(model, input) { filterReviewers(model.sorted, input) }
    val focus = LocalFocusManager.current
    var autoPages by rememberSaveable(input) { mutableIntStateOf(0) }
    val searching = input.isNotBlank()
    // A local search can find someone on a later page. Bound the scan and always offer a manual continuation.
    LaunchedEffect(pager, input, matches.size, pager.successVersion, pager.canLoadMore, pager.error) {
        if (!searching || !pager.canLoadMore || pager.error != null || matches.size >= 10 || autoPages >= 3) return@LaunchedEffect
        delay(250)
        if (pager.canLoadMore && pager.error == null) {
            autoPages++
            pager.loadMore()
        }
    }
    LaunchedEffect(pager, searching, state) {
        if (searching) return@LaunchedEffect
        snapshotFlow {
            val info = state.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()
            pager.canLoadMore && pager.error == null && last != null && last.index >= info.totalItemsCount - 6
        }.collect { if (it) pager.loadMore() }
    }

    Column(Modifier.fillMaxSize()) {
        CompactSearchField(
            input, { input = it }, tr("搜索用户名或审查状态"),
            Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            onSearch = { focus.clearFocus() },
        ) {
            if (input.isNotEmpty()) FieldAction(R.drawable.oc_x, tr("清空搜索")) {
                input = ""
            }
        }
        HDivider()
        ScrollbarLazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = state,
            contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp),
        ) {
            boxedItems(matches, key = { it.first.login.lowercase() }) { (user, status) ->
                UserItem(user, status = { ReviewStatus(status) }, trailing = {
                    RerequestButton(user.login, status, request, enabled = !writing)
                })
            }
            when {
                pager.error != null -> item {
                    InlineError(pager.error.orEmpty(), Modifier.padding(16.dp)) { pager.retry() }
                }
                pager.loading || (!pager.end && !searching) -> item {
                    Loading(Modifier.fillMaxWidth().height(60.dp))
                }
                !pager.end -> item {
                    Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (matches.isEmpty()) Text(tr("已加载的审查者中没有匹配结果"), color = Gh.c.fgMuted, fontSize = 13.sp)
                        GhButton(tr("加载更多"), enabled = pager.canLoadMore) { pager.loadMore() }
                    }
                }
                matches.isEmpty() -> item {
                    EmptyState(
                        if (searching) tr("无匹配结果") else tr("暂无审查者"),
                        R.drawable.oc_people, Modifier.fillParentMaxSize(),
                    )
                }
            }
        }
    }
}
