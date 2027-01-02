package com.mobilegh.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mobilegh.data.Session
import com.mobilegh.data.canUseCodespaces
import com.mobilegh.i18n.tr
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Screen
import com.mobilegh.ui.components.GhDialog
import com.mobilegh.ui.components.GhField
import com.mobilegh.ui.components.ScrollbarLazyColumn
import com.mobilegh.ui.theme.Gh

internal fun commandPaletteMatches(query: String, label: String, subtitle: String = ""): Boolean {
    val q = query.trim().lowercase()
    return q.isBlank() || label.lowercase().contains(q) || subtitle.lowercase().contains(q)
}

@Composable
fun CommandPaletteDialog(onDismiss: () -> Unit) {
    val nav = LocalNav.current
    var query by remember { mutableStateOf("") }
    val shortcuts = buildList {
        add(tr("通知") to Screen.Notifications)
        add(tr("搜索") to Screen.Search())
        add(tr("Gists") to Screen.Gists(Session.login))
        add(tr("草稿") to Screen.Drafts)
        if (canUseCodespaces(Session.grantedScopes)) add(tr("Codespaces") to Screen.Codespaces())
        add(tr("Marketplace") to Screen.Marketplace())
        add(tr("设置") to Screen.Settings)
    }
    val filtered = shortcuts.filter { commandPaletteMatches(query, it.first) }
    val parsed = Regex("^([^/\\s]+)/([^#\\s]+)(?:#(\\d+))?$").matchEntire(query.trim())
    GhDialog(tr("快速跳转"), onDismiss, dismissText = tr("关闭")) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GhField(query, { query = it }, tr("输入功能名称、owner/repo 或 owner/repo#123"), Modifier.fillMaxWidth())
            ScrollbarLazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                items(filtered, key = { it.first }) { (label, screen) ->
                    Row(Modifier.fillMaxWidth().clickable { onDismiss(); nav.push(screen) }.padding(vertical = 11.dp)) { Text(label, color = Gh.c.fg) }
                }
                parsed?.let {
                    val owner = it.groupValues[1]; val repo = it.groupValues[2]; val issue = it.groupValues[3].toIntOrNull()
                    item(key = "direct:$owner/$repo") {
                        Row(Modifier.fillMaxWidth().clickable {
                            onDismiss()
                            nav.push(issue?.let { Screen.IssueDetail(owner, repo, it, false) } ?: Screen.Repo(owner, repo))
                        }.padding(vertical = 11.dp)) {
                            Text(tr("打开") + " $owner/$repo" + (issue?.let { "#$it" } ?: ""), color = Gh.c.accent)
                        }
                    }
                }
            }
        }
    }
}
