package com.mobilegh.data

import com.mobilegh.i18n.tr

private const val WATCH_PAGE_SIZE = 100
private const val WATCH_PATH = "/user/subscriptions"

internal class WatchedRepositoriesClient(
    private val active: () -> Boolean,
    private val fetch: suspend (String) -> List<Repo> = { Api.get<List<Repo>>(it, force = true) },
    private val change: suspend (String, Boolean) -> Unit = { path, watching ->
        if (watching) {
            val body = SubscriptionSettings.body(SubscriptionMode.Watching)
            val result = Api.send<RepositorySubscription>("PUT", path, body)
            check(result.mode == SubscriptionMode.Watching) { tr("未能确认订阅状态，请刷新后重试") }
        } else {
            val response = Api.ensureOk(Api.call("DELETE", path))
            check(response.code == 204) { tr("未能确认订阅状态，请刷新后重试") }
        }
    },
) {
    private fun requireAccount() {
        check(active()) { tr("账号已切换或登录已过期，请重新打开页面") }
    }

    suspend fun list(): List<Repo> {
        val repos = linkedMapOf<Long, Repo>()
        var page = 1
        while (true) {
            requireAccount()
            val batch = fetch("$WATCH_PATH?per_page=$WATCH_PAGE_SIZE&page=$page")
            requireAccount()
            val previous = repos.size
            for (repo in batch) {
                check(repo.id > 0 && repo.owner.login.isNotBlank() && repo.name.isNotBlank() &&
                    repo.fullName.equals("${repo.owner.login}/${repo.name}", ignoreCase = true)) {
                    tr("仓库订阅数据不完整，请刷新后重试")
                }
                repos[repo.id] = repo
            }
            if (batch.size < WATCH_PAGE_SIZE) return repos.values.toList()
            check(repos.size > previous) { tr("订阅的仓库列表有重复，请刷新后重试") }
            page++
        }
    }

    suspend fun set(repo: Repo, watching: Boolean) {
        requireAccount()
        val path = CodeReading.repoPath(repo.owner.login, repo.name) + "/subscription"
        change(path, watching)
        requireAccount()
    }
}

internal suspend fun refreshWatchCache(repo: Repo, watching: Boolean) {
    val mode = if (watching) SubscriptionMode.Watching else SubscriptionMode.Participating
    BrowseCache.slot<SubscriptionMode>(repoGroup(repo.owner.login, repo.name), "watch-status")?.save(mode)
    Api.invalidate(WATCH_PATH, CodeReading.repoPath(repo.owner.login, repo.name) + "/subscription")
}

internal fun filterWatchedRepositories(repos: List<Repo>, query: String): List<Repo> {
    val tokens = CodeReading.splitQueryTokens(query)
    if (tokens.isEmpty()) return repos
    return repos.filter { CodeReading.matchesAllTokens(tokens, it.fullName, it.description) }
}
