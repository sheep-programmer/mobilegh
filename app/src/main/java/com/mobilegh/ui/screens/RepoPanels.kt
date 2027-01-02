package com.mobilegh.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.Api
import com.mobilegh.data.ApiException
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.nav.Loader
import com.mobilegh.ui.components.MenuIcon
import com.mobilegh.ui.components.Card
import com.mobilegh.ui.components.InlineError
import com.mobilegh.ui.components.Loading
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.Pill
import com.mobilegh.ui.theme.Gh

internal fun Loader<*>.panelHidden(): Boolean = apiErrorKind == ApiException.Kind.Unavailable

internal fun Loader<*>.panelNotice(): String? =
    if (apiErrorKind == ApiException.Kind.Notice) error ?: silentErrorMessage else null

internal fun List<Loader<*>>.allPanelsHidden(): Boolean =
    all { !it.loading && !it.silentRefreshing && it.panelHidden() }

internal fun <Value> Loader<Value>.panelData(): Value? {
    if (panelHidden() || apiErrorKind == ApiException.Kind.Notice) return null
    val value = data ?: return null
    if (error == null && silentErrorCode == null) return value
    return when {
        (httpErrorCode ?: silentErrorCode) in setOf(401, 403, 404, 410) -> null
        value is Collection<*> && value.isEmpty() -> null
        value is Map<*, *> && value.isEmpty() -> null
        value is String && value.isBlank() -> null
        else -> value
    }
}

internal fun Loader<*>.panelFailure(): String? {
    if (apiErrorKind == ApiException.Kind.Notice) return null
    val message = error ?: silentErrorMessage ?: return null
    return panelMessage(httpErrorCode ?: silentErrorCode, message)
}

internal fun panelMessage(code: Int?, message: String): String {
    if (code != 403) return message
    return when {
        message.startsWith("Must have push access", ignoreCase = true) -> tr("需要该仓库的写入权限才能查看")
        message.startsWith("Resource not accessible", ignoreCase = true) ||
            message == Api.friendly(403, null) || message.equals("Forbidden (403)", ignoreCase = true) ->
            tr("GitHub 拒绝访问，请检查账号或令牌权限")
        else -> message
    }
}

@Composable
internal fun RepoPanelTitle(
    title: String,
    icon: Int,
    tint: Color = Gh.c.accent,
    count: Int? = null,
    limit: Int? = null,
    action: @Composable () -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MenuIcon(icon, tint)
        Text(title, Modifier.weight(1f).semantics { heading() }, fontSize = 16.sp, lineHeight = 21.sp,
            fontWeight = FontWeight.SemiBold, color = Gh.c.fg)
        if (count != null) Pill(if (limit != null && count >= limit) trf("至少 {0} 条", count) else count.toString())
        action()
    }
}

@Composable
internal fun RepoPanelNote(text: String, icon: Int = R.drawable.oc_info, tint: Color = Gh.c.fgMuted) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
    ) {
        Oc(icon, tint)
        Text(
            text,
            Modifier.weight(1f, fill = false).widthIn(max = 360.dp),
            fontSize = 13.sp,
            lineHeight = 19.sp,
            color = Gh.c.fgMuted,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
internal fun <Value : Any> RepoPanel(loader: Loader<out Value?>, content: @Composable (Value) -> Unit) {
    if (loader.panelHidden()) return
    val data = loader.panelData()
    val notice = loader.panelNotice()
    val failure = loader.panelFailure()
    Card(Modifier.padding(horizontal = 16.dp)) {
        Column(Modifier.fillMaxWidth()) {
            if (failure != null) {
                InlineError(failure, Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                    loader.refresh(fromPull = true)
                }
            }
            when {
                notice != null -> RepoPanelNote(notice)
                data != null -> content(data)
                failure == null -> Loading(Modifier.fillMaxWidth().height(72.dp))
            }
        }
    }
}
