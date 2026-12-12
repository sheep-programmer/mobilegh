package com.mobilegh.ui.screens

import android.content.Context
import android.net.ConnectivityManager
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import com.mobilegh.data.Api
import com.mobilegh.data.BrowseCache
import com.mobilegh.data.Repo
import com.mobilegh.data.RepoWrite
import com.mobilegh.data.Session
import com.mobilegh.data.repoGroup
import com.mobilegh.ui.components.HtmlParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

internal object RepoPrefetch {
    private val readers = Semaphore(2)
    private val recent = ArrayDeque<Long>()
    private var account = Session.generation
    private var endpoint = Api.BASE

    fun allowNetwork(context: Context, directory: Boolean): Boolean {
        if (Session.token == null || Api.prefetchLimited()) return false
        if (account != Session.generation || endpoint != Api.BASE) {
            recent.clear()
            account = Session.generation
            endpoint = Api.BASE
        }
        val now = SystemClock.elapsedRealtime()
        while (recent.isNotEmpty() && now - recent.first() >= 60_000) recent.removeFirst()
        val limit = if (directory) 8 else 6
        if (recent.size >= limit) return false
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return false
        if (connectivity.activeNetwork == null || connectivity.isActiveNetworkMetered) return false
        recent.addLast(now)
        return true
    }

    @Composable
    fun Readme(owner: String, name: String, branch: String? = null) {
        val context = LocalContext.current
        val account = Session.generation
        val base = Api.BASE
        LaunchedEffect(owner, name, branch, account, base) {
            if (owner.isBlank() || name.isBlank()) return@LaunchedEffect
            delay(350)
            readers.withPermit {
                if (account != Session.generation || base != Api.BASE) return@withPermit
                val slot = readmeSlot(owner, name, null) ?: return@withPermit
                val cached = slot.peek() ?: slot.takeIf { it.mayHaveSnapshot() }?.read()
                if (!slot.current()) return@withPermit
                val html = if (cached != null) cached.data?.html else {
                    if (!allowNetwork(context, directory = false)) return@withPermit
                    try {
                        defaultReadmeHtml(owner, name)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    }
                }
                if (html == null || !slot.current()) return@withPermit
                val repo = BrowseCache.slot<Repo>(repoGroup(owner, name, RepoWrite.REPOS), "repo")
                val metadata = repo?.peek() ?: repo?.takeIf { it.mayHaveSnapshot() }?.read()
                val ref = metadata?.data?.defaultBranch ?: branch ?: "HEAD"
                withContext(Dispatchers.Default) {
                    if (slot.current()) HtmlParser.parseCached(html, readmeBaseUrl(owner, name, ref, html))
                }
            }
        }
    }
}
