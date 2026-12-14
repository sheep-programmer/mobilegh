package com.mobilegh.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.i18n.tr
import com.mobilegh.ui.components.Avatar
import com.mobilegh.ui.components.CompactSearchField
import com.mobilegh.ui.components.FieldAction
import com.mobilegh.ui.components.FilterSheet
import com.mobilegh.ui.components.GhButton
import com.mobilegh.ui.components.HDivider
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.OcButton
import com.mobilegh.ui.components.ScrollbarLazyColumn
import com.mobilegh.ui.components.rememberTick
import com.mobilegh.ui.theme.Dimens
import com.mobilegh.ui.theme.Gh

internal class FilterChoices(
    val title: String,
    val icon: Int,
    val options: List<String>,
    val selected: String?,
    val all: String? = null,
    val avatars: Map<String, String> = emptyMap(),
    val loading: Boolean = false,
    val error: String? = null,
    val refresh: (() -> Unit)? = null,
    val onSelect: (String?) -> Unit,
)

@Composable
internal fun RepositoryFilterSheet(
    sorts: List<String>, sort: Int, onSort: (Int) -> Unit,
    descending: Boolean, onDescending: (Boolean) -> Unit,
    visibility: Int, onVisibility: (Int) -> Unit,
    hideForks: Boolean, onHideForks: (Boolean) -> Unit,
    extra: FilterChoices?, canReset: Boolean, onReset: () -> Unit, onDismiss: () -> Unit,
) {
    var picking by rememberSaveable { mutableStateOf<String?>(null) }
    val order = FilterChoices(tr("排序"), R.drawable.oc_sort_desc, sorts, sorts.getOrNull(sort)) { value ->
        val index = sorts.indexOf(value)
        if (index >= 0 && index != sort) onSort(index)
    }
    val direct = sorts.isEmpty() && extra != null
    val choices = when {
        direct || picking == "extra" -> extra
        picking == "sort" -> order
        else -> null
    }
    FilterSheet(
        choices?.title ?: tr("排序与筛选"), null, tr("关闭筛选"), onDismiss,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        contentSpacing = 0.dp,
        onBack = if (choices == null || direct) null else ({ picking = null }),
        scrollContent = choices == null,
        footer = if (choices != null) null else ({
            GhButton(tr("重置"), Modifier.weight(1f), enabled = canReset, onClick = onReset)
            GhButton(tr("完成"), Modifier.weight(2f), primary = true, onClick = onDismiss)
        }),
    ) {
        if (choices != null) {
            FilterChoiceList(choices) { if (direct) onDismiss() else picking = null }
            return@FilterSheet
        }
        if (extra != null) {
            FilterValue(extra) { picking = "extra" }
            HDivider(Modifier.padding(horizontal = 6.dp))
        }
        if (sorts.isNotEmpty()) {
            FilterValue(order) { picking = "sort" }
            InlineChoices(R.drawable.oc_arrow_both, tr("排列顺序"), listOf(tr("倒序"), tr("正序")), if (descending) 0 else 1) {
                onDescending(it == 0)
            }
            HDivider(Modifier.padding(horizontal = 6.dp))
            InlineChoices(R.drawable.oc_eye, tr("可见性"), listOf(tr("全部"), tr("公开"), tr("私有")), visibility, onVisibility)
            val tick = rememberTick()
            Row(
                Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(Dimens.radius))
                    .toggleable(hideForks, role = Role.Switch) { tick(); onHideForks(it) }
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterLabel(R.drawable.oc_repo_forked, tr("隐藏 Fork"), Modifier.weight(1f))
                Switch(
                    hideForks, null, colors = SwitchDefaults.colors(
                        checkedTrackColor = Gh.c.accent, uncheckedTrackColor = Gh.c.canvasSubtle,
                        uncheckedBorderColor = Gh.c.border, uncheckedThumbColor = Gh.c.fgMuted,
                    ),
                )
            }
        }
    }
}

@Composable
private fun FilterLabel(icon: Int, title: String, modifier: Modifier = Modifier) {
    Row(modifier.padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Oc(icon, Gh.c.fgMuted, 17.dp)
        Text(title, color = Gh.c.fg, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun FilterValue(choices: FilterChoices, open: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 54.dp).clip(RoundedCornerShape(Dimens.radius))
            .clickable(role = Role.Button, onClick = open).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
    ) {
        FilterLabel(choices.icon, choices.title)
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            Text(
                choices.selected ?: choices.all.orEmpty(), color = if (choices.selected != null) Gh.c.accent else Gh.c.fgMuted,
                fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Oc(R.drawable.oc_chevron_right, Gh.c.fgMuted, 14.dp)
    }
}

@Composable
private fun InlineChoices(icon: Int, title: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val colors = Gh.c
    val tick = rememberTick()
    FlowRow(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.Center,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        FilterLabel(icon, title)
        FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            options.forEachIndexed { index, option ->
                val active = index == selected
                Box(
                    Modifier.heightIn(min = 44.dp).widthIn(min = 48.dp).clip(RoundedCornerShape(Dimens.radius))
                        .selectable(active, role = Role.RadioButton) { if (!active) { tick(); onSelect(index) } }
                        .padding(vertical = 5.dp)
                        .background(if (active) colors.accentSubtle else Color.Transparent, RoundedCornerShape(Dimens.radius))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        option, fontSize = 13.sp, lineHeight = 18.sp, color = if (active) colors.accent else colors.fgMuted,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    )
                }
            }
        }
    }
}

@Composable
internal fun FilterChoiceList(choices: FilterChoices, close: () -> Unit = {}) {
    var query by rememberSaveable { mutableStateOf("") }
    val matches = remember(choices.options, query) {
        val term = query.trim()
        if (term.isEmpty()) choices.options else choices.options.filter { it.contains(term, ignoreCase = true) }
    }
    if (choices.all != null) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 6.dp, horizontal = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            val label = if (choices.refresh != null) tr("搜索组织") else tr("搜索语言")
            CompactSearchField(query, { query = it }, label, Modifier.weight(1f),
                trailing = if (query.isEmpty()) null else ({ FieldAction(R.drawable.oc_x, tr("清空搜索")) { query = "" } }))
            if (choices.refresh != null) OcButton(
                R.drawable.oc_sync, choices.refresh, enabled = !choices.loading, description = tr("刷新组织列表"),
            )
        }
    }
    val tick = rememberTick()
    val select: (String?) -> Unit = { value -> tick(); choices.onSelect(value); close() }
    ScrollbarLazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp).selectableGroup()) {
        if (choices.all != null && query.isBlank()) item {
            FilterChoice(choices.all, null, choices.selected == null) { select(null) }
        }
        items(matches, key = { it }) { option ->
            FilterChoice(option, choices.avatars[option], option == choices.selected, option in choices.avatars) { select(option) }
        }
        if (choices.error != null || matches.isEmpty() || choices.loading) item {
            val message = choices.error ?: if (choices.loading) tr("读取中…") else tr("没有匹配项")
            Text(message, Modifier.padding(14.dp), color = Gh.c.fgMuted, fontSize = 13.sp)
        }
    }
}

@Composable
private fun FilterChoice(value: String, avatar: String?, selected: Boolean, organization: Boolean = false, onClick: () -> Unit) {
    val colors = Gh.c
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(Dimens.radius))
            .background(if (selected) colors.accentSubtle else Color.Transparent)
            .selectable(selected, role = Role.RadioButton, onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (!avatar.isNullOrBlank()) Avatar(avatar, 24.dp, square = true)
        else if (organization) Oc(R.drawable.oc_organization, colors.fgMuted, 24.dp)
        Text(value, Modifier.weight(1f), color = if (selected) colors.accent else colors.fg, fontSize = 14.sp)
        if (selected) Oc(R.drawable.oc_check, colors.accent, 18.dp)
    }
}
