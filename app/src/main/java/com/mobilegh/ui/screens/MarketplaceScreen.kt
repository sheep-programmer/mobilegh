package com.mobilegh.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.MarketDetails
import com.mobilegh.data.MarketItem
import com.mobilegh.data.Marketplace
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.PageMetadata
import com.mobilegh.nav.PagerPage
import com.mobilegh.nav.Screen
import com.mobilegh.nav.rememberBrowseLoader
import com.mobilegh.nav.rememberBrowsePager
import com.mobilegh.ui.components.Skeleton
import com.mobilegh.ui.components.Avatar
import com.mobilegh.ui.components.Card
import com.mobilegh.ui.components.CompactSearchField
import com.mobilegh.ui.components.Dropdown
import com.mobilegh.ui.components.GhButton
import com.mobilegh.ui.components.HtmlView
import com.mobilegh.ui.components.LoadBox
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.PagedList
import com.mobilegh.ui.components.ScrollbarLazyColumn
import com.mobilegh.ui.components.SectionActionChip
import com.mobilegh.ui.components.Segmented
import com.mobilegh.ui.components.copy
import com.mobilegh.ui.components.rememberCtx
import com.mobilegh.ui.theme.Gh

@Composable
internal fun MarketplaceScreen(actions: Boolean, query: String, slug: String?) {
    val nav = LocalNav.current
    if (slug != null) {
        val loader = rememberBrowseLoader("market:$actions:$slug", "marketplace") { Marketplace.detail(actions, slug, it) }
        Page(loader.data?.item?.name ?: slug, subtitle = "GitHub Marketplace") { padding ->
            LoadBox(loader, Modifier.padding(padding).fillMaxSize()) { details ->
                MarketDetailBody(details, actions)
            }
        }
        return
    }
    var selected by rememberSaveable { mutableStateOf(actions) }
    var input by rememberSaveable { mutableStateOf(query) }
    var submitted by rememberSaveable { mutableStateOf(query) }
    Page("GitHub Marketplace") { padding ->
        Column(Modifier.padding(padding)) {
            Segmented(listOf(tr("应用"), "Actions"), if (selected) 1 else 0,
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) { selected = it == 1 }
            CompactSearchField(input, { input = it.take(200); if (input.isBlank()) submitted = "" }, tr("搜索 Marketplace"),
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp), onSearch = { submitted = input.trim() },
                trailing = { SectionActionChip(tr("搜索")) { submitted = input.trim() } })
            val isAction = selected
            val keyword = submitted
            key(isAction, keyword) {
                val pager = rememberBrowsePager("market-list:$isAction:$keyword", "marketplace", 20, fetchPage = { page, force ->
                    val result = Marketplace.search(isAction, keyword, page, force)
                    PagerPage(result.items, hasMore = page < result.pages && result.items.isNotEmpty(),
                        totalPages = result.pages, metadata = PageMetadata(result.total))
                })
                PagedList(pager, state = rememberLazyListState(), emptyIcon = R.drawable.oc_apps, empty = tr("没有匹配的内容"),
                    itemKey = { it.slug }, header = {
                        if (pager.metadata.totalCount > 0) item {
                            Text(trf("{0} 条结果", pager.metadata.totalCount), Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                                fontSize = 13.sp, color = Gh.c.fgMuted)
                        }
                    }, skeleton = Skeleton.User) { item ->
                    MarketHeader(item, isAction, Modifier.clickable { nav.push(Screen.Marketplace(isAction, slug = item.slug)) })
                }
            }
        }
    }
}

@Composable
private fun MarketHeader(item: MarketItem, actions: Boolean, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (item.logo != null) Avatar(item.logo, 38.dp, square = true)
        else Oc(if (actions) R.drawable.oc_workflow else R.drawable.oc_apps, Gh.c.accent, 24.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(item.name, Modifier.weight(1f, false), fontWeight = FontWeight.SemiBold, color = Gh.c.fg,
                    fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (item.verified) Oc(R.drawable.oc_check_circle_fill, Gh.c.accent, 16.dp, contentDescription = tr("发布者已验证"))
            }
            if (item.summary.isNotBlank()) Text(item.summary, fontSize = 13.sp, color = Gh.c.fgMuted, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun MarketDetailBody(details: MarketDetails, actions: Boolean) {
    val nav = LocalNav.current
    val context = rememberCtx()
    val base = Marketplace.detailUrl(actions, details.item.slug)
    ScrollbarLazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Card { MarketHeader(details.item, actions) }
            val stats = listOfNotNull(details.categories.joinToString(" / ").ifBlank { null },
                details.installs?.let { trf("{0} 次安装", it) }, details.stars?.let { trf("{0} 个 Star", it) })
            if (stats.isNotEmpty()) Text(stats.joinToString("   "), Modifier.padding(top = 8.dp), color = Gh.c.fgMuted, fontSize = 13.sp)
        }
        details.repo?.let { repo ->
            item { GhButton(repo, Modifier.fillMaxWidth(), icon = R.drawable.oc_repo) {
                nav.push(Screen.Repo(repo.substringBefore('/'), repo.substringAfter('/')))
            } }
        } ?: details.owner?.let { owner ->
            item { GhButton("@$owner", icon = R.drawable.oc_people) { nav.push(Screen.Profile(owner)) } }
        }
        if (actions && details.usage != null && details.versions.isNotEmpty()) item {
            var version by rememberSaveable { mutableStateOf(details.versions.first()) }
            val active = version.takeIf { it in details.versions } ?: details.versions.first()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Dropdown(active, details.versions, { version = details.versions[it] }, Modifier.weight(1f))
                GhButton(tr("复制用法示例"), icon = R.drawable.oc_copy) { context.copy("- uses: ${details.usage}$active") }
            }
        }
        if (details.plans.isNotEmpty()) item {
            Text(tr("可用套餐"), fontWeight = FontWeight.SemiBold)
            details.plans.forEach { plan ->
                Text(listOfNotNull(plan.name, plan.price).joinToString("   "), Modifier.padding(top = 6.dp), color = Gh.c.fg)
                plan.description?.takeIf { it != plan.name }?.let { Text(it, color = Gh.c.fgMuted, fontSize = 13.sp) }
            }
        }
        if (details.permissions.isNotEmpty()) item {
            Text(tr("请求的权限"), fontWeight = FontWeight.SemiBold)
            details.permissions.forEach { Text(it, Modifier.padding(top = 6.dp), color = Gh.c.fgMuted, fontSize = 13.sp) }
        }
        if (details.html.isNotBlank()) item {
            HtmlView(details.html, Modifier.fillMaxWidth().padding(bottom = 24.dp), baseUrl = base)
        }
    }
}
