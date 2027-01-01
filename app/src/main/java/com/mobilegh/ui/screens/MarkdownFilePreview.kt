package com.mobilegh.ui.screens

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.mobilegh.nav.retain
import com.mobilegh.ui.components.Skeleton
import com.mobilegh.ui.components.DocumentTranslationContent
import com.mobilegh.ui.components.HtmlAnchorRequest
import com.mobilegh.ui.components.Loading
import com.mobilegh.ui.components.NativeHtml
import com.mobilegh.ui.components.ReadmeChunkZoomBox
import com.mobilegh.ui.components.ReadmeZoomState
import com.mobilegh.ui.components.ScrollbarLazyColumn
import com.mobilegh.ui.components.markdownPan
import com.mobilegh.ui.components.readmeZoomViewport
import com.mobilegh.ui.components.rememberRepoReadme
import kotlinx.coroutines.launch

@Composable
internal fun rememberMarkdownFileZoom(positionKey: String): ReadmeZoomState {
    val list = rememberEntryLazyListState(positionKey)
    return retain("file-zoom:$positionKey") { ReadmeZoomState(list) }
}

@Composable
internal fun MarkdownFilePreview(
    html: String,
    baseUrl: String,
    ref: String,
    positionKey: String,
    zoom: ReadmeZoomState,
    linkedImagesOpenLink: Boolean,
    modifier: Modifier = Modifier,
) {
    val document = rememberRepoReadme(html, ref, positionKey) { baseUrl }
    if (document == null) {
        Loading(modifier.fillMaxSize(), Skeleton.Text)
        return
    }
    val chunks = remember(document) { document.chunks.ifEmpty { listOf(document.parsed.blocks) } }
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val pan = Modifier.markdownPan(zoom)
    var request by remember(document) { mutableStateOf<HtmlAnchorRequest?>(null) }
    val target = request?.let { document.chunkFor(it.anchor) }
    val navigate: ((String) -> Boolean)? = if (document.isChunked) { anchor ->
        val destination = document.chunkFor(anchor)
        if (destination == null) false else {
            request = HtmlAnchorRequest(anchor)
            zoom.list.requestScrollToItem(destination)
            true
        }
    } else null

    DocumentTranslationContent(
        parsed = document.parsed,
        allowed = true,
        renderedBlocks = document.renderedBlocks,
        chunked = document.isChunked,
        readmeList = zoom.list,
    ) { header, translate ->
        ScrollbarLazyColumn(modifier.fillMaxSize().readmeZoomViewport(zoom, panOnDown = false), state = zoom.list) {
            itemsIndexed(chunks, key = { index, _ -> "$positionKey:$index" }) { index, blocks ->
                val inset = if (index == 0) 12.dp else 0.dp
                ReadmeChunkZoomBox(zoom, "$positionKey:$index", Modifier.padding(top = inset)) {
                    NativeHtml(
                        blocks, pan,
                        onAnchor = { offset ->
                            val pixels = with(density) { (inset + offset.dp * zoom.scale).roundToPx() }
                            request = null
                            scope.launch { zoom.list.animateScrollToItem(index, pixels) }
                        },
                        anchorRequest = request.takeIf { target == index },
                        baseUrl = document.baseUrl,
                        linkedImagesOpenLink = linkedImagesOpenLink,
                        header = header.takeIf { index == 0 },
                        anchorNavigation = navigate,
                        chunked = index > 0,
                        translate = translate,
                    )
                }
            }
        }
    }
}
