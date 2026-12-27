package com.mobilegh.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.data.RepoWrite
import com.mobilegh.data.ReviewApi
import com.mobilegh.data.ReviewTeam
import com.mobilegh.data.repoGroup
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trc
import com.mobilegh.i18n.trf
import com.mobilegh.nav.rememberBrowseLoader
import com.mobilegh.ui.components.GhDialog
import com.mobilegh.ui.components.GhField
import com.mobilegh.ui.components.RadioRow
import com.mobilegh.ui.components.ScrollbarLazyColumn
import com.mobilegh.ui.theme.Gh

@Composable
internal fun TeamReviewDialog(
    owner: String, name: String, requested: List<ReviewTeam>, busy: Boolean, dismiss: () -> Unit,
    confirm: (String, Boolean) -> Unit,
) {
    val teams = rememberBrowseLoader("review-teams", repoGroup(owner, name, RepoWrite.REPOS)) { ReviewApi.teams(owner, name, it) }
    var query by rememberSaveable { mutableStateOf("") }
    val selected = ReviewApi.teamSlug(owner, query)
    val remove = selected != null && requested.any { it.slug.equals(selected, true) }
    val options = remember(requested, teams.data, query) {
        val text = query.trim().substringAfter('/')
        (requested + teams.data.orEmpty()).distinctBy { it.slug }
            .filter { it.slug.contains(text, true) || it.name.contains(text, true) }
    }
    GhDialog(tr("团队审查"), { if (!busy) dismiss() }, confirm = if (remove) tr("撤回请求") else trc("请求审查", "action"),
        danger = remove, confirmEnabled = selected != null && !busy, dismissEnabled = !busy, onConfirm = {
            if (selected != null && !busy) confirm(selected, !remove)
        }) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GhField(query, { query = it }, tr("团队标识"), Modifier.fillMaxWidth(), enabled = !busy, placeholder = "@$owner/team")
            if (teams.error != null) Text(tr("没能加载团队列表，请直接输入团队标识。"), color = Gh.c.fgMuted, fontSize = 13.sp)
            if (selected != null) {
                Text(if (remove) trf("将撤回对 {0} 的审查请求。", "@$owner/$selected")
                    else trf("将请求 {0} 审查此 PR。", "@$owner/$selected"), color = Gh.c.fgMuted, fontSize = 13.sp)
            }
            ScrollbarLazyColumn(Modifier.fillMaxWidth().heightIn(max = 260.dp)) {
                items(options, key = { it.slug }) { team ->
                    val pending = requested.any { it.slug == team.slug }
                    RadioRow(selected == team.slug, "@$owner/${team.slug}", if (pending) tr("等待审查") else team.name,
                        enabled = !busy) { query = team.slug }
                }
            }
        }
    }
}
