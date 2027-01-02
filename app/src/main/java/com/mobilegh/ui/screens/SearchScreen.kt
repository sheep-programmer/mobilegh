package com.mobilegh.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import com.mobilegh.ui.components.Skeleton
import com.mobilegh.ui.components.verticalScrollWithBar
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.ApiException
import com.mobilegh.data.GitHub
import com.mobilegh.data.History
import com.mobilegh.data.IssueSearchSort
import com.mobilegh.data.SearchFilterCodec
import com.mobilegh.data.SearchFilters
import com.mobilegh.data.SearchHistoryEntry
import com.mobilegh.data.SearchQuery
import com.mobilegh.data.SearchType
import com.mobilegh.nav.GITHUB_SEARCH_RESULT_CAP
import com.mobilegh.nav.Links
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.PagerPage
import com.mobilegh.nav.Screen
import com.mobilegh.nav.rememberBrowsePager
import com.mobilegh.nav.PageMetadata
import com.mobilegh.data.RepoWrite
import com.mobilegh.nav.searchHasNextPage
import com.mobilegh.nav.searchTotalPages
import com.mobilegh.ui.components.CompactSearchField
import com.mobilegh.ui.components.FieldAction
import com.mobilegh.ui.components.Dropdown
import com.mobilegh.ui.components.FilterEntry
import com.mobilegh.ui.components.FilterSheet
import com.mobilegh.ui.components.GhButton
import com.mobilegh.ui.components.HDivider
import com.mobilegh.ui.components.IconText
import com.mobilegh.ui.components.IssueItem
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.PagedList
import com.mobilegh.ui.components.RepoItem
import com.mobilegh.ui.components.SectionActionChip
import com.mobilegh.ui.components.SectionTitle
import com.mobilegh.ui.components.UserItem
import com.mobilegh.ui.theme.Gh
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trc
import com.mobilegh.i18n.trf
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.IconButton
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.OutlinedTextField
import com.mobilegh.ui.components.GhTopTabBar
import com.mobilegh.ui.theme.Dimens
import com.mobilegh.data.Session
import com.mobilegh.data.searchCompletion
import com.mobilegh.ui.components.Card

/**
 * 独立的搜索大页面：类型切换、关键词、组合筛选、结果都在同一页。
 * 搜索历史只在这里出现，不占用探索页空间。
 */
@Composable
fun SearchScreen(initialType: Int = SearchType.REPO, initialQuery: String = "", initialFilters: SearchFilters = SearchFilters()) {
    val nav = LocalNav.current
    val focus = LocalFocusManager.current

    var type by rememberSaveable { mutableIntStateOf(initialType.coerceIn(0, SearchType.labels.lastIndex)) }
    var input by rememberSaveable { mutableStateOf(initialQuery) }
    // 只有点击搜索（或键盘搜索/历史）才提交，输入过程中不触发请求
    var submitted by rememberSaveable { mutableStateOf(initialQuery.trim()) }
    var filters by rememberSaveable(stateSaver = SearchFiltersSaver) { mutableStateOf(initialFilters) }
    var editing by rememberSaveable(type) { mutableStateOf<String?>(null) }
    // 排序与关键词分开保存：改关键词、改筛选都不会把排序重置回默认
    var repoSort by rememberSaveable { mutableIntStateOf(0) }
    var issueSort by rememberSaveable(type) { mutableIntStateOf(0) }

    fun submit() {
        val clean = input.trim()
        focus.clearFocus()
        // 粘贴 GitHub 链接时直接打开对应页面
        val link = Links.fromInput(clean, com.mobilegh.data.Net.apiHost)
        if (link != null) {
            input = clean
            submitted = ""
            nav.push(link)
            return
        }
        input = clean
        submitted = clean
        recordSearch(type, clean, filters)
    }

    val query = SearchQuery.build(type, submitted, filters)
    val ready = SearchQuery.hasCriteria(type, submitted, filters)
    fun applyFilters(next: SearchFilters) {
        editing = null
        filters = next
        focus.clearFocus()
        submitted = input.trim()
        recordSearch(type, submitted, next)
    }
    val tags: @Composable () -> Unit = {
        SearchTags(type, filters, compact = ready,
            onEdit = { focus.clearFocus(); editing = it },
            onRemove = { applyFilters(filters.remove(type, it)) }, onClear = { applyFilters(filters.cleared(type)) })
    }
    val listState = rememberLazyListState()
    // 上一次显示的查询：用于判断条件是否变化（状态会随页面一起保存，返回时不会被当成新搜索）
    var shownQuery by rememberSaveable { mutableStateOf<String?>(null) }

    Page(tr("搜索"), back = true) { pad ->
        Column(Modifier.padding(pad).consumeWindowInsets(pad).imePadding().fillMaxSize()) {
            SearchBar(
                input = input,
                type = type,
                count = filters.activeCount(type),
                onInput = { input = it },
                onClearInput = { input = ""; submitted = "" },
                onSubmit = { submit() },
                onOpenFilters = { focus.clearFocus(); editing = "" },
            )
            GhTopTabBar(SearchType.labels, type) { type = it }
            if (ready) tags()
            when {
                !ready -> HintPane(type, tags,
                    onHistory = { entry ->
                        focus.clearFocus()
                        val restored = entry.searchScreen()
                        type = restored.type.coerceIn(0, SearchType.labels.lastIndex)
                        input = restored.query
                        filters = restored.filters
                        submitted = restored.query
                        History.search(entry.query, type, entry.keyword, entry.filters)
                    },
                )
                type == SearchType.REPO -> RepoResults(query, listState, repoSort) { repoSort = it }
                type == SearchType.USER -> UserResults(query, listState)
                type == SearchType.CODE -> CodeSearchResults(query, submitted, listState)
                type == SearchType.COMMIT -> CommitResults(query, listState)
                type == SearchType.DISCUSSION -> DiscussionResults(query, listState)
                type == SearchType.TOPIC -> TopicResults(query, listState)
                else -> IssueResults(query, type == SearchType.PR, listState, issueSort) { issueSort = it }
            }
        }
    }

    editing?.let { key ->
        SearchFilterDialog(type, filters, ::applyFilters, { editing = null }, key)
    }
    // 搜索条件真正变化时（新关键词、新筛选）从首条结果展示。
    // 从仓库详情等页面返回时，界面状态被恢复、查询未变：保持原来的滚动位置，不回到顶部。
    LaunchedEffect(type, query) {
        val key = "$type:$query"
        if (shownQuery != null && shownQuery != key) listState.scrollToItem(0)
        shownQuery = key
    }
}

private fun placeholder(type: Int): String = when (type) {
    SearchType.REPO -> tr("名称或描述")
    SearchType.USER -> tr("用户名或昵称")
    SearchType.COMMIT -> tr("提交说明或哈希")
    SearchType.DISCUSSION -> tr("讨论标题或正文")
    SearchType.TOPIC -> tr("主题名称")
    SearchType.ISSUE, SearchType.PR -> tr("标题、正文或评论中的关键词")
    else -> tr("搜索代码内容")
}

/** 顶部搜索栏：标准的圆角输入框（键盘搜索键即提交），右侧是筛选按钮 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchBar(
    input: String,
    type: Int,
    count: Int,
    onInput: (String) -> Unit,
    onClearInput: () -> Unit,
    onSubmit: () -> Unit,
    onOpenFilters: () -> Unit,
) {
    var field by remember { mutableStateOf(TextFieldValue(input, TextRange(input.length))) }
    var focused by remember { mutableStateOf(false) }
    val historyRevision by History.changes.collectAsState()
    val login = Session.login
    val history = remember(historyRevision, login) { History.data() }
    val completion = remember(field, focused, type, history, login) {
        if (focused && field.selection.collapsed) {
            searchCompletion(field.text, field.selection.start, type, history, login)
        } else null
    }
    LaunchedEffect(input) {
        if (field.text != input) field = TextFieldValue(input, TextRange(input.length))
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Dimens.pagePadding, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompactSearchField(
            field = field,
            onValueChange = {
                field = it
                onInput(it.text)
            },
            label = trf("搜索 {0}", SearchType.labels[type]),
            modifier = Modifier.weight(1f),
            hint = placeholder(type),
            onSearch = onSubmit,
            onFocus = { focused = it },
        ) {
            if (input.isNotEmpty()) {
                IconButton(onClick = onClearInput, modifier = Modifier.size(40.dp)) {
                    Oc(R.drawable.oc_x, Gh.c.fgMuted, 18.dp, contentDescription = tr("清空关键词"))
                }
            }
            FieldAction(R.drawable.oc_arrow_right, tr("搜索"), Gh.c.accent, onSubmit)
        }
        Spacer(Modifier.width(8.dp))
        FilterEntry(count, onOpenFilters)
    }
    if (completion != null) {
        Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 6.dp)) {
            Column(Modifier.heightIn(max = 148.dp).verticalScroll(rememberScrollState())) {
                completion.values.forEach { value ->
                    DropdownMenuItem(text = { Text("${completion.qualifier}: $value", maxLines = 1, overflow = TextOverflow.Ellipsis) }, onClick = {
                        val (text, cursor) = completion.apply(field.text, value)
                        field = TextFieldValue(text, TextRange(cursor))
                        onInput(text)
                    })
                }
            }
        }
    }
}

private fun recordSearch(type: Int, keyword: String, filters: SearchFilters) {
    if (!SearchQuery.hasCriteria(type, keyword, filters)) return
    History.search(SearchQuery.build(type, keyword, filters, includeType = false), type, keyword, SearchFilterCodec.encode(filters))
}

@Composable
private fun HintPane(type: Int, tags: @Composable () -> Unit, onHistory: (SearchHistoryEntry) -> Unit) {
    val nav = LocalNav.current
    val historyRevision by History.changes.collectAsState()
    val history = remember(historyRevision, Session.login) { History.data() }
    val searches = history.searches
    Column(Modifier.fillMaxSize().verticalScrollWithBar()) {
        tags()
        if (searches.isNotEmpty()) {
            HDivider()
            SearchHistorySection(
                entries = searches,
                onOpen = onHistory,
                onRemove = History::removeSearch,
                onClear = History::clearSearches,
                collapsed = searches.size > 5,
            )
        }
        if (type == SearchType.REPO && history.repositories.isNotEmpty()) {
            if (searches.isEmpty()) HDivider()
            SectionTitle(tr("最近浏览")) {
                SectionActionChip(tr("查看全部")) { nav.push(Screen.RecentRepositories) }
            }
            history.repositories.take(3).forEach { repo ->
                IconText(R.drawable.oc_repo, repo.fullName, Gh.c.fg,
                    Modifier.fillMaxWidth().clickable { nav.push(Screen.Repo(repo.owner, repo.name)) }
                        .padding(horizontal = 16.dp).heightIn(min = 48.dp))
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun RepoResults(query: String, state: LazyListState, sort: Int, onSort: (Int) -> Unit) {
    val g = Gh.c
    val sorts = listOf(null to tr("最佳匹配"), "stars" to tr("Star 最多"), "updated" to tr("最近更新"), "forks" to tr("Fork 最多"))
    val index = sort.coerceIn(0, sorts.lastIndex)
    // 服务端报告的总数：超过 GitHub 搜索的 1000 条上限时在列表顶部说明，不再请求超出的页
    val pager = rememberBrowsePager("search-repo:$query:$index", RepoWrite.REPOS, fetchPage = { p, force ->
        val result = try {
            GitHub.searchRepos(query, sorts[index].first, p, force)
        } catch (e: ApiException) {
            // 超出上限的页会被服务端以 422 拒绝：给出明确说明，而不是通用的加载失败
            if (e.code == 422 && p > 1) throw ApiException(422, tr("GitHub 最多显示 1000 条搜索结果。试试更具体的关键词，或添加筛选条件。")) else throw e
        }
        PagerPage(
            result.items,
            hasMore = searchHasNextPage(p, GitHub.PER, result.totalCount),
            totalPages = searchTotalPages(GitHub.PER, result.totalCount),
            metadata = PageMetadata(result.totalCount),
        )
    })
    val total = pager.metadata.totalCount
    PagedList(pager, state = state, itemKey = { it.id }, empty = tr("没有找到匹配的仓库"), emptyIcon = R.drawable.oc_repo, header = {
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("仓库"), Modifier.weight(1f), fontSize = 13.sp, color = g.fgMuted)
                Dropdown(sorts[index].second, sorts.map { it.second }, onSort, active = index != 0)
            }
            HDivider()
        }
        if (total > GITHUB_SEARCH_RESULT_CAP) item {
            Text(
                tr("GitHub 最多显示 1000 条搜索结果。试试更具体的关键词，或添加筛选条件。"),
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), color = g.attention, fontSize = 12.sp,
            )
        }
    }, boxed = true, skeleton = Skeleton.Repo) { RepoItem(it) }
}

/** Issue / PR 搜索的排序名称，与 [IssueSearchSort] 的 key 对应 */
private fun issueSortLabel(key: String): String = when (key) {
    IssueSearchSort.RELEVANCE -> tr("最佳匹配")
    "created" -> tr("最近创建")
    "updated" -> tr("最近更新")
    "comments" -> tr("评论最多")
    "reactions" -> tr("表情回应最多")
    "interactions" -> tr("互动最多")
    else -> key
}

@Composable
private fun UserResults(query: String, state: LazyListState) {
    val pager = rememberBrowsePager("search-user:$query", RepoWrite.SOCIAL) { p, force -> GitHub.searchUsers(query, p, force).items }
    PagedList(pager, state = state, itemKey = { it.id }, empty = tr("没有找到匹配的用户"), emptyIcon = R.drawable.oc_people, skeleton = Skeleton.User) { UserItem(it) }
}

/** Issue / PR 结果：复用现有 IssueItem，点击进入详情 */
@Composable
private fun IssueResults(query: String, pulls: Boolean, state: LazyListState, sort: Int, onSort: (Int) -> Unit) {
    val nav = LocalNav.current
    val g = Gh.c
    val keys = IssueSearchSort.keys(pulls)
    val index = sort.coerceIn(0, keys.lastIndex)
    val pager = rememberBrowsePager("search-${if (pulls) "pr" else "issue"}:$query:$index", RepoWrite.ISSUES) { p, force ->
        // 「相关」不传 sort/order，GitHub 会按相关度返回最匹配的结果
        val key = keys[index].takeIf { it != IssueSearchSort.RELEVANCE }
        GitHub.searchIssues(query, p, key, key?.let { "desc" }, force).items
    }
    com.mobilegh.nav.OnRepoChanged(com.mobilegh.data.RepoWrite.ANY, com.mobilegh.data.RepoWrite.ANY, com.mobilegh.data.RepoWrite.ISSUES) {
        if (pager.items.isNotEmpty()) pager.refreshSilently() else pager.refresh()
    }
    val requiredState = remember(query) {
        val tokens = query.split(Regex("\\s+"))
        when {
            tokens.any { it.equals("is:open", ignoreCase = true) || it.equals("state:open", ignoreCase = true) } -> com.mobilegh.data.IssueStateFilter.Open
            tokens.any { it.equals("is:closed", ignoreCase = true) || it.equals("state:closed", ignoreCase = true) } -> com.mobilegh.data.IssueStateFilter.Closed
            else -> com.mobilegh.data.IssueStateFilter.All
        }
    }
    PagedList(pager, state = state, itemKey = { it.id }, empty = trf("没有匹配的 {0}", if (pulls) "PR" else "Issue"),
        emptyIcon = if (pulls) R.drawable.oc_git_pull_request else R.drawable.oc_issue_opened,
        itemFilter = { issueMatchesStateFilter(com.mobilegh.data.IssueLocalChanges.apply(it).state, requiredState) },
        header = {
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(SearchType.labels[if (pulls) SearchType.PR else SearchType.ISSUE], Modifier.weight(1f), fontSize = 13.sp, color = g.fgMuted)
                    Dropdown(issueSortLabel(keys[index]), keys.map { issueSortLabel(it) }, onSort, active = index != 0)
                }
                HDivider()
            }
        },
        skeleton = Skeleton.Issue,
    ) { issue ->
        val effective = com.mobilegh.data.IssueLocalChanges.apply(issue)
        val repo = effective.repositoryUrl?.substringAfter("/repos/") ?: ""
        IssueItem(effective, repoName = repo) {
            val (o, r) = repo.split('/').let { it[0] to it.getOrElse(1) { "" } }
            if (o.isNotEmpty() && r.isNotEmpty()) nav.push(Screen.IssueDetail(o, r, effective.number, pulls))
        }
    }
}

/**
 * 组合筛选：底部工作表，字段按搜索类型分组，应用后立即重新搜索。
 * 比 AlertDialog 更适合多字段表单，输入时也不会被窄弹窗挤成一列长条。
 */
@Composable
internal fun SearchFilterDialog(
    type: Int, initial: SearchFilters, onApply: (SearchFilters) -> Unit, onDismiss: () -> Unit,
    fieldKey: String = "", repository: String? = null,
) {
    var draft by rememberSaveable(type, fieldKey, stateSaver = SearchFiltersSaver) { mutableStateOf(initial) }
    val fields = searchFields(type, draft, scoped = repository != null)
    val field = fields.find { it.key == fieldKey }
    val choices = field?.picker?.invoke(onApply)
    if (choices != null) {
        FilterSheet(choices.title, repository, tr("关闭筛选"), onDismiss, scrollContent = false, footer = null) {
            FilterChoiceList(choices)
        }
        return
    }
    val count = draft.activeCount(type)
    FilterSheet(
        trf("筛选 {0}", SearchType.labels[type]), repository, tr("关闭筛选"), onDismiss,
        contentSpacing = 12.dp,
        footer = {
            GhButton(tr("重置"), Modifier.weight(1f), enabled = field?.active ?: (count > 0)) {
                draft = field?.clear(type, draft) ?: draft.cleared(type)
            }
            GhButton(tr("取消"), Modifier.weight(1f), onClick = onDismiss)
            GhButton(trc("应用", "action") + if (field == null && count > 0) " ($count)" else "", Modifier.weight(1.4f), primary = true) { onApply(draft) }
        },
    ) {
        if (field != null) field.editor { draft = it }
        else fields.forEach { item -> item.editor { draft = it } }
    }
}

@Composable
internal fun FilterField(label: String, value: String, onChange: (String) -> Unit, placeholder: String) {
    OutlinedTextField(
        value, onChange, Modifier.fillMaxWidth().semantics { contentDescription = label },
        label = { Text(label) }, placeholder = { Text(placeholder) }, singleLine = true,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PickerRow(label: String, value: String, options: List<String>, onSelect: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(6.dp))
                .background(Gh.c.canvasSubtle).menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                .semantics { contentDescription = "$label：$value" }.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(label, Modifier.weight(1f), color = Gh.c.fg, fontSize = 14.sp)
            Text(value, Modifier.weight(1f, fill = false), color = if (value == options.firstOrNull()) Gh.c.fgMuted else Gh.c.accent,
                fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Oc(R.drawable.oc_chevron_down, Gh.c.fgMuted, 14.dp)
        }
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.heightIn(max = 320.dp),
            containerColor = Gh.c.canvas,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, Gh.c.borderMuted.copy(alpha = 0.5f)),
            shadowElevation = 0.dp,
        ) {
            options.forEachIndexed { i, text ->
                val isSelected = text == value
                DropdownMenuItem(
                    text = {
                        Text(
                            text,
                            color = if (isSelected) Gh.c.accent else Gh.c.fg,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        )
                    },
                    trailingIcon = if (isSelected) {
                        { Oc(R.drawable.oc_check, Gh.c.accent, 16.dp) }
                    } else null,
                    onClick = { onSelect(i); expanded = false },
                )
            }
        }
    }
}
