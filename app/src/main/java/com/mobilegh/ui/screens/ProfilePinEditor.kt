package com.mobilegh.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobilegh.R
import com.mobilegh.data.Api
import com.mobilegh.data.BrowseCache
import com.mobilegh.data.ProfileShowcase
import com.mobilegh.data.PinCatalog
import com.mobilegh.data.PinConfirmation
import com.mobilegh.data.PinResponseLost
import com.mobilegh.data.PinsChanged
import com.mobilegh.data.ProfilePins
import com.mobilegh.data.ProfilePinWriter
import com.mobilegh.data.StarListAccount
import com.mobilegh.data.WebSessionMissing
import com.mobilegh.data.WebAccessDenied
import com.mobilegh.nav.rememberBrowseLoader
import com.mobilegh.data.Session
import com.mobilegh.i18n.tr
import com.mobilegh.i18n.trf
import com.mobilegh.nav.Loader
import com.mobilegh.nav.retain
import com.mobilegh.ui.components.GhSpinner
import com.mobilegh.ui.components.CompactSearchField
import com.mobilegh.ui.components.GhButton
import com.mobilegh.ui.components.GitHubWebLogin
import com.mobilegh.ui.components.Loading
import com.mobilegh.ui.components.Oc
import com.mobilegh.ui.components.OcButton
import com.mobilegh.ui.components.ScrollbarLazyColumn
import com.mobilegh.ui.components.SectionActionChip
import com.mobilegh.ui.theme.Gh
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive

internal const val MY_SHOWCASE = "my-profile-showcase"
private var pinsRevision by mutableIntStateOf(0)

internal fun profilePinsChanged() {
    BrowseCache.expire(MY_SHOWCASE)
    pinsRevision++
}

/** The two screens retain different loaders even when they share a cache entry. */
@Composable
internal fun rememberEditPins(loader: Loader<ProfileShowcase>): () -> Unit {
    val account = StarListAccount.current() ?: return {}
    val login = account.login
    val choices = rememberBrowseLoader<PinCatalog>(
        "pin-choices:$login", ProfilePins.CACHE_GROUP, freshMs = 300_000L, deferred = true,
    ) { ProfilePins.load(account) }
    LaunchedEffect(account) {
        // Let the initial screen start its requests first. An explicit tap skips this delay.
        delay(350)
        if (!Api.prefetchLimited()) choices.startIfNeeded()
    }
    var editing by remember(login, Session.generation) { mutableStateOf(false) }
    val observed = retain("pins-revision:$login") { mutableIntStateOf(pinsRevision) }
    LaunchedEffect(pinsRevision) {
        if (observed.intValue != pinsRevision) {
            observed.intValue = pinsRevision
            loader.refresh()
            if (choices.started) choices.refreshIfIdle()
        }
    }
    if (editing) ProfilePinEditor(account, choices, onDismiss = { editing = false }, onRefresh = { confirmed ->
        profilePinsChanged()
        observed.intValue = pinsRevision
        if (confirmed != null) loader.accept(confirmed) else loader.refresh()
    })
    return {
        if (choices.error != null) choices.refreshIfIdle() else choices.startIfNeeded()
        editing = true
    }
}

@Composable
internal fun EditPinsButton(onClick: () -> Unit) {
    val label = tr("编辑置顶仓库")
    SectionActionChip(tr("编辑"), Modifier.semantics { contentDescription = label }, tooltip = label, onClick = onClick)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProfilePinEditor(
    account: StarListAccount,
    choices: Loader<PinCatalog>,
    onDismiss: () -> Unit,
    onRefresh: (ProfileShowcase?) -> Unit,
    save: suspend (StarListAccount, PinCatalog, Set<String>) -> Unit = ProfilePinWriter::save,
    load: suspend (StarListAccount, String?) -> PinCatalog = ProfilePins::load,
    confirm: suspend (StarListAccount) -> PinConfirmation = ProfilePins::confirm,
    requestLogin: (done: () -> Unit) -> Unit = { done ->
        GitHubWebLogin.verify(done = done)
    },
) {
    fun current() = account.generation == Session.generation && account.login.equals(Session.login, true)
    if (!current()) return
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf<PinCatalog?>(null) }
    val catalog = draft ?: choices.data
    var edited by remember { mutableStateOf<Set<String>?>(null) }
    val selection = edited ?: catalog?.checked.orEmpty()
    var query by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var loginRequired by remember { mutableStateOf(false) }
    var verifying by remember { mutableStateOf(false) }
    var needsCheck by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    var moreFailed by remember { mutableStateOf(false) }
    fun reload() {
        edited = null
        draft = null
        failure = null
        loginRequired = false
        needsCheck = false
        moreFailed = false
        choices.refresh(fromPull = true)
    }
    fun submit(snapshot: PinCatalog, checkOnly: Boolean = false) {
        if (saving || !current() || !scope.isActive || snapshot.checked == selection) return
        saving = true
        loginRequired = false
        needsCheck = false
        failure = null
        scope.launch {
            try {
                if (!checkOnly) {
                    try {
                        save(account, snapshot, selection)
                    } catch (_: PinResponseLost) {
                        // GitHub may already have applied the write. Only issue a read.
                    }
                }
                if (!current()) return@launch
                verifying = true
                val confirmed = confirm(account)
                if (!current()) return@launch
                when (confirmed.checked) {
                    selection -> {
                        choices.accept(snapshot.confirmed(selection))
                        onRefresh(confirmed.showcase)
                        onDismiss()
                    }
                    snapshot.checked -> needsCheck = true
                    else -> throw PinsChanged()
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: WebSessionMissing) {
                if (current()) loginRequired = true
            } catch (e: WebAccessDenied) {
                if (current()) failure = e.message
            } catch (_: PinsChanged) {
                if (!current()) return@launch
                failure = tr("置顶已在其他地方修改，请重新加载后再编辑。")
                onRefresh(null)
            } catch (_: Exception) {
                if (!current()) return@launch
                needsCheck = verifying
                if (!verifying) failure = tr("暂时无法确认置顶是否已保存，请重新加载核对。")
            } finally {
                saving = false
                verifying = false
            }
        }
    }
    val busy by rememberUpdatedState(saving)
    val state = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { !busy || it != SheetValue.Hidden },
    )
    if (GitHubWebLogin.url != null) return
    val colors = Gh.c
    ModalBottomSheet(
        onDismissRequest = { if (!saving) onDismiss() },
        sheetState = state,
        containerColor = colors.canvas,
        tonalElevation = 0.dp,
        dragHandle = { BottomSheetDefaults.DragHandle(color = colors.borderMuted) },
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("编辑置顶仓库"), Modifier.weight(1f), color = colors.fg, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                if (catalog != null && failure == null && !needsCheck) {
                    if (choices.silentRefreshing || choices.refreshing) {
                        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                            GhSpinner(Modifier.size(18.dp), strokeWidth = 2.dp, color = colors.accent)
                        }
                    } else {
                        OcButton(R.drawable.oc_sync, {
                            draft = null
                            edited = null
                            moreFailed = false
                            choices.refreshIfIdle()
                        }, enabled = !saving && selection == catalog.checked, description = tr("刷新可置顶仓库"))
                    }
                }
                OcButton(R.drawable.oc_x, onDismiss, enabled = !saving, description = tr("关闭"))
            }
            when {
                needsCheck && catalog != null -> {
                    Text(tr("暂时无法确认置顶是否已保存，请重新加载核对。"), Modifier.padding(vertical = 12.dp), color = colors.fgMuted)
                    GhButton(tr("重新检查"), Modifier.fillMaxWidth(), primary = true) { submit(catalog, checkOnly = true) }
                    GhButton(tr("重新加载"), Modifier.fillMaxWidth(), onClick = ::reload)
                }
                failure != null || (catalog == null && choices.error != null) -> {
                    Text(failure ?: tr("无法读取 GitHub 主页置顶，请重试。"), Modifier.padding(vertical = 12.dp), color = colors.fgMuted)
                    GhButton(tr("重新加载"), Modifier.fillMaxWidth(), primary = true, onClick = ::reload)
                }
                catalog == null || (choices.refreshing && draft == null) -> {
                    Loading(Modifier.fillMaxWidth().height(88.dp))
                    Text(tr("正在读取 GitHub 主页置顶…"), Modifier.align(Alignment.CenterHorizontally), color = colors.fgMuted)
                }
                else -> {
                    Text(trf("GitHub 公开主页 · 已选 {0}/{1}，仓库和 Gist 共用名额", selection.size, catalog.limit),
                        color = colors.fgMuted, fontSize = 13.sp)
                    if (choices.silentErrorMessage != null && !choices.silentRefreshing) {
                        Text(tr("刷新失败，正在显示缓存的仓库。"), color = colors.attention, fontSize = 13.sp)
                    }
                    CompactSearchField(query, { query = it }, tr("搜索仓库或 Gist"), Modifier.padding(vertical = 10.dp))
                    val visible = remember(catalog, query) {
                        catalog.items.filter { it.label.contains(query.trim(), ignoreCase = true) }
                            .sortedByDescending { it.key in catalog.checked }
                    }
                    ScrollbarLazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp).weight(1f, fill = false)) {
                        if (visible.isEmpty() && catalog.next == null) item {
                            Text(tr("没有匹配的项目"), Modifier.padding(vertical = 20.dp), color = colors.fgMuted)
                        }
                        items(visible, key = { it.key }) { pin ->
                            val selected = pin.key in selection
                            val enabled = !saving && (selected || selection.size < catalog.limit)
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                    .toggleable(selected, enabled, role = Role.Checkbox) { checked ->
                                        draft = catalog
                                        edited = if (checked) selection + pin.key else selection - pin.key
                                        if (edited == catalog.checked) loginRequired = false
                                    },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Oc(if (pin.gist) R.drawable.oc_code_square else R.drawable.oc_repo, colors.fgMuted, 16.dp)
                                Text(pin.label, Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 6.dp),
                                    maxLines = 2, overflow = TextOverflow.Ellipsis, color = if (enabled) colors.fg else colors.fgMuted)
                                Checkbox(selected, onCheckedChange = null, enabled = enabled, modifier = Modifier.padding(10.dp))
                            }
                        }
                        catalog.next?.let { cursor ->
                            item(key = "more:$cursor") {
                                if (moreFailed) {
                                    GhButton(tr("重试"), Modifier.fillMaxWidth()) { moreFailed = false }
                                } else {
                                    Loading(Modifier.fillMaxWidth().height(46.dp))
                                    LaunchedEffect(catalog, saving, choices.silentRefreshing) {
                                        if (saving || choices.silentRefreshing) return@LaunchedEffect
                                        try {
                                            val next = catalog.append(load(account, cursor))
                                            if (current() && !choices.silentRefreshing) {
                                                if (draft === catalog) draft = next
                                                if (choices.data === catalog) choices.accept(next)
                                            }
                                        } catch (cancel: CancellationException) {
                                            throw cancel
                                        } catch (_: PinsChanged) {
                                            failure = tr("置顶已在其他地方修改，请重新加载后再编辑。")
                                        } catch (_: Exception) {
                                            moreFailed = true
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (loginRequired) {
                        Text(trf("请用 @{0} 登录 GitHub。登录成功后会把当前选择保存到公开主页。", account.login),
                            Modifier.padding(top = 8.dp), color = colors.fgMuted, fontSize = 13.sp)
                        GhButton(tr("登录并保存"), Modifier.fillMaxWidth(), primary = true) {
                            requestLogin {
                                if (loginRequired && current() && edited == selection) submit(catalog)
                            }
                        }
                    } else {
                        val action = when {
                            verifying -> tr("正在核对置顶…")
                            saving -> tr("保存中…")
                            else -> tr("保存")
                        }
                        GhButton(action, Modifier.fillMaxWidth(), primary = true,
                            enabled = !saving && selection != catalog.checked) { submit(catalog) }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
internal fun PopularReposHint() {
    Text(tr("尚未置顶，以下是 GitHub 显示的热门仓库。"),
        Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp), color = Gh.c.fgMuted, fontSize = 13.sp)
}
