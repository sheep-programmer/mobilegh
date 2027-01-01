package com.mobilegh.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import com.mobilegh.ui.components.GhProgressBar
import com.mobilegh.ui.components.ScrollbarLazyColumn
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.GitHub
import com.mobilegh.data.GitUpload
import com.mobilegh.data.RepoWrite
import com.mobilegh.data.Session
import com.mobilegh.data.UploadItem
import com.mobilegh.data.UploadStage
import com.mobilegh.data.UploadProgress
import com.mobilegh.data.UploadResult
import com.mobilegh.data.UploadSource
import com.mobilegh.data.WriteTarget
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Screen
import com.mobilegh.nav.guarded
import com.mobilegh.nav.rememberLoader
import com.mobilegh.nav.retain
import com.mobilegh.ui.components.Card
import com.mobilegh.ui.components.CompactSearchField
import com.mobilegh.ui.components.EmptyState
import com.mobilegh.ui.components.ErrorState
import com.mobilegh.ui.components.GhButton
import com.mobilegh.ui.components.ButtonRowAdaptive
import com.mobilegh.ui.components.GhDialog
import com.mobilegh.ui.components.GhField
import com.mobilegh.ui.components.HDivider
import com.mobilegh.ui.components.InlineError
import com.mobilegh.ui.components.Loading
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.OcButton
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.RadioRow
import com.mobilegh.ui.components.SwitchRow
import com.mobilegh.ui.components.fmtSize
import com.mobilegh.ui.components.rememberCtx
import com.mobilegh.ui.components.toast
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf

/**
 * 上传页的本机状态。文件清单可能有几千项，只挂在页面条目上（不进 saved state）；
 * [UploadState.raw] 是用户实际选中的内容，界面上显示的清单由 [GitUpload.triage] 派生，
 * 移除一项后原本被判定「重复」的那一项会重新可用。
 */
private class UploadState {
    private val raw = mutableListOf<UploadItem>()
    var selection by mutableStateOf(GitUpload.triage(emptyList()))
        private set
    val items get() = selection.rows
    var pendingFolder by mutableStateOf<UploadSource.Group?>(null)
    var query by mutableStateOf("")
    var reviewSkipped by mutableStateOf(false)
    var nextPr by mutableStateOf<Screen.NewPull?>(null)
    var completed by mutableStateOf<UploadResult?>(null)
    var excluded by mutableStateOf(emptyList<UploadItem>())
    var progress by mutableStateOf<UploadProgress?>(null)
    var error by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)
    var reading by mutableStateOf(false)
    var job: Job? = null
    /** 已经生成的提交：分支没跟上时用它告诉用户内容在哪，绝不假装「失败 = 什么都没发生」 */
    var commit by mutableStateOf<String?>(null)
    var confirmClear by mutableStateOf(false)
    var confirmLeave by mutableStateOf(false)
    /** null = 跟随 ref：分支可以直接提交，标签/提交只能新建分支 */
    var useNewBranch by mutableStateOf<Boolean?>(null)

    fun add(list: List<UploadItem>) {
        query = ""
        raw.addAll(list)
        sync()
    }

    fun remove(index: Int) {
        if (index !in raw.indices) return
        raw.removeAt(index)
        sync()
    }

    fun clearAll() {
        query = ""
        raw.clear()
        sync()
    }

    private fun sync() {
        error = null
        selection = GitUpload.triage(raw)
    }
}

/**
 * 上传文件（夹）：文件对象用 git 自己的传输（packfile）推进仓库，再用 Data API 在基准树上
 * 生成新树与**一个**提交，最后快进分支，等同于电脑上的 `git add` + `commit` + `push`。
 *
 * 选择文件夹时保留目录层级。多次选择共用同一份清单，
 * 超过普通 Git 文件大小限制的条目由 GitUpload.triage 标为 LFS 或跳过。
 */
@Composable
@Suppress("CyclomaticComplexMethod")
fun UploadFilesScreen(owner: String, name: String, path: String, ref: String?) {
    val nav = LocalNav.current
    val ctx = rememberCtx()
    val entry = LocalEntry.current
    val g = Gh.c
    val target = rememberLoader("upload-target") { WriteTarget.load(owner, name, ref) }
    val branches = rememberLoader("upload-branches") { GitHub.branches(owner, name, 1, it).map { b -> b.name } }
    val st = retain("upload") { UploadState() }
    val t = target.data
    val selection = st.selection
    val skipped = selection.excluded.size
    val visible = remember(selection, st.query) { matchingUploadRows(selection.rows, st.query) }

    var summary by rememberSaveable { mutableStateOf("") }
    var description by rememberSaveable { mutableStateOf("") }
    var branchInput by rememberSaveable { mutableStateOf("") }
    var openPr by rememberSaveable { mutableStateOf(true) }

    // 空仓库：没有提交可当基准，也没有既有分支可提，就把选中的内容直接建成默认分支的第一个提交；
    // 也不能挑新分支去建 PR（目标分支还不存在），所以这里固定不新建分支
    val emptyRepo = t?.emptyRepo == true
    val newBranch = if (emptyRepo) false else st.useNewBranch ?: (t?.branch == null)
    // 新建分支时留空就用和网页一致的默认名（<login>-patch-1）
    val suggestedBranch = RepoWrite.patchBranch(Session.login, branches.data ?: emptyList())
    val branch = if (newBranch) branchInput.trim().ifBlank { suggestedBranch } else t?.baseRef.orEmpty()
    val branchTaken = newBranch && branches.data?.any { it.equals(branch, ignoreCase = true) } == true
    val canSubmit = t?.canPush == true && selection.files.isNotEmpty() && !st.busy && !st.reading &&
        (!newBranch || (RepoWrite.validBranch(branch) && !branchTaken && branch.isNotEmpty()))
    // 系统返回键不经过 Page 的 onBack，必须自己拦下：选好的清单和进行中的上传不能一划就没
    androidx.activity.compose.BackHandler(enabled = st.busy || st.items.isNotEmpty()) { st.confirmLeave = true }

    fun accept(group: UploadSource.Group, contentsOnly: Boolean = false) {
        if (group.entries.isEmpty()) ctx.toast(tr("没有找到可上传的文件"))
        else st.add(group.entries.map { it.target(path, contentsOnly) })
    }

    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNullOrEmpty()) { st.reading = false; return@rememberLauncherForActivityResult }
        uris.forEach { UploadSource.persistRead(ctx, it) }
        entry.scope.launch {
            // 递归统计可能很慢（几千个文件），统计完前不让重复点
            val read = runCatching { UploadSource.readFiles(ctx, uris) }
            st.reading = false
            if (read.isFailure) st.error = tr("读取所选文件失败：") + read.exceptionOrNull()?.friendlyText()
            else accept(read.getOrThrow())
        }
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree == null) { st.reading = false; return@rememberLauncherForActivityResult }
        UploadSource.persistRead(ctx, tree)
        entry.scope.launch {
            val read = runCatching { UploadSource.readFolder(ctx, tree) }
            st.reading = false
            if (read.isFailure) st.error = tr("读取文件夹失败：") + read.exceptionOrNull()?.friendlyText()
            else {
                val group = read.getOrThrow()
                if (group.entries.any { it.skip == null }) st.pendingFolder = group else accept(group)
            }
        }
    }

    fun upload() {
        val files = selection.files
        val base = t?.baseRef ?: return
        if (!canSubmit || st.busy || st.reading) return
        st.busy = true
        st.error = null
        st.commit = null
        st.progress = UploadProgress(0, files.size, 0, files.sumOf { it.size }, "")
        val message = summary
        val details = description
        val asNew = newBranch
        val startPull = asNew && openPr
        st.job = entry.scope.launch {
            try {
                val r = entry.guarded {
                    GitUpload.run(
                        owner, name, branch, base, files, message, asNew,
                        open = { UploadSource.open(ctx, it.uri) },
                        onProgress = { st.progress = it },
                        onCommit = { st.commit = it },
                        description = details,
                    )
                }
                st.busy = false
                st.progress = null
                if (r.sha != null) {
                    RepoWrite.changed(owner, name)
                    st.clearAll()
                    summary = ""
                    description = ""
                }
                val next = if (startPull && r.sha != null)
                    Screen.NewPull(owner, name, r.branch, t.prBase, r.title, details.trim()) else null
                if (next != null && selection.excluded.isEmpty() && r.unchangedPaths.isEmpty()) {
                    nav.replace(next)
                } else {
                    st.nextPr = next
                    st.excluded = selection.excluded
                    st.completed = r
                }
            } catch (e: CancellationException) {
                st.busy = false
                st.progress = null
                st.error = st.commit?.let {
                    trf("已取消上传。提交 {0} 已创建，但无法确认分支是否更新。请先检查分支和提交历史。", it.take(7))
                } ?: tr("已取消上传，GitHub 上尚未创建提交。")
                throw e
            } catch (e: Throwable) {
                st.busy = false
                st.progress = null
                st.error = GitUpload.explain(e, st.commit)
            }
        }
    }

    Page(
        tr("上传文件"),
        subtitle = "${t?.baseRef ?: ref ?: tr("默认分支")}  $owner/$name" + if (path.isEmpty()) "" else "/$path/",
        onBack = { if (st.busy || st.items.isNotEmpty()) st.confirmLeave = true else nav.pop() },
        actions = {
            if (st.items.isNotEmpty() && !st.busy && !st.reading) OcButton(R.drawable.oc_trash, { st.confirmClear = true }, g.fgMuted, description = tr("清空已选"))
        },
        bottomBar = {
            Column(Modifier.background(g.header).navigationBarsPadding().imePadding()) {
                HDivider()
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(GitUpload.summary(selection.files.size, selection.bytes, skipped), fontSize = 12.sp, color = g.fgMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (skipped > 0) Text(
                            tr("未上传的原因见文件列表"),
                            fontSize = 11.sp, color = g.attention, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    GhButton(if (st.busy) tr("上传中…") else tr("上传并提交"), primary = true, enabled = canSubmit) {
                        if (skipped > 0) st.reviewSkipped = true else upload()
                    }
                }
            }
        },
    ) { pad ->
        when {
            target.error != null && t == null -> ErrorState(target.error!!, Modifier.padding(pad).fillMaxSize()) { target.load(true) }
            t == null -> Loading(Modifier.padding(pad).fillMaxSize())
            else -> ScrollbarLazyColumn(Modifier.padding(pad).fillMaxSize()) {
                // 上面的表单固定在首项，下面的清单可能几千项，只能懒加载
                item {
                    Column {
                        if (!t.canPush) NoPushNotice(t.repo)
                        if (emptyRepo) Text(
                            trf("仓库还是空的。所选文件将直接提交到 {0}，作为仓库的首次提交。", t.baseRef),
                            Modifier.padding(horizontal = 16.dp, vertical = 4.dp), fontSize = 12.sp, lineHeight = 17.sp, color = g.fgMuted,
                        )
                        if (t.canPush) ButtonRowAdaptive(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                            GhButton(tr("选择文件"), icon = R.drawable.oc_file, enabled = !st.busy && !st.reading) {
                                st.reading = true
                                runCatching { pickFiles.launch(arrayOf("*/*")) }.onFailure { st.reading = false; ctx.toast(tr("这台设备没有可用的文件选择器")) }
                            }
                            GhButton(tr("选择文件夹"), icon = R.drawable.oc_file_directory, enabled = !st.busy && !st.reading) {
                                st.reading = true
                                runCatching { pickFolder.launch(null) }.onFailure { st.reading = false; ctx.toast(tr("这台设备没有可用的目录选择器")) }
                            }
                        }
                        if (st.reading) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Oc(R.drawable.oc_sync, g.accent, 14.dp)
                            Spacer(Modifier.width(8.dp))
                            Text(tr("正在统计选中的文件…"), fontSize = 13.sp, color = g.fgMuted)
                        }
                        Text(
                            trf(
                                "每次最多选择 {0} 个文件。单独选的文件放在当前目录，要保留 .github/workflows/ 等路径，请选择文件夹。超过 {1} MiB 的文件会尝试通过 Git LFS 上传。\n本次上传只生成一个提交，未选中的文件不受影响。",
                                GitUpload.MAX_FOLDER_FILES, GitUpload.MAX_FILE_BYTES / 1024 / 1024,
                            ),
                            Modifier.padding(horizontal = 16.dp, vertical = 4.dp), fontSize = 12.sp, lineHeight = 17.sp, color = g.fgMuted,
                        )

                        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                            GhField(summary, { summary = it }, tr("提交信息"), labelAbove = true, placeholder = tr("留空时按实际变更自动生成"), enabled = !st.busy, allowEmoji = true)
                            Spacer(Modifier.height(8.dp))
                            GhField(description, { description = it }, tr("补充说明（可选）"), singleLine = false, minLines = 2, labelAbove = true, enabled = !st.busy, allowEmoji = true)
                            Spacer(Modifier.height(10.dp))
                            RadioRow(!newBranch, trf("直接提交到 {0}", t.baseRef),
                                when {
                                    emptyRepo -> tr("这是仓库的首次提交")
                                    t.branch == null -> trf("{0} 不是分支，无法直接提交", t.baseRef)
                                    t.branch.protected -> tr("该分支受保护，推送可能被 GitHub 拒绝")
                                    else -> tr("所有文件上传成功后才会更新分支")
                                },
                                enabled = (t.branch != null || emptyRepo) && !st.busy,
                            ) { st.useNewBranch = false }
                            RadioRow(newBranch, tr("新建分支并推送"), trf("从 {0} 新建分支", t.baseRef), enabled = !st.busy && !emptyRepo) { st.useNewBranch = true }
                            if (newBranch) {
                                Spacer(Modifier.height(4.dp))
                                GhField(branchInput, { branchInput = it }, tr("新分支名称"), placeholder = suggestedBranch, enabled = !st.busy)
                                when {
                                    branchInput.isNotBlank() && !RepoWrite.validBranch(branchInput.trim()) -> Text(tr("分支名称无效"), fontSize = 12.sp, color = g.danger)
                                    branchTaken -> Text(tr("已存在同名分支"), fontSize = 12.sp, color = g.danger)
                                }
                                if (branchInput.isBlank()) Text(trf("留空则使用 {0}", branch), fontSize = 11.sp, color = g.fgMuted)
                                Spacer(Modifier.height(6.dp))
                                SwitchRow(tr("推送后创建拉取请求"), trf("合并到 {0}", t.prBase), openPr, enabled = !st.busy) { openPr = it }
                            }
                        }

                        if (st.busy) UploadProgressCard(st.progress)
                        st.error?.let { InlineError(it, Modifier.padding(horizontal = 16.dp)) }

                        if (st.items.isEmpty()) {
                            if (!st.reading) EmptyState(if (t.canPush) tr("还没有选择文件") else tr("没有推送权限"), R.drawable.oc_upload, Modifier.fillMaxWidth())
                        } else {
                            HDivider()
                            Text(
                                trf("已选 {0} 项", st.items.size) + if (skipped > 0) trf("（{0} 项不上传）", skipped) else "",
                                Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 4.dp),
                                fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = g.fg,
                            )
                            if (selection.githubFiles > 0) Text(
                                trf("包含 .github/ 下的 {0} 个文件", selection.githubFiles),
                                Modifier.padding(horizontal = 16.dp, vertical = 4.dp), fontSize = 12.sp, color = g.fgMuted,
                            )
                            val lfsCount = remember(selection) { selection.files.count { it.lfs } }
                            if (lfsCount > 0) {
                                Text(
                                    trf("{0} 个文件超过 100 MiB，将上传到 Git LFS。提交会包含指针文件，并更新 .gitattributes。", lfsCount),
                                    Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                                    fontSize = 12.sp, lineHeight = 17.sp, color = g.fgMuted,
                                )
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
                                        .background(g.attention.copy(alpha = 0.1f)).padding(10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Oc(R.drawable.oc_alert, g.attention, 16.dp)
                                    Text(
                                        tr("Git LFS 占用仓库所有者的存储额度。超出套餐额度后，可能收费或暂停上传。"),
                                        fontSize = 13.sp, lineHeight = 18.sp, color = g.fg,
                                    )
                                }
                            }
                        }
                    }
                }
                if (st.items.isNotEmpty() && (st.items.size > 8 || st.query.isNotEmpty())) item {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                        CompactSearchField(st.query, { st.query = it }, tr("搜索路径或跳过原因"))
                        if (visible != null) Text(
                            trf("匹配 {0} 项，搜索不改变上传范围", visible.size),
                            fontSize = 12.sp, color = g.fgMuted,
                        )
                    }
                }
                // 清单可能几千项，必须懒加载，不能在一次组合里展开
                items(visible?.size ?: selection.rows.size) { position ->
                    val index = visible?.get(position) ?: position
                    UploadRow(selection.rows[index], st.busy || st.reading) { st.remove(index) }
                }
                if (st.items.isNotEmpty()) item { HDivider() }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }

    st.pendingFolder?.let { group ->
        UploadFolderDialog(group, path, onDismiss = { st.pendingFolder = null }) { contentsOnly ->
            st.pendingFolder = null
            accept(group, contentsOnly)
        }
    }

    if (st.confirmClear) GhDialog(tr("清空已选文件？"), onDismiss = { st.confirmClear = false }, confirm = tr("清空"), danger = true, onConfirm = {
        st.confirmClear = false
        st.clearAll()
    }) { Text(tr("只会清空本机的已选列表，不会删除 GitHub 上的文件。"), fontSize = 14.sp, color = g.fg) }

    if (st.confirmLeave) GhDialog(
        if (st.busy) tr("取消上传并离开？") else tr("离开上传页？"),
        { st.confirmLeave = false },
        confirm = if (st.busy) tr("取消上传并离开") else tr("清空选择并离开"),
        dismissText = if (st.busy) tr("继续上传") else tr("保留选择"),
        danger = st.busy,
        onConfirm = {
            st.confirmLeave = false
            if (st.busy) st.job?.cancel()
            nav.pop()
        },
    ) {
        Text(
            if (st.busy) tr("所有文件上传成功后才会更新分支。取消不会产生不完整的提交，但已上传到 GitHub 的文件对象会保留。")
            else trf("还没开始上传。离开会清空已选的 {0} 项，GitHub 上的文件不受影响。", st.items.size),
            fontSize = 14.sp, color = g.fg,
        )
    }

    if (st.reviewSkipped) GhDialog(
        trf("有 {0} 项不会上传", skipped),
        onDismiss = { st.reviewSkipped = false },
        confirm = tr("仅上传可用文件"),
        dismissText = tr("返回检查"),
        onConfirm = {
            st.reviewSkipped = false
            upload()
        },
    ) {
        LazyColumn { items(selection.excluded) { UploadRow(it, true) {} } }
    }

    st.completed?.let { result ->
        val next = st.nextPr
        fun close() {
            st.completed = null
            st.excluded = emptyList()
            st.nextPr = null
        }
        UploadResultDialog(
            result, st.excluded,
            onDismiss = ::close,
            viewCommit = { sha ->
                if (next == null) close()
                nav.push(Screen.CommitDetail(owner, name, sha))
            },
            createPull = next?.let { targetPr ->
                {
                    close()
                    nav.replace(targetPr)
                }
            },
        )
    }
}

private fun UploadItem.matchesQuery(query: String) =
    path.contains(query, ignoreCase = true) || skip?.contains(query, ignoreCase = true) == true

/** 保留原清单的下标，搜索后移除的仍是用户点中的那一项。 */
internal fun matchingUploadRows(rows: List<UploadItem>, query: String): List<Int>? {
    val term = query.trim()
    return if (term.isEmpty()) null else rows.indices.filter { rows[it].matchesQuery(term) }
}

@Composable
internal fun UploadFolderDialog(
    group: UploadSource.Group,
    dir: String,
    onDismiss: () -> Unit,
    onAdd: (Boolean) -> Unit,
) {
    val files = remember(group) { group.entries.filter { it.skip == null } }
    val github = remember(files) { files.filter { it.relative.startsWith(".github/") || "/.github/" in it.relative } }
    val workflow = remember(github) {
        github.firstOrNull { it.relative.startsWith(".github/workflows/") || "/.github/workflows/" in it.relative }
    }
    val example = workflow ?: files.first()
    var contentsOnly by rememberSaveable(group) { mutableStateOf(false) }
    GhDialog(
        tr("选择上传路径"), onDismiss, confirm = tr("添加到清单"),
        onConfirm = { onAdd(contentsOnly) },
    ) {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Text(trf("扫描到 {0} 个文件，其中 .github/ 下有 {1} 个", files.size, github.size),
                    fontSize = 13.sp, color = Gh.c.fgMuted)
            }
            item {
                RadioRow(!contentsOnly, tr("保留所选文件夹"), example.target(dir).path) { contentsOnly = false }
            }
            item {
                RadioRow(contentsOnly, tr("只上传文件夹内的内容"), example.target(dir, true).path) { contentsOnly = true }
            }
            if (workflow != null) item {
                Text(
                    tr("要让 GitHub 识别工作流，文件应放在仓库根目录的 .github/workflows/ 下。"),
                    fontSize = 13.sp, lineHeight = 18.sp, color = Gh.c.fgMuted,
                )
            }
        }
    }
}

@Composable
internal fun UploadResultDialog(
    result: UploadResult,
    excluded: List<UploadItem>,
    onDismiss: () -> Unit,
    viewCommit: (String) -> Unit,
    createPull: (() -> Unit)? = null,
) {
    val g = Gh.c
    val sha = result.sha
    var query by rememberSaveable(result) { mutableStateOf("") }
    val term = query.trim()
    val skipped = remember(excluded, term) {
        if (term.isEmpty()) excluded else excluded.filter { it.matchesQuery(term) }
    }
    val unchanged = remember(result, term) {
        if (term.isEmpty()) result.unchangedPaths else result.unchangedPaths.filter { it.contains(term, true) }
    }
    val written = remember(result, term) {
        if (term.isEmpty()) result.writtenPaths else result.writtenPaths.filter { it.contains(term, true) }
    }
    val state = rememberLazyListState()
    LaunchedEffect(term) { if (state.firstVisibleItemIndex != 0 || state.firstVisibleItemScrollOffset != 0) state.scrollToItem(0) }
    GhDialog(
        title = if (sha == null) tr("没有改动可提交") else tr("上传完成"),
        onDismiss = onDismiss,
        dismissText = tr("关闭"),
        confirm = if (createPull == null) tr("查看提交") else tr("创建拉取请求"),
        onConfirm = createPull ?: sha?.let { { viewCommit(it) } },
    ) {
        Column {
            if (excluded.size + result.unchangedPaths.size + result.writtenPaths.size > 8) {
                CompactSearchField(query, { query = it }, tr("搜索路径或跳过原因"), Modifier.padding(bottom = 8.dp))
            }
            LazyColumn(Modifier.fillMaxWidth().testTag("upload-report"), state, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    Text(
                        if (sha == null) trf("所选文件与 {0} 上的内容相同，没有改动可提交", result.branch)
                        else trf("{0} 个文件已提交到 {1}（{2}）", result.writtenPaths.size, result.branch, sha.take(7)),
                        fontSize = 14.sp, color = g.fg,
                    )
                }
                if (createPull != null && sha != null) item {
                    GhButton(tr("查看提交")) { viewCommit(sha) }
                }
                if (skipped.isEmpty() && unchanged.isEmpty() && written.isEmpty()) {
                    item { Text(tr("没有匹配的项目"), color = g.fgMuted) }
                }
                if (skipped.isNotEmpty()) {
                    item { Text(trf("未上传（{0}）", skipped.size), color = g.attention, fontWeight = FontWeight.SemiBold) }
                    items(skipped) { entry ->
                        Column {
                            Text(entry.path.ifBlank { entry.name }, color = g.fg, fontSize = 13.sp)
                            Text(entry.skip.orEmpty(), color = g.attention, fontSize = 12.sp)
                        }
                    }
                }
                if (unchanged.isNotEmpty()) {
                    item { Text(trf("内容和权限未变（{0}）", unchanged.size), color = g.fgMuted, fontWeight = FontWeight.SemiBold) }
                    items(unchanged) { Text(it, color = g.fg, fontSize = 13.sp) }
                }
                if (written.isNotEmpty()) {
                    item { Text(trf("已提交（{0}）", written.size), color = g.success, fontWeight = FontWeight.SemiBold) }
                    items(written) { Text(it, color = g.fg, fontSize = 13.sp) }
                }
            }
        }
    }
}

@Composable
internal fun UploadProgressCard(p: UploadProgress?) {
    val g = Gh.c
    Card(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
        Column(Modifier.padding(12.dp)) {
            if (determinateProgress(p)) {
                GhProgressBar(
                    progress = { (p!!.bytesDone.toFloat() / p.totalBytes).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(6.dp).testTag("upload-progress"),
                    color = g.accent, trackColor = g.neutralMuted,
                )
            } else {
                GhProgressBar(
                    modifier = Modifier.fillMaxWidth().height(6.dp).testTag("upload-progress"),
                    color = g.accent, trackColor = g.neutralMuted,
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                (p?.let {
                    if (determinateProgress(it)) trf("{0}/{1} 个文件  {2} / {3}", it.done, it.total, fmtSize(it.bytesDone), fmtSize(it.totalBytes))
                    else trf("{0}/{1} 个文件", it.done, it.total)
                } ?: tr("准备中…")) +
                    if (p != null && p.current.isNotEmpty()) "\n${p.current}" else "",
                fontSize = 12.sp, lineHeight = 17.sp, color = g.fgMuted,
            )
        }
    }
}

@Composable
private fun UploadRow(item: UploadItem, busy: Boolean, onRemove: () -> Unit) {
    val g = Gh.c
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Oc(if (item.skip != null) R.drawable.oc_circle_slash else R.drawable.oc_file, if (item.skip != null) g.attention else g.fgMuted, 14.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(item.name, fontSize = 13.sp, color = g.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(item.path, fontSize = 11.sp, color = g.fgMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            item.skip?.let { Text(it, fontSize = 11.sp, lineHeight = 15.sp, color = g.attention) }
            if (item.lfs && item.skip == null) Text(tr("超过 100 MiB，原文件保存在 Git LFS，仓库里只提交指针文件"), fontSize = 11.sp, lineHeight = 15.sp, color = g.accent)
        }
        Spacer(Modifier.width(8.dp))
        if (item.skip == null && item.size > 0) Text(fmtSize(item.size), fontSize = 11.sp, color = g.fgMuted)
        if (!busy) Text(tr("移除"), fontSize = 12.sp, color = g.fgMuted, modifier = Modifier.padding(start = 10.dp).clickable(onClick = onRemove))
    }
}

/**
 * 能不能显示真实百分比：只有在「读文件算校验值」这一步，本机才知道确切进度。
 * 打包上传阶段拿不到已发送字节数（边压边发，OkHttp 还有自己的缓冲），
 * 若继续沿用读阶段的比例，条会停在 100% 而上传其实才刚开始。
 */
internal fun determinateProgress(p: UploadProgress?): Boolean =
    p != null && (p.stage == UploadStage.Reading || p.stage == UploadStage.Lfs) && p.totalBytes > 0

/** 读取阶段的异常没有 friendly() 的语义，单独给一句人能看懂的话 */
private fun Throwable?.friendlyText(): String = this?.message?.takeIf { it.isNotBlank() } ?: tr("无法读取该文件")
