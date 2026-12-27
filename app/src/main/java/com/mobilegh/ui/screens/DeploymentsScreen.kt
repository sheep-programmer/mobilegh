package com.mobilegh.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.Deployment
import com.mobilegh.data.GitHub
import com.mobilegh.data.PagesSite
import com.mobilegh.i18n.tr
import com.mobilegh.nav.Loader
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Screen
import com.mobilegh.nav.rememberLoader
import com.mobilegh.ui.components.Card
import com.mobilegh.ui.components.HDivider
import com.mobilegh.ui.components.InlineError
import com.mobilegh.ui.components.LinkMenu
import com.mobilegh.ui.components.Loading
import com.mobilegh.ui.components.MetadataRow
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.Pill
import com.mobilegh.ui.components.ScrollbarLazyColumn
import com.mobilegh.ui.components.relTime
import com.mobilegh.ui.components.GhButton
import com.mobilegh.ui.components.rememberCtx
import com.mobilegh.ui.components.toast
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Composable
fun DeploymentsScreen(owner: String, name: String) {
    val site = rememberLoader("pages") { GitHub.pagesSite(owner, name, it) }
    val deployments = rememberLoader("deployments") { GitHub.deployments(owner, name, it) }
    val builds = if (site.panelData() != null) rememberLoader("builds") { GitHub.pagesBuilds(owner, name, it) } else null
    val repo = rememberRepoInfo(owner, name)
    val loaders = listOfNotNull(site, deployments, builds)
    Page(tr("部署"), subtitle = "$owner/$name") { pad ->
        PullToRefreshBox(loaders.any { it.refreshing }, { loaders.forEach { it.refresh(fromPull = true) } }, Modifier.padding(pad)) {
            ScrollbarLazyColumn(Modifier.fillMaxSize()) {
                if (site.loading && deployments.loading) item { Loading(Modifier.fillMaxWidth().padding(24.dp)) }
                if (!site.panelHidden()) item {
                    site.panelFailure()?.let { InlineError(it, Modifier.padding(16.dp)) { site.refresh() } }
                    site.panelData()?.let { pages ->
                        RepoPanelTitle("GitHub Pages", R.drawable.oc_globe)
                        Card(Modifier.padding(horizontal = 16.dp)) {
                            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SiteDetails(owner, name, pages, repo.data?.permissions?.admin == true, site)
                                if (builds != null && !builds.panelHidden()) {
                                    builds.panelFailure()?.let { InlineError(it) { builds.refresh() } }
                                    builds.panelData()?.forEach { build ->
                                        HDivider()
                                        MetadataRow {
                                            Text(build.status)
                                            DeploymentCommit(owner, name, build.commit)
                                            Text(relTime(build.createdAt))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (!deployments.panelHidden()) {
                    deployments.panelFailure()?.let { message ->
                        item { InlineError(message, Modifier.padding(16.dp)) { deployments.refresh() } }
                    }
                    val list = deployments.panelData().orEmpty()
                    if (list.isNotEmpty()) item { RepoPanelTitle(tr("最近部署"), R.drawable.oc_pulse) }
                    items(list, key = { it.id }) { deployment ->
                        DeploymentRow(owner, name, deployment, deployments.successVersion)
                    }
                }
                if (!site.loading && !deployments.loading && site.panelData() == null && deployments.panelData().isNullOrEmpty() &&
                    (site.panelHidden() || site.panelFailure() == null) && (deployments.panelHidden() || deployments.panelFailure() == null)) {
                    item { RepoPanelNote(tr("没有可查看的部署")) }
                }
            }
        }
    }
}

@Composable
private fun SiteDetails(owner: String, name: String, site: PagesSite, canAdmin: Boolean, loader: com.mobilegh.nav.Loader<PagesSite>) {
    val nav = LocalNav.current
    val scope = rememberCoroutineScope(); val ctx = rememberCtx()
    site.htmlUrl?.takeIf { it.isNotBlank() }?.let { url ->
        Text(url, Modifier.clickable { LinkMenu.show(url) }, color = Gh.c.accent)
    }
    MetadataRow {
        site.source?.branch?.let { branch ->
            Text(branch + site.source.path.orEmpty(), Modifier.clickable {
                nav.push(Screen.Files(owner, name, site.source.path.orEmpty().trim('/'), branch))
            }, color = Gh.c.accent)
        }
        site.buildType?.let { Text(if (it == "workflow") "GitHub Actions" else it) }
        site.status?.let { Text(it) }
        site.httpsEnforced?.let { Text(if (it) tr("强制 HTTPS") else tr("未强制 HTTPS")) }
    }
    if (canAdmin) {
        FlowRow(
            modifier = Modifier.padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GhButton(tr("构建站点"), onClick = { scope.launch { runCatching { GitHub.buildPages(owner, name) }.onSuccess { loader.load(true) }.onFailure { ctx.toast(it.message ?: tr("操作失败")) } } })
            GhButton(tr("停用 GitHub Pages"), danger = true, onClick = { scope.launch { runCatching { GitHub.disablePages(owner, name) }.onSuccess { loader.load(true) }.onFailure { ctx.toast(it.message ?: tr("操作失败")) } } })
            GhButton(tr("从分支发布"), onClick = { scope.launch { runCatching { GitHub.updatePages(owner, name, buildJsonObject { put("source", buildJsonObject { put("branch", site.source?.branch ?: "main"); put("path", site.source?.path ?: "/") }) }) }.onSuccess { loader.load(true) }.onFailure { ctx.toast(it.message ?: tr("操作失败")) } } })
        }
    }
}

@Composable
private fun DeploymentRow(owner: String, name: String, deployment: Deployment, version: Int) {
    val g = Gh.c
    val scope = rememberCoroutineScope()
    val status = remember(deployment.id, version) {
        Loader(scope) { GitHub.deploymentStatus(owner, name, deployment.id, it || version > 1) }.also { it.load() }
    }
    Card(Modifier.padding(horizontal = 16.dp, vertical = 5.dp)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            val latest = status.panelData()
            MetadataRow {
                Pill(deployment.environment.ifBlank { "#${deployment.id}" }, g.accent)
                latest?.state?.let {
                    val color = when (it) {
                        "success" -> g.success
                        "failure", "error" -> g.danger
                        "pending", "queued", "in_progress" -> g.attention
                        else -> g.fgMuted
                    }
                    Pill(statusZh(it, it), color)
                }
                Text(relTime(deployment.createdAt))
            }
            MetadataRow {
                DeploymentCommit(owner, name, deployment.sha)
                if (deployment.ref.isNotBlank() && deployment.ref != deployment.sha) Text(deployment.ref)
                deployment.creator?.let { Text(it.login) }
            }
            (latest?.description ?: deployment.description)?.takeIf { it.isNotBlank() }?.let {
                Text(it, fontSize = 13.sp, color = g.fg)
            }
            latest?.destination?.let { url ->
                Text(url, Modifier.clickable { LinkMenu.show(url) }, color = g.accent, fontSize = 13.sp)
            }
            if (!status.panelHidden()) status.panelFailure()?.let { InlineError(it) { status.refresh() } }
        }
    }
}

@Composable
private fun DeploymentCommit(owner: String, name: String, sha: String) {
    if (sha.isBlank()) return
    val nav = LocalNav.current
    Text(sha.take(7), Modifier.clickable { nav.push(Screen.CommitDetail(owner, name, sha)) }, color = Gh.c.accent)
}
