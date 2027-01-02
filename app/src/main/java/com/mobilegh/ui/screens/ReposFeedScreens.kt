package com.mobilegh.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mobilegh.R
import com.mobilegh.data.ForkSort
import com.mobilegh.data.GitHub
import com.mobilegh.data.Api
import com.mobilegh.data.BrowseCache
import com.mobilegh.data.RepoWrite
import com.mobilegh.data.Repo
import com.mobilegh.data.RepoFeedCache
import com.mobilegh.data.Session
import com.mobilegh.nav.Pager
import com.mobilegh.nav.PagerPage
import com.mobilegh.nav.PagerRestore
import com.mobilegh.nav.RepoKind
import com.mobilegh.nav.BrowsePages
import com.mobilegh.nav.rememberBrowsePager
import com.mobilegh.nav.PageMetadata
import com.mobilegh.data.repoGroup
import com.mobilegh.nav.retain
import com.mobilegh.ui.components.Skeleton
import com.mobilegh.ui.components.Dropdown
import com.mobilegh.ui.components.HDivider
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.PagedList
import com.mobilegh.ui.components.RepoItem
import com.mobilegh.ui.components.relTime
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import java.io.File

/** 用户仓库与组织仓库：排序下拉 + 正序/倒序 + 分页列表 */
@Composable
internal fun RepoFeedScreen(kind: RepoKind, login: String, name: String) {
    var sort by rememberSaveable { mutableIntStateOf(0) }
    var descending by rememberSaveable { mutableStateOf(SORTS[0].defaultDescending) }
    val sortOption = SORTS[sort.coerceIn(0, SORTS.lastIndex)]
    val apiSort = if (sortOption.localOnly) "pushed" else sortOption.apiSort
    val pagerKey = "rl:$kind:${Session.login.orEmpty()}:$login:$name:$apiSort"
    val pager = rememberCachedRepoPager(pagerKey) { page, force ->
        if (kind == RepoKind.Org) GitHub.orgRepos(login, apiSort, page, force)
        else GitHub.userRepos(login, apiSort, page, force)
    }
    com.mobilegh.nav.OnRepoChanged(com.mobilegh.data.RepoWrite.ANY, com.mobilegh.data.RepoWrite.ANY, com.mobilegh.data.RepoWrite.REPOS) {
        if (pager.items.isNotEmpty()) pager.refreshSilently() else pager.refresh()
    }
    val state = rememberLazyListState()
    Page(repoFeedTitle(kind), subtitle = repoPageSubtitle(login, name)) { pad ->
        Column(Modifier.padding(pad)) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Dropdown(
                    sortOption.label,
                    SORTS.map { it.label },
                    { picked -> sort = picked; descending = SORTS[picked].defaultDescending },
                    active = sort != 0,
                )
                DirectionButton(descending) { descending = !descending }
            }
            HDivider()
            PagedList(
                pager,
                state = state,
                itemKey = { it.id },
                itemSort = if (sortOption.localOnly || descending != sortOption.defaultDescending) {
                    repoComparator(sortOption.apiSort, descending)
                } else null,
                empty = tr("没有可见的仓库"),
                emptyIcon = R.drawable.oc_repo,
                boxed = true, skeleton = Skeleton.Repo,
            ) { RepoItem(it) }
        }
    }
}

/** 读取旧列表时不阻塞首帧，也不更新磁盘时间戳。 */
@Composable
internal fun rememberCachedRepoPager(
    key: String, cacheFirstPageOnly: Boolean = false, fetch: suspend (Int, Boolean) -> List<Repo>,
): Pager<Repo> {
    return retain(key) { entry ->
        Pager(entry.scope, fetch = fetch).also { pager ->
            pager.loadCached(BrowseCache.slot<BrowsePages<Repo>>(RepoWrite.REPOS, key),
                fallback = { readRepoFeed(key) }, cacheFirstPageOnly = cacheFirstPageOnly)
        }
    }
}

internal fun readRepoFeed(key: String, restoreCursors: (Map<Int, String?>) -> Unit = {}): PagerRestore<Repo>? =
    RepoFeedCache(File(Api.cacheDir, "repo-feeds")).read(key)?.let { cached ->
        PagerRestore(cached.items, cached.pages, cached.ended) { restoreCursors(cached.cursors) }
    }

@Composable
internal fun ForkListScreen(login: String, name: String) {
    val sort = Session.forkSort
    val labels = listOf(tr("最新创建"), tr("最早创建"), tr("Star 数"), tr("订阅人数"), tr("名称"))
    val pagerKey = "rl:forks:$login:$name:${sort.name}"
    val group = repoGroup(login, name)
    val pager = if (sort == ForkSort.Name) {
        rememberBrowsePager(pagerKey, group, fetchAfter = { cursor, force ->
            val result = GitHub.forksByName(login, name, cursor, force)
            PagerPage(result.repos, hasMore = result.nextCursor != null, metadata = PageMetadata(nextCursor = result.nextCursor))
        })
    } else {
        rememberBrowsePager(pagerKey, group) { page, force -> GitHub.forks(login, name, sort, page, force) }
    }
    Page("Fork", subtitle = repoPageSubtitle(login, name)) { pad ->
        Column(Modifier.padding(pad)) {
            Row(Modifier.padding(12.dp)) { Dropdown(labels[sort.ordinal], labels, { Session.chooseForkSort(ForkSort.entries[it]) }) }
            HDivider()
            key(sort) {
                PagedList(
                    pager,
                    state = rememberLazyListState(),
                    itemKey = { it.fullName },
                    empty = tr("还没有人 Fork 这个仓库"),
                    emptyIcon = R.drawable.oc_repo,
                    boxed = true, skeleton = Skeleton.Repo,
                ) { repo -> RepoItem(repo, extra = relTime(repo.createdAt).takeIf(String::isNotEmpty)?.let { trf("创建于 {0}", it) }) }
            }
        }
    }
}

private fun repoFeedTitle(kind: RepoKind) = if (kind == RepoKind.Org) tr("组织仓库") else tr("仓库")

/** 页头副标题：Fork 页要看得出是「谁的哪个仓库」 */
internal fun repoPageSubtitle(login: String, name: String) = if (name.isNotEmpty()) "$login/$name" else login
