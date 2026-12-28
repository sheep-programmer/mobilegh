package com.mobilegh.ui.components

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mobilegh.R
import com.mobilegh.data.GitHub
import com.mobilegh.ui.theme.Gh
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import kotlinx.coroutines.flow.first

/** 草稿和已有评论首次打开时从末尾续写。 */
internal fun editorValue(text: String) = TextFieldValue(text, TextRange(text.length))

/** 在选区两侧包裹标记（**、_、` 等）；无选区时把光标放到标记中间 */
private fun wrap(v: TextFieldValue, pre: String, post: String = pre): TextFieldValue {
    val t = v.text
    val a = v.selection.min
    val b = v.selection.max
    val out = t.substring(0, a) + pre + t.substring(a, b) + post + t.substring(b)
    val cursor = if (a == b) a + pre.length else b + pre.length + post.length
    return v.copy(text = out, selection = TextRange(cursor))
}

/** 在当前行行首插入前缀（> 、- 、### 、- [ ] 等） */
private fun linePrefix(v: TextFieldValue, prefix: String): TextFieldValue {
    val t = v.text
    val at = v.selection.min
    val ls = if (at == 0) 0 else t.lastIndexOf('\n', at - 1).let { if (it < 0) 0 else it + 1 }
    val out = t.substring(0, ls) + prefix + t.substring(ls)
    return v.copy(text = out, selection = TextRange(v.selection.min + prefix.length))
}

/** 插入一段文本，光标落在末尾 */
private fun insert(v: TextFieldValue, s: String): TextFieldValue {
    val t = v.text
    val a = v.selection.min
    val b = v.selection.max
    val out = t.substring(0, a) + s + t.substring(b)
    return v.copy(text = out, selection = TextRange(a + s.length))
}

@Composable
private fun FmtBtn(description: String, onClick: () -> Unit, content: @Composable () -> Unit) {
    GhTooltip(description) {
        Box(
            Modifier.size(40.dp).clip(RoundedCornerShape(6.dp)).clickable(onClick = onClick)
                .semantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) { content() }
    }
}

// ---------- @ 提及 ----------

/** 光标前正在输入的 @ 提及：start 为 @ 的下标，query 为 @ 之后已输入的登录名片段 */
internal data class MentionFragment(val start: Int, val query: String)

private val MENTION_QUERY = Regex("[A-Za-z0-9-]{0,39}")
private const val MENTION_LIMIT = 8

/**
 * 光标前是否为 @ 提及的片段：@ 必须位于行首或空白 / 括号之后，之后只能是登录名字符。
 * 例如 "a@b" 不是提及（邮箱），"see @ali" 是提及。
 */
internal fun mentionFragment(text: String, cursor: Int): MentionFragment? {
    if (cursor < 0 || cursor > text.length) return null
    val before = text.substring(0, cursor)
    val at = before.lastIndexOf('@')
    if (at < 0) return null
    val query = before.substring(at + 1)
    if (!MENTION_QUERY.matches(query)) return null
    if (at > 0 && !(before[at - 1].isWhitespace() || before[at - 1] in "([{")) return null
    return MentionFragment(at, query)
}

/** 按输入的片段过滤候选人：前缀匹配优先，其次包含匹配，最多 [MENTION_LIMIT] 个 */
internal fun mentionCandidates(all: List<String>, query: String): List<String> {
    val q = query.lowercase()
    return all.filter { it.lowercase().contains(q) }
        .sortedWith(compareBy<String>({ !it.lowercase().startsWith(q) }, { it.lowercase() }))
        .take(MENTION_LIMIT)
}

/** 用 @login 替换光标前的 @ 片段（后面补一个空格，便于继续输入）；返回新文本与新光标位置 */
internal fun replaceMentionText(text: String, cursor: Int, fragment: MentionFragment, login: String): Pair<String, Int> {
    val insertion = "@$login "
    val out = text.substring(0, fragment.start) + insertion + text.substring(cursor)
    return out to fragment.start + insertion.length
}

@Composable
fun MarkdownModeBar(
    preview: Boolean,
    onPreviewChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    onExpand: (() -> Unit)? = null,
) {
    val g = Gh.c
    val edit = tr("编辑")
    val read = tr("预览")
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        BoxWithConstraints(Modifier.weight(1f)) {
            val measurer = rememberTextMeasurer()
            val style = LocalTextStyle.current.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            val labels = measurer.measure(edit, style).size.width + measurer.measure(read, style).size.width
            val showLabels = constraints.maxWidth >= labels + with(LocalDensity.current) { 92.dp.roundToPx() }
            Row(Modifier.background(g.canvasSubtle, RoundedCornerShape(10.dp)).padding(2.dp)) {
                SegBtn(R.drawable.oc_pencil, edit, !preview, showLabels) { onPreviewChange(false) }
                SegBtn(R.drawable.oc_eye, read, preview, showLabels) { onPreviewChange(true) }
            }
        }
        if (onExpand != null) OcButton(R.drawable.oc_screen_full, onExpand, g.fgMuted, description = tr("全屏编辑"))
    }
}

@Composable
private fun SegBtn(icon: Int, label: String, active: Boolean, showLabel: Boolean, onClick: () -> Unit) {
    val g = Gh.c
    GhTooltip(label) {
        Row(
            Modifier.clip(RoundedCornerShape(8.dp)).background(if (active) g.canvas else Color.Transparent)
                .clickable(role = Role.Tab, onClick = onClick)
                .semantics {
                    selected = active
                    if (!showLabel) contentDescription = label
                }
                .sizeIn(minWidth = 48.dp, minHeight = 48.dp).padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Oc(icon, if (active) g.fg else g.fgMuted, if (showLabel) 16.dp else 20.dp)
            if (showLabel) Text(
                label, fontSize = 13.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                color = if (active) g.fg else g.fgMuted, maxLines = 1,
            )
        }
    }
}

private enum class Format(val label: String, val icon: Int, val applyTo: ((TextFieldValue) -> TextFieldValue)?) {
    Heading("标题", R.drawable.oc_heading, { linePrefix(it, "### ") }),
    Bold("加粗", R.drawable.oc_bold, { wrap(it, "**") }),
    Italic("斜体", R.drawable.oc_italic, { wrap(it, "_") }),
    Strike("删除线", R.drawable.oc_strikethrough, { wrap(it, "~~") }),
    Quote("引用", R.drawable.oc_quote, { linePrefix(it, "> ") }),
    Bullet("无序列表", R.drawable.oc_list_unordered, { linePrefix(it, "- ") }),
    Number("有序列表", R.drawable.oc_list_ordered, { linePrefix(it, "1. ") }),
    Task("任务列表", R.drawable.oc_checklist, { linePrefix(it, "- [ ] ") }),
    Code("行内代码", R.drawable.oc_code, { wrap(it, "`") }),
    Link("链接", R.drawable.oc_link, { wrap(it, "[", "](url)") }),
    Mention("提及用户", R.drawable.oc_mention, { insert(it, "@") }),
    Reply("保存的回复", R.drawable.oc_note, null),
}

/** 格式菜单独立于编辑区。键盘打开时，菜单不会挤占正文或把工具栏推到屏幕外。 */
@Composable
fun MarkdownToolbar(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    modifier: Modifier = Modifier,
    showSavedReplies: Boolean = true,
) {
    val g = Gh.c
    var formatsOpen by remember { mutableStateOf(false) }
    var savedRepliesOpen by remember { mutableStateOf(false) }
    var resumeTyping by remember { mutableStateOf(false) }
    val ime = WindowInsets.ime
    val density = LocalDensity.current
    val keyboard = LocalSoftwareKeyboardController.current
    val window = LocalWindowInfo.current
    if (resumeTyping && !formatsOpen && !savedRepliesOpen) {
        LaunchedEffect(window) {
            snapshotFlow { window.isWindowFocused }.first { it }
            keyboard?.show()
            resumeTyping = false
        }
    }
    fun apply(action: Format) {
        formatsOpen = false
        if (action == Format.Reply) savedRepliesOpen = true
        else action.applyTo?.let { onValueChange(it(value)) }
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val width = maxWidth
        val label = tr("格式")
        val style = LocalTextStyle.current.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium)
        val pixels = rememberTextMeasurer().measure(label, style).size.width
        val available = width - with(LocalDensity.current) { pixels.toDp() } - 52.dp
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            EmojiInsertButton(value, onValueChange)
            if (available >= 96.dp) QuickFormat(Format.Bold, ::apply)
            if (available >= 144.dp) QuickFormat(Format.Code, ::apply)
            if (width >= 360.dp && available >= 192.dp) QuickFormat(Format.Link, ::apply)
            if (width >= 420.dp && available >= 240.dp) QuickFormat(Format.Mention, ::apply)
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button) {
                        resumeTyping = ime.getBottom(density) > 0
                        formatsOpen = true
                    },
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    Modifier.background(g.canvasSubtle, RoundedCornerShape(16.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(label, style = style, color = g.fg, maxLines = 1)
                    Oc(R.drawable.oc_chevron_down, g.fgMuted, 14.dp)
                }
            }
        }
    }
    if (formatsOpen) {
        FilterSheet(
            tr("格式"), null, tr("关闭格式菜单"), onDismiss = { formatsOpen = false },
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp), contentSpacing = 10.dp, footer = null,
        ) {
            FormatGroup(tr("文字样式"), listOf(Format.Heading, Format.Bold, Format.Italic, Format.Strike), ::apply)
            FormatGroup(tr("列表和引用"), listOf(Format.Quote, Format.Bullet, Format.Number, Format.Task), ::apply)
            val insertions = listOfNotNull(Format.Code, Format.Link, Format.Mention, Format.Reply.takeIf { showSavedReplies })
            FormatGroup(tr("插入"), insertions, ::apply)
        }
    }
    if (savedRepliesOpen) {
        SavedRepliesPicker(onDismiss = { savedRepliesOpen = false }) { reply ->
            onValueChange(insertSavedReply(value, reply.body))
            savedRepliesOpen = false
        }
    }
}

@Composable
private fun QuickFormat(action: Format, onPick: (Format) -> Unit) {
    OcButton(action.icon, { onPick(action) }, Gh.c.fgMuted, description = tr(action.label))
}

@Composable
private fun FormatGroup(title: String, actions: List<Format>, onPick: (Format) -> Unit) {
    val g = Gh.c
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, Modifier.padding(start = 8.dp), color = g.fgMuted, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val measurer = rememberTextMeasurer()
            val style = LocalTextStyle.current.copy(fontSize = 12.sp, lineHeight = 16.sp)
            val cellWidth = constraints.maxWidth / actions.size
            val padding = with(LocalDensity.current) { 16.dp.roundToPx() }
            val columns = if (actions.any { measurer.measure(tr(it.label), style).size.width + padding > cellWidth }) 2 else actions.size
            Column(Modifier.fillMaxWidth().background(g.canvasSubtle, RoundedCornerShape(12.dp))) {
                actions.chunked(columns).forEach { row ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        row.forEach { action ->
                            val label = tr(action.label)
                            val button = Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                                .clickable(role = Role.Button) { onPick(action) }.heightIn(min = 48.dp)
                            if (columns == 2) {
                                Row(
                                    button.padding(start = 10.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
                                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Oc(action.icon, g.fgMuted, 18.dp)
                                    Text(label, style = style, color = g.fg)
                                }
                            } else {
                                Column(
                                    button.padding(horizontal = 4.dp, vertical = 8.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
                                ) {
                                    Oc(action.icon, g.fg, 20.dp)
                                    Text(label, style = style, color = g.fg, textAlign = TextAlign.Center)
                                }
                            }
                        }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

/** 底部的「添加文件」条：点击选择图片或视频，上传中显示文件名；已上传附件在下方框内展示，点击弹窗预览 */
@Composable
private fun AttachStrip(
    uploading: String?,
    attachments: List<UploadedAttachment>,
    onAttach: () -> Unit,
    onPreview: (Int) -> Unit,
) {
    val g = Gh.c
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth()
                .clickable(enabled = uploading == null, role = Role.Button, onClick = onAttach)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Oc(R.drawable.oc_paperclip, if (uploading != null) g.accent else g.fgMuted, 16.dp)
            Spacer(Modifier.width(6.dp))
            Text(
                if (uploading != null) trf("正在上传 {0}…", uploading) else tr("点击添加图片或视频"),
                fontSize = 13.sp, color = if (uploading != null) g.accent else g.fgMuted,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (attachments.isNotEmpty() && uploading == null) {
                Spacer(Modifier.weight(1f))
                Text(
                    trf("{0} 个附件，点击预览", attachments.size),
                    fontSize = 12.sp,
                    color = g.accent,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { onPreview(0) }
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            } else if (uploading != null) {
                Spacer(Modifier.weight(1f))
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = g.accent)
            }
        }
        if (attachments.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                attachments.forEachIndexed { index, item ->
                    val chipShape = RoundedCornerShape(8.dp)
                    Row(
                        Modifier
                            .clip(chipShape)
                            .background(g.canvasSubtle, chipShape)
                            .border(1.dp, g.borderMuted, chipShape)
                            .clickable { onPreview(index) }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Oc(if (item.isVideo) R.drawable.oc_play else R.drawable.oc_file_media, g.accent, 14.dp)
                        Text(
                            item.fileName,
                            fontSize = 12.sp,
                            color = g.fg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(end = 2.dp),
                        )
                    }
                }
            }
        }
        if (uploading != null) LinearProgressIndicator(Modifier.fillMaxWidth(), color = g.accent)
    }
}

@Composable
private fun AttachmentsPreviewDialog(
    attachments: List<UploadedAttachment>,
    initialIndex: Int,
    onRemove: ((UploadedAttachment) -> Unit)?,
    onDismiss: () -> Unit,
) {
    if (attachments.isEmpty()) {
        onDismiss()
        return
    }
    val g = Gh.c
    val ctx = LocalContext.current
    var selected by remember(attachments.size, initialIndex) {
        mutableStateOf(initialIndex.coerceIn(0, attachments.lastIndex))
    }
    val current = attachments[selected.coerceIn(0, attachments.lastIndex)]
    val previewSrc = current.localUri ?: current.url
    val localBitmap by produceState<ImageBitmap?>(null, current.url, current.localUri, current.isVideo) {
        value = if (current.isVideo || current.localUri.isNullOrBlank()) null
        else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                ctx.contentResolver.openInputStream(Uri.parse(current.localUri))?.use {
                    BitmapFactory.decodeStream(it)?.asImageBitmap()
                }
            }.getOrNull()
        }
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            Modifier.fillMaxWidth()
                .padding(horizontal = 20.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(g.canvas)
                .border(1.dp, g.border, RoundedCornerShape(14.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (attachments.size > 1) trf("附件预览 ({0}/{1})", selected + 1, attachments.size) else tr("附件预览"),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = g.fg,
                    )
                    Text(current.fileName, fontSize = 12.sp, color = g.fgMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                FmtBtn(tr("关闭"), onDismiss) { Oc(R.drawable.oc_x, g.fgMuted, 18.dp) }
            }
            if (attachments.size > 1) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    attachments.forEachIndexed { i, item ->
                        val active = i == selected
                        val chipShape = RoundedCornerShape(8.dp)
                        Row(
                            Modifier
                                .clip(chipShape)
                                .background(if (active) g.accentSubtle else g.canvasSubtle, chipShape)
                                .border(1.dp, if (active) g.accent else g.borderMuted, chipShape)
                                .clickable { selected = i }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Oc(if (item.isVideo) R.drawable.oc_play else R.drawable.oc_file_media, if (active) g.accent else g.fgMuted, 14.dp)
                            Text(
                                item.fileName,
                                fontSize = 12.sp,
                                color = if (active) g.accent else g.fg,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            Box(
                Modifier.fillMaxWidth()
                    .heightIn(min = 180.dp, max = 300.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (current.isVideo) Color.Black else g.canvasSubtle)
                    .border(1.dp, g.borderMuted, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                if (current.isVideo) {
                    VideoViewerContent(previewSrc)
                } else {
                    val bmp = localBitmap
                    if (bmp != null) {
                        Image(
                            bitmap = bmp,
                            contentDescription = current.fileName,
                            modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp),
                            contentScale = ContentScale.Fit,
                        )
                    } else {
                        NetImage(
                            url = current.url,
                            contentDescription = current.fileName,
                            modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp),
                            contentScale = ContentScale.Fit,
                        )
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onRemove != null) {
                    GhButton(tr("移除"), danger = true) {
                        onRemove(current)
                        if (attachments.size <= 1) onDismiss()
                        else selected = selected.coerceAtMost(attachments.size - 2)
                    }
                }
                Spacer(Modifier.weight(1f))
                GhButton(if (current.isVideo) tr("全屏播放") else tr("放大查看")) {
                    if (current.isVideo) VideoViewer.open(previewSrc)
                    else ImageViewer.open(previewSrc, current.fileName)
                }
                GhButton(tr("关闭"), primary = true, onClick = onDismiss)
            }
        }
    }
}

/** 调 GitHub /markdown 接口渲染 GFM 预览（能解析 #123、@user、任务列表等） */
@Composable
fun MarkdownPreview(text: String, contextRepo: String?, modifier: Modifier = Modifier) {
    val g = Gh.c
    if (text.isBlank()) {
        Text(tr("没有可预览的内容"), color = g.fgMuted, fontSize = 13.sp, modifier = modifier.padding(12.dp))
        return
    }
    val html by produceState<String?>(null, text, contextRepo) {
        value = null
        value = runCatching { GitHub.renderMarkdown(text, contextRepo) }
            .getOrElse { trf("<p>预览失败：{0}</p>", it.message) }
    }
    val h = html
    if (h == null) {
        Row(
            modifier.fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(Modifier.size(18.dp), color = g.fgMuted, strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
            Text(tr("渲染中…"), color = g.fgMuted, fontSize = 13.sp)
        }
    } else {
        HtmlView(h, modifier.padding(vertical = 4.dp), allowTranslation = false)
    }
}

/**
 * 完整 Markdown 编辑器：格式工具栏 + 编辑/预览切换 + 多行输入。用于新建 Issue、PR 描述等。
 * 预览和右上角的全屏按钮都在整屏对话框里呈现，不再挤在输入框旁边。
 */
@Composable
fun MarkdownEditor(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = tr("支持 Markdown"),
    contextRepo: String? = null,
    minLines: Int = 6,
    /** 网页版 Issue 的外框样式：编辑 / 预览切换与格式按钮都在框内，底部是「添加文件」条 */
    framed: Boolean = false,
    /** 非空时显示「添加文件」条；选择的文件上传后由调用方把地址插入正文 */
    onAttach: (() -> Unit)? = null,
    /** 正在上传的文件名；非空时添加文件条显示上传状态 */
    uploading: String? = null,
    /** 已上传的附件列表（含本地预览 URI），在底部框内展示并支持点击弹窗预览 */
    attachments: List<UploadedAttachment> = emptyList(),
    /** 从底部预览弹窗移除附件时的回调 */
    onRemoveAttachment: ((UploadedAttachment) -> Unit)? = null,
) {
    val g = Gh.c
    // null = 关闭；false = 全屏编辑；true = 全屏预览
    var sheet by remember { mutableStateOf<Boolean?>(null) }
    val preview = sheet == true
    // 外框样式里的编辑 / 预览在框内切换（与网页版一致），全屏按钮仍打开整屏工作区
    var inlinePreview by remember { mutableStateOf(false) }
    val resolvedAttachments = remember(value.text, attachments) { parseEditorAttachments(value.text, attachments) }
    var previewAttachmentIndex by remember { mutableStateOf<Int?>(null) }
    if (framed) {
        Column(
            modifier.fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .border(1.dp, g.border, RoundedCornerShape(6.dp)),
        ) {
            Column(Modifier.fillMaxWidth().background(g.canvasSubtle).padding(horizontal = 6.dp, vertical = 2.dp)) {
                MarkdownModeBar(inlinePreview, { inlinePreview = it }, onExpand = { sheet = false })
            }
            HDivider()
            if (inlinePreview) {
                MarkdownPreview(value.text, contextRepo, Modifier.fillMaxWidth().heightIn(min = 120.dp).padding(12.dp))
            } else {
                TextField(
                    value, onValueChange,
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(placeholder, color = g.fgMuted) },
                    minLines = minLines,
                    shape = RectangleShape,
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        disabledContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        disabledIndicatorColor = Color.Transparent,
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                )
                MentionSuggestions(value, onValueChange, contextRepo, Modifier.padding(horizontal = 6.dp))
                MarkdownToolbar(value, onValueChange, Modifier.padding(horizontal = 6.dp, vertical = 4.dp))
            }
            if (onAttach != null) {
                HDivider()
                AttachStrip(uploading, resolvedAttachments, onAttach) { previewAttachmentIndex = it }
            }
        }
    } else {
        Column(modifier.fillMaxWidth()) {
            MarkdownModeBar(preview, { sheet = it }, onExpand = { sheet = false })
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value, onValueChange,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(placeholder, color = g.fgMuted) },
                minLines = minLines,
                shape = RoundedCornerShape(6.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
            )
            if (!preview) MarkdownToolbar(value, onValueChange, Modifier.padding(top = 4.dp))
            MentionSuggestions(value, onValueChange, contextRepo, Modifier.padding(top = 4.dp))
            if (onAttach != null) AttachStrip(uploading, resolvedAttachments, onAttach) { previewAttachmentIndex = it }
        }
    }
    previewAttachmentIndex?.let { index ->
        AttachmentsPreviewDialog(
            attachments = resolvedAttachments,
            initialIndex = index,
            onRemove = onRemoveAttachment,
            onDismiss = { previewAttachmentIndex = null },
        )
    }
    sheet?.let { mode ->
        MarkdownFullscreenSheet(
            value = value,
            onValueChange = onValueChange,
            preview = mode,
            onPreviewChange = { sheet = it },
            contextRepo = contextRepo,
            placeholder = placeholder,
            onDismiss = { sheet = null },
        )
    }
}

/**
 * 整屏 Markdown 工作区：顶栏 + 工具栏 + 编辑框或渲染后的预览。
 * 预览用整页宽度渲染，长文档可滚动；编辑时占满剩余高度，适合在手机上写长内容。
 */
@Composable
fun MarkdownFullscreenSheet(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    preview: Boolean,
    onPreviewChange: (Boolean) -> Unit,
    contextRepo: String?,
    onDismiss: () -> Unit,
    placeholder: String = tr("支持 Markdown"),
    trailing: (@Composable () -> Unit)? = null,
) {
    val g = Gh.c
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(preview) {
        if (!preview) {
            kotlinx.coroutines.delay(100)
            runCatching { focusRequester.requestFocus() }
        }
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(
            Modifier.fillMaxSize().background(g.canvas)
                .statusBarsPadding().navigationBarsPadding().imePadding(),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OcButton(R.drawable.oc_x, onDismiss, g.fgMuted, description = tr("关闭"))
                MarkdownModeBar(preview, onPreviewChange, Modifier.weight(1f))
                trailing?.invoke()
            }
            HDivider()
            if (preview) {
                Column(
                    Modifier.fillMaxWidth().weight(1f)
                        .verticalScrollWithBar()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) { MarkdownPreview(value.text, contextRepo) }
            } else {
                SelectionMenuWindow { menu ->
                    TextField(
                        value, onValueChange,
                        menu.fillMaxWidth().weight(1f).focusRequester(focusRequester),
                        placeholder = { Text(placeholder, color = g.fgMuted) },
                        shape = RectangleShape,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                        ),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                    )
                }
                MentionSuggestions(value, onValueChange, contextRepo, Modifier.padding(horizontal = 8.dp))
            }
            if (!preview) {
                HDivider()
                MarkdownToolbar(value, onValueChange, Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
            }
        }
    }
}

/**
 * 输入 @ 片段时在输入框下方列出仓库的可指派人（按片段过滤），点选后替换为 @登录名。
 * 候选人只在出现 @ 片段时才读取；没有仓库上下文（contextRepo 为空）时不显示。
 */
@Composable
fun MentionSuggestions(value: TextFieldValue, onValueChange: (TextFieldValue) -> Unit, contextRepo: String?, modifier: Modifier = Modifier) {
    val g = Gh.c
    val repo = contextRepo?.takeIf { it.count { c -> c == '/' } == 1 }
    val fragment = if (repo != null && value.selection.collapsed) mentionFragment(value.text, value.selection.start) else null
    val logins by produceState<List<String>?>(null, repo, fragment != null) {
        if (repo != null && fragment != null && this.value == null) {
            this.value = runCatching {
                GitHub.repoAssignees(repo.substringBefore('/'), repo.substringAfter('/')).map { it.login }
            }.getOrDefault(emptyList())
        }
    }
    val shown = if (fragment == null || logins == null) emptyList() else mentionCandidates(logins.orEmpty(), fragment.query)
    if (fragment == null || shown.isEmpty()) return
    // 候选人只占一行，避免键盘和长名单同时出现时挤掉正文。
    val scroll = rememberScrollState()
    LaunchedEffect(fragment.query) { scroll.scrollTo(0) }
    Row(
        modifier.fillMaxWidth().horizontalScroll(scroll),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        shown.forEach { login ->
            Box(
                Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).clickable {
                    val (text, cursor) = replaceMentionText(value.text, value.selection.start, fragment, login)
                    onValueChange(value.copy(text = text, selection = TextRange(cursor)))
                },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "@$login", fontSize = 14.sp, color = g.accent, maxLines = 1,
                    modifier = Modifier.background(g.accentSubtle, RoundedCornerShape(16.dp))
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                )
            }
        }
    }
}

