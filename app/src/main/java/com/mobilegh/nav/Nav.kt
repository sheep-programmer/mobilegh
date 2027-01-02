package com.mobilegh.nav

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.util.concurrent.atomic.AtomicLong
import com.mobilegh.data.AppLog
import com.mobilegh.data.ContribDay
import com.mobilegh.data.ContribWeek
import com.mobilegh.data.History
import com.mobilegh.data.IssueQuery
import com.mobilegh.data.Job
import com.mobilegh.data.Repo
import com.mobilegh.data.SearchFilters
import com.mobilegh.data.Session
import com.mobilegh.data.ProjectOwnerKind
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trc
import kotlinx.serialization.Serializable

/**
 * 所有页面。使用轻量的自定义导航栈，无需 navigation 库。
 * 可序列化：进程被回收后，导航栈由 [NavRestore] 写入 SavedStateHandle 并恢复。
 */
@Serializable
sealed interface Screen {
    @Serializable data object Root : Screen
    @Serializable data class Repo(val owner: String, val name: String) : Screen
    @Serializable data class Files(val owner: String, val name: String, val path: String, val ref: String?) : Screen
    /** 仓库 Wiki 的某个 Markdown 页面；page 为空表示首页 */
    @Serializable data class Wiki(val owner: String, val name: String, val page: String? = null) : Screen
    @Serializable data class FileView(val owner: String, val name: String, val path: String, val ref: String?, @Serializable(with = IntRangeSerializer::class) val lines: IntRange? = null) : Screen
    /** 分支或路径还不确定的链接（blob、tree、raw）：由 BlobScreen 确定分支、路径，以及它是文件还是目录 */
    @Serializable data class Blob(val owner: String, val name: String, val rest: String, @Serializable(with = IntRangeSerializer::class) val lines: IntRange? = null) : Screen
    @Serializable data class FileFinder(val owner: String, val name: String, val ref: String?) : Screen
    @Serializable data class CodeSearch(val owner: String, val name: String) : Screen
    /** 独立搜索页：类型、关键词与组合筛选都在其中 */
    @Serializable data class Search(val type: Int = 0, val query: String = "", val filters: SearchFilters = SearchFilters()) : Screen
    @Serializable data class Blame(val owner: String, val name: String, val path: String, val ref: String?) : Screen
    /** path == null 表示在 dir 目录下新建文件 */
    @Serializable data class EditFile(val owner: String, val name: String, val ref: String?, val path: String?, val dir: String = "") : Screen
    /** 上传文件（夹）：用完整 git 流程写成一次提交并推送到分支；path 是当前浏览的目录 */
    @Serializable data class UploadFiles(val owner: String, val name: String, val ref: String?, val path: String = "") : Screen
    @Serializable data class NewPull(val owner: String, val name: String, val head: String, val base: String, val title: String = "", val body: String = "") : Screen
    /** releaseId == null 表示新建 */
    @Serializable data class EditRelease(val owner: String, val name: String, val releaseId: Long? = null) : Screen
    @Serializable data class RunWorkflow(val owner: String, val name: String, val workflowId: Long, val path: String, val title: String, val ref: String? = null) : Screen
    @Serializable data object RecentRepositories : Screen
    @Serializable data object WatchedRepositories : Screen
    @Serializable data class Codespaces(val owner: String? = null, val name: String? = null, val ref: String? = null) : Screen
    @Serializable data class Marketplace(val actions: Boolean = false, val query: String = "", val slug: String? = null) : Screen
    @Serializable data class OrgTeams(val org: String, val slug: String? = null) : Screen
    @Serializable data class EnterprisePolicies(val enterprise: String? = null) : Screen
    @Serializable data class ProjectWorkflows(val id: String, val title: String) : Screen
    @Serializable data object SearchHistory : Screen
    @Serializable data object EditProfile : Screen
    @Serializable data class Commits(val owner: String, val name: String, val ref: String?, val path: String? = null,
        val author: String? = null, val since: String? = null, val until: String? = null) : Screen
    @Serializable data class CommitDetail(val owner: String, val name: String, val sha: String) : Screen
    @Serializable data class CommitConversation(val owner: String, val name: String, val sha: String) : Screen
    @Serializable data class IssueCatalog(val owner: String, val name: String, val milestones: Boolean = false, val pulls: Boolean = false) : Screen
    @Serializable data class Compare(val owner: String, val name: String, val base: String = "HEAD~1", val head: String = "HEAD") : Screen
    /** preset：从首页保存的搜索打开时带入的筛选条件 */
    @Serializable data class Issues(val owner: String, val name: String, val pulls: Boolean, val preset: IssueQuery? = null) : Screen
    /** [commentId] 来自 `#issuecomment-N` / `#pullrequestreview-N` 链接：打开后滚动到这条评论或审查；为空时停在正文 */
    @Serializable data class IssueDetail(val owner: String, val name: String, val number: Int, val isPull: Boolean, val commentId: Long? = null) : Screen
    @Serializable data class PullFiles(val owner: String, val name: String, val number: Int) : Screen
    @Serializable data class PullReviewers(val owner: String, val name: String, val number: Int) : Screen
    @Serializable data class PullCommits(val owner: String, val name: String, val number: Int) : Screen
    @Serializable data class PullChecks(val owner: String, val name: String, val number: Int?, val sha: String) : Screen
    @Serializable data class NewIssue(val owner: String, val name: String, val parentNodeId: String? = null, val parentNumber: Int? = null, val shareId: String? = null) : Screen
    @Serializable data class ShareIssue(val shareId: String) : Screen
    @Serializable data class Actions(val owner: String, val name: String, val workflow: String? = null) : Screen
    @Serializable data class ActionsSettings(
        val owner: String,
        val name: String,
        val section: ActionsSettingsSection = ActionsSettingsSection.General,
    ) : Screen
    @Serializable data class RunDetail(val owner: String, val name: String, val runId: Long) : Screen
    @Serializable data class JobLog(val owner: String, val name: String, val jobId: Long, val title: String, val runId: Long = 0, val stepNumber: Int = 0, val focusFailure: Boolean = false) : Screen
    /** [tag] 来自 `/releases/tag/…`、`/releases/download/…` 链接：显示并展开这个版本；`latest` 表示最新版本；为空时只列出 */
    @Serializable data class Releases(val owner: String, val name: String, val tag: String? = null, val releaseId: Long? = null) : Screen
    /** 仓库最近的推送记录：谁推送到了哪个分支 */
    @Serializable data class Pushes(val owner: String, val name: String) : Screen
    @Serializable data class Branches(val owner: String, val name: String) : Screen
    @Serializable data class Insights(val owner: String, val name: String) : Screen
    @Serializable data class RepositoryActivity(val owner: String, val name: String) : Screen
    @Serializable data class Community(val owner: String, val name: String) : Screen
    @Serializable data class Deployments(val owner: String, val name: String) : Screen
    @Serializable data class SecurityAlerts(val owner: String, val name: String) : Screen
    @Serializable data class SecurityAdvisories(val owner: String, val name: String) : Screen
    @Serializable data class RepoWebhooks(val owner: String, val name: String) : Screen
    @Serializable data class RepoDeployKeys(val owner: String, val name: String) : Screen
    @Serializable data class RepoAutolinks(val owner: String, val name: String) : Screen
    /** 合并队列（网页 /owner/repo/queue） */
    @Serializable data class MergeQueue(val owner: String, val name: String) : Screen
    @Serializable data class BranchRules(val owner: String, val name: String, val ruleId: Long? = null) : Screen
    @Serializable data class Contributors(val owner: String, val name: String) : Screen
    @Serializable data class Discussions(val owner: String, val name: String) : Screen
    @Serializable data class DiscussionDetail(val owner: String, val name: String, val number: Int) : Screen
    @Serializable data class RepoSettings(val owner: String, val name: String) : Screen
    /** 用户/组织/仓库的 Projects 列表；kind 为 Repo 时 login 是仓库 owner，name 是仓库名 */
    @Serializable data class Projects(val kind: ProjectOwnerKind, val login: String, val name: String = "", val number: Int? = null, val view: Int? = null) : Screen
    @Serializable data class Packages(val ownerKind: ProjectOwnerKind, val login: String, val repo: String = "") : Screen
    @Serializable data class ProjectDetail(val id: String, val title: String) : Screen
    @Serializable data class Collaborators(val owner: String, val name: String) : Screen
    @Serializable data class Profile(val login: String) : Screen
    @Serializable data class ContributionDay(val login: String, val day: ContribDay, val week: ContribWeek) : Screen
    @Serializable data class ContributionWeekday(val login: String, val year: Int?, val weekday: Int) : Screen
    @Serializable data class ContributionPie(
        val login: String,
        val commits: Int,
        val prs: Int,
        val reviews: Int,
        val issues: Int,
        val repos: Int,
        val restrictedCount: Int,
        val year: Int? = null,
        val fromDate: String? = null,
        val toDate: String? = null,
        val selected: Int = -1,
    ) : Screen
    @Serializable data class Org(val login: String) : Screen
    @Serializable data class EditOrg(val login: String) : Screen
    @Serializable data class Users(val kind: UserKind, val a: String, val b: String = "") : Screen
    @Serializable data class Repos(val kind: RepoKind, val login: String = "", val name: String = "") : Screen
    @Serializable data object Orgs : Screen
    @Serializable data object Invitations : Screen
    @Serializable data class Gists(val login: String?) : Screen
    @Serializable data class GistDetail(val id: String) : Screen
    /** id == null 表示新建 */
    @Serializable data class GistEditor(val id: String? = null) : Screen
    @Serializable data class Activity(val login: String) : Screen
    @Serializable data class StarLists(val login: String, val initialListId: String? = null, val local: Boolean = false) : Screen
    @Serializable data class Achievements(val login: String) : Screen
    @Serializable data object DeveloperKeys : Screen
    @Serializable data object Settings : Screen
    @Serializable data object TranslationSettings : Screen
    @Serializable data object AccountEmails : Screen
    @Serializable data object BlockedUsers : Screen
    @Serializable data object InstalledApps : Screen
    @Serializable data object Logs : Screen
    /** 未发送的草稿列表 */
    @Serializable data object Drafts : Screen
    /** 首页收藏：从自己的仓库、Star 或搜索结果里添加 */
    @Serializable data object AddFavorites : Screen
    /** 收藏夹列表（「我的工作」入口） */
    @Serializable data object Favorites : Screen
    /** 仅整理收藏夹（不显示「我的工作」） */
    @Serializable data object FavoritesOrganize : Screen
    /** 稍后阅读列表（「我的工作」入口） */
    @Serializable data object Saved : Screen
    @Serializable data object Authenticator : Screen
    @Serializable data object OrgDiagnostics : Screen
    @Serializable data object CreateRepo : Screen
    @Serializable data object CreateOrg : Screen
    @Serializable data object ImportRepo : Screen
    @Serializable data object Login : Screen
    @Serializable data object Reauthorize : Screen
    @Serializable data class MyIssues(val pulls: Boolean, val preset: IssueQuery? = null) : Screen
    @Serializable data object HomeCustomize : Screen
    /** 新建快捷键页面（独立全屏页） */
    @Serializable data object NewShortcut : Screen
    /** 首页「我的工作」动态（关注的人与仓库事件流） */
    @Serializable data object Feed : Screen
    /** 消息通知页面（顶栏入口） */
    @Serializable data object Notifications : Screen
    /** 个人主页（顶栏头像入口） */
    @Serializable data object Me : Screen
    /** 热门趋势页面（热门仓库与开发者，多语言/周期筛选） */
    @Serializable data object Trending : Screen
    /** 精选列表页面（Awesome 系列与技术合集） */
    @Serializable data object CuratedLists : Screen
}

/** 是否为仓库内页面。翻译开关由所有页面共享。 */
internal fun Screen.isRepoScope(): Boolean = when (this) {
    is Screen.Repo,
    is Screen.Files,
    is Screen.Wiki,
    is Screen.FileView,
    is Screen.Blob,
    is Screen.FileFinder,
    is Screen.CodeSearch,
    is Screen.Blame,
    is Screen.EditFile,
    is Screen.UploadFiles,
    is Screen.NewPull,
    is Screen.EditRelease,
    is Screen.RunWorkflow,
    is Screen.Commits,
    is Screen.CommitDetail,
    is Screen.CommitConversation,
    is Screen.IssueCatalog,
    is Screen.Compare,
    is Screen.Issues,
    is Screen.IssueDetail,
    is Screen.PullFiles,
    is Screen.PullReviewers,
    is Screen.PullCommits,
    is Screen.PullChecks,
    is Screen.NewIssue,
    is Screen.Actions,
    is Screen.ActionsSettings,
    is Screen.RunDetail,
    is Screen.JobLog,
    is Screen.Releases,
    is Screen.Pushes,
    is Screen.Branches,
    is Screen.Insights,
    is Screen.RepositoryActivity,
    is Screen.Community,
    is Screen.Deployments,
    is Screen.SecurityAlerts,
    is Screen.SecurityAdvisories,
    is Screen.RepoWebhooks,
    is Screen.RepoDeployKeys,
    is Screen.RepoAutolinks,
    is Screen.MergeQueue,
    is Screen.BranchRules,
    is Screen.Contributors,
    is Screen.Discussions,
    is Screen.DiscussionDetail,
    is Screen.RepoSettings,
    is Screen.Collaborators -> true
    is Screen.Projects -> kind == ProjectOwnerKind.Repo
    is Screen.Packages -> ownerKind == ProjectOwnerKind.Repo
    is Screen.Codespaces -> !owner.isNullOrBlank() && !name.isNullOrBlank()
    else -> false
}

@Serializable enum class ActionsSettingsSection { General, Secrets, Variables, Runners, Caches, Environments }
@Serializable enum class UserKind { Followers, Following, Stargazers, Watchers, Contributors, Members }
@Serializable enum class RepoKind { User, Starred, Org, Forks }

enum class Tab {
    Home, Repos, Star, Explore, Notifications, Me;
    val title: String get() = when (this) {
        Home -> tr("首页")
        Repos -> trc("仓库", "shortcut")
        Star -> tr("Star")
        Explore -> tr("探索")
        Notifications -> tr("通知")
        Me -> tr("我的")
    }
}

private val ids = AtomicLong()

class Entry(val screen: Screen, internal val repoPreview: Repo? = null, internal val jobPreview: Job? = null) {
    val id: String = "e${ids.incrementAndGet()}"
    /** 打开页面时的账号；写操作据此确认没有在中途切换账号 */
    val login: String? = Session.login
    val generation: Int = Session.generation
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val bag = HashMap<String, Any>()
    fun dispose() = scope.cancel()
}

internal fun entryScrollState(entry: Entry, key: String, initial: Int = 0): ScrollState =
    @Suppress("UNCHECKED_CAST")
    (entry.bag.getOrPut("scroll:$key") { ScrollState(initial) } as ScrollState)

internal fun entryLazyListState(entry: Entry, key: String, initialIndex: Int = 0, initialOffset: Int = 0): LazyListState =
    @Suppress("UNCHECKED_CAST")
    (entry.bag.getOrPut("lazy-scroll:$key") { LazyListState(initialIndex, initialOffset) } as LazyListState)


class Navigator {
    val clipboardLinks = ClipboardLinkTracker()
    var tab by mutableStateOf(Tab.Home)
    val root = Entry(Screen.Root)
    val tabEntries = Tab.entries.associateWith { Entry(Screen.Root) }
    val stack = mutableStateListOf<Entry>()
    var lastWasPush = true
        private set

    /** 已在当前根标签页且被双击底部标签时自增，页面据此快速滚回顶部 */
    var reselect by mutableIntStateOf(0)
    private var lastSameTabTap: Tab? = null
    private var lastSameTabTapMs: Long = 0L

    internal companion object {
        internal const val DOUBLE_TAP_WINDOW_MS = 420L
    }

    private fun clearDoubleTap() {
        lastSameTabTap = null
        lastSameTabTapMs = 0L
    }

    val top: Entry get() = stack.lastOrNull() ?: root

    fun push(s: Screen) = push(Entry(s))

    internal fun openRepo(repo: Repo) = push(Entry(Screen.Repo(repo.owner.login, repo.name), repo.copy(permissions = null)))

    internal fun openJob(run: Screen.RunDetail, job: Job, step: Int, focusFailure: Boolean = false) {
        val screen = Screen.JobLog(run.owner, run.name, job.id, job.name, run.runId, step, focusFailure)
        push(Entry(screen, jobPreview = job))
    }

    private fun push(entry: Entry) {
        clearDoubleTap()
        val s = entry.screen
        History.navigation(s)
        AppLog.trackScreen(s.toString())
        lastWasPush = true
        stack.add(entry)
    }

    fun replace(s: Screen) {
        clearDoubleTap()
        History.navigation(s)
        AppLog.trackScreen("replace -> $s")
        lastWasPush = true
        stack.removeLastOrNull()?.dispose()
        stack.add(Entry(s))
    }

    fun pop(): Boolean {
        if (stack.isEmpty()) return false
        clearDoubleTap()
        lastWasPush = false
        stack.removeAt(stack.lastIndex).dispose()
        val current = stack.lastOrNull()?.screen?.toString() ?: tab.title
        AppLog.trackScreen("pop -> $current")
        return true
    }

    fun popToRoot() {
        clearDoubleTap()
        lastWasPush = false
        stack.forEach { it.dispose() }
        stack.clear()
        AppLog.trackScreen("popToRoot -> " + tab.title)
    }

    /** 进程重建后恢复 Tab 与栈。只应在刚创建的 Navigator 上调用；不记入浏览历史。 */
    fun restore(restored: RestoredNav) {
        tab = restored.tab
        restored.screens.forEach { stack.add(Entry(it)) }
        val current = stack.lastOrNull()?.screen?.toString() ?: tab.title
        AppLog.trackScreen("restore -> $current")
    }

    /**
     * 打开链接指向的页面。
     *
     * 只有在没有任何可返回的页面时（停在首页 / 标签页，链接来自通知、搜索或外部 Intent），
     * 才先压入仓库主页，让返回键回到仓库而不是直接退出。
     *
     * 应用内页面里点链接（README、Issue 里提到的另一个 Issue、代码搜索等）就和浏览器一样：
     * 只压入目标页，返回键回到刚才的页面。不能凭空插入仓库主页，否则返回路径会多出一层，
     * 例如 #314 → #31 再返回会先到仓库主页，而不是 #314。
     */
    fun pushLink(target: Screen) {
        val home = repoHomeOf(target)
        if (home != null && stack.isEmpty()) push(home)
        if (top.screen != target) push(target)
    }

    /** 点仓库名回到仓库主页：如果上一页就是仓库主页则直接返回，否则替换当前页。 */
    fun toRepoHome(owner: String, name: String) {
        val home = Screen.Repo(owner, name)
        val below = stack.getOrNull(stack.lastIndex - 1)?.screen
        if (below == home) pop() else replace(home)
    }

    fun parentFiles(owner: String, name: String, path: String, ref: String?) {
        val parent = Screen.Files(owner, name, path.substringBeforeLast('/', ""), ref)
        if (stack.dropLast(1).lastOrNull()?.screen == parent) pop() else replace(parent)
    }

    fun dispose() {
        popToRoot()
        root.dispose()
        tabEntries.values.forEach { it.dispose() }
    }

    fun select(t: Tab, nowMs: Long = System.nanoTime() / 1_000_000L) {
        if (tab == t && stack.isEmpty()) {
            // 前提是已在当前标签页：连续双击才触发快速回到顶部，避免误触单击或刚切换页签就回顶
            if (lastSameTabTap == t && nowMs - lastSameTabTapMs in 0L..DOUBLE_TAP_WINDOW_MS) {
                clearDoubleTap()
                reselect++
                AppLog.breadcrumb("nav", tr("重选标签页：") + t.title)
            } else {
                lastSameTabTap = t
                lastSameTabTapMs = nowMs
            }
        } else {
            clearDoubleTap()
            if (tab != t) {
                tab = t
                AppLog.trackScreen("Tab:" + t.title)
            }
        }
    }
}

val LocalNav = staticCompositionLocalOf<Navigator> { error("no nav") }
val LocalEntry = staticCompositionLocalOf<Entry> { error("no entry") }

/** 在当前页面条目上保留对象：离开再返回页面时数据不丢失、不重复加载 */
@Suppress("UNCHECKED_CAST")
@Composable
fun <T : Any> retain(key: String, init: (Entry) -> T): T {
    val e = LocalEntry.current
    return remember(e, key) { e.bag.getOrPut(key) { init(e) } as T }
}

/** 只响应当前 composition 收到的新事件，返回页面时忽略历史重选序号。 */
@Composable
fun OnTabReselect(tab: Tab, block: suspend () -> Unit) {
    val nav = LocalNav.current
    val baseline = remember(nav, tab) { nav.reselect }
    androidx.compose.runtime.LaunchedEffect(nav.reselect) {
        if (nav.tab == tab && nav.reselect > baseline) block()
    }
}

/** 仓库内的页面所属的仓库主页；不属于某个仓库的页面返回 null。 */
internal fun repoHomeOf(screen: Screen): Screen.Repo? = when (screen) {
    is Screen.Files -> Screen.Repo(screen.owner, screen.name)
    is Screen.Wiki -> Screen.Repo(screen.owner, screen.name)
    is Screen.FileView -> Screen.Repo(screen.owner, screen.name)
    is Screen.Blob -> Screen.Repo(screen.owner, screen.name)
    is Screen.FileFinder -> Screen.Repo(screen.owner, screen.name)
    is Screen.CodeSearch -> Screen.Repo(screen.owner, screen.name)
    is Screen.Blame -> Screen.Repo(screen.owner, screen.name)
    is Screen.EditFile -> Screen.Repo(screen.owner, screen.name)
    is Screen.UploadFiles -> Screen.Repo(screen.owner, screen.name)
    is Screen.NewPull -> Screen.Repo(screen.owner, screen.name)
    is Screen.EditRelease -> Screen.Repo(screen.owner, screen.name)
    is Screen.RunWorkflow -> Screen.Repo(screen.owner, screen.name)
    is Screen.Commits -> Screen.Repo(screen.owner, screen.name)
    is Screen.CommitDetail -> Screen.Repo(screen.owner, screen.name)
    is Screen.CommitConversation -> Screen.Repo(screen.owner, screen.name)
    is Screen.IssueCatalog -> Screen.Repo(screen.owner, screen.name)
    is Screen.Compare -> Screen.Repo(screen.owner, screen.name)
    is Screen.Issues -> Screen.Repo(screen.owner, screen.name)
    is Screen.IssueDetail -> Screen.Repo(screen.owner, screen.name)
    is Screen.PullFiles -> Screen.Repo(screen.owner, screen.name)
    is Screen.PullReviewers -> Screen.Repo(screen.owner, screen.name)
    is Screen.PullCommits -> Screen.Repo(screen.owner, screen.name)
    is Screen.PullChecks -> Screen.Repo(screen.owner, screen.name)
    is Screen.NewIssue -> Screen.Repo(screen.owner, screen.name)
    is Screen.Actions -> Screen.Repo(screen.owner, screen.name)
    is Screen.ActionsSettings -> Screen.Repo(screen.owner, screen.name)
    is Screen.RunDetail -> Screen.Repo(screen.owner, screen.name)
    is Screen.JobLog -> Screen.Repo(screen.owner, screen.name)
    is Screen.Releases -> Screen.Repo(screen.owner, screen.name)
    is Screen.Pushes -> Screen.Repo(screen.owner, screen.name)
    is Screen.Branches -> Screen.Repo(screen.owner, screen.name)
    is Screen.Insights -> Screen.Repo(screen.owner, screen.name)
    is Screen.RepositoryActivity -> Screen.Repo(screen.owner, screen.name)
    is Screen.Community -> Screen.Repo(screen.owner, screen.name)
    is Screen.Deployments -> Screen.Repo(screen.owner, screen.name)
    is Screen.SecurityAlerts -> Screen.Repo(screen.owner, screen.name)
    is Screen.SecurityAdvisories -> Screen.Repo(screen.owner, screen.name)
    is Screen.RepoWebhooks -> Screen.Repo(screen.owner, screen.name)
    is Screen.RepoDeployKeys -> Screen.Repo(screen.owner, screen.name)
    is Screen.RepoAutolinks -> Screen.Repo(screen.owner, screen.name)
    is Screen.MergeQueue -> Screen.Repo(screen.owner, screen.name)
    is Screen.BranchRules -> Screen.Repo(screen.owner, screen.name)
    is Screen.Contributors -> Screen.Repo(screen.owner, screen.name)
    is Screen.Discussions -> Screen.Repo(screen.owner, screen.name)
    is Screen.DiscussionDetail -> Screen.Repo(screen.owner, screen.name)
    is Screen.RepoSettings -> Screen.Repo(screen.owner, screen.name)
    is Screen.Codespaces -> if (screen.owner != null && screen.name != null) Screen.Repo(screen.owner, screen.name) else null
    is Screen.Collaborators -> Screen.Repo(screen.owner, screen.name)
    is Screen.Projects -> if (screen.kind == ProjectOwnerKind.Repo) Screen.Repo(screen.login, screen.name) else null
    is Screen.Packages -> if (screen.ownerKind == ProjectOwnerKind.Repo && screen.repo.isNotBlank()) Screen.Repo(screen.login, screen.repo) else null
    is Screen.Users -> when (screen.kind) {
        UserKind.Stargazers, UserKind.Watchers, UserKind.Contributors ->
            if (screen.b.isNotEmpty()) Screen.Repo(screen.a, screen.b) else null
        else -> null
    }
    is Screen.Repos -> if (screen.kind == RepoKind.Forks && screen.name.isNotEmpty()) Screen.Repo(screen.login, screen.name) else null
    else -> null
}
