package com.mobilegh.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.Discovery
import com.mobilegh.data.RepoWrite
import com.mobilegh.data.SearchFilters
import com.mobilegh.data.SearchResult
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.nav.GITHUB_SEARCH_RESULT_CAP
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.OnRepoChanged
import com.mobilegh.nav.PageMetadata
import com.mobilegh.nav.PagerPage
import com.mobilegh.nav.Screen
import com.mobilegh.nav.rememberBrowsePager
import com.mobilegh.nav.searchHasNextPage
import com.mobilegh.nav.searchTotalPages
import com.mobilegh.ui.components.Skeleton
import com.mobilegh.ui.components.Dropdown
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.PagedList
import com.mobilegh.ui.components.Pill
import com.mobilegh.ui.components.relTime
import com.mobilegh.ui.theme.Gh

private fun <Item> SearchResult<Item>.page(number: Int) = PagerPage(
    items, hasMore = items.isNotEmpty() && searchHasNextPage(number, com.mobilegh.data.GitHub.PER, totalCount),
    totalPages = searchTotalPages(com.mobilegh.data.GitHub.PER, totalCount), metadata = PageMetadata(totalCount, incompleteResults),
)

private fun LazyListScope.searchSummary(metadata: PageMetadata, actions: @Composable () -> Unit = {}) {
    item {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(trf("{0} 条结果", metadata.totalCount), Modifier.weight(1f), color = Gh.c.fgMuted, fontSize = 13.sp)
                actions()
            }
            if (metadata.totalCount > GITHUB_SEARCH_RESULT_CAP || metadata.incomplete) {
                Text(if (metadata.incomplete) tr("搜索结果可能不完整") else tr("GitHub 最多显示 1000 条搜索结果。试试更具体的关键词，或添加筛选条件。"),
                    color = Gh.c.attention, fontSize = 12.sp)
            }
        }
    }
}

@Composable
internal fun CommitResults(query: String, state: LazyListState) {
    val nav = LocalNav.current
    val sorts = listOf(null to tr("最佳匹配"), "author-date" to tr("作者日期"), "committer-date" to tr("提交日期"))
    var sort by rememberSaveable { mutableIntStateOf(0) }
    val selected = sorts[sort]
    val pager = rememberBrowsePager("search-commit:$query:$sort", RepoWrite.CODE, fetchPage = { page, force ->
        Discovery.commits(query, page, selected.first, force).page(page)
    })
    PagedList(pager, state = state, itemKey = { "${it.repository?.fullName}:${it.sha}" }, emptyIcon = R.drawable.oc_git_commit,
        header = { if (pager.loadedOnce) searchSummary(pager.metadata) { Dropdown(selected.second, sorts.map { it.second }, { sort = it }, active = sort != 0) } }, skeleton = Skeleton.Issue) { commit ->
        val repo = commit.repository ?: return@PagedList
        Column(Modifier.fillMaxWidth().clickable { nav.push(Screen.CommitDetail(repo.owner.login, repo.name, commit.sha)) }
            .padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(repo.fullName, Modifier.clickable { nav.push(Screen.Repo(repo.owner.login, repo.name)) }.padding(bottom = 5.dp),
                color = Gh.c.accent, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            CommitSummary(commit, emptyList(), emptyList())
        }
    }
}

@Composable
internal fun DiscussionResults(query: String, state: LazyListState) {
    val nav = LocalNav.current
    val pager = rememberBrowsePager("search-discussion:$query", RepoWrite.DISCUSSIONS, fetchAfter = { cursor, force ->
        val result = Discovery.discussions(query, cursor, force)
        PagerPage(result.items, result.hasNextPage, metadata = PageMetadata(result.totalCount, nextCursor = result.endCursor))
    })
    OnRepoChanged(RepoWrite.ANY, RepoWrite.ANY, RepoWrite.DISCUSSIONS) { pager.refresh() }
    PagedList(pager, state = state, itemKey = { "${it.owner}/${it.repo}#${it.number}" },
        emptyIcon = R.drawable.oc_comment_discussion, header = { if (pager.loadedOnce) searchSummary(pager.metadata) }, skeleton = Skeleton.Issue) { hit ->
        Column(Modifier.fillMaxWidth().clickable { nav.push(Screen.DiscussionDetail(hit.owner, hit.repo, hit.number)) }
            .padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("${hit.owner}/${hit.repo} #${hit.number}", color = Gh.c.fgMuted, fontSize = 12.sp)
            Text(hit.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Gh.c.fg)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (hit.answered) Pill(tr("已回答"), Gh.c.success)
                Text(listOfNotNull(hit.category, hit.author, relTime(hit.updated)).joinToString("  "), Modifier.weight(1f),
                    fontSize = 12.sp, color = Gh.c.fgMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Oc(R.drawable.oc_comment, size = 14.dp)
                Text(hit.comments.toString(), fontSize = 12.sp, color = Gh.c.fgMuted)
            }
        }
    }
}

@Composable
internal fun TopicResults(query: String, state: LazyListState) {
    val nav = LocalNav.current
    val pager = rememberBrowsePager("search-topic:$query", "topics", fetchPage = { page, force -> Discovery.topics(query, page, force).page(page) })
    PagedList(pager, state = state, itemKey = { it.name }, emptyIcon = R.drawable.oc_tag, header = { if (pager.loadedOnce) searchSummary(pager.metadata) }, skeleton = Skeleton.Issue) { hit ->
        Column(Modifier.fillMaxWidth().clickable { nav.push(Screen.Search(filters = SearchFilters(topic = hit.name))) }
            .padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Oc(R.drawable.oc_tag, Gh.c.accent)
                Text(hit.displayName ?: hit.name, Modifier.weight(1f), color = Gh.c.fg, fontWeight = FontWeight.SemiBold)
                if (hit.featured) Pill(tr("精选主题"), Gh.c.success)
            }
            hit.shortDescription?.let { Text(it, color = Gh.c.fgMuted, fontSize = 13.sp) }
        }
    }
}
