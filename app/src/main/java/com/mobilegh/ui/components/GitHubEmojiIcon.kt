package com.mobilegh.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import com.mobilegh.data.GitHubEmoji

@Composable
internal fun GitHubEmojiIcon(value: String, fontSize: TextUnit) {
    val entry = GitHubEmoji.find(value)
    val url = entry?.imageUrl
    if (url != null) {
        val side = with(LocalDensity.current) { fontSize.toDp() }
        var bitmap by remember(url) { mutableStateOf(Images.cached(url, 96)) }
        LaunchedEffect(url) {
            if (bitmap == null) bitmap = Images.load(url, 96)
        }
        val image = bitmap
        if (image != null) {
            Image(image, entry.shortcode, Modifier.size(side))
            return
        }
    }
    // 没有图片缓存时沿用旧版的两个替代符号，其余短码保留原文。
    val fallback = when (entry?.shortcode) {
        ":octocat:" -> "🐙"
        ":shipit:" -> "🐿️"
        else -> entry?.unicode ?: value
    }
    Text(fallback, Modifier.widthIn(max = 96.dp), fontSize = fontSize, maxLines = 1, overflow = TextOverflow.Ellipsis)
}
