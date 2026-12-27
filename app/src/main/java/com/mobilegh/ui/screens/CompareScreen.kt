package com.mobilegh.ui.screens

import androidx.compose.foundation.clickable
import com.mobilegh.ui.components.ScrollbarLazyColumn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.ui.components.Loading
import com.mobilegh.data.Branch
import com.mobilegh.data.Compare
import com.mobilegh.data.Comparison
import com.mobilegh.data.GitHub
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Screen
import com.mobilegh.nav.rememberBrowseLoader
import com.mobilegh.nav.rememberBrowsePager
import com.mobilegh.data.browseKey
import com.mobilegh.data.repoGroup
import com.mobilegh.ui.components.addLinkActions
import com.mobilegh.ui.components.Card
import com.mobilegh.ui.components.Chips
import com.mobilegh.ui.components.DiffModeToggle
import com.mobilegh.ui.components.GhDialog
import com.mobilegh.ui.components.GhButton
import com.mobilegh.ui.components.GhField
import com.mobilegh.ui.components.HDivider
import com.mobilegh.ui.components.LoadBox
import com.mobilegh.ui.components.MenuAction
import com.mobilegh.ui.components.MoreMenu
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.PagedList
import com.mobilegh.ui.components.StatCell
import com.mobilegh.ui.components.emptyItem
import com.mobilegh.ui.components.rememberCtx
import com.mobilegh.ui.components.toast
import com.mobilegh.ui.theme.Gh
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trc
import com.mobilegh.i18n.trf

/**
 * 比较两个版本（分支、标签或提交）。
 *
 * 顶部是一张「基准 / 目标」卡片，点一行直接在分支 / 标签里选，选完立即比较；右侧按钮可交换方向。
 * 结果是一张状态卡（领先 / 落后、提交数、文件数、增删行），下面分「文件」「提交」两页，
 * 文件页的代码对比支持左旧右新的分栏视图。输入 SHA、删除分支放在右上角菜单里。
 */
@Composable
fun CompareScreen(owner: String, name: String, initialBase: String = "HEAD~1", initialHead: String = "HEAD") {
    val g = Gh.c
    val nav = LocalNav.current
    val ctx = rememberCtx()
    val repo = rememberRepoInfo(owner, name)
    var base by rememberSaveable { mutableStateOf(initialBase) }
    var head by rememberSaveable { mutableStateOf(initialHead) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var threeDot by rememberSaveable { mutableStateOf(true) }
    // 0 不弹出；1 选基准；2 选目标；3 手动输入
    var dialog by rememberSaveable { mutableIntStateOf(0) }
    // 非 null 时弹出删除确认；只允许删除目标分支，且不能是默认分支
    var deleting by remember { mutableStateOf<Branch?>(null) }
    val compare = rememberBrowseLoader(browseKey("compare", base, head), repoGroup(owner, name)) { force ->
        Compare.load(owner, name, base, head, force = force)
    }
    val collapsed = remember(base, head) { mutableStateMapOf<String, Boolean>() }
    val r = repo.data
    val canDeleteHead = r != null && r.permissions?.push == true && !r.archived &&
        head != r.defaultBranch && head != base && !isShaRef(head)

    Page(
        tr("比较版本"),
        subtitle = "$owner/$name",
        onSubtitleClick = { nav.push(Screen.Repo(owner, name)) },
        actions = {
            com.mobilegh.ui.components.OcButton(R.drawable.oc_repo, { nav.push(Screen.Repo(owner, name)) }, description = tr("打开仓库"))
            MoreMenu(buildList {
                add(MenuAction(tr("打开仓库"), icon = R.drawable.oc_repo) { nav.push(Screen.Repo(owner, name)) })
                add(MenuAction(tr("输入提交 SHA")) { dialog = 3 })
                addLinkActions(ctx, "https://github.com/$owner/$name/compare/${com.mobilegh.data.Api.q(base)}...${com.mobilegh.data.Api.q(head)}")
                if (canDeleteHead) add(MenuAction(tr("删除分支"), danger = true) { deleting = Branch(name = head) })
            })
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            RefPickerCard(
                base = base, head = head,
                onBase = { dialog = 1 }, onHead = { dialog = 2 },
                onSwap = { val before = base; base = head; head = before },
            )
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.End) {
                GhButton(if (threeDot) tr("三点比较（...）") else tr("两点比较（..）"), onClick = { threeDot = !threeDot })
            }
            LoadBox(compare, Modifier.fillMaxWidth().weight(1f)) { c ->
                val rawFiles = remember(c) { c.files.distinctBy { it.filename } }
                val files by produceState<List<ParsedFile>?>(null, rawFiles) {
                    value = withContext(Dispatchers.Default) { rawFiles.map { f -> ParsedFile(f) } }
                }
                Column(Modifier.fillMaxSize()) {
                    if (c.aheadBy > 0 && r?.permissions?.push == true) {
                        GhButton(tr("发起拉取请求"), Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), primary = true) {
                            nav.push(Screen.NewPull(owner, name, head, base))
                        }
                    }
                    if (tab == 0) {
                    val commits = rememberBrowsePager(browseKey("compare-commits", base, head), repoGroup(owner, name), pageSize = 100) { page, force ->
                        if (page == 1 && !force) c.commits else Compare.load(owner, name, base, head, page, force).commits
                    }
                    PagedList(
                        commits, Modifier.weight(1f), itemKey = { it.sha }, empty = tr("两个版本之间没有提交"),
                        header = { item { CompareHeader(c, rawFiles.size, tab) { tab = it } } },
                    ) { CommitRow(owner, name, it) }
                    } else {
                    val listState = rememberLazyListState()
                    ScrollbarLazyColumn(Modifier.fillMaxSize().weight(1f), state = listState) {
                        item { CompareHeader(c, rawFiles.size, tab) { tab = it } }
                        if (rawFiles.size >= 300) item { Text(tr("GitHub 一次比较最多列出 300 个文件，这里可能只显示了部分变更。"), Modifier.padding(16.dp), color = g.attention, fontSize = 12.sp) }
                        val parsed = files
                        if (parsed == null) {
                            item(key = "compare-files-loading") { Loading(Modifier.fillMaxWidth().height(72.dp)) }
                        } else {
                            if (parsed.isEmpty()) emptyItem(listState, tr("两个版本没有可显示的文件差异"), R.drawable.oc_diff)
                            fileDiffs(parsed, collapsed, g) { f -> nav.push(Screen.FileView(owner, name, f.filename, head)) }
                        }
                        item { Spacer(Modifier.height(24.dp)) }
                    }
                    }
                }
            }
        }
    }

    when (dialog) {
        1 -> BranchPicker(owner, name, base, { dialog = 0 }) { base = it; dialog = 0 }
        2 -> BranchPicker(owner, name, head, { dialog = 0 }) { head = it; dialog = 0 }
        3 -> ManualRefDialog(base, head, { dialog = 0 }) { b, h -> base = b; head = h; dialog = 0 }
    }
    deleting?.let { b ->
        DeleteBranchDialog(owner, name, b, onDismiss = { deleting = null }) {
            deleting = null
            // 比较的目标分支已经不存在，回到上一页（分支列表）
            nav.pop()
            ctx.toast(trf("已删除分支 {0}", b.name))
        }
    }
}

/** 推送的基准是「某提交的上一个提交」（SHA^）时显示成可读文字；长 SHA 缩短到 7 位。 */
private fun refDisplayName(ref: String): String = when {
    ref.endsWith("^") -> trf("{0} 的上一个提交", ref.dropLast(1).take(7))
    isShaRef(ref) && ref.length > 12 -> ref.take(7)
    else -> ref
}

private fun isShaRef(ref: String) = ref.length >= 7 && ref.all { it in "0123456789abcdefABCDEF" }

/** 顶部：基准 / 目标 两行合在一张卡片里，右侧一个交换按钮 */
@Composable
private fun RefPickerCard(base: String, head: String, onBase: () -> Unit, onHead: () -> Unit, onSwap: () -> Unit) {
    val g = Gh.c
    Card(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                RefLine(tr("基准（旧）"), base, onBase)
                HDivider()
                RefLine(tr("目标（新）"), head, onHead)
            }
            Box(
                // 触摸区域至少 48dp，和其他可点按的行一致
                Modifier.padding(end = 10.dp).size(48.dp).clip(CircleShape).clickable(onClickLabel = tr("交换基准与目标"), onClick = onSwap),
                contentAlignment = Alignment.Center,
            ) { Oc(R.drawable.oc_arrow_switch, g.fgMuted, 18.dp) }
        }
    }
}

@Composable
private fun RefLine(label: String, ref: String, onClick: () -> Unit) {
    val g = Gh.c
    val isSha = isShaRef(ref.removeSuffix("^"))
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = trf("选择{0}", label), onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 11.sp, color = g.fgMuted)
            Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Oc(if (isSha) R.drawable.oc_git_commit else R.drawable.oc_git_branch, g.fgMuted, 14.dp)
                Spacer(Modifier.width(6.dp))
                Text(
                    refDisplayName(ref),
                    Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = g.fg,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Oc(R.drawable.oc_chevron_down, g.fgMuted, 12.dp)
    }
}

/** 列表头部：结果摘要 + 提交 / 文件 切换（默认优先展示提交列表） */
@Composable
private fun CompareHeader(c: Comparison, fileCount: Int, tab: Int, onTab: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        CompareSummary(c, fileCount)
        // 数量已在摘要卡里，标签只写名称；文件页的统一 / 分栏切换和标签同一行，省一行高度
        Row(Modifier.fillMaxWidth().padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Chips(listOf(trc("提交", "count"), tr("文件")), tab, Modifier.weight(1f)) { onTab(it) }
            if (tab == 1 && fileCount > 0) DiffModeToggle(Modifier.padding(start = 8.dp))
        }
        HDivider()
    }
}

/** 结果摘要：一张卡片，上半是领先 / 落后状态，下半是提交数、文件数、增删行 */
@Composable
private fun CompareSummary(c: Comparison, fileCount: Int) {
    val g = Gh.c
    val additions = c.files.sumOf { it.additions }
    val deletions = c.files.sumOf { it.deletions }
    val (statusText, statusColor) = when (c.status) {
        "identical" -> tr("两个版本内容相同") to g.fgMuted
        "ahead" -> trf("目标版本领先基准 {0} 个提交，可以直接合入", c.aheadBy) to g.success
        "behind" -> trf("目标版本比基准落后 {0} 个提交", c.behindBy) to g.attention
        "diverged" -> trf("版本已分叉。目标领先基准 {0} 个提交，落后 {1} 个提交", c.aheadBy, c.behindBy) to g.attention
        else -> trf("领先 {0}，落后 {1}", c.aheadBy, c.behindBy) to g.fgMuted
    }
    Card(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        Column {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Oc(if (c.status == "identical") R.drawable.oc_check_circle else R.drawable.oc_git_compare, statusColor, 16.dp)
                Spacer(Modifier.width(8.dp))
                Text(statusText, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = statusColor)
            }
            HDivider()
            Row(Modifier.fillMaxWidth()) {
                StatCell("${c.totalCommits}", trc("提交", "count"), Modifier.weight(1f))
                StatCell("$fileCount", tr("文件"), Modifier.weight(1f))
                Column(Modifier.weight(1f).padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("+$additions", fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold, color = g.success, maxLines = 1)
                        Spacer(Modifier.width(6.dp))
                        Text("−$deletions", fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold, color = g.danger, maxLines = 1)
                    }
                    Text(tr("增删行数"), fontSize = 11.sp, color = g.fgMuted, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun ManualRefDialog(base: String, head: String, onDismiss: () -> Unit, onApply: (String, String) -> Unit) {
    var b by remember { mutableStateOf(base) }
    var h by remember { mutableStateOf(head) }
    GhDialog(
        tr("输入版本"), onDismiss, confirm = tr("比较"),
        onConfirm = { if (b.isNotBlank() && h.isNotBlank()) onApply(b.trim(), h.trim()) },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            GhField(b, { b = it }, tr("基准版本（旧）"), placeholder = tr("分支、标签或提交 SHA"))
            GhField(h, { h = it }, tr("目标版本（新）"), placeholder = tr("分支、标签或提交 SHA"))
        }
    }
}
