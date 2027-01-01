package com.mobilegh.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.mobilegh.R
import com.mobilegh.data.Wiki
import com.mobilegh.data.repoGroup
import com.mobilegh.data.wikiContent
import com.mobilegh.i18n.tr
import com.mobilegh.nav.rememberBrowseLoader
import com.mobilegh.ui.components.Skeleton
import com.mobilegh.ui.components.EmptyState
import com.mobilegh.ui.components.ErrorState
import com.mobilegh.ui.components.HtmlView
import com.mobilegh.ui.components.InlineError
import com.mobilegh.ui.components.LoadBox
import com.mobilegh.ui.components.MenuAction
import com.mobilegh.ui.components.addLinkActions
import com.mobilegh.ui.components.TranslationMoreMenu
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.rememberCtx
import com.mobilegh.ui.components.verticalScrollWithBar
import kotlinx.coroutines.launch

/**
 * 仓库 Wiki：取原始 Markdown，用 GitHub 的 /markdown 渲染后在应用内显示。
 * 相对链接以 wiki 目录为基准，点其它页面会继续留在应用里。
 */
@Composable
fun WikiScreen(owner: String, name: String, page: String?) {
    val ctx = rememberCtx()
    val title = Wiki.title(page)
    val html = rememberBrowseLoader("wiki-html:${Wiki.pageName(page)}", repoGroup(owner, name)) { force ->
        wikiContent(owner, name, page, force)
    }
    val failure = html.panelFailure()
    val showFailure = failure != null && html.panelData().isNullOrBlank()
    val refresh = { html.refresh(fromPull = true) }
    Page(
        title,
        subtitle = "$owner/$name  Wiki",
        translationInMenu = !showFailure && !html.data.isNullOrBlank(),
        actions = {
            TranslationMoreMenu(buildList {
                add(MenuAction(tr("刷新"), icon = R.drawable.oc_sync, onClick = refresh))
                addLinkActions(ctx, Wiki.webUrl(owner, name, page))
            })
        },
    ) { pad ->
        val positionKey = readingPositionKey("WIKI", owner, name, Wiki.pageName(page))
        val scrollState = rememberEntryScrollState(positionKey)
        val scope = rememberCoroutineScope()
        val density = LocalDensity.current
        val content = Modifier.padding(pad).fillMaxSize()
        if (showFailure) {
            ErrorState(failure, content, retry = refresh)
            return@Page
        }
        LoadBox(html, content, onRefresh = refresh, refreshError = null, skeleton = Skeleton.Text) { body ->
            if (body.isBlank()) {
                EmptyState(
                    msg = tr("此 Wiki 页面暂无内容"),
                    icon = R.drawable.oc_book,
                    action = tr("刷新"),
                    onAction = refresh,
                )
            } else {
                Column(Modifier.fillMaxSize()) {
                    if (failure != null) InlineError(failure, Modifier.padding(horizontal = 16.dp), retry = refresh)
                    Column(Modifier.fillMaxSize().verticalScrollWithBar(scrollState).padding(vertical = 12.dp)) {
                        HtmlView(
                            body,
                            baseUrl = Wiki.baseUrl(owner, name),
                            readingPositionKey = positionKey,
                            onAnchor = { offset ->
                                scope.launch { scrollState.animateScrollTo(with(density) { (offset + 12).dp.roundToPx() }) }
                            },
                        )
                    }
                }
            }
        }
    }
}
