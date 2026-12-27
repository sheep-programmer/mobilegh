package com.mobilegh.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.Net
import com.mobilegh.data.Repo
import com.mobilegh.data.Session
import com.mobilegh.i18n.tr
import com.mobilegh.nav.Loader
import com.mobilegh.nav.LocalEntry
import com.mobilegh.nav.LocalNav
import com.mobilegh.ui.components.GhButton
import com.mobilegh.ui.components.GhDialog
import com.mobilegh.ui.components.Images
import com.mobilegh.ui.components.MenuAction
import com.mobilegh.ui.components.ShareCardRenderer
import com.mobilegh.ui.components.toast
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private val githubOwner = Regex("[A-Za-z0-9][A-Za-z0-9-]{0,38}")

/** 仓库转移或重命名时以详情为准，不复用上一个所有者的头像。 */
internal fun repoAvatarSource(repo: Repo?, routeOwner: String, preview: Repo?, github: Boolean): String? {
    val user = repo?.owner
    val login = user?.login?.ifBlank { null } ?: repo?.fullName?.substringBefore('/')?.ifBlank { null } ?: routeOwner
    user?.avatarUrl?.takeIf { it.isNotBlank() }?.let { return it }
    val previous = preview?.owner?.takeIf {
        it.login.equals(login, true) && (user == null || it.id == 0L || user.id == 0L || it.id == user.id)
    }
    previous?.avatarUrl?.takeIf { it.isNotBlank() }?.let { return it }
    if (!github) return null
    val id = user?.id?.takeIf { it > 0L } ?: previous?.id?.takeIf { it > 0L }
    if (id != null) return "https://avatars.githubusercontent.com/u/$id"
    return login.takeIf { githubOwner.matches(it) }?.let { "https://avatars.githubusercontent.com/$it" }
}

internal suspend fun loadOwnerPhoto(url: String, retry: Boolean = false): ImageBitmap? =
    Images.cached(url, 256) ?: Images.loadWithRecovery(url, 256, force = retry, request = Images.ImageRequest.RepoOwner)

/** 放在列表外。首帧测量前就开始取图，滑到 README 后仍可直接分享。 */
@Composable
internal fun rememberOwnerPhoto(repo: Repo?, owner: String): State<ImageBitmap?> {
    val entry = LocalEntry.current
    val url = repoAvatarSource(repo, owner, entry.repoPreview, Net.apiHost == "api.github.com")
    val photo = remember(url, entry.generation) { mutableStateOf(url?.let { Images.cached(it, 256) }) }
    LaunchedEffect(url, entry) {
        if (url != null && photo.value == null && entry.generation == Session.generation) {
            // 从链接进入时只有用户名。先给本地详情一次命中机会，避免同一头像先按名称再按 ID 请求。
            if (repo == null && entry.repoPreview == null) delay(80)
            val result = loadOwnerPhoto(url)
            if (entry.generation == Session.generation) photo.value = result
        }
    }
    return photo
}

@Composable
internal fun OwnerPhoto(repo: Repo, photo: ImageBitmap?) {
    val shape = if (repo.owner.type == "Organization") RoundedCornerShape(5.dp) else CircleShape
    val frame = Modifier.size(24.dp).clip(shape).border(1.dp, Gh.c.borderMuted, shape)
    if (photo != null) {
        Image(photo, null, frame, contentScale = ContentScale.Crop)
    } else {
        Box(frame.background(Gh.c.neutralMuted), contentAlignment = Alignment.Center) {
            Text(repo.owner.login.take(1).uppercase(), color = Gh.c.fgMuted, fontSize = 12.sp, lineHeight = 14.sp)
        }
    }
}

@Composable
internal fun repoCardAction(loader: Loader<Repo>, owner: String): MenuAction {
    val context = LocalContext.current
    val dark = Gh.c.dark
    val entry = LocalEntry.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    var working by remember(entry) { mutableStateOf(false) }
    var missing by remember(entry) { mutableStateOf(false) }
    LaunchedEffect(working) {
        if (working) {
            delay(500)
            if (working) context.toast(tr("正在生成名片…"))
        }
    }
    fun share(retry: Boolean = false, initials: Boolean = false) {
        if (working) return
        missing = false
        working = true
        val screen = nav.top
        fun current() = nav.top === screen && Session.generation == entry.generation
        scope.launch {
            try {
                // 正在校验缓存时短暂等候本次结果，不额外请求仓库详情。
                if (loader.silentRefreshing || loader.refreshing) {
                    withTimeoutOrNull(900) { snapshotFlow { loader.silentRefreshing || loader.refreshing }.first { !it } }
                }
                if (!current()) return@launch
                val repo = loader.data ?: return@launch
                val url = repoAvatarSource(repo, owner, entry.repoPreview, Net.apiHost == "api.github.com")
                val avatar = url?.let {
                    if (initials) Images.cached(it, 256)
                    else withTimeoutOrNull(3_500) { loadOwnerPhoto(it, retry) }
                }
                if (!current()) return@launch
                if (avatar == null && !initials) {
                    missing = true
                    return@launch
                }
                // 等头像期间详情可能刚好刷新完。只合并同一个仓库、同一位所有者的最新统计。
                val latest = loader.data ?: return@launch
                if (latest.id != repo.id || !latest.owner.login.equals(repo.owner.login, true) ||
                    latest.owner.id != repo.owner.id) {
                    context.toast(tr("仓库信息有变动，请重新分享"))
                    return@launch
                }
                val uri = ShareCardRenderer.prepareRepoShare(context, latest, dark, avatar?.asAndroidBitmap())
                if (current()) ShareCardRenderer.shareUri(context, uri, tr("分享仓库名片"))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (current()) context.toast(tr("分享图片失败"))
            } finally {
                working = false
            }
        }
    }
    if (missing) {
        GhDialog(tr("头像没加载出来"), onDismiss = { missing = false }, confirm = tr("重试"), onConfirm = { share(retry = true) }) {
            Column {
                Text(tr("可以再试一次，或用仓库所有者的首字母代替头像。"))
                Spacer(Modifier.height(12.dp))
                GhButton(tr("用首字母分享")) { share(initials = true) }
            }
        }
    }
    return MenuAction(
        if (working) tr("正在生成名片…") else tr("生成仓库名片"),
        icon = R.drawable.oc_share_android, enabled = !working,
    ) { share() }
}
