package com.mobilegh.ui.screens

import android.app.DatePickerDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.ContributionRange
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.theme.Gh
import java.time.LocalDate
import java.time.ZoneId

@Composable
internal fun ContributionRangeFilter(
    range: ContributionRange,
    startDate: String,
    endDate: String,
    today: LocalDate,
    error: String?,
    onSelect: (ContributionRange) -> Unit,
    onStartChange: (String) -> Unit,
    onEndChange: (String) -> Unit,
) {
    val palette = Gh.c
    val focus = LocalFocusManager.current
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val style = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
    val ranges = ContributionRange.entries
    val titles = ranges.map { it.label }
    val shortTitles = ranges.map { option ->
        when (option) {
            ContributionRange.All -> tr("全部")
            ContributionRange.NinetyDays, ContributionRange.ThirtyDays -> trf("{0} 天", option.days)
            else -> option.label
        }
    }
    fun widths(labels: List<String>) = labels.map { label ->
        with(density) { maxOf(48.dp, measurer.measure(label, style).size.width.toDp() + 8.dp) }
    }
    val fullWidths = remember(titles, measurer) { widths(titles) }
    val shortWidths = remember(shortTitles, measurer) { widths(shortTitles) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val track = RoundedCornerShape(12.dp)
        BoxWithConstraints(
            Modifier.fillMaxWidth().background(palette.canvasSubtle, track)
                .border(1.dp, palette.borderMuted, track).padding(4.dp),
        ) {
            val gap = 1.dp
            val available = maxWidth - gap * (ranges.size - 1)
            val singleRow = shortWidths.reduce { total, width -> total + width } <= available
            val compact = singleRow && fullWidths.reduce { total, width -> total + width } > available
            val cellWidths = if (compact) shortWidths else fullWidths
            val columns = when {
                singleRow -> ranges.size
                fullWidths.max() * 3 + gap * 2 <= maxWidth -> 3
                maxWidth >= 160.dp -> 2
                else -> 1
            }
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(gap)) {
                ranges.chunked(columns).forEach { options ->
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(gap)) {
                        options.forEach { option ->
                            val active = option == range
                            val index = option.ordinal
                            val shape = RoundedCornerShape(8.dp)
                            val weight = if (singleRow) cellWidths[index].value else 1f
                            Box(
                                Modifier.weight(weight).fillMaxHeight().heightIn(min = 48.dp).clip(shape)
                                    .then(if (active) Modifier.background(palette.accentSubtle).border(1.dp, palette.accent, shape) else Modifier)
                                    .selectable(active, role = Role.RadioButton) {
                                        focus.clearFocus()
                                        onSelect(option)
                                    }
                                    .padding(horizontal = 3.dp, vertical = 6.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    if (compact) shortTitles[index] else titles[index],
                                    Modifier.clearAndSetSemantics { text = AnnotatedString(titles[index]) },
                                    style = style, color = if (active) palette.accent else palette.fg,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                }
            }
        }
        if (range == ContributionRange.Custom) {
            val startLabel = tr("开始日期（UTC）")
            val endLabel = tr("结束日期（UTC，含当天）")
            val fieldStyle = TextStyle(fontSize = 14.sp, lineHeight = 20.sp)
            val fieldWidth = with(density) {
                maxOf(
                    measurer.measure("YYYY-MM-DD", fieldStyle).size.width.toDp() + 80.dp,
                    measurer.measure(today.toString(), fieldStyle).size.width.toDp() + 80.dp,
                    measurer.measure(endLabel, TextStyle(fontSize = 12.sp)).size.width.toDp(),
                )
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                FlowRow(
                    Modifier.fillMaxWidth(), maxItemsInEachRow = if (maxWidth >= fieldWidth * 2 + 8.dp) 2 else 1,
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ContributionDateField(startLabel, startDate, today, error, fieldStyle, ImeAction.Next, Modifier.weight(1f), onStartChange)
                    ContributionDateField(endLabel, endDate, today, error, fieldStyle, ImeAction.Done, Modifier.weight(1f), onEndChange)
                }
            }
            if (error != null) Text(
                error, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = palette.danger, fontSize = 12.sp, lineHeight = 16.sp,
            )
        }
    }
}

@Composable
private fun ContributionDateField(
    label: String,
    value: String,
    today: LocalDate,
    validationError: String?,
    style: TextStyle,
    action: ImeAction,
    modifier: Modifier,
    onChange: (String) -> Unit,
) {
    val focus = LocalFocusManager.current
    var picking by remember { mutableStateOf(false) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, Modifier.clearAndSetSemantics {}, color = Gh.c.fgMuted, fontSize = 12.sp, lineHeight = 16.sp)
        OutlinedTextField(
            value, onChange, modifier = Modifier.fillMaxWidth().semantics {
                contentDescription = label
                if (validationError != null) error(validationError)
            },
            textStyle = style, singleLine = true, isError = validationError != null, shape = RoundedCornerShape(10.dp),
            keyboardOptions = KeyboardOptions(imeAction = action),
            placeholder = { Text("YYYY-MM-DD", style = style) },
            trailingIcon = {
                IconButton(onClick = {
                    focus.clearFocus()
                    picking = true
                }) {
                    Oc(R.drawable.oc_calendar, Gh.c.accent, 18.dp, contentDescription = trf("选择{0}", label))
                }
            },
        )
    }
    if (picking) {
        val context = LocalContext.current
        DisposableEffect(context, today) {
            val earliest = LocalDate.of(1970, 1, 1)
            val initial = runCatching { LocalDate.parse(value.trim()) }.getOrNull()?.coerceIn(earliest, today) ?: today
            val dialog = DatePickerDialog(context, { _, year, month, day ->
                onChange(LocalDate.of(year, month + 1, day).toString())
            }, initial.year, initial.monthValue - 1, initial.dayOfMonth)
            val zone = ZoneId.systemDefault()
            dialog.datePicker.minDate = earliest.atStartOfDay(zone).toInstant().toEpochMilli()
            dialog.datePicker.maxDate = today.atStartOfDay(zone).toInstant().toEpochMilli()
            dialog.setOnDismissListener { picking = false }
            dialog.show()
            onDispose { dialog.dismiss() }
        }
    }
}
