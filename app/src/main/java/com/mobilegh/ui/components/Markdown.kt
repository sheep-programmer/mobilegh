package com.mobilegh.ui.components

import com.mobilegh.data.GitHubEmoji
import com.mobilegh.ui.theme.Mono
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.unit.dp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicReference
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import com.mobilegh.ui.theme.Gh
import com.mobilegh.ui.theme.GhColors

private val SHORTCODE = Regex(""":([a-zA-Z0-9_+\-]{1,64}):""")

private fun AnnotatedString.Builder.appendEmoji(
    emoji: GitHubEmoji.Entry,
    raw: String,
    images: MutableMap<String, InlineTextContent>?,
) {
    if (emoji.unicode != null || images == null) {
        append(emoji.unicode ?: raw)
        return
    }
    val id = "emoji${emoji.shortcode}"
    images.getOrPut(id) {
        InlineTextContent(Placeholder(1.15.em, 1.15.em, PlaceholderVerticalAlign.TextCenter)) {
            GitHubEmojiIcon(emoji.shortcode, 14.sp)
        }
    }
    appendInlineContent(id, raw)
}

// 状态说明是纯文本。只替换表情，保留网址、标点和编辑时的原文。
private val STATUS_TOKEN = Regex("""(?i:https?)://\S+|\\?${SHORTCODE.pattern}""")

internal fun statusMessage(text: String, images: MutableMap<String, InlineTextContent>? = null): AnnotatedString {
    if (':' !in text) return AnnotatedString(text)
    return buildAnnotatedString {
        var offset = 0
        for (token in STATUS_TOKEN.findAll(text)) {
            if (!token.value.startsWith(':')) continue
            val emoji = GitHubEmoji.find(token.value) ?: continue
            append(text.substring(offset, token.range.first))
            appendEmoji(emoji, token.value, images)
            offset = token.range.last + 1
        }
        append(text.substring(offset))
    }
}

@Composable
internal fun StatusMessage(text: String, modifier: Modifier, fontSize: TextUnit, maxLines: Int, lineHeight: TextUnit = TextUnit.Unspecified) {
    val (annotated, images) = remember(text) {
        val images = mutableMapOf<String, InlineTextContent>()
        statusMessage(limitCombiningMarks(text), images) to images
    }
    Text(annotated, modifier, color = Gh.c.fg, fontSize = fontSize, maxLines = maxLines,
        lineHeight = lineHeight, overflow = TextOverflow.Ellipsis, inlineContent = images)
}

/** 行内 Markdown：`代码`、**粗体**、*斜体*、~~删除线~~、[链接](url)、:emoji: */
fun mdInline(text: String, g: GhColors): AnnotatedString = mdInline(text, g, null)

private fun mdInline(text: String, g: GhColors, images: MutableMap<String, InlineTextContent>?): AnnotatedString {
    if (text.none { it in "\\`*_~[:\r" }) return AnnotatedString(text)
    val b = AnnotatedString.Builder()
    parse(text.replace("\r", ""), b, g, images)
    return b.toAnnotatedString()
}

private fun codeStyle(g: GhColors) = SpanStyle(
    fontFamily = Mono,
    background = if (g.dark) Color(0x33656C76) else Color(0x1F818B98),
    fontSize = 0.88.em,
)

private fun parse(s: String, b: AnnotatedString.Builder, g: GhColors, images: MutableMap<String, InlineTextContent>?) {
    var i = 0
    val n = s.length
    val plain = StringBuilder()
    fun flush() { if (plain.isNotEmpty()) { b.append(plain.toString()); plain.clear() } }
    fun isWord(c: Char?) = c != null && (c.isLetterOrDigit())
    while (i < n) {
        val c = s[i]
        when {
            (c == 'h' || c == 'H') && (s.startsWith("https://", i, true) || s.startsWith("http://", i, true)) -> {
                val start = i
                while (i < n && !s[i].isWhitespace()) i++
                plain.append(s, start, i)
            }
            c == '\\' && i + 1 < n && s[i + 1] in "`*_~[]:#" -> { plain.append(s[i + 1]); i += 2 }
            c == '`' -> {
                var ticks = 0
                while (i + ticks < n && s[i + ticks] == '`') ticks++
                val fence = "`".repeat(ticks)
                val end = s.indexOf(fence, i + ticks)
                if (end < 0) { plain.append(fence); i += ticks } else {
                    flush()
                    b.pushStyle(codeStyle(g))
                    b.append(" " + s.substring(i + ticks, end).trim() + " ")
                    b.pop()
                    i = end + ticks
                }
            }
            (s.startsWith("**", i) || s.startsWith("__", i)) -> {
                val mark = s.substring(i, i + 2)
                val end = s.indexOf(mark, i + 2)
                if (end <= i + 2 || (mark == "__" && isWord(s.getOrNull(i - 1)))) { plain.append(mark); i += 2 } else {
                    flush()
                    b.pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                    parse(s.substring(i + 2, end), b, g, images)
                    b.pop()
                    i = end + 2
                }
            }
            s.startsWith("~~", i) -> {
                val end = s.indexOf("~~", i + 2)
                if (end <= i + 2) { plain.append("~~"); i += 2 } else {
                    flush()
                    b.pushStyle(SpanStyle(textDecoration = TextDecoration.LineThrough))
                    parse(s.substring(i + 2, end), b, g, images)
                    b.pop()
                    i = end + 2
                }
            }
            (c == '*' || c == '_') && !isWord(s.getOrNull(i - 1)) && s.getOrNull(i + 1)?.isWhitespace() == false -> {
                var end = s.indexOf(c, i + 1)
                // 结束符后面不能紧跟字母数字（避免 snake_case 误判）
                while (end > 0 && c == '_' && isWord(s.getOrNull(end + 1))) end = s.indexOf(c, end + 1)
                if (end <= i + 1 || s[end - 1].isWhitespace()) { plain.append(c); i++ } else {
                    flush()
                    b.pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                    parse(s.substring(i + 1, end), b, g, images)
                    b.pop()
                    i = end + 1
                }
            }
            c == '[' -> {
                val close = s.indexOf("](", i + 1)
                val end = if (close > 0) s.indexOf(')', close + 2) else -1
                if (close < 0 || end < 0 || s.substring(i + 1, close).contains('\n')) { plain.append(c); i++ } else {
                    flush()
                    b.pushStyle(SpanStyle(color = g.accent))
                    // 保留链接地址（作为注解），长按时才能复制；只认绝对的网页地址
                    val target = s.substring(close + 2, end).trim().substringBefore(' ')
                    val linked = target.startsWith("https://") || target.startsWith("http://")
                    if (linked) b.pushStringAnnotation(MD_LINK_TAG, target)
                    parse(s.substring(i + 1, close), b, g, images)
                    if (linked) b.pop()
                    b.pop()
                    i = end + 1
                }
            }
            c == ':' -> {
                val m = SHORTCODE.matchAt(s, i)
                val emoji = m?.let { GitHubEmoji.find(it.groupValues[1]) }
                if (m == null || emoji == null) {
                    plain.append(c)
                    i++
                } else {
                    flush()
                    b.appendEmoji(emoji, m.value, images)
                    i = m.range.last + 1
                }
            }
            else -> { plain.append(c); i++ }
        }
    }
    flush()
}

/** 链接地址注解的标签 */
internal const val MD_LINK_TAG = "md-link"

/**
 * 支持行内 Markdown 的文本。
 *
 * [linkLongPress] 为 true（默认）时，长按带链接的文字会弹出链接菜单（复制 / 分享 / 浏览器打开）。
 * 所在的行本身有长按菜单时要关掉，否则两个菜单同时出现。
 * 可通过 [trailingInlineId] 和 [inlineContent] 在文本尾部追加行内可组合元素（如小图标）。
 */
@Composable
fun MdText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Gh.c.fg,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontWeight: FontWeight? = null,
    maxLines: Int = Int.MAX_VALUE,
    lineHeight: TextUnit = TextUnit.Unspecified,
    linkLongPress: Boolean = true,
    inlineContent: Map<String, InlineTextContent> = emptyMap(),
    trailingInlineId: String? = null,
    translatable: Boolean = true,
) {
    val (mode, translated) = rememberInlineTranslation(text, enabled = translatable)
    val showTranslationOnly = mode == com.mobilegh.data.TranslationDisplayMode.Translated && !translated.isNullOrBlank()
    val displayText = if (showTranslationOnly) translated else text
    val g = Gh.c
    val (annotated, images) = remember(displayText, g, trailingInlineId, Mono) {
        val emojis = mutableMapOf<String, InlineTextContent>()
        val base = mdInline(limitCombiningMarks(displayText), g, emojis)
        val result = if (trailingInlineId != null) {
            buildAnnotatedString {
                append(base)
                append(" ")
                appendInlineContent(trailingInlineId)
            }
        } else base
        result to emojis
    }
    val content = if (images.isEmpty()) inlineContent else images + inlineContent
    val layoutRef = if (linkLongPress && annotated.hasStringAnnotations(MD_LINK_TAG, 0, annotated.length)) {
        remember { AtomicReference<TextLayoutResult?>(null) }
    } else null
    val linkModifier = if (layoutRef == null) Modifier else Modifier.pointerInput(annotated) {
        awaitEachGesture {
            // 只观察按下，不消费：普通点按仍然交给父级（比如整行的点击）
            val down = awaitFirstDown(requireUnconsumed = false)
            // 在超时之前抬起或移开，就不是长按；超时后才判断是否落在链接上
            val ended = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { waitForUpOrCancellation(); true }
            if (ended != null) return@awaitEachGesture
            val layout = layoutRef.get() ?: return@awaitEachGesture
            val offset = layout.getOffsetForPosition(down.position)
            val url = annotated.getStringAnnotations(MD_LINK_TAG, offset, offset).firstOrNull()?.item ?: return@awaitEachGesture
            if (!url.startsWith("https://") && !url.startsWith("http://")) return@awaitEachGesture
            LinkMenu.show(url)
            down.consume()
            // 消费到抬手为止，避免父级把这次长按再当成别的操作
            do {
                val event = awaitPointerEvent()
                event.changes.forEach { it.consume() }
            } while (event.changes.any { it.pressed })
        }
    }
    if (mode == com.mobilegh.data.TranslationDisplayMode.Bilingual && !translated.isNullOrBlank()) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                annotated,
                linkModifier,
                color = color, fontSize = fontSize, fontWeight = fontWeight, maxLines = maxLines, overflow = TextOverflow.Ellipsis, lineHeight = lineHeight,
                inlineContent = content,
                onTextLayout = if (layoutRef == null) ({}) else layoutRef::set,
            )
            BilingualInlineLine(translated, fontSize, lineHeight, maxLines)
        }
    } else {
        Text(
            annotated,
            (if (showTranslationOnly) modifier.trackTranslationVisibility() else modifier).then(linkModifier),
            color = color, fontSize = fontSize, fontWeight = fontWeight, maxLines = maxLines, overflow = TextOverflow.Ellipsis, lineHeight = lineHeight,
            inlineContent = content,
            onTextLayout = if (layoutRef == null) ({}) else layoutRef::set,
        )
    }
}
