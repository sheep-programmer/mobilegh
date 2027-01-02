package com.mobilegh.ui.screens

import com.mobilegh.data.RepoChanges
import com.mobilegh.data.canSyncFork
import com.mobilegh.data.RepoWrite
import com.mobilegh.ui.components.Skeleton
import com.mobilegh.ui.components.verticalScrollWithBar
import com.mobilegh.ui.components.ScrollbarDragState
import com.mobilegh.ui.components.ScrollbarLazyColumn
import com.mobilegh.ui.components.ScrollbarOutlineOverlay
import com.mobilegh.ui.components.activeScrollbarNodeIndex
import com.mobilegh.ui.components.buildReadmeScrollbarNodes
import com.mobilegh.nav.OnRepoChanged
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.semantics.Role
import com.mobilegh.data.StarListAccount
import com.mobilegh.ui.theme.Dimens
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.Api
import com.mobilegh.data.BrowseCache
import com.mobilegh.data.BrowseCodec
import com.mobilegh.data.browseKey
import com.mobilegh.data.repoGroup
import com.mobilegh.data.ProjectOwnerKind
import com.mobilegh.data.GitHub
import com.mobilegh.data.hasWikiHome
import com.mobilegh.data.MergeQueues
import com.mobilegh.data.ReadmeBody
import com.mobilegh.data.HomePrefs
import com.mobilegh.data.Net
import com.mobilegh.data.canReadPackages
import com.mobilegh.data.canReadProjects
import com.mobilegh.data.canUseCodespaces
import com.mobilegh.data.SubscriptionSettings
import com.mobilegh.data.Repo
import com.mobilegh.data.repoZipDownloadUrl
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.RepoKind
import com.mobilegh.nav.Screen
import com.mobilegh.nav.UserKind
import com.mobilegh.nav.act
import com.mobilegh.nav.rememberLoader
import com.mobilegh.nav.rememberBrowseLoader
import com.mobilegh.nav.rememberBrowsePager
import com.mobilegh.nav.retain
import com.mobilegh.nav.guarded
import com.mobilegh.nav.sameAccount
import com.mobilegh.ui.screens.rememberEntryLazyListState
import com.mobilegh.ui.screens.readingPositionKey
import com.mobilegh.ui.components.addLinkActions
import com.mobilegh.ui.components.Chips
import com.mobilegh.ui.components.ErrorState
import com.mobilegh.ui.components.FileInfo
import com.mobilegh.ui.components.FileInfoDialog
import com.mobilegh.ui.components.InlineError
import com.mobilegh.ui.components.GhButton
import com.mobilegh.ui.components.ButtonRowAdaptive
import com.mobilegh.ui.components.GhDialog
import com.mobilegh.ui.components.GhField
import com.mobilegh.ui.components.GhTooltip
import com.mobilegh.ui.components.HDivider
import com.mobilegh.ui.components.CompactSearchField
import com.mobilegh.ui.components.FieldAction
import com.mobilegh.ui.components.RegisterScrollTop
import com.mobilegh.ui.components.Segmented
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.Surface
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mobilegh.nav.Loader
import com.mobilegh.ui.components.DocumentTranslationContent
import com.mobilegh.ui.components.renderReadmePreview
import com.mobilegh.ui.components.readmeZoomViewport
import com.mobilegh.ui.components.rememberReadmeZoom
import com.mobilegh.ui.components.ReadmeZoomState
import com.mobilegh.ui.components.HtmlBlock
import com.mobilegh.ui.components.NativeHtml
import com.mobilegh.ui.components.ReadmeCardSection
import com.mobilegh.ui.components.ReadmeChunkZoomBox
import com.mobilegh.ui.components.ReadmeImageRefresh
import com.mobilegh.ui.components.RepoReadmeDocument
import com.mobilegh.ui.components.rememberRepoReadme
import com.mobilegh.ui.components.HtmlAnchorRequest
import com.mobilegh.ui.components.ReadmeHeading
import com.mobilegh.ui.components.rememberReadmeTitles
import com.mobilegh.ui.components.readmeHeadings
import com.mobilegh.ui.components.ReadmeZoomResetPill
import com.mobilegh.ui.components.IconText
import com.mobilegh.ui.components.LanguageBar
import com.mobilegh.ui.components.Loading
import com.mobilegh.ui.components.MenuAction
import com.mobilegh.ui.components.MenuRow
import com.mobilegh.ui.components.MenuGroup
import com.mobilegh.ui.components.Card
import com.mobilegh.ui.components.TranslationMoreMenu
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.OcButton
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.RefreshBox
import com.mobilegh.ui.components.Pill
import com.mobilegh.ui.components.SectionTitle
import com.mobilegh.ui.components.Topic
import com.mobilegh.ui.components.copy
import com.mobilegh.ui.components.openHtmlLink
import com.mobilegh.ui.components.fmtCount
import com.mobilegh.ui.components.fmtSize
import com.mobilegh.ui.components.relTime
import com.mobilegh.ui.components.rememberCtx
import com.mobilegh.ui.components.share
import com.mobilegh.ui.components.toast
import com.mobilegh.ui.components.MdText
import com.mobilegh.data.OrganizationAccess
import com.mobilegh.data.OrganizationDirectory
import com.mobilegh.data.validForkName
import com.mobilegh.data.finishFork
import com.mobilegh.data.Session
import com.mobilegh.nav.friendly
import com.mobilegh.ui.components.RadioRow
import com.mobilegh.ui.components.SwitchRow
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trc
import com.mobilegh.i18n.trf

private const val REPO_STAR_CHANGE = "repo-star"

internal data class LoadedReadme(val source: ReadmeBody) {
    val html get() = source.html
    // 探索卡片只需要摘要和封面，不为每一篇 README 扫描全文目录。
    val headings by lazy { readmeHeadings(html) }
    val path = readmePath(html)
}

private val readmeCodec = BrowseCodec<LoadedReadme?>(
    { Api.plain.encodeToString(it?.source) },
    { raw ->
        val source = if (raw.startsWith('"')) ReadmeBody(Api.plain.decodeFromString<String>(raw))
            else Api.plain.decodeFromString<ReadmeBody?>(raw)
        source?.let(::LoadedReadme)
    },
)

internal fun readmeSlot(owner: String, name: String, ref: String?) =
    BrowseCache.slot(repoGroup(owner, name), browseKey("readme", ref), readmeCodec)

private suspend fun loadReadme(
    owner: String,
    name: String,
    ref: String?,
    force: Boolean,
    cached: LoadedReadme?,
    defaultBranchHint: String? = null,
): LoadedReadme? = withContext(Dispatchers.Default) {
    val result = GitHub.readmeBody(owner, name, ref, force, cached?.source) ?: return@withContext null
    val loaded = if (cached != null && result == cached.source) cached else LoadedReadme(result)
    val parseRef = ref ?: defaultBranchHint ?: "HEAD"
    com.mobilegh.ui.components.HtmlParser.parseCached(
        loaded.html,
        readmeBaseUrl(owner, name, parseRef, loaded.html, loaded.path),
    )
    loaded
}

internal suspend fun defaultReadmeHtml(owner: String, name: String, force: Boolean = false): String? {
    val slot = readmeSlot(owner, name, null)
    val version = slot?.version()
    val saved = slot?.peek() ?: slot?.takeIf { !force && it.mayHaveSnapshot() }?.read()
    if (!force && slot != null && saved != null && !slot.stale(saved) && slot.version() == version) return saved.data?.html
    if (slot?.current() == false) return null
    val loaded = loadReadme(owner, name, null, force || saved != null, saved?.data, Net.knownPublicBranch(owner, name))
    if (version != null && slot.peek() === saved) slot.save(loaded, version)
    return loaded?.html
}

@Composable
internal fun rememberReadmeLoader(
    owner: String,
    name: String,
    ref: String? = null,
    verifyCached: Boolean = false,
    defaultBranchHint: String? = null,
): Loader<LoadedReadme?> {
    val readme = retain(browseKey("readme", owner, name, ref)) { current ->
        val slot = readmeSlot(owner, name, ref)
        Loader(current.scope) { force ->
            loadReadme(owner, name, ref, force, slot?.peek()?.data, defaultBranchHint)
        }.cached(slot, verifyCached).also { it.load() }
    }
    val checked = retain(browseKey("readme-token", owner, name, ref)) { booleanArrayOf(false) }
    LaunchedEffect(readme, readme.data) {
        val html = readme.data?.html ?: return@LaunchedEffect
        if (checked[0] || readme.loading || readme.silentRefreshing) return@LaunchedEffect
        val version = readme.successVersion
        val expired = withContext(Dispatchers.Default) { com.mobilegh.data.MediaProxy.hasExpiredToken(html) }
        checked[0] = true
        if (expired && readme.successVersion == version && !readme.silentRefreshing) readme.refreshSilently()
    }
    return readme
}

@Composable
internal fun rememberRepoInfo(owner: String, name: String, verifyCached: Boolean = false): Loader<Repo> = retain("repo") { entry ->
    val slot = repoSlot(owner, name)
    val cached = slot?.peek()
    val preview = entry.repoPreview
    val knownPublic = (preview != null && !preview.isPrivate && preview.visibility == "public" &&
        preview.fullName.equals("$owner/$name", true) && !Net.isPrivate(owner, name)) ||
        Net.isConfirmedPublic(owner, name)
    if (knownPublic) {
        // 列表接口已明确返回公开仓库，无需把 README 图片与镜像阻塞到详情接口返回后。
        Net.confirmImageVisibility(owner, name, false, preview?.defaultBranch)
    } else if (cached == null) {
        Net.deferImageMirrors(owner, name)
    }
    val prepared = cached != null && RepoPrefetch.consumeMetadata(slot.key, cached.savedAt, entry.generation)
    Loader(entry.scope) { force -> GitHub.repo(owner, name, force) }
        .cached(slot, verifyCached = (verifyCached && !prepared) || Net.visibilityPending(owner, name)).also { it.load() }
}

internal fun repoSlot(owner: String, name: String) = BrowseCache.slot<Repo>(repoGroup(owner, name, RepoWrite.REPOS), "repo")

internal class RepoShortcutVisibility(
    repo: Repo,
    signedIn: Boolean,
    discussionInfo: Pair<Boolean, Int>?,
    grantedScopes: Set<String>? = null,
    wikiHasHome: Boolean = false,
) {
    val issues = repo.hasIssues
    val discussions = signedIn && (repo.hasDiscussions || discussionInfo?.first == true || (discussionInfo?.second ?: 0) > 0)
    val projects = repo.hasProjects && signedIn && canReadProjects(grantedScopes)
    val packages = signedIn && repo.permissions?.pull == true && canReadPackages(grantedScopes)
    val wiki = repo.hasWiki && wikiHasHome
    val securityAlerts = signedIn && (repo.securityAndAnalysis != null ||
        repo.permissions?.let { it.admin || it.maintain || it.push } != false)
}

@Composable
fun RepoScreen(owner: String, name: String) {
    val nav = LocalNav.current
    val entry = LocalEntry.current
    val ctx = rememberCtx()
    val g = Gh.c
    val repo = rememberRepoInfo(owner, name, verifyCached = true)
    val ownerPhoto = rememberOwnerPhoto(repo.data, owner)
    val cardAction = repoCardAction(repo, owner)
    val group = repoGroup(owner, name)
    val ref = retain("ref") { RepoRefSelection() }
    val requestedRef = ref.value
    val readme = rememberReadmeLoader(
        owner,
        name,
        requestedRef,
        defaultBranchHint = entry.repoPreview?.defaultBranch ?: Net.knownPublicBranch(owner, name),
    )
    var requestedImageRefresh by remember(readme) { mutableIntStateOf(0) }
    val refreshedImages = remember(readme, readme.successVersion) {
        if (requestedImageRefresh > 0 && readme.successVersion >= requestedImageRefresh) ReadmeImageRefresh() else null
    }
    val detailsReady = retain("repo-details-ready") { CompletableDeferred<Unit>() }
    val r = repo.data
    val repoAvailable = r != null
    val directory = if (Session.token != null || r?.visibility == "public") {
        retain(directoryKey(owner, name, "", requestedRef)) { DirectoryListing(it, owner, name, "", requestedRef) }
    } else null
    val rootFiles = directory?.items?.data
    val signedIn = entry.sameAccount()
    val mergeQueue = if (signedIn) rememberBrowseLoader("merge-queue", group) {
        detailsReady.await()
        MergeQueues.load(owner, name)
    } else null
    val langs = rememberBrowseLoader("langs", group) { detailsReady.await(); GitHub.languages(owner, name, it) }
    val wikiHome = if (r?.hasWiki == true) rememberBrowseLoader("wiki-home-v1", group, freshMs = 10 * 60_000L) {
        detailsReady.await()
        hasWikiHome(owner, name, it)
    } else null
    val openPulls = rememberBrowseLoader("open-pulls", repoGroup(owner, name, RepoWrite.ISSUES), verifyCached = true) {
        detailsReady.await(); GitHub.openPullCount(owner, name, it)
    }
    // 发布、讨论、贡献者的计数，显示在对应入口的角标上（0 不显示）
    val releaseCount = rememberBrowseLoader("release-count", group) { detailsReady.await(); GitHub.releaseCount(owner, name, it) }
    val discussionInfo = if (signedIn) rememberBrowseLoader("discussion-info", repoGroup(owner, name, RepoWrite.DISCUSSIONS)) {
        detailsReady.await()
        GitHub.discussionInfo(owner, name, it)
    } else null
    val contributorHeader = rememberBrowseLoader("contributor-header-v1", group, verifyCached = true) {
        detailsReady.await()
        GitHub.contributorHeader(owner, name, it)
    }
    val deployments = if (r != null) rememberBrowseLoader("deployments:${r.hasPages}", group, verifyCached = true) {
        detailsReady.await()
        GitHub.hasDeployments(owner, name, r.hasPages, it)
    } else null
    val contributorPreview = rememberContributorPreview(owner, name)
    val previousPush = retain("contributor-push") { arrayOfNulls<String>(1) }
    LaunchedEffect(r?.pushedAt) {
        val pushedAt = r?.pushedAt ?: return@LaunchedEffect
        if (previousPush[0] != null && previousPush[0] != pushedAt && contributorPreview.data != null &&
            !contributorPreview.loading && !contributorPreview.silentRefreshing) contributorPreview.refresh()
        previousPush[0] = pushedAt
    }
    val starStatus = rememberBrowseLoader("star-status", repoGroup(owner, name, RepoWrite.STARS), deferred = !signedIn) { detailsReady.await(); entry.guarded { GitHub.isStarred(owner, name) } }
    val starAccount = StarListAccount.current()?.takeIf { signedIn }
    val picker = remember(starAccount, r?.id, owner, name) {
        if (starAccount != null && r != null) StarPickerState.forRepo(starAccount, r) else null
    }
    val starBusy = picker?.starTarget != null
    val watching = rememberBrowseLoader("watch-status", group, deferred = !signedIn) { detailsReady.await(); entry.guarded { SubscriptionSettings.current(owner, name) } }
    fun refreshPage(fromPull: Boolean = false) {
        requestedImageRefresh = readme.successVersion + 1
        if (!starBusy) repo.refresh(fromPull)
        readme.refresh(fromPull)
        if (!starBusy && signedIn) starStatus.refreshIfIdle()
        if (signedIn) watching.refreshIfIdle()
        directory?.let { if (!it.items.loading && !it.items.silentRefreshing) it.refresh() }
        langs.refreshIfIdle()
        wikiHome?.refreshIfIdle()
        openPulls.refreshIfIdle()
        releaseCount.refreshIfIdle()
        discussionInfo?.refreshIfIdle()
        contributorHeader.refreshIfIdle()
        deployments?.refreshIfIdle()
        if (contributorPreview.started) contributorPreview.refreshIfIdle()
    }
    fun canRefreshRepo() = nav.top === entry && !starBusy && !repo.loading && !repo.silentRefreshing

    OnRepoChanged(owner, name, RepoWrite.ISSUES, canRefresh = ::canRefreshRepo) {
        repo.refreshSilently()
        openPulls.refresh()
    }
    OnRepoChanged(owner, name, canRefresh = {
        canRefreshRepo() && requestedRef == ref.value && !readme.loading && !readme.silentRefreshing
    }) {
        repo.refreshSilently()
        readme.refreshSilently()
        directory?.refresh()
        releaseCount.refreshSilently()
        contributorHeader.refreshSilently()
        if (contributorPreview.data != null || contributorPreview.loading) contributorPreview.refresh()
        openPulls.refreshSilently()
        discussionInfo?.refreshSilently()
    }
    OnRepoChanged(owner, name, RepoWrite.DISCUSSIONS, canRefresh = ::canRefreshRepo) {
        discussionInfo?.refreshSilently()
    }
    val ownStarWrite = retain("repo-own-star-write") { intArrayOf(0) }
    OnRepoChanged(owner, name, REPO_STAR_CHANGE, canRefresh = {
        canRefreshRepo() && !starStatus.loading && !starStatus.silentRefreshing
    }) {
        if (RepoChanges.version(owner, name, REPO_STAR_CHANGE) != ownStarWrite[0]) {
            repo.refreshSilently()
            if (signedIn) starStatus.refreshSilently()
        }
    }

    val settingsScreen = Screen.RepoSettings(owner, name)
    fun openSettings() = nav.push(settingsScreen)
    val visited = retain("repo-visited") { longArrayOf(0L) }
    val top = nav.top
    LaunchedEffect(entry, top) {
        if (top !== entry || entry.generation != Session.generation) return@LaunchedEffect
        // Quick navigation back from a file should not refetch the repository, README
        // and pull counts. Explicit refresh and write notifications bypass this interval.
        val now = android.os.SystemClock.elapsedRealtime()
        if (visited[0] == 0L) visited[0] = now
        else if (now - visited[0] >= BrowseCache.FRESH_MS) {
            visited[0] = now
            if (canRefreshRepo()) repo.refresh()
            if (!readme.loading && !readme.silentRefreshing) readme.refresh()
            if (!openPulls.loading && !openPulls.silentRefreshing) openPulls.refresh()
        }
    }
    // 从 Issue / PR / 讨论 / Release 等子页面返回仓库页时静默刷新关键计数与元数据，无需手动下拉。
    com.mobilegh.nav.OnReturnSilentRefresh(
        key = "$owner/$name",
        minIntervalMs = 6_000L,
        canRefresh = { canRefreshRepo() && repo.data != null },
    ) {
        repo.refreshSilently()
        if (!openPulls.loading && !openPulls.silentRefreshing) openPulls.refreshSilently()
        if (!releaseCount.loading && !releaseCount.silentRefreshing) releaseCount.refreshSilently()
        discussionInfo?.let { if (!it.loading && !it.silentRefreshing) it.refreshSilently() }
    }
    // Refresh the retained default README when metadata reports a new default branch.
    val defaultBranch = repo.data?.defaultBranch
    val readmeDefaultBranch = retain("readme-default-branch") { arrayOfNulls<String>(1) }
    LaunchedEffect(defaultBranch, requestedRef, top) {
        if (requestedRef == null && defaultBranch != null && top === entry) {
            if (readmeDefaultBranch[0] != null && readmeDefaultBranch[0] != defaultBranch) {
                snapshotFlow { nav.top === entry && ref.value == null && !readme.loading && !readme.silentRefreshing }
                    .first { it }
                if (!entry.sameAccount()) return@LaunchedEffect
                readme.refreshSilently()
                directory?.refresh()
            }
            readmeDefaultBranch[0] = defaultBranch
        }
    }
    var showBranches by remember { mutableStateOf(false) }
    var showClone by remember { mutableStateOf(false) }
    var showFork by remember { mutableStateOf(false) }
    var syncTarget by remember { mutableStateOf<Pair<Repo, String>?>(null) }
    var showSubscription by remember { mutableStateOf(false) }
    var showLists by remember(starAccount, owner, name) { mutableStateOf(false) }
    fun changeStar(on: Boolean) {
        val before = repo.data ?: return
        if (picker == null || starAccount == null || picker.starTarget != null || !entry.sameAccount()) return
        val previous = effectiveStarState(starStatus.data)
        starStatus.accept(on, persist = false)
        repo.accept(if (previous == on) before else repoWithStar(before, on), persist = false)
        val app = ctx.applicationContext
        picker.changeStar(starAccount, before, on, onSuccess = {
            RepoChanges.bump(owner, name, REPO_STAR_CHANGE)
            ownStarWrite[0] = RepoChanges.version(owner, name, REPO_STAR_CHANGE)
            // 写请求已确认，计数校正不阻塞后续操作。
            starStatus.accept(on)
            repo.refreshSilently()
        }, onFailure = {
            starStatus.accept(previous)
            repo.accept(before)
            app.toast(it)
        })
    }
    // README 目录：标题取自 README 的 HTML 源串；点选后经 anchorRequest 滚到该标题
    var tocOpen by remember { mutableStateOf(false) }
    var anchorRequest by remember(requestedRef) { mutableStateOf<HtmlAnchorRequest?>(null) }
    val source = remember(rootFiles) { rootFiles?.singleOrNull { it.name.equals("README.md", true) } }
    var preview by remember(readme, defaultBranch) { mutableStateOf<LoadedReadme?>(null) }
    val readmeError = readme.httpErrorCode
    val needsPreview = readme.data == null && (readme.loading || readme.silentRefreshing ||
        (readme.error != null && (readmeError == null || readmeError == -1 || readmeError >= 500)))
    LaunchedEffect(repoAvailable, readme) {
        if (repoAvailable && !detailsReady.isCompleted) {
            withFrameNanos { }
            // README 尚未就绪时给它更充足的优先带宽，避免 10 余个次要计数请求在 150ms 就同时抢占同一条连接。
            withTimeoutOrNull(900) {
                snapshotFlow { !readme.loading || readme.data != null || preview != null }.first { it }
            }
            detailsReady.complete(Unit)
        }
    }
    LaunchedEffect(needsPreview, r, source, repo.silentRefreshing, requestedRef, Net.mirrorGeneration) {
        if (!needsPreview || r == null || source == null || repo.silentRefreshing ||
            !r.fullName.equals("$owner/$name", true) || r.visibility != "public" || r.isPrivate) return@LaunchedEffect
        val branchName = requestedRef ?: r.defaultBranch
        val slot = BrowseCache.slot<String>(group, browseKey("readme-preview", branchName, source.sha))
        val version = slot?.version()
        val cached = slot?.peek() ?: slot?.takeIf { it.mayHaveSnapshot() }?.read()
        if (entry.generation != Session.generation) return@LaunchedEffect
        val result = try {
            withContext(Dispatchers.Default) {
                val html = cached?.data ?: Net.readmeMarkdown(r, branchName, source)?.let(::renderReadmePreview)
                html?.let {
                    val loaded = LoadedReadme(ReadmeBody(it))
                    com.mobilegh.ui.components.HtmlParser.parseCached(
                        loaded.html,
                        readmeBaseUrl(owner, name, branchName, loaded.html, loaded.path),
                    )
                    loaded
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        if (result != null && entry.generation == Session.generation && slot?.current() != false && slot?.version() == version) {
            preview = result
            if (cached == null && version != null) slot.save(result.html, version)
        }
    }
    // 慢网下 `/repos/o/n/readme` 与 `/contents/` 可能都需要数秒；对已确认公开仓库立刻并行起跑加速镜像，
    // 并在同一后台线程预解析 HTML，官方 HTML 返回后自动无缝替换，避免新仓库反复卡在空白骨架。
    val fastPreviewRepo = r ?: entry.repoPreview ?: Net.knownPublicBranch(owner, name)?.let { knownBranch ->
        Repo(
            owner = com.mobilegh.data.User(login = owner),
            name = name,
            fullName = "$owner/$name",
            defaultBranch = knownBranch,
            visibility = "public",
        )
    }
    LaunchedEffect(needsPreview, fastPreviewRepo, requestedRef, Net.mirrorGeneration) {
        if (!needsPreview || preview != null || fastPreviewRepo == null || Net.rawMode == 2) return@LaunchedEffect
        if (!Api.BASE.startsWith("https://", ignoreCase = true)) return@LaunchedEffect
        if (!fastPreviewRepo.fullName.equals("$owner/$name", true) ||
            fastPreviewRepo.visibility != "public" || fastPreviewRepo.isPrivate ||
            Net.isPrivate(owner, name) || Net.visibilityPending(owner, name)
        ) return@LaunchedEffect
        val headStartMs = if (Net.rawNode().type != com.mobilegh.data.NodeType.Direct) 0L else 60L
        if (headStartMs > 0L) kotlinx.coroutines.delay(headStartMs)
        if (!needsPreview || preview != null || readme.data != null || entry.generation != Session.generation) return@LaunchedEffect
        val branchName = requestedRef ?: fastPreviewRepo.defaultBranch
        val result = try {
            withContext(Dispatchers.Default) {
                Net.fastPublicReadmeMarkdown(fastPreviewRepo, branchName)?.let(::renderReadmePreview)?.let { html ->
                    val loaded = LoadedReadme(ReadmeBody(html))
                    com.mobilegh.ui.components.HtmlParser.parseCached(
                        loaded.html,
                        readmeBaseUrl(owner, name, branchName, loaded.html, loaded.path),
                    )
                    loaded
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        if (result != null && preview == null && readme.data == null && entry.generation == Session.generation) {
            preview = result
        }
    }
    val loadedReadme = readme.data ?: preview?.takeIf { needsPreview }
    var headings by remember(loadedReadme) { mutableStateOf(emptyList<ReadmeHeading>()) }
    LaunchedEffect(loadedReadme) {
        if (loadedReadme != null) headings = withContext(Dispatchers.Default) { loadedReadme.headings }
    }
    var zipInfo by remember { mutableStateOf<FileInfo?>(null) }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    val header = r ?: entry.repoPreview
    val admin = r?.permissions?.admin == true
    val canPush = r?.let { it.permissions?.push == true && !it.archived } == true
    val branch = ref.value ?: r?.defaultBranch
    val readmeRef = requestedRef ?: header?.defaultBranch ?: "HEAD"
    val positionKey = readingPositionKey("README", owner, name, readingPositionRef(requestedRef))
    val listState = rememberEntryLazyListState(positionKey)
    val zoom = rememberReadmeZoom(listState)
    val html = loadedReadme?.html
    val document = rememberRepoReadme(html, readmeRef, positionKey) {
        readmeBaseUrl(owner, name, readmeRef, it, loadedReadme?.path)
    }

    Page(
        name, subtitle = owner,
        translationInMenu = !html.isNullOrBlank(),
        floating = {
            ReadmeZoomResetPill(scale = zoom.scale, onReset = zoom::reset)
        },
        actions = {
            // Fork 是仓库页最常用的操作之一，直接放在标题栏，不用藏进三点菜单
            OcButton(R.drawable.oc_repo_forked, { showFork = true }, enabled = r != null, description = tr("Fork 此仓库"))
            TranslationMoreMenu(buildList {
                add(MenuAction(tr("刷新")) { refreshPage() })
                addLinkActions(ctx, "https://github.com/$owner/$name")
                add(MenuAction(tr("克隆地址…")) { showClone = true })
                if (canUseCodespaces(Session.grantedScopes)) add(MenuAction("Codespaces", icon = R.drawable.oc_code_square) {
                    nav.push(Screen.Codespaces(owner, name, if (ref.isTag) null else branch))
                })
                // 和网页上 Code → Download ZIP 一样：把当前分支/标签的源码打包下来，不用 clone
                if (r != null) add(MenuAction(tr("下载源码（ZIP）")) {
                    val refName = branch ?: r.defaultBranch
                    val restricted = r.isPrivate || r.visibility == "internal" || Net.visibilityPending(owner, name)
                    zipInfo = FileInfo(
                        name = "${r.name}-${refName.replace('/', '-')}.zip",
                        url = repoZipDownloadUrl(owner, name, refName, restricted),
                        isPrivate = restricted,
                        mimeType = "application/zip",
                        details = listOf(
                            tr("内容") to trf("分支或标签 {0} 的完整源码（ZIP）", refName),
                            tr("仓库") to "$owner/$name",
                            tr("大小") to tr("GitHub 会在下载时打包，暂时无法显示大小"),
                            tr("说明") to tr("不含提交历史，也不含子模块内容"),
                        ),
                    )
                })
                if (r != null) add(MenuAction(tr("加入 Star 列表…")) { showLists = true })
                val savedId = "repo:$owner/$name"
                val isSaved = com.mobilegh.data.SavedItems.isSaved(savedId)
                add(MenuAction(if (isSaved) tr("移出稍后阅读") else tr("保存到稍后阅读")) {
                    com.mobilegh.data.SavedItems.toggle(
                        com.mobilegh.data.SavedItem(
                            id = savedId,
                            kind = com.mobilegh.data.SavedKind.Repo,
                            owner = owner,
                            name = name,
                            title = "$owner/$name",
                            state = null,
                        )
                    )
                    ctx.toast(if (isSaved) tr("已移出稍后阅读") else tr("已保存到稍后阅读"))
                })
                if (HomePrefs.layout().isFavorite(owner, name)) add(MenuAction(tr("移出收藏")) {
                    entry.act({ ctx.toast(it) }) {
                        val synced = com.mobilegh.data.OfficialFavorites.remove(owner, name, r?.nodeId)
                        ctx.toast(if (synced) tr("已移出收藏，并同步到 GitHub") else tr("已移出收藏"))
                    }
                }) else add(MenuAction(tr("加入收藏")) {
                    // 使用仓库返回的规范大小写，避免收藏里出现 Owner/Repo 与 owner/repo 两种写法
                    val targetOwner = r?.owner?.login ?: owner
                    val targetName = r?.name ?: name
                    entry.act({ ctx.toast(it) }) {
                        val synced = com.mobilegh.data.OfficialFavorites.add(targetOwner, targetName, r?.nodeId)
                        ctx.toast(if (synced) tr("已加入收藏，并同步到 GitHub") else tr("已加入收藏"))
                    }
                })
                if (r != null) add(cardAction)
                if (admin) add(MenuAction(tr("仓库设置")) { openSettings() })
            })
        },
    ) { pad ->
        RegisterScrollTop(listState)
        RefreshBox(
            repo.refreshing || readme.refreshing,
            { refreshPage(fromPull = true) },
            Modifier.padding(pad),
            repo.error ?: readme.error,
        ) {
            val readmeIndex = repoReadmeIndex(langs.data?.isNotEmpty() == true)
            val request = anchorRequest
            val targetChunk = remember(document, request) { request?.let { document?.chunkFor(it.anchor) } }
            var positionedAnchor by remember(document, request, readmeIndex) { mutableStateOf<HtmlAnchorRequest?>(null) }
            LaunchedEffect(request, targetChunk, readmeIndex) {
                if (request != null && targetChunk != null) {
                    // The destination may not exist in composition yet. Lay it out before using its anchor coordinates.
                    listState.scrollToItem(readmeIndex + 1 + targetChunk)
                    positionedAnchor = request
                }
            }
            val jumpTo: ((String) -> Boolean)? = if (document?.isChunked == true) { anchor ->
                if (document.chunkFor(anchor) == null) false else {
                    anchorRequest = HtmlAnchorRequest(anchor)
                    true
                }
            } else null
            val imageRefresh = refreshedImages?.takeIf { html == document?.html }
            val onAnchor: (Int, Int) -> Unit = { index, px ->
                scope.launch {
                    if (anchorRequest === request) {
                        listState.scrollToItem(index, px.coerceAtLeast(0))
                        if (anchorRequest === request) anchorRequest = null
                    }
                }
            }
            val cacheKey = if (r?.visibility == "public" && !r.isPrivate && !Net.isPrivate(owner, name) &&
                document != null && document.html == html && document.ref == readmeRef
            ) browseKey(positionKey, readmeRef) else null
            val tocState = if (tocOpen) rememberLazyListState() else null
            RepoReadmeLazyColumn(
                listState, zoom, document, headings, readmeIndex, cacheKey, tocState,
                toc = { titles ->
                    if (tocState != null && titles.isNotEmpty()) ReadmeTocSheet(titles, tocState, onDismiss = { tocOpen = false }) { h ->
                        tocOpen = false
                        anchorRequest = HtmlAnchorRequest(h.anchor)
                    }
                },
            ) { translationHeader, translate ->
                item(key = "repo-header") {
                    header?.let { RepoHeader(it, ownerPhoto.value) }
                    if (r == null) {
                        val error = repo.error
                        if (error != null) {
                            InlineError(error, Modifier.padding(horizontal = 16.dp)) { repo.refresh() }
                        } else if (header == null) {
                            Spacer(Modifier.fillMaxWidth().height(44.dp))
                        }
                    }
                }
                item(key = "repo-star-watch") {
                    if (r == null) return@item
                    // Star / Watch / Fork
                    ButtonRowAdaptive(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 4.dp)) {
                        val starred = picker?.starTarget ?: effectiveStarState(starStatus.data)
                        RepoStarButton(
                            starred, r.stargazersCount, entry.sameAccount(), picker,
                            onToggle = { changeStar(!starred) },
                            onLists = { showLists = true },
                        )
                        GhButton(watching.data?.title ?: if (watching.loading && watching.data == null) tr("正在加载订阅…") else tr("订阅设置"), icon = R.drawable.oc_eye, enabled = entry.sameAccount()) {
                            showSubscription = true
                        }
                    }
                    starStatus.error?.let { InlineError(trf("无法获取 Star 状态：{0}", it), Modifier.padding(horizontal = 16.dp)) { if (!starBusy && entry.sameAccount()) starStatus.refresh() } }
                    watching.error?.let { InlineError(trf("无法获取订阅状态：{0}", it), Modifier.padding(horizontal = 16.dp)) { if (entry.sameAccount()) watching.refresh() } }
                    Spacer(Modifier.height(8.dp))
                }
                item(key = "repo-code") {
                    // 分支 + 代码
                    if (branch != null) Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Row(
                            Modifier.weight(1f)
                                // 与右侧「分支」按钮同为 44dp，两个框并排时高度一致
                                .heightIn(min = 44.dp)
                                .border(1.dp, g.border, RoundedCornerShape(6.dp))
                                .background(g.btnBg, RoundedCornerShape(6.dp))
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { showBranches = true }
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Oc(R.drawable.oc_git_branch, g.fgMuted)
                            Spacer(Modifier.width(6.dp))
                            Text(branch, fontWeight = FontWeight.SemiBold, color = g.fg, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Oc(R.drawable.oc_chevron_down, g.fgMuted, 12.dp)
                        }
                        Spacer(Modifier.width(8.dp))
                        GhButton(tr("分支"), Modifier.heightIn(min = 44.dp), icon = R.drawable.oc_git_branch) { nav.push(Screen.Branches(owner, name)) }
                    }
                    MenuGroup {
                        MenuRow(R.drawable.oc_code, tr("浏览代码"), g.accent) { nav.push(Screen.Files(owner, name, "", ref.value)) }
                        if (r != null && r.canSyncFork() && entry.sameAccount() && !ref.isTag && !branch.isNullOrBlank()) {
                            MenuRow(R.drawable.oc_sync, tr("同步上游"), g.accent, value = branch) {
                                syncTarget = r to branch
                            }
                        }
                        // 列表已有仓库身份时先开放只读入口。未知分支沿用服务端默认值，权限相关操作仍等详情。
                        if (header != null) {
                            MenuRow(R.drawable.oc_search, tr("查找文件"), g.fgMuted) { nav.push(Screen.FileFinder(owner, name, branch)) }
                            MenuRow(R.drawable.oc_code_square, tr("搜索代码"), g.fgMuted) { nav.push(Screen.CodeSearch(owner, name)) }
                            // 选文件 / 选文件夹，一次上传只产生一个提交（没权限时不给入口，与「新建文件」一致）
                            if (canPush) MenuRow(R.drawable.oc_upload, tr("上传文件")) { nav.push(Screen.UploadFiles(owner, name, ref.value, "")) }
                            MenuRow(R.drawable.oc_git_commit, tr("提交历史")) { nav.push(Screen.Commits(owner, name, ref.value)) }
                            MenuRow(R.drawable.oc_git_branch, tr("比较分支与提交")) { nav.push(Screen.Compare(owner, name)) }
                        }
                    }
                }
                item(key = "repo-collaboration") {
                    if (r == null) return@item
                    // 协作与管理入口：四列图标网格，和首页「我的工作」一致，不再占一整屏竖排长菜单
                    SectionTitle(tr("协作与管理"))
                    HomeShortcuts(buildList {
                        // GitHub's repository count includes PRs. Reuse both results already loaded on this page.
                        val issueCount = openPulls.data?.let { (r.openIssuesCount - it).coerceAtLeast(0) }
                        val visible = RepoShortcutVisibility(
                            r, Session.token != null, discussionInfo?.data, Session.grantedScopes,
                            wikiHasHome = wikiHome?.data == true,
                        )
                        if (visible.issues) add(HomeShortcut(
                            R.drawable.oc_issue_opened, "Issues", g.success, { nav.push(Screen.Issues(owner, name, false)) },
                            id = "Issues", count = issueCount,
                        ))
                        add(HomeShortcut(R.drawable.oc_git_pull_request, "Pull Requests", g.accent, { nav.push(Screen.Issues(owner, name, true)) }, id = "Pulls", count = openPulls.data))
                        if (mergeQueue?.data?.enabled == true) add(HomeShortcut(
                            R.drawable.oc_git_merge, tr("合并队列"), g.accent, { nav.push(Screen.MergeQueue(owner, name)) }, id = "MergeQueue",
                            count = mergeQueue.data?.entries?.size?.takeIf { it > 0 },
                        ))
                        if (visible.discussions) add(HomeShortcut(
                            R.drawable.oc_comment_discussion, tr("讨论"), g.done, { nav.push(Screen.Discussions(owner, name)) },
                            count = discussionInfo?.data?.second?.takeIf { it > 0 },
                        ))
                        add(HomeShortcut(R.drawable.oc_play, "Actions", g.fgMuted, { nav.push(Screen.Actions(owner, name)) }))
                        if (visible.projects) add(HomeShortcut(R.drawable.oc_table, tr("项目"), g.success, { nav.push(Screen.Projects(ProjectOwnerKind.Repo, owner, name)) }))
                        if (visible.packages) add(HomeShortcut(R.drawable.oc_package, tr("软件包"), g.accent, { nav.push(Screen.Packages(ProjectOwnerKind.Repo, owner, name)) }))
                        if (visible.wiki) add(HomeShortcut(R.drawable.oc_book, "Wiki", g.sponsors, { nav.push(Screen.Wiki(owner, name)) }))
                        add(HomeShortcut(R.drawable.oc_tag, "Releases", g.success, { nav.push(Screen.Releases(owner, name)) }, count = releaseCount.data?.takeIf { it > 0 }))
                        add(HomeShortcut(
                            R.drawable.oc_people, tr("贡献者"), g.severe, { nav.push(Screen.Contributors(owner, name)) },
                            count = contributorHeader.data?.totalAuthors?.takeIf { it > 0 },
                            minimumCount = contributorPreview.data?.takeIf { it.partialRanking }?.rankedAuthors,
                        ))
                        if (deployments?.panelData() == true) add(HomeShortcut(R.drawable.oc_globe, tr("部署"), g.accent,
                            { nav.push(Screen.Deployments(owner, name)) }))
                        add(HomeShortcut(R.drawable.oc_graph, tr("洞察"), g.done, { nav.push(Screen.Insights(owner, name)) }))
                        add(HomeShortcut(R.drawable.oc_pulse, tr("仓库活动"), g.accent, { nav.push(Screen.RepositoryActivity(owner, name)) }))
                        if (visible.securityAlerts) add(HomeShortcut(R.drawable.oc_shield_lock, tr("安全告警"), g.danger, { nav.push(Screen.SecurityAlerts(owner, name)) }))
                        add(HomeShortcut(R.drawable.oc_git_branch, tr("分支规则"), g.success, { nav.push(Screen.BranchRules(owner, name)) }))
                        if (admin) {
                            add(HomeShortcut(R.drawable.oc_person, tr("协作者"), g.sponsors, { nav.push(Screen.Collaborators(owner, name)) }))
                            add(HomeShortcut(R.drawable.oc_gear, tr("设置"), g.fgMuted, ::openSettings))
                        }
                    })
                }
                langs.data?.takeIf { it.isNotEmpty() }?.let { l ->
                    item(key = "repo-languages") {
                        Card(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
                            Column(Modifier.padding(14.dp)) {
                                Text(tr("语言"), fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = g.fg)
                                Spacer(Modifier.height(10.dp))
                                LanguageBar(l)
                            }
                        }
                    }
                }
                val readmeHeader: @Composable () -> Unit = {
                    Column {
                        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Oc(R.drawable.oc_book, g.fgMuted)
                                Spacer(Modifier.width(8.dp))
                                Text("README", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = g.fg)
                                if (zoom.scale > 1.02f) {
                                    Spacer(Modifier.width(8.dp))
                                    Row(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(g.accent.copy(alpha = 0.12f))
                                            .clickable(onClick = zoom::reset)
                                            .padding(horizontal = 8.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Oc(R.drawable.oc_sync, g.accent, 12.dp)
                                        Text(
                                            "${(zoom.scale * 100).toInt()}%  " + tr("还原"),
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = g.accent,
                                        )
                                    }
                                }
                                Spacer(Modifier.weight(1f))
                                if (headings.isNotEmpty()) {
                                    GhTooltip(tr("README 目录")) {
                                        Box(
                                            Modifier
                                                .size(32.dp)
                                                .clip(CircleShape)
                                                .background(g.canvasSubtle)
                                                .border(1.dp, g.border, CircleShape)
                                                .clickable { tocOpen = true }
                                                .semantics { contentDescription = tr("README 目录") },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Oc(R.drawable.oc_list_unordered, g.fg, 16.dp)
                                        }
                                    }
                                }
                            }
                        HDivider()
                        Spacer(Modifier.height(12.dp))
                    }
                }
                item(key = "repo-readme") {
                    if (r == null && repo.error != null && html == null && !readme.loading && readme.error == null) return@item
                    if (document?.isChunked == true) {
                        ReadmeCardSection(first = true, content = readmeHeader)
                    } else {
                        Card(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
                            Column {
                                readmeHeader()
                                when {
                                    document != null -> ReadmeChunkZoomBox(zoom, "repo-readme") {
                                        NativeHtml(
                                            document.parsed.blocks, Modifier.fillMaxWidth(),
                                            onAnchor = { y -> onAnchor(readmeIndex, with(density) { (y * zoom.scale + 44).dp.roundToPx() }) },
                                            anchorRequest = request, baseUrl = document.baseUrl,
                                            header = translationHeader, imageRefresh = imageRefresh,
                                            linkedImagesOpenLink = true, translate = translate,
                                        )
                                    }
                                    html != null || readme.loading -> Loading(Modifier.fillMaxWidth().height(200.dp), Skeleton.Text)
                                    readme.error != null -> ErrorState(readme.error!!, Modifier.fillMaxWidth()) { readme.load(true) }
                                    else -> Text(tr("该仓库没有 README"), Modifier.padding(16.dp), color = g.fgMuted)
                                }
                            }
                        }
                    }
                }
                if (document?.isChunked == true) {
                    itemsIndexed(document.chunks, key = { index, _ -> "repo-readme-chunk:$positionKey:$index" }) { index, blocks ->
                        val refine = positionedAnchor?.takeIf { index == targetChunk }
                        ReadmeCardSection(last = index == document.chunks.lastIndex) {
                            ReadmeChunkZoomBox(zoom, "repo-readme-chunk:$positionKey:$index") {
                                NativeHtml(
                                    blocks, Modifier.fillMaxWidth(),
                                    onAnchor = { y -> onAnchor(readmeIndex + 1 + index, with(density) { (y.dp * zoom.scale).roundToPx() }) },
                                    anchorRequest = refine, baseUrl = document.baseUrl,
                                    header = translationHeader.takeIf { index == 0 },
                                    anchorNavigation = jumpTo, imageRefresh = imageRefresh,
                                    linkedImagesOpenLink = true, chunked = true, translate = translate,
                                )
                            }
                        }
                    }
                }
                item(key = "repo-contributors") {
                    if (r != null) ContributorPreview(owner, name, contributorPreview, contributorHeader.data)
                }
                item(key = "repo-footer") { Spacer(Modifier.height(32.dp)) }
            }
        }
    }

    zipInfo?.let { FileInfoDialog(it) { zipInfo = null } }
    if (showSubscription && entry.sameAccount()) SubscriptionDialog(owner, name, { showSubscription = false }) { watching.accept(it) }
    if (showLists && r != null) {
        AddToStarListsDialog(r, knownStarred = starStatus.data, onStar = { changeStar(true) }) { showLists = false }
    }
    if (showBranches && r != null) {
        RepoRefPicker(owner, name, branch ?: r.defaultBranch, onDismiss = { showBranches = false }, currentIsTag = ref.isTag) { selected, isTag ->
            ref.pick(selected, isTag, r.defaultBranch)
            showBranches = false
        }
    }
    syncTarget?.let { (fork, target) ->
        ForkSyncDialog(owner, name, fork, target) { syncTarget = null }
    }
    if (showFork && r != null) {
        ForkDialog(
            owner = owner,
            name = name,
            repo = r,
            onDismiss = { showFork = false },
            onDone = { forked ->
                showFork = false
                nav.push(Screen.Repo(forked.owner.login, forked.name))
            },
        )
    }
    if (showClone && r != null) {
        GhDialog(tr("克隆"), onDismiss = { showClone = false }) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val https = r.cloneUrl ?: "https://github.com/${r.fullName}.git"
                val fast = if (r.isPrivate || r.visibility == "internal" || Net.visibilityPending(owner, name)) null else Net.cloneUrl(https)
                (listOf("HTTPS" to https) + listOfNotNull(fast?.let { trf("HTTPS 加速（{0}）", it.first) to "git clone ${it.second}" }) +
                    listOf("SSH" to (r.sshUrl ?: "git@github.com:${r.fullName}.git"), "GitHub CLI" to "gh repo clone ${r.fullName}")).forEach { (k, v) ->
                    Column {
                        Text(k, fontSize = 12.sp, color = g.fgMuted, modifier = Modifier.padding(bottom = 4.dp))
                        Row(
                            Modifier.fillMaxWidth().border(1.dp, g.border, RoundedCornerShape(6.dp)).background(g.canvasSubtle, RoundedCornerShape(6.dp))
                                .clip(RoundedCornerShape(6.dp)).clickable { ctx.copy(v) }.padding(start = 10.dp, top = 8.dp, bottom = 8.dp, end = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // 克隆地址是操作对象，必须完整可见（加速地址往往比原地址更长）
                            Text(v, Modifier.weight(1f), fontSize = 13.sp, fontFamily = FontFamily.Monospace, color = g.fg)
                            Spacer(Modifier.width(8.dp))
                            Oc(R.drawable.oc_copy, g.fgMuted, 16.dp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ForkDialog(
    owner: String,
    name: String,
    repo: Repo,
    onDismiss: () -> Unit,
    onDone: (Repo) -> Unit,
) {
    val g = Gh.c
    val entry = LocalEntry.current
    val ctx = rememberCtx()
    val login = Session.login

    // 组织列表按需拉取：只 fork 到自己账号时不发这个请求
    var toOrg by rememberSaveable { mutableStateOf(false) }
    val loadOrganizations = toOrg
    val orgs = rememberLoader("fork-orgs:$loadOrganizations") {
        if (loadOrganizations) OrganizationAccess.read(it, includeRepositoryOwners = false)
        else OrganizationDirectory(emptyList(), emptyList(), null)
    }
    var org by rememberSaveable { mutableStateOf("") }

    var newName by rememberSaveable { mutableStateOf("") }
    var desc by rememberSaveable { mutableStateOf(repo.description.orEmpty()) }
    // 默认只复制默认分支：与 GitHub 网页端一致，也避免把无关分支一起带走
    var defaultOnly by rememberSaveable { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var waiting by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val trimmedName = newName.trim()
    val nameInvalid = trimmedName.isNotEmpty() && !validForkName(trimmedName)
    val orgMissing = toOrg && org.isBlank()
    val valid = !nameInvalid && !orgMissing && !busy

    fun submit() {
        val destination = if (toOrg) org.trim() else null
        val requestedName = trimmedName.ifEmpty { null }
        val requestedDescription = desc.trim()
        val descriptionChanged = requestedDescription != repo.description.orEmpty().trim()
        val requestedDefaultOnly = defaultOnly
        busy = true
        waiting = false
        error = null
        entry.scope.launch {
            try {
                val forked = entry.guarded {
                    GitHub.fork(
                        owner, name,
                        organization = destination,
                        newName = requestedName,
                        defaultBranchOnly = requestedDefaultOnly,
                    )
                }
                // Fork 是异步创建；不改描述也要等仓库可读，只对读取 404 做有限等待。
                waiting = true
                val followUpFailed = try {
                    finishFork(
                        if (descriptionChanged) requestedDescription else null,
                        read = { entry.guarded { GitHub.repo(forked.owner.login, forked.name, force = true); Unit } },
                        update = { description -> entry.guarded { GitHub.setDescription(forked.owner.login, forked.name, description) } },
                    )
                    false
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    true
                }
                check(entry.sameAccount()) { tr("已切换账号，无法打开上一个账号创建的 Fork") }
                busy = false
                waiting = false
                ctx.toast(
                    when {
                        followUpFailed && descriptionChanged -> trf("已请求 Fork 到 {0}，但无法确认创建结果或保存描述。请稍后刷新。", forked.fullName)
                        followUpFailed -> trf("已请求 Fork 到 {0}，仓库还在创建中，请稍后刷新。", forked.fullName)
                        else -> trf("已 Fork 到 {0}", forked.fullName)
                    }
                )
                onDone(forked)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                busy = false
                waiting = false
                error = e.friendly()
            }
        }
    }

    GhDialog(
        tr("Fork 此仓库"),
        onDismiss = { if (!busy) onDismiss() },
        confirm = if (waiting) tr("等待创建…") else if (busy) tr("Fork 中…") else "Fork",
        confirmEnabled = valid,
        dismissEnabled = !busy,
        onConfirm = ::submit,
    ) {
        Column(Modifier.heightIn(max = 460.dp).verticalScrollWithBar()) {
            Text("$owner/$name", fontSize = 12.sp, color = g.fgMuted)

            Spacer(Modifier.height(10.dp))
            RadioRow(!toOrg, tr("Fork 到我的账号"), login?.let { "@$it" }, enabled = !busy) { toOrg = false }
            RadioRow(toOrg, tr("Fork 到组织"), tr("需有在该组织中创建仓库的权限"), enabled = !busy) { toOrg = true }

            if (toOrg) {
                Spacer(Modifier.height(6.dp))
                val directory = orgs.data
                val list = directory?.orgs?.map { it.login }
                val warnings = directory?.warnings.orEmpty()
                if (warnings.isNotEmpty()) {
                    InlineError(trf("部分组织信息加载失败：{0}", warnings.joinToString("\n"))) { orgs.refresh() }
                }
                when {
                    list != null && list.isEmpty() -> Text(
                        if (warnings.isEmpty()) tr("当前授权下没有可选的组织")
                        else tr("暂时没有可选的组织，请先查看上方提示"),
                        fontSize = 12.sp, color = g.danger,
                    )
                    list != null -> {
                        Chips(list, list.indexOf(org), enabled = !busy, onSelect = { org = list[it] })
                        if (org.isBlank()) Text(tr("请选择组织"), fontSize = 12.sp, color = g.danger)
                    }
                    orgs.error != null -> InlineError(orgs.error!!) { orgs.refresh() }
                    else -> Loading(Modifier.fillMaxWidth().height(60.dp))
                }
            }

            Spacer(Modifier.height(10.dp))
            GhField(newName, { newName = it }, tr("仓库名称（可选）"), enabled = !busy, placeholder = name)
            Text(tr("留空会保留原名。可以使用字母、数字、点、下划线和连字符。"), Modifier.padding(top = 4.dp), fontSize = 11.sp, color = g.fgMuted)
            if (nameInvalid) Text(tr("仓库名称无效"), fontSize = 12.sp, color = g.danger)

            Spacer(Modifier.height(10.dp))
            GhField(desc, { desc = it }, tr("描述"), singleLine = false, minLines = 2, enabled = !busy, allowEmoji = true)

            Spacer(Modifier.height(10.dp))
            SwitchRow(
                tr("只复制默认分支"),
                tr("关闭后会复制所有分支。GitHub 不支持只选其中几个分支。"),
                defaultOnly,
                enabled = !busy,
            ) { defaultOnly = it }
            if (repo.defaultBranch.isNotBlank()) {
                Text(
                    trf("默认分支：{0}", repo.defaultBranch),
                    Modifier.padding(start = 16.dp, top = 2.dp, bottom = 4.dp),
                    fontSize = 12.sp,
                    color = g.fgMuted,
                )
            }

            error?.let { InlineError(it) }
        }
    }
}

/** 点星标切换状态，点箭头或长按星标打开同一个列表选择器。 */
@Composable
private fun RepoStarButton(
    starred: Boolean, count: Int, enabled: Boolean, picker: StarPickerState?,
    onToggle: () -> Unit, onLists: () -> Unit,
) {
    val g = Gh.c
    val shape = RoundedCornerShape(Dimens.radius)
    val title = if (starred) tr("已 Star") else "Star"
    val lists = tr("加入 Star 列表…")
    Row(
        Modifier.minimumInteractiveComponentSize().clip(shape).background(g.btnBg).border(1.dp, g.border, shape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).heightIn(min = 44.dp)
                .combinedClickable(enabled = enabled, role = Role.Button, onLongClickLabel = lists,
                    onLongClick = onLists, onClick = onToggle)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
        ) {
            Oc(if (starred) R.drawable.oc_star_fill else R.drawable.oc_star, if (starred) g.star else g.fgMuted)
            Spacer(Modifier.width(6.dp))
            Text("$title " + fmtCount(count), color = if (enabled) g.fg else g.fgMuted,
                fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (enabled) {
            Box(Modifier.width(1.dp).height(20.dp).background(g.border))
            Box(Modifier.size(44.dp).clickable(role = Role.Button, onClick = onLists)
                .semantics { contentDescription = lists }, contentAlignment = Alignment.Center) {
                when {
                    picker?.saving == true -> Oc(R.drawable.oc_sync, g.accent)
                    picker?.error != null -> Oc(R.drawable.oc_alert, g.danger)
                    else -> Oc(R.drawable.oc_chevron_down, g.fgMuted)
                }
            }
        }
    }
}

/** Star 写入时先在本地把计数加一或减一，界面立即变化；写入失败再回滚。计数不会低于 0。 */
internal fun repoWithStar(repo: Repo, on: Boolean): Repo =
    repo.copy(stargazersCount = (repo.stargazersCount + if (on) 1 else -1).coerceAtLeast(0))

/** The initial repository page should remain actionable while the optional Star status request is pending. */
internal fun effectiveStarState(value: Boolean?): Boolean = value == true

@Composable
private fun RepoHeader(r: Repo, photo: androidx.compose.ui.graphics.ImageBitmap?) {
    val g = Gh.c
    val nav = LocalNav.current
    val ctx = rememberCtx()
    val scope = rememberCoroutineScope()
    // 管理员和维护者可以直接在这里改描述、网址和主题，不用进「设置」
    val canEdit = (r.permissions?.admin == true || r.permissions?.maintain == true) && !r.archived
    var editing by remember { mutableStateOf(false) }
    if (editing) EditRepoDetailsDialog(r, onDismiss = { editing = false }, onSaved = { editing = false })

    val inlineContent = remember(canEdit, g.fgMuted) {
        if (!canEdit) emptyMap()
        else mapOf(
            "edit_pencil" to InlineTextContent(
                Placeholder(20.sp, 18.sp, PlaceholderVerticalAlign.Center)
            ) {
                Box(
                    Modifier
                        .size(18.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .clickable { editing = true }
                        .semantics { contentDescription = tr("编辑描述、网址和主题") },
                    contentAlignment = Alignment.Center,
                ) {
                    Oc(R.drawable.oc_pencil, g.fgMuted, 13.dp)
                }
            }
        )
    }

    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 6.dp)) {
        // 作者头像和登录名
        Row(
            Modifier
                .clip(RoundedCornerShape(4.dp))
                .clickable {
                    nav.push(if (r.owner.type == "Organization") Screen.Org(r.owner.login) else Screen.Profile(r.owner.login))
                }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OwnerPhoto(r, photo)
            Spacer(Modifier.width(8.dp))
            Text(r.owner.login, color = g.fgMuted, fontSize = 14.sp)
        }
        Spacer(Modifier.height(2.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(r.name, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = g.fg, modifier = Modifier.weight(1f, false))
            Spacer(Modifier.width(8.dp))
            com.mobilegh.ui.components.VisibilityBadge(r.isPrivate, label = if (r.isPrivate) tr("私有") else if (r.visibility == "internal") tr("内部") else tr("公开"))
        }
        if (r.archived || r.isTemplate || r.disabled) {
            FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (r.archived) Pill(tr("已归档"), g.attention)
                if (r.isTemplate) Pill(tr("模板"))
                if (r.disabled) Pill(tr("已禁用"), g.danger)
            }
        }
        r.parent?.let { p ->
            Text(
                trf("Fork 自 {0}", p.fullName), color = g.accent, fontSize = 13.sp,
                modifier = Modifier.padding(top = 2.dp).clip(RoundedCornerShape(4.dp)).clickable { nav.push(Screen.Repo(p.owner.login, p.name)) }.padding(vertical = 2.dp),
            )
        }
        // 描述：紧跟一个小铅笔图标直接排在文本末尾，点开可改描述、网址和主题
        if (!r.description.isNullOrBlank()) {
            Spacer(Modifier.height(4.dp))
            MdText(
                r.description,
                Modifier.fillMaxWidth().padding(vertical = 2.dp),
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = g.fg,
                inlineContent = inlineContent,
                trailingInlineId = if (canEdit) "edit_pencil" else null,
            )
        } else if (canEdit) {
            Spacer(Modifier.height(4.dp))
            Row(
                Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .clickable { editing = true }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("还没有描述，点按添加"), color = g.fgMuted, fontSize = 14.sp)
                Spacer(Modifier.width(4.dp))
                Oc(R.drawable.oc_pencil, g.fgMuted, 13.dp, contentDescription = tr("编辑描述、网址和主题"))
            }
        }
        r.homepage?.takeIf { it.isNotBlank() }?.let { h ->
            Spacer(Modifier.height(4.dp))
            // 网址长度不受控，窄屏下折行显示完整地址，而不是截成省略号
            IconText(
                R.drawable.oc_link, h.removePrefix("https://").removePrefix("http://"), g.accent,
                Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .clickable {
                        val u = if (h.startsWith("http")) h else "https://$h"
                        openHtmlLink(ctx, nav, u, h)
                    }
                    .padding(vertical = 2.dp),
                bold = true, maxLines = Int.MAX_VALUE,
            )
        }
        if (r.topics.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                r.topics.forEach { topic -> Topic(topic) { nav.push(Screen.Search(filters = com.mobilegh.data.SearchFilters(topic = topic))) } }
            }
        }
        Spacer(Modifier.height(8.dp))
        // 仓库统计项紧凑排列
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val cell = Modifier.clip(RoundedCornerShape(4.dp))
            StatCell(R.drawable.oc_star, trf("{0} Star", fmtCount(r.stargazersCount)), cell) {
                nav.push(Screen.Users(UserKind.Stargazers, r.owner.login, r.name))
            }
            StatCell(R.drawable.oc_repo_forked, trf("{0} Fork", fmtCount(r.forksCount)), cell) {
                nav.push(Screen.Repos(RepoKind.Forks, r.owner.login, r.name))
            }
            StatCell(R.drawable.oc_eye, r.subscribersCount?.let { trf("{0} 关注", fmtCount(it)) } ?: trc("关注者", "watchers"), cell) {
                nav.push(Screen.Users(UserKind.Watchers, r.owner.login, r.name))
            }
            // 许可证：打开仓库里的许可证文件；名称可能很长（如自定义许可证的全称），窄屏下折行显示
            r.license?.let { lic ->
                StatCell(R.drawable.oc_law, lic.spdxId?.takeIf { s -> s != "NOASSERTION" } ?: lic.name, cell, maxLines = Int.MAX_VALUE) {
                    scope.launch {
                        runCatching { GitHub.repoLicense(r.owner.login, r.name) }
                            .onSuccess { nav.push(Screen.FileView(r.owner.login, r.name, it.path, null)) }
                            .onFailure { ctx.toast(tr("无法读取许可证文件")) }
                    }
                }
            }
            // 箱子图标与大小进入 Releases；推送时间进入最近推送记录（谁推到了哪个分支）
            StatCell(R.drawable.oc_package, fmtSize(r.size * 1024), cell) {
                nav.push(Screen.Releases(r.owner.login, r.name))
            }
            val pushed = r.pushedAt?.takeIf { it.isNotBlank() }?.let { relTime(it) }
            if (!pushed.isNullOrBlank()) {
                StatCell(R.drawable.oc_clock, trf("推送于 {0}", pushed), cell) {
                    nav.push(Screen.Pushes(r.owner.login, r.name))
                }
            }
        }
    }
}

/** 仓库头部的一个统计项：图标加文字，整项可点按且紧凑排列。 */
@Composable
private fun StatCell(
    @DrawableRes icon: Int,
    text: String,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
    onClick: () -> Unit,
) {
    IconText(icon, text, modifier = modifier.clickable(onClick = onClick).padding(vertical = 2.dp), maxLines = maxLines)
}

/** 仓库页 LazyColumn 中 README 那一项的下标。顺序：0 头部、1 Star/Watch/Fork、2 分支行、3 快捷入口、
 * 4 语言条（仅有语言数据时）、之后才是 README。点 README 里的页内锚点据此滚动，不再取「倒数第二项」。
 */
internal fun repoReadmeIndex(hasLanguages: Boolean): Int = if (hasLanguages) 5 else 4

private val README_DATA_PATH = Regex("""<div\b[^>]*\bid=["']readme["'][^>]*\bdata-path=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
private val README_DATA_PATH_ALT = Regex("""<div\b[^>]*\bdata-path=["']([^"']+)["'][^>]*\bid=["']readme["']""", RegexOption.IGNORE_CASE)

/** 从 GitHub README HTML 的 `data-path` 还原真实文件路径，避免 `docs/README.md` 里的相对语言切换链接错解析到根目录。 */
private fun readmePath(html: String): String {
    val rawPath = (README_DATA_PATH.find(html) ?: README_DATA_PATH_ALT.find(html))
        ?.groupValues?.getOrNull(1)
        ?.trim()
        ?.trimStart('/')
        ?.takeIf { it.isNotEmpty() }
        ?: return "README.md"
    return rawPath.split('/').filter { it.isNotEmpty() }.joinToString("/") { segment ->
        runCatching {
            val decoded = java.net.URLDecoder.decode(segment, "UTF-8")
            java.net.URLEncoder.encode(decoded, "UTF-8").replace("+", "%20")
        }.getOrDefault(segment)
    }
}

internal fun readmeBaseUrl(owner: String, name: String, ref: String, html: String, path: String? = null): String {
    val encodedPath = path ?: readmePath(html)
    val encodedRef = Api.encodePath(ref).ifEmpty { "HEAD" }
    return "https://github.com/$owner/$name/blob/$encodedRef/$encodedPath"
}

@Composable
private fun RepoReadmeLazyColumn(
    state: LazyListState,
    zoom: ReadmeZoomState,
    document: RepoReadmeDocument?,
    headings: List<ReadmeHeading>,
    readmeIndex: Int,
    publicReadmeKey: String?,
    tocState: LazyListState?,
    toc: @Composable (List<ReadmeHeading>) -> Unit,
    content: LazyListScope.((@Composable () -> Unit)?, @Composable (HtmlBlock, @Composable (HtmlBlock) -> Unit) -> Unit) -> Unit,
) {
    var dragState by remember(state) { mutableStateOf(ScrollbarDragState()) }
    val itemCount by remember(state) { derivedStateOf { state.layoutInfo.totalItemsCount } }
    val totalItems = itemCount.coerceAtLeast(readmeIndex + 1 + (document?.chunks?.size ?: 0))
    val sectionNodes = remember(headings, document, readmeIndex, totalItems) {
        if (document == null || headings.isEmpty()) emptyList()
        else buildReadmeScrollbarNodes(headings, readmeIndex, totalItems) { anchor -> document.chunkFor(anchor) }
    }
    val activeNodeIndex by remember(state, sectionNodes, readmeIndex) {
        derivedStateOf {
            if (!dragState.dragging || sectionNodes.isEmpty()) -1
            else activeScrollbarNodeIndex(
                sectionNodes,
                dragState.fraction,
                state.firstVisibleItemIndex,
                readmeIndex,
                dragState.sectionFractions,
            )
        }
    }
    val showReadmeOutline = activeNodeIndex >= 0
    val prewarmCtx = rememberCtx()
    val prewarmDark = Gh.c.dark
    val prewarmWidth = remember(prewarmCtx) {
        val dm = prewarmCtx.resources.displayMetrics
        com.mobilegh.ui.components.Images.readmePrewarmWidth(dm.widthPixels, dm.density)
    }
    LaunchedEffect(document, state, readmeIndex, prewarmDark, prewarmWidth) {
        if (document == null || !document.isChunked || document.chunks.size <= 4) return@LaunchedEffect
        val warmed = HashSet<String>()
        snapshotFlow { state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .collect { lastItem ->
                if (lastItem < readmeIndex || Api.prefetchLimited()) return@collect
                val lastChunk = (lastItem - readmeIndex - 1).coerceAtLeast(0)
                val start = lastChunk + 1
                val end = (lastChunk + 8).coerceAtMost(document.chunks.lastIndex)
                if (start > end) return@collect
                val urls = withContext(Dispatchers.Default) {
                    com.mobilegh.ui.components.HtmlParser.readmeChunkImages(document.chunks, start..end, prewarmDark, limit = 8)
                }.filter { warmed.add(it) }
                for (url in urls) launch {
                    com.mobilegh.ui.components.Images.prepareReadmeImage(url, prewarmWidth)
                }
            }
    }
    Box(Modifier.fillMaxSize()) {
        if (document == null) {
            ScrollbarLazyColumn(Modifier.fillMaxSize(), state = state) { content(null) { block, render -> render(block) } }
        } else {
            DocumentTranslationContent(
                parsed = document.parsed,
                allowed = true,
                renderedBlocks = document.renderedBlocks,
                chunked = document.isChunked,
                publicReadmeKey = publicReadmeKey,
                readmeList = state,
                firstBlockIndex = readmeIndex + 1,
            ) { header, translate ->
                val titles = rememberReadmeTitles(document, headings) {
                    tocState?.firstVisibleItemIndex ?: activeNodeIndex.takeIf { it >= 0 } ?: run {
                        val first = state.firstVisibleItemIndex
                        val index = sectionNodes.binarySearchBy(first) { it.itemIndex }
                        if (index < 0) -index - 2 else index
                    }
                }
                toc(titles)
                ScrollbarLazyColumn(
                    Modifier.fillMaxSize().readmeZoomViewport(zoom),
                    state = state,
                    sectionNodes = sectionNodes,
                    showSectionNodes = { showReadmeOutline },
                    activeSectionIndex = { activeNodeIndex },
                    onDragStateChange = { dragState = it },
                ) { content(header, translate) }
                val outline = remember(sectionNodes, titles) {
                    if (titles === headings) sectionNodes
                    else sectionNodes.mapIndexed { index, node -> node.copy(title = titles[index].text) }
                }
                ScrollbarOutlineOverlay(
                    visible = showReadmeOutline,
                    nodes = outline,
                    activeIndex = activeNodeIndex,
                    modifier = Modifier.align(Alignment.CenterEnd).padding(end = 26.dp),
                )
            }
        }
    }
}

/** README 目录：平稳的底部弹层，点一项滚动到对应位置。绝无多余回弹或弹簧乱跳，滑动极为平稳。 */
@Composable
internal fun ReadmeTocSheet(
    headings: List<ReadmeHeading>,
    state: LazyListState = rememberLazyListState(),
    onDismiss: () -> Unit,
    onPick: (ReadmeHeading) -> Unit,
) {
    val g = Gh.c
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.65f)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}, // 拦截内部点击，防止误触发关闭
                    ),
                shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp),
                color = g.canvas,
                border = BorderStroke(1.dp, g.borderMuted.copy(alpha = 0.5f)),
                shadowElevation = 0.dp,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .navigationBarsPadding(),
                ) {
                    // 顶栏拖动指示条（保持视觉精致感）
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp, bottom = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .width(36.dp)
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(g.borderMuted),
                        )
                    }

                    // 标题栏：图标 + 标题 + 条目数 + 关闭按钮
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Oc(R.drawable.oc_list_unordered, g.fg, 18.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = tr("README 目录"),
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = g.fg,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "${headings.size} " + tr("项"),
                            fontSize = 12.sp,
                            color = g.fgMuted,
                        )
                        Spacer(Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(g.canvasSubtle)
                                .clickable(onClick = onDismiss),
                            contentAlignment = Alignment.Center,
                        ) {
                            Oc(R.drawable.oc_x, g.fg, 14.dp)
                        }
                    }

                    Spacer(Modifier.height(4.dp))
                    HDivider()

                    // 目录列表：纯粹平稳的原生列表滑动，无弹性跳动
                    ScrollbarLazyColumn(
                        state = state,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    ) {
                        itemsIndexed(headings) { i, h ->
                            val isTopLevel = h.level <= 2
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onPick(h) }
                                    .padding(
                                        start = (16 + (h.level - 1) * 14).dp,
                                        end = 16.dp,
                                        top = 13.dp,
                                        bottom = 13.dp,
                                    ),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (h.level > 1) {
                                    Box(
                                        modifier = Modifier
                                            .size(5.dp)
                                            .clip(CircleShape)
                                            .background(if (isTopLevel) g.accent else g.fgMuted),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                }
                                Text(
                                    text = h.text,
                                    color = if (isTopLevel) g.fg else g.fgMuted,
                                    fontSize = if (h.level == 1) 15.sp else 14.sp,
                                    fontWeight = if (h.level == 1) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (i < headings.lastIndex) {
                                HDivider(Modifier.padding(start = (16 + (h.level - 1) * 14).dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun rememberBranchRefs(owner: String, name: String): com.mobilegh.nav.Pager<Pair<String, String>> {
    val branches = rememberBrowsePager("pick:branches", repoGroup(owner, name), 100) { page, force ->
        GitHub.branches(owner, name, page, force).map { it.name to it.commit.sha }
    }
    OnRepoChanged(owner, name) { branches.refresh() }
    return branches
}

@Composable
internal fun rememberTagRefs(owner: String, name: String) =
    rememberBrowsePager("pick:tags", repoGroup(owner, name), 100) { page, force ->
        GitHub.tags(owner, name, page, force).map { it.name to it.commit.sha }
    }

/**
 * 分支 / 标签选择：底部弹层，顶部分段切换，中间是紧凑搜索框和带分隔线的列表。
 * 当前选中的一项高亮并打勾，右侧显示提交的短 SHA，方便区分同名的分支和标签。
 * 只有输入搜索词才分批读取剩余分页，浏览时仅加载当前标签页。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BranchPicker(owner: String, name: String, current: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    RepoRefPicker(owner, name, current, onDismiss) { selected, _ -> onPick(selected) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RepoRefPicker(
    owner: String,
    name: String,
    current: String,
    onDismiss: () -> Unit,
    currentIsTag: Boolean? = null,
    onPick: (String, Boolean) -> Unit,
) {
    val g = Gh.c
    var tab by rememberSaveable { mutableStateOf(if (currentIsTag == true) 1 else 0) }
    var q by rememberSaveable { mutableStateOf("") }
    val pager = if (tab == 0) rememberBranchRefs(owner, name) else rememberTagRefs(owner, name)
    val searching = q.isNotBlank()
    androidx.compose.runtime.DisposableEffect(pager, searching) {
        onDispose { pager.cancelLoadAll() }
    }
    LaunchedEffect(pager, searching) {
        if (!searching) return@LaunchedEffect
        kotlinx.coroutines.delay(300)
        snapshotFlow { !pager.loading && !pager.silentRefreshing }.first { it }
        if (pager.canLoadMore && pager.error == null) pager.loadChunked()
    }
    val list = remember(pager, pager.contentVersion, q) {
        pager.items.filter { refMatches(it.first, q) }.distinctBy { it.first }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = g.canvas,
        tonalElevation = 0.dp,
        shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp),
        dragHandle = { BottomSheetDefaults.DragHandle(color = g.borderMuted) },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(tr("切换分支 / 标签"), color = g.fg, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Text("$owner/$name", color = g.fgMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Segmented(listOf(tr("分支"), trc("标签", "git")), tab, Modifier.fillMaxWidth()) { tab = it }
            CompactSearchField(
                q, { q = it }, tr("筛选"), Modifier.fillMaxWidth(),
                trailing = if (q.isEmpty()) null else { { FieldAction(R.drawable.oc_x, tr("清空筛选关键词")) { q = "" } } },
            )
            when {
                list.isNotEmpty() -> ScrollbarLazyColumn(
                    Modifier.fillMaxWidth().heightIn(max = 380.dp).clip(RoundedCornerShape(12.dp))
                        .background(g.canvasSubtle, RoundedCornerShape(12.dp)).border(1.dp, g.borderMuted.copy(alpha = 0.5f), RoundedCornerShape(12.dp)),
                ) {
                    itemsIndexed(list, key = { _, (branch, _) -> branch }, contentType = { _, _ -> "ref" }) { i, (branch, sha) ->
                        val selected = branch == current && (currentIsTag == null || currentIsTag == (tab == 1))
                        Row(
                            Modifier.fillMaxWidth().clickable { onPick(branch, tab == 1) }.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Oc(if (tab == 0) R.drawable.oc_git_branch else R.drawable.oc_tag, if (selected) g.accent else g.fgMuted, 16.dp)
                            Spacer(Modifier.width(10.dp))
                            Text(
                                branch, Modifier.weight(1f),
                                color = if (selected) g.accent else g.fg, fontSize = 15.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            if (sha.isNotBlank()) {
                                Text(sha.take(7), color = g.fgMuted, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                                Spacer(Modifier.width(8.dp))
                            }
                            if (selected) Oc(R.drawable.oc_check, g.accent, 16.dp)
                        }
                        if (i < list.lastIndex) HDivider()
                    }
                    if (!pager.end || pager.error != null) item(contentType = "paging") {
                        ThreadNextPage(pager, tr("加载更多"))
                    }
                }
                pager.error != null -> InlineError(pager.error!!) { pager.retry() }
                pager.end -> Text(
                    if (q.isBlank()) (if (tab == 0) tr("没有分支") else tr("没有标签")) else tr("无匹配结果"),
                    Modifier.fillMaxWidth().padding(vertical = 24.dp), color = g.fgMuted, fontSize = 13.sp, textAlign = TextAlign.Center,
                )
                else -> Loading(Modifier.fillMaxWidth().height(120.dp))
            }
        }
    }
}
