package com.mobilegh.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mobilegh.R
import com.mobilegh.data.GitHubEmoji
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.ui.theme.Gh

internal fun insertEmoji(value: TextFieldValue, emoji: GitHubEmoji.Entry): TextFieldValue {
    val start = value.selection.min
    val insertion = emoji.unicode ?: emoji.shortcode
    return TextFieldValue(
        value.text.replaceRange(start, value.selection.max, insertion),
        TextRange(start + insertion.length),
    )
}

@Composable
internal fun EmojiInsertButton(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    enabled: Boolean = true,
    description: String = tr("插入表情"),
    button: @Composable (open: () -> Unit) -> Unit = { open ->
        OcButton(R.drawable.oc_smiley, open, Gh.c.fgMuted, enabled, description)
    },
) {
    var open by remember(enabled) { mutableStateOf(false) }
    button { if (enabled) open = true }
    if (open) {
        EmojiPicker(
            onSelect = {
                onValueChange(insertEmoji(value, it))
                open = false
            },
            onDismiss = { open = false },
        )
    }
}

/** 让只保存字符串的表单记住选区，移动光标时不触发表单更新。 */
@Composable
internal fun EmojiFieldContent(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    enabled: Boolean = true,
    field: @Composable (TextFieldValue, (TextFieldValue) -> Unit, @Composable () -> Unit) -> Unit,
) {
    var local by remember { mutableStateOf(editorValue(value)) }
    val current = if (local.text == value) local else editorValue(value)
    if (local.text != value) SideEffect { local = current }
    val update: (TextFieldValue) -> Unit = { next ->
        local = next
        if (next.text != value) onValueChange(next.text)
    }
    field(current, update) {
        EmojiInsertButton(current, update, enabled, trf("在{0}中插入表情", label))
    }
}

@Composable
internal fun EmojiPicker(
    onSelect: (GitHubEmoji.Entry) -> Unit,
    onDismiss: () -> Unit,
    current: String = "",
    onRemove: (() -> Unit)? = null,
) {
    val g = Gh.c
    var query by rememberSaveable { mutableStateOf("") }
    val items = remember(query) { GitHubEmoji.search(query) }
    val selected = remember(current) { GitHubEmoji.find(current) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(
            Modifier.systemBarsPadding().imePadding().padding(12.dp).widthIn(max = 420.dp)
                .dialogFrame().background(g.canvas).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("选择表情"), Modifier.weight(1f), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = g.fg)
                if (current.isNotBlank() && onRemove != null) {
                    TextButton(onClick = onRemove) { Text(tr("移除表情"), color = g.danger) }
                }
                OcButton(R.drawable.oc_x, onDismiss, g.fgMuted, description = tr("关闭"))
            }
            CompactSearchField(
                value = query, onValueChange = { query = it }, label = tr("搜索表情"),
                hint = tr("搜索 otter 或 🦦"),
                onSearch = { items.singleOrNull()?.let(onSelect) },
                trailing = {
                    if (query.isNotEmpty()) FieldAction(R.drawable.oc_x, tr("清除搜索")) { query = "" }
                },
            )
            Box(Modifier.fillMaxWidth().weight(1f, fill = false).height(336.dp), contentAlignment = Alignment.Center) {
                if (items.isEmpty()) Text(tr("没有匹配的表情"), Modifier.align(Alignment.TopCenter).padding(top = 12.dp), color = g.fgMuted)
                else key(query) {
                    LazyVerticalGrid(columns = GridCells.Adaptive(48.dp), modifier = Modifier.fillMaxSize()) {
                        items(items, key = { it.shortcode }) { item ->
                            val checked = item === selected || current == item.unicode
                            Box(
                                Modifier.height(48.dp).clip(RoundedCornerShape(10.dp))
                                    .background(if (checked) g.accentSubtle else g.canvas)
                                    .selectable(checked) { onSelect(item) }
                                    .semantics { contentDescription = item.shortcode },
                                contentAlignment = Alignment.Center,
                            ) {
                                GitHubEmojiIcon(item.unicode ?: item.shortcode, 23.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}
