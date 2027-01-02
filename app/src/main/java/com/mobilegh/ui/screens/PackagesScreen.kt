package com.mobilegh.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.content.Context
import com.mobilegh.R
import com.mobilegh.data.GitHubPackage
import com.mobilegh.data.GitHubPackageVersion
import com.mobilegh.data.Packages
import com.mobilegh.data.ProjectOwnerKind
import com.mobilegh.data.packagePullCommand
import com.mobilegh.data.packageTypeName
import com.mobilegh.data.containerTags
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.nav.rememberLoader
import com.mobilegh.ui.components.Card
import com.mobilegh.ui.components.EmptyState
import com.mobilegh.ui.components.copy
import com.mobilegh.ui.components.GhButton
import com.mobilegh.ui.components.InlineError
import com.mobilegh.ui.components.Loading
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.ScrollbarLazyColumn
import com.mobilegh.ui.components.rememberCtx
import com.mobilegh.ui.theme.Gh

private val packageTypes = listOf("container", "npm", "maven", "rubygems", "docker", "nuget")

@Composable
fun PackagesScreen(ownerKind: ProjectOwnerKind, login: String, repo: String) {
    var type by rememberSaveable { mutableStateOf("container") }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val loader = rememberLoader("packages:$ownerKind:$login:$repo:$type") {
        Packages.list(ownerKind, login, repo, type, force = it)
    }
    val versions = selected?.let { name ->
        rememberLoader("package-versions:$ownerKind:$login:$repo:$type:$name") {
            Packages.versions(ownerKind, login, name, type, force = it, repo = repo)
        }
    }
    val ctx = rememberCtx()
    Page(tr("软件包"), subtitle = listOf(login, repo).filter(String::isNotBlank).joinToString("/")) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                packageTypes.forEach { candidate ->
                    GhButton(
                        if (candidate == type) candidate.uppercase() else candidate,
                        Modifier,
                    ) { type = packageTypeName(candidate); selected = null }
                }
            }
            Spacer(Modifier.height(8.dp))
            when {
                loader.loading && loader.data == null -> Loading(Modifier.fillMaxSize())
                loader.error != null && loader.data == null && !loader.panelHidden() -> InlineError(loader.error!!) { loader.load(true) }
                loader.data.orEmpty().isEmpty() -> EmptyState(tr("没有可查看的软件包"), R.drawable.oc_package, Modifier.weight(1f).fillMaxWidth())
                else -> ScrollbarLazyColumn(Modifier.fillMaxSize(), state = rememberEntryLazyListState("packages")) {
                    items(loader.data.orEmpty(), key = { it.id }) { pkg ->
                        PackageCard(pkg, type, login, ctx) { selected = pkg.name }
                    }
                    versions?.let { state ->
                        item(key = "versions") {
                            Spacer(Modifier.height(8.dp))
                            if (state.loading && state.data == null) Loading(Modifier.fillMaxWidth().padding(16.dp))
                            state.data?.let { list ->
                                Text(tr("版本"), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), fontWeight = FontWeight.SemiBold, color = Gh.c.fg)
                                list.forEach { version ->
                                    VersionRow(version, type, login, selected.orEmpty(), ctx)
                                }
                            }
                            state.error?.let { InlineError(it) { state.load(true) } }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PackageCard(pkg: GitHubPackage, type: String, owner: String, ctx: Context, onClick: () -> Unit) {
    Card(Modifier.padding(horizontal = 12.dp, vertical = 5.dp).clickable(onClick = onClick)) {
        Column(Modifier.padding(14.dp)) {
            Text(pkg.name, fontWeight = FontWeight.SemiBold, color = Gh.c.fg)
            Text(trf("{0} 个版本", pkg.versionCount), fontSize = 12.sp, color = Gh.c.fgMuted)
            pkg.repository?.fullName?.takeIf(String::isNotBlank)?.let { Text(it, fontSize = 12.sp, color = Gh.c.fgMuted) }
            GhButton(tr("复制安装命令"), Modifier.fillMaxWidth().padding(top = 8.dp)) {
                ctx.copy(packagePullCommand(type, owner, pkg.name), tr("已复制安装命令"))
            }
        }
    }
}

@Composable
private fun VersionRow(version: GitHubPackageVersion, type: String, owner: String, packageName: String, ctx: Context) {
    val label = version.containerTags().joinToString(", ").ifBlank { version.name }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, color = Gh.c.fg, fontSize = 13.sp)
            Text(packagePullCommand(type, owner, packageName, version.name), color = Gh.c.fgMuted, fontSize = 11.sp)
        }
        Oc(R.drawable.oc_copy, Gh.c.accent, 16.dp, Modifier.clickable {
            ctx.copy(packagePullCommand(type, owner, packageName, version.name), tr("已复制安装命令"))
        })
    }
}
