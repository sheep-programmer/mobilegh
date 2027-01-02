package com.mobilegh.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

data class NotificationMuteConfig(
    val muteBots: Boolean = false,
    val mutedRepos: Set<String> = emptySet(),
    val mutedKeywords: List<String> = emptyList(),
    /** 评论、回复与 @ 提及的系统提醒（默认开启） */
    val notifyComments: Boolean = true,
    /** Issue 通知的系统提醒（默认开启） */
    val notifyIssues: Boolean = true,
    /** Pull Request 通知的系统提醒（默认开启） */
    val notifyPrs: Boolean = true,
    /** 讨论（Discussion）通知的系统提醒（默认开启） */
    val notifyDiscussions: Boolean = true,
    /** CI / Actions 工作流通知的系统提醒（默认开启） */
    val notifyCi: Boolean = true,
    /** Release 与其他仓库通知的系统提醒（默认开启） */
    val notifyReleases: Boolean = true,
) {
    /** 仅当存在实际静音过滤规则时高亮静音图标，不再与提醒类型开关混用。 */
    val hasMuteRules: Boolean get() = muteBots || mutedRepos.isNotEmpty() || mutedKeywords.isNotEmpty()
    val isActive: Boolean get() = hasMuteRules
}

/**
 * Persistent notification reminder & noise-reduction rules:
 * - System reminder toggles for comments/replies/mentions, Issues, PRs, Discussions, CI/Actions, Releases (all ON by default)
 * - Auto-mute bot/automation notifications (Dependabot, Renovate, GitHub Actions, etc.)
 * - Mute specific repositories or title keywords
 */
object NotificationMuteRules {
    private const val PREFS = "mobilegh_notify_mute"
    private const val KEY_VERSION = "config_version"
    private const val CURRENT_VERSION = 2
    private const val KEY_MUTE_BOTS = "mute_bots"
    private const val KEY_MUTED_REPOS = "muted_repos"
    private const val KEY_MUTED_KEYWORDS = "muted_keywords"
    private const val KEY_NOTIFY_COMMENTS = "notify_comments"
    private const val KEY_NOTIFY_ISSUES = "notify_issues"
    private const val KEY_NOTIFY_PRS = "notify_prs"
    private const val KEY_NOTIFY_DISCUSSIONS = "notify_discussions"
    private const val KEY_NOTIFY_CI = "notify_ci"
    private const val KEY_NOTIFY_RELEASES = "notify_releases"

    private val botMarkers = listOf(
        "[bot]", "dependabot", "renovate", "github-actions", "codecov",
        "sonarcloud", "snyk-bot", "pre-commit-ci", "mergify", "allcontributors",
    )

    internal val COMMENT_AND_REPLY_REASONS = setOf(
        "comment", "mention", "team_mention", "author", "assign", "review_requested",
    )

    private var prefs: SharedPreferences? = null
    var config by mutableStateOf(NotificationMuteConfig())
        private set

    fun init(ctx: Context) {
        val p = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        val version = p.getInt(KEY_VERSION, 1)
        val migrated = version < CURRENT_VERSION
        val loaded = NotificationMuteConfig(
            muteBots = p.getBoolean(KEY_MUTE_BOTS, false),
            mutedRepos = p.getStringSet(KEY_MUTED_REPOS, emptySet()).orEmpty().map { it.lowercase() }.toSet(),
            mutedKeywords = p.getString(KEY_MUTED_KEYWORDS, "")
                .orEmpty()
                .split('\n')
                .map { it.trim() }
                .filter { it.isNotEmpty() },
            notifyComments = if (migrated) true else p.getBoolean(KEY_NOTIFY_COMMENTS, true),
            notifyIssues = if (migrated) true else p.getBoolean(KEY_NOTIFY_ISSUES, true),
            notifyPrs = if (migrated) true else p.getBoolean(KEY_NOTIFY_PRS, true),
            notifyDiscussions = if (migrated) true else p.getBoolean(KEY_NOTIFY_DISCUSSIONS, true),
            notifyCi = if (migrated) true else p.getBoolean(KEY_NOTIFY_CI, true),
            notifyReleases = if (migrated) true else p.getBoolean(KEY_NOTIFY_RELEASES, true),
        )
        config = loaded
        if (migrated) {
            p.edit()
                .putInt(KEY_VERSION, CURRENT_VERSION)
                .putBoolean(KEY_NOTIFY_COMMENTS, loaded.notifyComments)
                .putBoolean(KEY_NOTIFY_ISSUES, loaded.notifyIssues)
                .putBoolean(KEY_NOTIFY_PRS, loaded.notifyPrs)
                .putBoolean(KEY_NOTIFY_DISCUSSIONS, loaded.notifyDiscussions)
                .putBoolean(KEY_NOTIFY_CI, loaded.notifyCi)
                .putBoolean(KEY_NOTIFY_RELEASES, loaded.notifyReleases)
                .apply()
        }
    }

    fun update(next: NotificationMuteConfig) {
        val normalized = NotificationMuteConfig(
            muteBots = next.muteBots,
            mutedRepos = next.mutedRepos.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet(),
            mutedKeywords = next.mutedKeywords.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
            notifyComments = next.notifyComments,
            notifyIssues = next.notifyIssues,
            notifyPrs = next.notifyPrs,
            notifyDiscussions = next.notifyDiscussions,
            notifyCi = next.notifyCi,
            notifyReleases = next.notifyReleases,
        )
        config = normalized
        prefs?.edit()
            ?.putInt(KEY_VERSION, CURRENT_VERSION)
            ?.putBoolean(KEY_MUTE_BOTS, normalized.muteBots)
            ?.putStringSet(KEY_MUTED_REPOS, normalized.mutedRepos)
            ?.putString(KEY_MUTED_KEYWORDS, normalized.mutedKeywords.joinToString("\n"))
            ?.putBoolean(KEY_NOTIFY_COMMENTS, normalized.notifyComments)
            ?.putBoolean(KEY_NOTIFY_ISSUES, normalized.notifyIssues)
            ?.putBoolean(KEY_NOTIFY_PRS, normalized.notifyPrs)
            ?.putBoolean(KEY_NOTIFY_DISCUSSIONS, normalized.notifyDiscussions)
            ?.putBoolean(KEY_NOTIFY_CI, normalized.notifyCi)
            ?.putBoolean(KEY_NOTIFY_RELEASES, normalized.notifyReleases)
            ?.apply()
    }

    fun isMuted(n: Notification, rules: NotificationMuteConfig = config): Boolean {
        if (!rules.hasMuteRules) return false
        val repo = n.repository.fullName.ifBlank {
            listOf(n.repository.owner.login, n.repository.name).filter { it.isNotBlank() }.joinToString("/")
        }.lowercase()
        if (repo.isNotEmpty() && repo in rules.mutedRepos) return true
        val title = n.subject.title
        if (rules.muteBots) {
            val lowerTitle = title.lowercase()
            val ownerLower = n.repository.owner.login.lowercase()
            if (botMarkers.any { it in lowerTitle || it in ownerLower }) return true
        }
        if (rules.mutedKeywords.any { kw -> title.contains(kw, ignoreCase = true) || repo.contains(kw, ignoreCase = true) }) {
            return true
        }
        return false
    }

    /** 系统后台轮询提醒判断：先过滤静音规则，再按评论/回复与各通知类型开关决定（默认全部开启）。 */
    fun shouldRemind(n: Notification, rules: NotificationMuteConfig = config): Boolean {
        if (isMuted(n, rules)) return false
        val reason = n.reason.lowercase()
        if (reason in COMMENT_AND_REPLY_REASONS) {
            return rules.notifyComments
        }
        return when (n.subject.type) {
            "Issue" -> rules.notifyIssues
            "PullRequest" -> rules.notifyPrs
            "Discussion" -> rules.notifyDiscussions
            "CheckSuite", "WorkflowRun" -> rules.notifyCi
            "Release" -> rules.notifyReleases
            else -> true
        }
    }
}
