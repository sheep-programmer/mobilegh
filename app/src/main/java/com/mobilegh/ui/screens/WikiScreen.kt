package com.mobilegh.ui.screens

import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Column
import com.mobilegh.ui.components.verticalScrollWithBar
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mobilegh.R
import com.mobilegh.data.GitHub
import com.mobilegh.data.Wiki
import com.mobilegh.nav.rememberBrowseLoader
import com.mobilegh.data.repoGroup
import com.mobilegh.ui.screens.readingPositionKey
import com.mobilegh.ui.screens.rememberEntryScrollState
import com.mobilegh.i18n.tr
import com.mobilegh.ui.components.EmptyState
import com.mobilegh.ui.components.HtmlView
import com.mobilegh.ui.components.LoadBox
import com.mobilegh.ui.components.MenuAction
import com.mobilegh.ui.components.OcButton
import com.mobilegh.ui.components.TranslationMoreMenu
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.openBrowser
import com.mobilegh.ui.components.rememberCtx

/**
 * 仓库 Wiki：取原始 Markdown，用 GitHub 的 /markdown 渲染后在应用内显示。
 * 相对链接以 wiki 目录为基准，点其它页面会继续留在应用里。
 */
@Composable
fun WikiScreen(owner: String, name: String, page: String?) {
    val ctx = rememberCtx()
    val title = Wiki.title(page)
    val html = rememberBrowseLoader("wiki:${Wiki.pageName(page)}", repoGroup(owner, name)) { force ->
        val markdown = try {
            Wiki.page(owner, name, page, force)
        } catch (e: Exception) {
            val msg = e.message.orEmpty()
            if (msg.contains("404") || msg.contains("Not Found", ignoreCase = true)) ""
            else throw e
        }
        if (markdown.isBlank()) ""
        else GitHub.renderMarkdown(Wiki.resolveLinks(markdown, owner, name), "$owner/$name")
    }
    Page(
        title,
        subtitle = "$owner/$name · Wiki",
        translationInMenu = !html.data.isNullOrBlank(),
        actions = {
            OcButton(R.drawable.oc_link_external, { ctx.openBrowser(Wiki.webUrl(owner, name, page)) })
            TranslationMoreMenu(listOf(MenuAction(tr("刷新")) { html.refresh() }))
        },
    ) { pad ->
        val positionKey = readingPositionKey("WIKI", owner, name, Wiki.pageName(page))
        val scrollState = rememberEntryScrollState(positionKey)
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        val density = androidx.compose.ui.platform.LocalDensity.current
        LoadBox(html, Modifier.padding(pad).fillMaxSize()) { body ->
            if (body.isBlank()) {
                EmptyState(
                    msg = tr("该仓库尚未创建 Wiki 页面"),
                    icon = R.drawable.oc_book,
                    action = tr("在浏览器中查看"),
                    onAction = { ctx.openBrowser(Wiki.webUrl(owner, name, page)) },
                )
            } else {
                Column(Modifier.fillMaxSize().verticalScrollWithBar(scrollState).padding(vertical = 12.dp)) {
                    HtmlView(
                        body,
                        baseUrl = Wiki.baseUrl(owner, name),
                        readingPositionKey = positionKey,
                        onAnchor = { y ->
                            scope.launch { scrollState.animateScrollTo(with(density) { (y + 12).dp.roundToPx() }) }
                        },
                    )
                }
            }
        }
    }
}
