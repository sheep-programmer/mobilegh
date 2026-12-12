package com.mobilegh.data

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.Serializable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import com.mobilegh.i18n.tr
import com.mobilegh.nav.Tab

internal enum class AccentStyle(val label: String) {
    Default("默认蓝"), Slate("雾蓝"), Teal("松石绿"), Violet("灰紫"), Rose("豆沙粉"),
}

internal val startupTabs = listOf(Tab.Home, Tab.Repos, Tab.Star, Tab.Explore, Tab.Notifications)

@Serializable
data class Account(val login: String, val avatarUrl: String = "", val tk: String = "", val refreshTk: String = "", val expiresAt: Long = 0, val clientId: String = "", val scopes: String = "")

data class OAuthCredentials(val token: String, val refreshToken: String, val expiresAt: Long, val clientId: String, val previousToken: String? = null)

/** 登录态与偏好设置。Token 使用 Android Keystore(AES-GCM) 加密后存储。 */
object Session {
    private lateinit var prefs: SharedPreferences
    private lateinit var appContext: Context

    @Volatile
    var token: String? = null
        private set

    @Volatile
    var oauth: OAuthCredentials? = null
        private set

    var login by mutableStateOf<String?>(null)
    var avatar by mutableStateOf<String?>(null)

    /** 当前 Token 被 GitHub 判定失效（401），界面据此弹窗提示重新授权 */
    var authExpired by mutableStateOf(false)

    /** 当前账号已获授权的 OAuth 权限；null = 未知（旧会话或细粒度 PAT，不报缺失） */
    var grantedScopes by mutableStateOf<Set<String>?>(null)
        private set

    /** 应用所需但当前授权缺少的权限；未知时视为不缺失 */
    val missingScopes: List<String> get() = DeviceAuth.missingScopes(grantedScopes, oauth?.clientId ?: accounts.firstOrNull { it.login == login }?.clientId)

    /** 缺失权限提示是否应弹出：同一账号同一缺失组合只提示一次（跨重启记住） */
    private var dismissedScopeNotice by mutableStateOf<String?>(null)

    val scopeNoticeVisible: Boolean
        get() = missingScopes.isNotEmpty() && dismissedScopeNotice != missingScopes.joinToString(",")

    fun dismissScopeNotice() {
        val key = missingScopes.joinToString(",")
        dismissedScopeNotice = key
        login?.let { prefs.edit().putString("scope_notice_dismissed_${it.lowercase()}", key).apply() }
    }

    /** 记录本次登录实际获得的权限（来自 X-OAuth-Scopes 响应头或授权兑换响应） */
    fun applyScopes(scopes: Set<String>?) {
        grantedScopes = scopes
        if (scopes == null) return
        val cur = accounts.firstOrNull { it.login == login } ?: return
        val joined = scopes.sorted().joinToString(" ")
        if (cur.scopes != joined) {
            accounts[accounts.indexOf(cur)] = cur.copy(scopes = joined)
            saveAccounts()
        }
    }
    var profileRevision by mutableIntStateOf(0)
        private set
    fun profileChanged() { Api.clearCache(); BrowseCache.invalidate(RepoWrite.SOCIAL); profileRevision++ }
    var themeMode by mutableIntStateOf(0) // 0 跟随系统 1 浅色 2 深色

    /** 代码对比：true 为左右分栏（左旧右新），false 为单栏统一视图 */
    var diffSplit by mutableStateOf(true)
        private set
    var codeWrap by mutableStateOf(true)
    var codeLineNumbers by mutableStateOf(true)

    /** 列表右下角的「回到顶部」按钮；默认关闭，在外观设置里打开 */
    var scrollToTopButton by mutableStateOf(false)
        private set
    var floatingNavigation by mutableStateOf(false)
        private set
    var translateDocuments by mutableStateOf(false)
        private set
    private var translationRevision = 0
    private var restoringTranslation = false
    internal var startupTab by mutableStateOf(Tab.Home)
        private set
    internal var accentStyle by mutableStateOf(AccentStyle.Default)
        private set
    internal var forkSort by mutableStateOf(ForkSort.Newest)
        private set
    var rateRemaining by mutableStateOf<String?>(null)
    val accounts = mutableStateListOf<Account>()

    /** 每次切换账号自增，用于重置界面状态 */
    var generation by mutableIntStateOf(0)

    /** 每次网页 Cookie 在切换或登录后更新自增，用于刷新网页会话徽章 */
    var webSessionRevision by mutableIntStateOf(0)
        private set

    private fun webCookieKey(userLogin: String) = "web_cookie_${userLogin.lowercase()}"

    private fun runOnMain(block: () -> Unit) {
        val looper = runCatching { android.os.Looper.getMainLooper() }.getOrNull()
        if (looper == null || android.os.Looper.myLooper() == looper) {
            runCatching(block)
        } else {
            android.os.Handler(looper).post { runCatching(block) }
        }
    }

    /** 将当前 WebView CookieManager 里的 github.com 会话加密保存给对应账号。 */
    fun snapshotWebCookies(expectedLogin: String? = login) {
        if (!::prefs.isInitialized) return
        val cm = runCatching { android.webkit.CookieManager.getInstance() }.getOrNull() ?: return
        val cookie = runCatching { cm.getCookie("https://github.com") }.getOrNull() ?: return
        if (!WebCookieVault.hasValidUserSession(cookie)) return
        val dotcom = WebCookieVault.extractOwner(cookie)
        val owner = accounts.firstOrNull { it.login.equals(dotcom, true) }?.login
            ?: expectedLogin?.takeIf { dotcom == null || dotcom.equals(it, true) }
            ?: return
        runCatching { Crypto.encrypt(cookie) }.getOrNull()?.let { enc ->
            prefs.edit().putString(webCookieKey(owner), enc).apply()
        }
    }

    /** 判断指定账号是否已在本机持有有效的 GitHub 网页会话。 */
    fun hasSavedWebSession(targetLogin: String?): Boolean {
        if (targetLogin.isNullOrBlank()) return false
        if (targetLogin.equals(login, true)) {
            val live = runCatching { android.webkit.CookieManager.getInstance().getCookie("https://github.com") }.getOrNull()
            return WebCookieVault.belongsTo(live, targetLogin)
        }
        if (!::prefs.isInitialized) return false
        val enc = prefs.getString(webCookieKey(targetLogin), null) ?: return false
        val saved = runCatching { Crypto.decrypt(enc) }.getOrNull() ?: return false
        return WebCookieVault.belongsTo(saved, targetLogin)
    }

    /** 将 CookieManager 切换为 [targetLogin] 专属的已保存 Cookie（先清空避免串用）。 */
    private fun applyWebCookiesFor(targetLogin: String?) {
        val decrypted = if (!targetLogin.isNullOrBlank() && ::prefs.isInitialized) {
            prefs.getString(webCookieKey(targetLogin), null)
                ?.let { runCatching { Crypto.decrypt(it) }.getOrNull() }
                ?.takeIf { WebCookieVault.belongsTo(it, targetLogin) }
        } else null
        runOnMain {
            val cm = runCatching { android.webkit.CookieManager.getInstance() }.getOrNull() ?: return@runOnMain
            cm.removeAllCookies {
                if (!decrypted.isNullOrBlank()) {
                    WebCookieVault.toSetCookieDirectives(decrypted).forEach { d ->
                        cm.setCookie("https://github.com", d)
                    }
                }
                cm.flush()
                webSessionRevision++
            }
        }
    }

    /** 新增其他账号登录前，暂存当前账号 Cookie 并清空 WebView，防止自动用旧账号授权。 */
    fun prepareWebCookiesForNewLogin() {
        snapshotWebCookies(login)
        runOnMain {
            val cm = runCatching { android.webkit.CookieManager.getInstance() }.getOrNull() ?: return@runOnMain
            cm.removeAllCookies {
                cm.flush()
                webSessionRevision++
            }
        }
    }

    /** 若取消添加新账号，还原当前激活账号原本保存的网页会话 Cookie。 */
    fun restoreActiveWebCookies() {
        applyWebCookiesFor(login)
    }

    fun init(ctx: Context) {
        appContext = ctx.applicationContext
        prefs = ctx.getSharedPreferences("session", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("native_browser_migration", false)) {
            prefs.edit().putBoolean("native_browser_migration", true).apply()
        }
        themeMode = prefs.getInt("theme", 0)
        codeWrap = prefs.getBoolean("wrap", true)
        codeLineNumbers = prefs.getBoolean("code_line_numbers", true)
        scrollToTopButton = prefs.getBoolean("scroll_to_top", false)
        floatingNavigation = prefs.getBoolean("floating_navigation", false)
        translateDocuments = false
        startupTab = startupTabs.firstOrNull { it.name == prefs.getString("startup_tab", null) } ?: Tab.Home
        accentStyle = AccentStyle.entries.firstOrNull { it.name == prefs.getString("accent_style", null) } ?: AccentStyle.Default
        forkSort = ForkSort.entries.firstOrNull { it.name == prefs.getString("fork_sort", null) } ?: ForkSort.Newest
        diffSplit = prefs.getBoolean("diff_split", true)
        accounts.clear()
        prefs.getString("accounts", null)?.let {
            runCatching { accounts.addAll(Api.plain.decodeFromString(ListSerializer(Account.serializer()), it)) }
        }
        val cur = prefs.getString("current", null)
        accounts.firstOrNull { it.login == cur }?.let { activate(it) }
        login?.let { curLogin ->
            if (!prefs.contains(webCookieKey(curLogin))) {
                val live = runCatching { android.webkit.CookieManager.getInstance().getCookie("https://github.com") }.getOrNull()
                if (WebCookieVault.belongsTo(live, curLogin)) {
                    snapshotWebCookies(curLogin)
                } else if (WebCookieVault.hasValidUserSession(live)) {
                    snapshotWebCookies(null)
                    applyWebCookiesFor(curLogin)
                }
            }
        }
    }

    private fun activate(a: Account) {
        val t = runCatching { Crypto.decrypt(a.tk) }.getOrNull() ?: return
        token = t
        oauth = a.refreshTk.takeIf { it.isNotBlank() }?.let { encrypted ->
            runCatching { OAuthCredentials(t, Crypto.decrypt(encrypted), a.expiresAt, a.clientId) }.getOrNull()
        }
        login = a.login
        avatar = a.avatarUrl
        authExpired = false
        grantedScopes = a.scopes.takeIf { it.isNotBlank() }?.split(" ")?.toSet()
        dismissedScopeNotice = prefs.getString("scope_notice_dismissed_${a.login.lowercase()}", null)
    }

    fun signIn(token: String, user: User, refreshToken: String? = null, expiresIn: Long? = null, clientId: String = "", scopes: Set<String>? = null) {
        val prevLogin = login
        if (prevLogin != null && !prevLogin.equals(user.login, true)) {
            snapshotWebCookies(prevLogin)
        }
        val acc = Account(user.login, user.avatarUrl, Crypto.encrypt(token),
            refreshToken?.takeIf { it.isNotBlank() }?.let(Crypto::encrypt).orEmpty(),
            expiresIn?.let { System.currentTimeMillis() + it.coerceAtMost(31_536_000) * 1000 } ?: 0, clientId,
            scopes?.sorted()?.joinToString(" ").orEmpty())
        accounts.removeAll { it.login.equals(user.login, true) }
        accounts.add(0, acc)
        saveAccounts()
        prefs.edit().putString("current", acc.login).apply()
        Api.clearCache()
        BrowseCache.clear()
        activate(acc)
        val live = runCatching { android.webkit.CookieManager.getInstance().getCookie("https://github.com") }.getOrNull()
        val liveOwner = WebCookieVault.extractOwner(live)
        if (WebCookieVault.hasValidUserSession(live) && (liveOwner == null || liveOwner.equals(acc.login, true))) {
            snapshotWebCookies(acc.login)
        } else {
            applyWebCookiesFor(acc.login)
        }
        generation++
        com.mobilegh.service.NotificationPollingWorker.sync(appContext)
    }

    fun switchTo(login: String) {
        val a = accounts.firstOrNull { it.login == login } ?: return
        val prev = this.login
        if (prev != null && !prev.equals(a.login, true)) {
            snapshotWebCookies(prev)
        }
        prefs.edit().putString("current", a.login).apply()
        Api.clearCache()
        activate(a)
        applyWebCookiesFor(a.login)
        generation++
    }

    /** 移除指定已保存账号；若为当前账号则自动切到下一个（无其他账号时退出登录） */
    fun removeAccount(targetLogin: String) {
        if (targetLogin.equals(login, true)) {
            signOut()
            return
        }
        accounts.removeAll { it.login.equals(targetLogin, true) }
        BrowseCache.clear()
        saveAccounts()
        if (::prefs.isInitialized) prefs.edit().remove(webCookieKey(targetLogin)).apply()
    }

    fun signOut() {
        val cur = login
        accounts.removeAll { it.login == cur }
        saveAccounts()
        if (cur != null && ::prefs.isInitialized) prefs.edit().remove(webCookieKey(cur)).apply()
        token = null
        oauth = null
        login = null
        avatar = null
        Api.clearCache()
        BrowseCache.clear()
        File(Api.cacheDir, "star-lists").deleteRecursively()
        File(Api.cacheDir, "repo-feeds").deleteRecursively()
        val next = accounts.firstOrNull()
        prefs.edit().putString("current", next?.login).apply()
        next?.let { activate(it) }
        applyWebCookiesFor(next?.login)
        generation++
        // 先使在途请求失效，再取消或按下一账号重建周期任务。
        com.mobilegh.service.NotificationPollingWorker.sync(appContext)
    }

    /** Called on the main dispatcher; refreshing credentials must not reset the navigation stack. */
    fun renewOAuth(expectedToken: String, result: DevicePoll.Authorized): String? {
        val old = oauth ?: return null
        if (token != expectedToken || old.token != expectedToken) return null
        val current = accounts.firstOrNull { it.login == login } ?: return null
        val next = current.copy(tk = Crypto.encrypt(result.token),
            refreshTk = Crypto.encrypt(result.refreshToken ?: old.refreshToken),
            expiresAt = result.expiresIn?.let { System.currentTimeMillis() + it.coerceAtMost(31_536_000) * 1000 } ?: 0)
        accounts[accounts.indexOf(current)] = next
        saveAccounts()
        activate(next)
        oauth = oauth?.copy(previousToken = expectedToken)
        return token
    }

    /** 是否为该账号存了 TOTP 密钥（用于设置界面显示状态） */
    fun hasTotp(login: String?): Boolean = login != null && prefs.contains(totpKey(login))

    /** 取出该账号的 TOTP 密钥明文（仅在本机算码时用） */
    fun totpSecret(login: String?): String? {
        login ?: return null
        val enc = prefs.getString(totpKey(login), null) ?: return null
        return runCatching { Crypto.decrypt(enc) }.getOrNull()
    }

    /** 存 / 删该账号的 TOTP 密钥；密钥同样经 Keystore 加密 */
    fun setTotpSecret(login: String, secret: String?) {
        require(login.matches(Regex("[A-Za-z0-9][A-Za-z0-9-]{0,38}"))) { tr("GitHub 用户名格式无效") }
        require(secret.isNullOrBlank() || Totp.isValid(secret)) { tr("验证器密钥无效") }
        val e = prefs.edit()
        if (secret.isNullOrBlank()) e.remove(totpKey(login)) else e.putString(totpKey(login), Crypto.encrypt(Totp.normalize(secret)))
        e.apply()
    }

    /** 该账号当前的 6 位验证码，没存密钥时返回 null */
    fun totpCode(login: String?): String? {
        val s = totpSecret(login) ?: return null
        return runCatching { Totp.now(s) }.getOrNull()
    }

    private fun totpKey(login: String) = "totp_${login.lowercase()}"

    fun totpAccounts(): List<String> = prefs.all.keys.filter { it.startsWith("totp_") }
        .map { it.removePrefix("totp_") }.sorted()

    /** 「已查看」状态变化时自增，PR 详情页的进度据此刷新 */
    var viewedRevision by mutableIntStateOf(0)
        private set

    private fun viewedKey(owner: String, name: String, number: Int) =
        "viewed_${login?.lowercase().orEmpty()}_${owner.lowercase()}/${name.lowercase()}#$number"

    /**
     * PR 中已查看的文件：文件名 → 查看时的 blob sha。
     * 与 GitHub 网页一致，文件之后再有改动（sha 变化）就不再算已查看。
     */
    fun viewedFiles(owner: String, name: String, number: Int): Map<String, String> {
        if (login == null) return emptyMap()
        val raw = prefs.getString(viewedKey(owner, name, number), null) ?: return emptyMap()
        return runCatching { Api.plain.decodeFromString(MapSerializer(String.serializer(), String.serializer()), raw) }.getOrDefault(emptyMap())
    }

    fun setViewedFiles(owner: String, name: String, number: Int, files: Map<String, String>) {
        if (login == null) return
        if (viewedFiles(owner, name, number) == files) return
        val e = prefs.edit()
        if (files.isEmpty()) e.remove(viewedKey(owner, name, number))
        else e.putString(viewedKey(owner, name, number), Api.plain.encodeToString(MapSerializer(String.serializer(), String.serializer()), files))
        e.apply()
        viewedRevision++
    }

    internal fun reviewPosition(owner: String, name: String, number: Int): ReviewPosition? {
        if (login == null) return null
        val raw = prefs.getString("position_${viewedKey(owner, name, number)}", null) ?: return null
        return runCatching { Api.plain.decodeFromString(ReviewPosition.serializer(), raw) }.getOrNull()
    }

    internal fun setReviewPosition(owner: String, name: String, number: Int, position: ReviewPosition) {
        if (login == null) return
        prefs.edit().putString("position_${viewedKey(owner, name, number)}", Api.plain.encodeToString(ReviewPosition.serializer(), position)).apply()
    }

    fun setTheme(mode: Int) {
        themeMode = mode
        prefs.edit().putInt("theme", mode).apply()
    }

    fun chooseDiffSplit(split: Boolean) {
        diffSplit = split
        prefs.edit().putBoolean("diff_split", split).apply()
    }

    fun toggleWrap() {
        codeWrap = !codeWrap
        prefs.edit().putBoolean("wrap", codeWrap).apply()
    }

    fun toggleCodeLineNumbers() {
        codeLineNumbers = !codeLineNumbers
        prefs.edit().putBoolean("code_line_numbers", codeLineNumbers).apply()
    }

    fun chooseScrollToTopButton(on: Boolean) {
        scrollToTopButton = on
        prefs.edit().putBoolean("scroll_to_top", on).apply()
    }

    fun chooseFloatingNavigation(on: Boolean) {
        floatingNavigation = on
        prefs.edit().putBoolean("floating_navigation", on).apply()
    }

    fun disableDocumentTranslation() {
        translationRevision++
        translateDocuments = false
        prefs.edit().putBoolean("translate_documents", false).apply()
    }

    suspend fun enableDocumentTranslation() {
        val revision = ++translationRevision
        OfflineTranslation.prepare(download = true)
        currentCoroutineContext().ensureActive()
        if (revision == translationRevision) {
            prefs.edit().putBoolean("translate_documents", true).apply()
            translateDocuments = true
        }
    }

    suspend fun restoreDocumentTranslation() {
        if (restoringTranslation || !prefs.getBoolean("translate_documents", false)) return
        restoringTranslation = true
        val revision = translationRevision
        try {
            OfflineTranslation.prepare(download = false)
            currentCoroutineContext().ensureActive()
            if (revision == translationRevision) translateDocuments = true
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (revision == translationRevision) disableDocumentTranslation()
        } finally {
            restoringTranslation = false
        }
    }

    internal fun chooseStartupTab(tab: Tab) {
        if (tab !in startupTabs) return
        startupTab = tab
        prefs.edit().putString("startup_tab", tab.name).apply()
    }

    internal fun chooseAccentStyle(style: AccentStyle) {
        accentStyle = style
        prefs.edit().putString("accent_style", style.name).apply()
    }

    internal fun chooseForkSort(sort: ForkSort) {
        forkSort = sort
        prefs.edit().putString("fork_sort", sort.name).apply()
    }

    private fun saveAccounts() {
        prefs.edit().putString("accounts", Api.plain.encodeToString(ListSerializer(Account.serializer()), accounts.toList())).apply()
    }
}

internal object Crypto {
    private const val ALIAS = "mobilegh_token_key"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        kg.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return kg.generateKey()
    }

    fun encrypt(s: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        return Base64.encodeToString(c.iv + c.doFinal(s.toByteArray()), Base64.NO_WRAP)
    }

    fun decrypt(s: String): String {
        val b = Base64.decode(s, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12))
        return String(c.doFinal(b, 12, b.size - 12))
    }
}
