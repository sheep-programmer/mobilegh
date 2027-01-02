package com.mobilegh.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.RepoSecurity
import com.mobilegh.data.SecurityAdvisory
import com.mobilegh.i18n.tr
import com.mobilegh.nav.rememberLoader
import com.mobilegh.ui.components.Card
import com.mobilegh.ui.components.EmptyState
import com.mobilegh.ui.components.GhDialog
import com.mobilegh.ui.components.InlineError
import com.mobilegh.ui.components.Loading
import com.mobilegh.ui.components.Page
import com.mobilegh.ui.components.ScrollbarLazyColumn
import com.mobilegh.ui.theme.Gh

@Composable
fun SecurityAdvisoriesScreen(owner: String, name: String) {
    val advisories = rememberLoader("security-advisories") { RepoSecurity.advisories(owner, name, force = it) }
    var selected by remember { mutableStateOf<SecurityAdvisory?>(null) }
    Page(tr("安全通告"), subtitle = "$owner/$name") { pad ->
        when {
            advisories.loading && advisories.data == null -> Loading(Modifier.padding(pad).fillMaxSize())
            advisories.error != null && advisories.data == null && !advisories.panelHidden() -> InlineError(advisories.error!!, Modifier.padding(pad)) { advisories.load(true) }
            advisories.data.orEmpty().isEmpty() -> EmptyState(tr("没有安全通告"), R.drawable.oc_shield_lock, Modifier.padding(pad).fillMaxSize())
            else -> ScrollbarLazyColumn(Modifier.padding(pad).fillMaxSize(), state = rememberEntryLazyListState("security-advisories")) {
                items(advisories.data.orEmpty(), key = { it.ghsaId }) { advisory ->
                    Card(Modifier.padding(horizontal = 12.dp, vertical = 5.dp).clickable { selected = advisory }) {
                        Column(Modifier.padding(14.dp)) {
                            com.mobilegh.ui.components.TranslatableText(advisory.summary.ifBlank { advisory.ghsaId }, fontWeight = FontWeight.SemiBold, color = Gh.c.fg)
                            Text(listOfNotNull(advisory.ghsaId, advisory.cveId, advisory.severity, advisory.state).joinToString(" · "), color = Gh.c.fgMuted, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
    selected?.let { advisory ->
        GhDialog(advisory.summary.ifBlank { advisory.ghsaId }, { selected = null }) {
            com.mobilegh.ui.components.TranslatableText(advisory.description.orEmpty().ifBlank { tr("没有描述") }, color = Gh.c.fg)
            advisory.vulnerabilities.forEach { vulnerability ->
                Text(vulnerability.`package`?.name.orEmpty() + " " + vulnerability.vulnerableVersionRange.orEmpty(), color = Gh.c.fgMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}
