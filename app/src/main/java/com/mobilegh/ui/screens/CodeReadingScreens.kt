package com.mobilegh.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import com.mobilegh.ui.components.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.*
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.nav.*
import com.mobilegh.ui.components.*
import com.mobilegh.ui.theme.CodeStyle
import com.mobilegh.ui.theme.Dimens
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun CodeSearchScreen(owner: String, name: String) {
    var input by rememberSaveable(owner, name) { mutableStateOf("") }
    var submitted by rememberSaveable(owner, name) { mutableStateOf(false) }
    var filters by rememberSaveable(owner, name, stateSaver = SearchFiltersSaver) { mutableStateOf(SearchFilters()) }
    var editing by rememberSaveable(owner, name) { mutableStateOf<String?>(null) }
    val focus = LocalFocusManager.current
    fun edit(value: String) {
        input = value
        submitted = false
    }
    fun submit(next: SearchFilters = filters) {
        val search = repositoryCodeSearch(owner, name, input, next)
        submitted = true
        if (search != null) {
            focus.clearFocus()
            History.search(search.query, SearchType.CODE, search.keyword, SearchFilterCodec.encode(search.filters))
        }
    }
    fun changeFilters(next: SearchFilters) {
        filters = next
        if (input.isNotBlank()) submit(next)
    }
    val search = remember(owner, name, input, filters, submitted) {
        if (submitted) repositoryCodeSearch(owner, name, input, filters) else null
    }
    val tags: @Composable () -> Unit = {
        SearchTags(SearchType.CODE, filters, compact = search != null, scoped = true,
            onEdit = { focus.clearFocus(); editing = it },
            onRemove = { changeFilters(filters.remove(SearchType.CODE, it)) }, onClear = { changeFilters(SearchFilters()) })
    }
    Page(tr("仓库代码搜索"), subtitle = "$owner/$name") { pad ->
        Column(Modifier.padding(pad).consumeWindowInsets(pad).imePadding().fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CompactSearchField(
                    input, ::edit, tr("搜索代码内容"), Modifier.weight(1f),
                    hint = tr("搜索代码内容"),
                    onSearch = { submit() },
                    trailing = {
                        if (input.isNotEmpty()) FieldAction(R.drawable.oc_x, tr("清除输入")) { edit("") }
                        FieldAction(R.drawable.oc_arrow_right, tr("搜索代码"), Gh.c.accent) { submit() }
                    },
                )
                FilterEntry(filters.activeCount(SearchType.CODE)) {
                    focus.clearFocus()
                    editing = ""
                }
            }
            IconText(R.drawable.oc_git_branch, tr("搜索默认分支中的代码"), modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
            HDivider()
            if (search != null) {
                tags()
                key(search.query) {
                    SearchResults(search.query, search.highlight, Screen.Repo(owner, name))
                }
            } else {
                Column(Modifier.fillMaxSize().verticalScrollWithBar()) {
                    if (submitted) InlineError(repositoryQueryError(input.trim()) ?: tr("请输入要搜索的代码"), Modifier.padding(horizontal = 16.dp))
                    tags()
                    val revision by History.changes.collectAsState()
                    val recent = remember(revision, owner, name, Session.login) {
                        History.data().searches.filter { entry ->
                            entry.type == SearchType.CODE && entry.keyword.isNotBlank() &&
                                SearchFilterCodec.decode(entry.filters)?.codeRepo.equals("$owner/$name", true)
                        }
                    }
                    if (recent.isNotEmpty()) {
                        HDivider()
                        SectionTitle(tr("搜索历史"))
                        recent.forEach { entry ->
                            SearchHistoryRow(entry, onOpen = {
                                val saved = SearchFilterCodec.decode(it.filters) ?: return@SearchHistoryRow
                                filters = saved.copy(codeRepo = "", codeOwner = "")
                                input = it.keyword
                                submit(filters)
                            }, onRemove = History::removeSearch, scoped = true)
                        }
                    }
                }
            }
        }
    }
    editing?.let { key ->
        SearchFilterDialog(SearchType.CODE, filters, {
            editing = null
            changeFilters(it)
        }, { editing = null }, key, "$owner/$name")
    }
}

@Composable
fun CodeSearchResults(query: String, highlight: String = query, state: LazyListState = rememberLazyListState()) {
    SearchResults(query, highlight, null, state = state)
}

@Composable
private fun SearchResults(
    query: String, highlight: String, repository: Screen.Repo?, filesOnly: Boolean = false,
    state: LazyListState = rememberLazyListState(),
) {
    val nav = LocalNav.current
    val mark = Gh.c.attention.copy(alpha = 0.32f)
    val key = if (filesOnly) "file-search:$query" else "code-search:$query"
    val group = if (filesOnly && repository != null) repoGroup(repository.owner, repository.name) else RepoWrite.CODE
    val pager = rememberBrowsePager(key, group, fetchPage = { page, force ->
        val result = CodeReading.search(query, page, force)
        PagerPage(
            result.items,
            hasMore = result.items.isNotEmpty() && searchHasNextPage(page, 30, result.totalCount),
            metadata = PageMetadata(result.totalCount, result.incompleteResults),
        )
    })
    val total = pager.metadata.totalCount
    val incomplete = pager.metadata.incomplete
    val empty = if (filesOnly) tr("GitHub 搜索没有找到匹配的文件。新提交的文件需要等 GitHub 建好索引；也可以按目录浏览") else tr("没有找到匹配的代码")
    PagedList(
        pager, state = state,
        itemFilter = repository?.let { scope -> { hit -> hit.belongsTo(scope.owner, scope.name) } },
        itemKey = { if (repository == null) "${it.repository.fullName}:${it.path}" else it.path },
        empty = empty, filteredEmpty = empty,
        emptyIcon = if (filesOnly) R.drawable.oc_search else R.drawable.oc_code,
        header = {
            if (total > 0 || incomplete) item {
                if (total > 0) Text(
                    if (repository == null) trf("在默认分支找到 {0} 个结果", total) else trf("{0} 个结果", total),
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = Gh.c.fgMuted, fontSize = 12.sp,
                )
                if (incomplete || total > GITHUB_SEARCH_RESULT_CAP) {
                    Text(tr("GitHub 只返回了部分结果，请缩小搜索范围"), Modifier.padding(horizontal = 16.dp, vertical = 4.dp), color = Gh.c.attention, fontSize = 12.sp)
                }
            }
        },
    ) { hit ->
        val open = {
            if (repository == null) nav.pushLink(Screen.FileView(hit.repository.owner.login, hit.repository.name, hit.path, hit.repository.defaultBranch))
            else nav.push(Screen.FileView(repository.owner, repository.name, hit.path, null))
        }
        if (filesOnly) FileRow(hit.path, false, highlight, onClick = open)
        else Column(Modifier.fillMaxWidth().clickable(onClick = open).padding(14.dp)) {
            if (repository == null) {
                val repo = hit.repository
                IconText(R.drawable.oc_repo, repo.fullName.ifBlank { "${repo.owner.login}/${repo.name}" }, Gh.c.accent,
                    Modifier.clickable { nav.push(Screen.Repo(repo.owner.login, repo.name)) }.padding(vertical = 4.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Oc(R.drawable.oc_file_code, Gh.c.fgMuted, 16.dp)
                Text(SearchText.annotated(hit.path, highlight, mark), color = Gh.c.accent, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            hit.textMatches.firstOrNull()?.fragment?.takeIf { it.isNotBlank() }?.let { fragment ->
                Text(
                    SearchText.annotated(fragment.take(1200), highlight, mark),
                    Modifier.padding(top = 8.dp).fillMaxWidth().background(Gh.c.canvasSubtle, RoundedCornerShape(Dimens.radiusSmall)).padding(10.dp),
                    fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = Gh.c.fg,
                    maxLines = 7, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun FileFinderScreen(owner: String, name: String, ref: String?) {
    val nav = LocalNav.current
    val focus = LocalFocusManager.current
    var input by rememberSaveable(owner, name, ref) { mutableStateOf("") }
    var useGitHub by rememberSaveable(owner, name, ref) { mutableStateOf(false) }
    val keyword = input.trim()
    val remoteQuery = remember(owner, name, keyword) { fileSearchQuery(owner, name, keyword) }
    fun edit(value: String) {
        useGitHub = false
        input = value
    }
    fun searchCode() = nav.push(Screen.CodeSearch(owner, name))
    Page(
        tr("查找文件"), subtitle = "$owner/$name",
        actions = {
            OcButton(R.drawable.oc_code, ::searchCode, description = tr("搜索代码内容"))
        },
    ) { pad ->
        Column(Modifier.padding(pad).consumeWindowInsets(pad).imePadding().fillMaxSize()) {
            CompactSearchField(
                input, ::edit, tr("输入文件名或路径"),
                Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp).heightIn(min = 50.dp),
                onSearch = { focus.clearFocus() },
                trailing = { if (input.isNotEmpty()) FieldAction(R.drawable.oc_x, tr("清除输入")) { edit("") } },
            )
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconText(
                    R.drawable.oc_git_branch,
                    if (useGitHub) tr("默认分支") else ref ?: tr("默认分支"),
                    modifier = Modifier.weight(1f),
                )
                if (useGitHub) SectionActionChip(tr("返回文件树")) { useGitHub = false }
                else SectionActionChip(tr("浏览目录")) { nav.push(Screen.Files(owner, name, "", ref)) }
            }
            HDivider()
            when {
                keyword.isBlank() -> FileShortcuts(onSearchCode = ::searchCode) {
                    focus.clearFocus()
                    edit(it)
                }
                useGitHub && remoteQuery != null -> SearchResults(remoteQuery, keyword, Screen.Repo(owner, name), filesOnly = true)
                else -> {
                    val index = rememberBrowseLoader("file-index:$ref", repoGroup(owner, name), browseKey("index", ref)) { force ->
                        CodeReading.files(owner, name, ref, force)
                    }
                    val data = index.data
                    if (data == null || data.truncated) {
                        val slow by produceState(false, index.loading) {
                            value = false
                            if (index.loading) {
                                delay(1000)
                                value = true
                            }
                        }
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                            val error = index.error
                            if (error != null) InlineError(error) { index.refresh() }
                            else IconText(
                                if (data == null) R.drawable.oc_sync else R.drawable.oc_alert,
                                if (data == null) tr("正在读取文件树…") else tr("文件树不完整，只显示已读取的匹配项"),
                                maxLines = 3,
                            )
                            if (remoteQuery != null && (slow || error != null || data?.truncated == true)) {
                                GhButton(tr("用 GitHub 搜索默认分支"), Modifier.padding(top = 8.dp), icon = R.drawable.oc_mark_github) {
                                    focus.clearFocus()
                                    useGitHub = true
                                }
                            }
                        }
                    }
                    if (data != null) key(data.commit) {
                        FileMatchesList(data, keyword, onClear = { edit("") }) { file ->
                            if (file.type == "tree") nav.push(Screen.Files(owner, name, file.path, data.commit))
                            else nav.push(Screen.FileView(owner, name, file.path, data.commit))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FileShortcuts(onSearchCode: () -> Unit, onPick: (String) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScrollWithBar().padding(bottom = 16.dp)) {
        SectionTitle(tr("快速查找"))
        FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterOption("README", false, icon = R.drawable.oc_book) { onPick("README") }
            FilterOption("LICENSE", false, icon = R.drawable.oc_law) { onPick("LICENSE") }
            FilterOption(tr("工作流"), false, icon = R.drawable.oc_workflow) { onPick(".github/workflows") }
            FilterOption("package.json", false, icon = R.drawable.oc_package) { onPick("package.json") }
            FilterOption("Dockerfile", false, icon = R.drawable.oc_file_code) { onPick("Dockerfile") }
            FilterOption("Gradle", false) { onPick(".gradle") }
            FilterOption("Markdown", false) { onPick(".md") }
            FilterOption("YAML", false) { onPick(".yml") }
        }
        Text(
            tr("用空格分隔多个关键词，例如 src main.kt"),
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp), color = Gh.c.fgMuted, fontSize = 13.sp,
        )
        MenuGroup {
            MenuRow(R.drawable.oc_code, tr("搜索代码内容"), Gh.c.accent, value = tr("搜索默认分支中的代码"), onClick = onSearchCode)
        }
    }
}

@Composable
private fun FileMatchesList(
    index: RepositoryFileIndex,
    keyword: String,
    onClear: () -> Unit,
    onOpen: (RepositoryTreeEntry) -> Unit,
) {
    val matches by produceState<Pair<String, FileMatches>?>(null, index, keyword) {
        if (index.entries.size > 5000) delay(50)
        value = keyword to withContext(Dispatchers.Default) { CodeReading.filterFiles(index.entries, keyword) }
    }
    val (matchedKeyword, result) = matches ?: return
    val state = key(matchedKeyword) { rememberLazyListState() }
    RegisterScrollTop(state)
    ScrollbarLazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(bottom = 16.dp)) {
        if (result.entries.isEmpty()) {
            if (keyword == matchedKeyword) emptyItem(state, tr("没有匹配的文件或目录"), R.drawable.oc_search, tr("清除输入"), onClear)
        } else {
            item {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Text(trf("在 {1} 中找到 {0} 个匹配路径", result.count, index.commit.take(7)), color = Gh.c.fgMuted, fontSize = 12.sp)
                    if (result.count > result.entries.size) {
                        Text(trf("显示前 {0} 项，请继续输入以缩小范围", result.entries.size), color = Gh.c.fgMuted, fontSize = 12.sp)
                    }
                }
            }
            boxedItems(result.entries, key = { it.path }) { file ->
                FileRow(file.path, file.type == "tree", matchedKeyword, enabled = keyword == matchedKeyword) { onOpen(file) }
            }
        }
    }
}

@Composable
private fun FileRow(path: String, directory: Boolean, keyword: String, enabled: Boolean = true, onClick: () -> Unit) {
    val mark = Gh.c.attention.copy(alpha = 0.32f)
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (directory) Oc(R.drawable.oc_file_directory_fill, Gh.c.folder)
        else Oc(if (ext(path) in IMAGE_EXT) R.drawable.oc_file_media else R.drawable.oc_file, Gh.c.fgMuted)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                SearchText.annotated(path.substringAfterLast('/'), keyword, mark),
                color = Gh.c.fg, fontWeight = FontWeight.Medium, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if ('/' in path) Text(
                SearchText.annotated(path, keyword, mark),
                color = Gh.c.fgMuted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        if (directory) Oc(R.drawable.oc_chevron_right, Gh.c.fgMuted, 14.dp)
    }
}

@Composable
fun BlameScreen(owner: String, name: String, path: String, ref: String?) {
    val nav = LocalNav.current
    val blame = rememberBrowseLoader("blame:$ref", repoGroup(owner, name), browseKey("blame", ref, path)) { CodeReading.blame(owner, name, path, ref) }
    var lineInput by rememberSaveable { mutableStateOf("") }
    Page(tr("逐行归因"), subtitle = path, actions = {
        OcButton(R.drawable.oc_file_code, { nav.push(Screen.FileView(owner, name, path, blame.data?.commit ?: ref)) })
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            GhField(lineInput, { lineInput = it.filter(Char::isDigit) }, tr("定位行号（留空查看全部）"), Modifier.fillMaxWidth().padding(12.dp))
            LoadBox(blame, Modifier.fillMaxWidth().weight(1f)) { data ->
                val line = lineInput.toIntOrNull()
                val ranges = if (lineInput.isBlank()) data.ranges else listOfNotNull(line?.let(data::rangeFor))
                Column(Modifier.fillMaxSize()) {
                    Text("$owner/$name  ${data.commit.take(7)}", Modifier.padding(horizontal = 16.dp, vertical = 6.dp), color = Gh.c.fgMuted, fontSize = 12.sp)
                    data.sourceNote?.let { Text(it, Modifier.padding(horizontal = 16.dp, vertical = 4.dp), color = Gh.c.attention, fontSize = 12.sp) }
                    if (ranges.isEmpty()) {
                        EmptyState(
                            if (lineInput.isBlank()) tr("该文件没有可用的行归因") else tr("行号不在该文件中"),
                            modifier = Modifier.fillMaxWidth().weight(1f),
                        )
                    } else ScrollbarLazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                        ranges.forEach { range ->
                            item(key = "commit:${range.start}") {
                                Row(Modifier.fillMaxWidth().clickable { nav.push(Screen.CommitDetail(owner, name, range.commit)) }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Avatar(range.avatar, 28.dp)
                                    Column(Modifier.weight(1f).padding(start = 10.dp)) {
                                        Text(trf("{0}  第 {1}–{2} 行", range.author, range.start, range.end), color = Gh.c.fg, fontSize = 13.sp)
                                        Text(range.message, color = Gh.c.accent, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        Text("${range.commit.take(7)}  ${relTime(range.date)}", color = Gh.c.fgMuted, fontSize = 11.sp)
                                    }
                                }
                                HDivider()
                            }
                            val count = (minOf(range.end, data.lines.size) - range.start + 1).coerceAtLeast(0)
                            val chunkCount = codeSelectionChunkCount(count)
                            items(chunkCount, key = { chunkIdx -> "lines:${range.start}:$chunkIdx" }) { chunkIdx ->
                                val chunkRange = codeSelectionChunkRange(chunkIdx, count)
                                key(chunkRange) {
                                    SelectionContainer {
                                        Column(Modifier.fillMaxWidth()) {
                                            for (offset in chunkRange) {
                                                val number = range.start + offset
                                                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp)) {
                                                    DisableSelection {
                                                        Text("$number", Modifier.width(48.dp), color = Gh.c.fgMuted, style = CodeStyle)
                                                    }
                                                    Text(data.lines[number - 1], Modifier.weight(1f), color = Gh.c.fg, style = CodeStyle)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
