package com.mobilegh.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mobilegh.data.GitHubStarList
import com.mobilegh.data.Repo
import com.mobilegh.data.RepositoryListMemberships
import com.mobilegh.data.StarListAccount
import com.mobilegh.data.StarListCache
import com.mobilegh.data.UserLists
import com.mobilegh.data.browseKey
import com.mobilegh.nav.Loader
import com.mobilegh.nav.friendly
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

internal class StarPickerState {
    companion object {
        private val scope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }

        fun forRepo(account: StarListAccount, repo: Repo): StarPickerState {
            val key = browseKey("star-picker", account.login.lowercase(), repo.id, repo.owner.login.lowercase(), repo.name.lowercase())
            val slot = StarListCache.snapshot<StarPickerState>(key, account.generation)
            return slot.value ?: StarPickerState().also { slot.value = it }
        }
    }

    private var revision = -1L
    private var starRevision = -1L
    private var verifiedAt = 0L
    private var busy = false
    private var failed = emptyMap<String, Boolean>()
    private var edits by mutableStateOf(emptyMap<String, Boolean>())
    var confirmed by mutableStateOf<RepositoryListMemberships?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    val pending get() = edits.isNotEmpty()
    val applied get() = confirmed?.memberships.orEmpty()

    fun checked(id: String) = edits[id] ?: (id in applied)

    fun toggle(id: String) {
        failed = emptyMap()
        error = null
        edits = edits + (id to !checked(id))
    }

    fun retry() {
        edits = failed
        failed = emptyMap()
        error = null
        verifiedAt = 0L
    }

    private fun fresh(maxAgeMs: Long) = revision == UserLists.changes.value && starRevision == StarListCache.starRevision &&
        System.currentTimeMillis() - verifiedAt in 0..maxAgeMs

    fun accept(data: RepositoryListMemberships, listsVersion: Long, starsVersion: Long) {
        confirmed = data
        revision = listsVersion
        starRevision = starsVersion
        verifiedAt = System.currentTimeMillis()
        edits = edits.filter { (id, wanted) -> wanted != (id in data.memberships) }
        failed = failed.filter { (id, wanted) -> wanted != (id in data.memberships) }
        if (failed.isEmpty()) error = null
    }

    fun sync(
        account: StarListAccount, repo: Repo, catalog: Loader<List<GitHubStarList>>,
        mine: Boolean, notify: (String) -> Unit,
    ) {
        if (busy || !pending && fresh(120_000L)) return
        busy = true
        scope.launch {
            try {
                var justVerified: RepositoryListMemberships? = null
                if (!pending || confirmed == null) {
                    val listsVersion = UserLists.changes.value
                    val starsVersion = StarListCache.starRevision
                    justVerified = UserLists.memberships(account, repo.owner.login, repo.name)
                    accept(justVerified, listsVersion, starsVersion)
                }
                while (pending) {
                    val before = applied
                    val starsVersion = StarListCache.starRevision
                    val requested = edits
                    val result = UserLists.editPicker(account, repo, catalog.data.orEmpty(), requested, mine) {
                        justVerified?.takeIf { fresh(1_500L) }
                    }
                    justVerified = result
                    accept(result, UserLists.changes.value, starsVersion)
                    val current = starListCatalogSnapshot(account).value ?: catalog.data.orEmpty()
                    val previous = before.intersect(requested.keys)
                    val appliedEdits = result.memberships.intersect(requested.keys)
                    val updated = applyStarListCountDelta(current, previous, appliedEdits)
                    catalog.accept(updated)
                    updateStarListCatalogSnapshot(account, updated)
                    if (!pending) starListChangeMessage(previous, appliedEdits, updated)?.let(notify)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (!account.matches(StarListAccount.current())) return@launch
                val writing = pending
                if (writing) failed = edits
                edits = emptyMap()
                verifiedAt = 0L
                error = failure.friendly()
                if (writing) notify(failure.friendly())
            } finally {
                busy = false
            }
        }
    }
}
