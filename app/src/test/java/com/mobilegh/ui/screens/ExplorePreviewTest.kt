package com.mobilegh.ui.screens

import com.mobilegh.data.Repo
import com.mobilegh.data.User
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ExplorePreviewTest {
    private val repo = Repo(id = 2, name = "demo", owner = User(login = "octo"), defaultBranch = "trunk")

    @Test fun previewsFitTheirGridColumn() {
        assertEquals(163, exploreCoverWidthDp(360))
        assertEquals(189, exploreCoverWidthDp(411))
        assertEquals(186, exploreCoverWidthDp(600))
        assertEquals(192, exploreCoverWidthDp(280))
        assertEquals(192, exploreCoverWidthDp(1400))
    }

    @Test fun nextRowFollowsDirectionAndDoesNotWrapOrUseASupersededAnchor() {
        val repos = (1L..9L).map { repo.copy(id = it) }
        val visible = listOf(3L, 4L, 5L, 6L)
        assertEquals(listOf(7L, 8L), nearbyExploreRepos(repos, visible, false, 2).map { it.id })
        assertEquals(listOf(2L, 1L), nearbyExploreRepos(repos, visible, true, 3).map { it.id })
        assertTrue(nearbyExploreRepos(repos, listOf(9L), false, 2).isEmpty())
        assertTrue(nearbyExploreRepos(repos, listOf(77L), true, 2).isEmpty())
        assertTrue(nearbyExploreRepos(repos, emptyList(), false, 2).isEmpty())
    }

    @Test fun coverPrefersDemosAndKeepsTheReadmeSummary() {
        val html = """
            <div id="readme" data-path="docs/README.md">
              <h1>Demo</h1><img src="logo.png"><img width="24" src="preview.png">
              <img src="other.png"><p>Browse projects.</p><img src="shots/main view.png" alt="Screenshot">
              <script>hidden()</script>
            </div>"""
        val preview = explorePreview(repo, html)
        assertEquals("https://raw.githubusercontent.com/octo/demo/trunk/docs/shots/main%20view.png", preview.cover)
        assertEquals("Demo\nBrowse projects.", preview.text)
    }

    @Test fun stillScreenshotWinsATieButAnOnlyDemoGifIsKept() {
        val demo = """<img src="demo.GIF?raw=true">"""
        val screenshot = """<img src="preview.webp">"""
        assertEquals("https://raw.githubusercontent.com/octo/demo/trunk/preview.webp", explorePreview(repo, demo + screenshot).cover)
        assertEquals("https://raw.githubusercontent.com/octo/demo/trunk/demo.GIF?raw=true", explorePreview(repo, demo).cover)
    }

    @Test fun handlesGitHubAttachmentsAndFullRepositoryPaths() {
        val link = "https://github.com/user-attachments/assets/abcd"
        assertEquals(link, explorePreview(repo, """<img src="$link">""").cover)
        assertEquals(
            "https://raw.githubusercontent.com/octo/demo/trunk/docs/screen.jpg",
            explorePreview(repo, """<img src="/docs/screen.jpg">""").cover,
        )
        assertEquals(
            "https://raw.githubusercontent.com/octo/demo/dev/cover.png?raw=true",
            explorePreview(repo, """<img src="https://github.com/octo/demo/blob/dev/cover.png?raw=true">""").cover,
        )
    }

    @Test fun smallImagesBadgesAndThirdPartyHostsUseLocalArtwork() {
        val wrapped = "https://somewhere.example/preview.png".toByteArray().joinToString("") { "%02x".format(it) }
        val html = """
            <img src="logo.png"><img src="badge.svg"><img src="badge.png"><img src="icon.webp">
            <img src="a.png" height="18"><img src="b.jpg" width="48">
            <img src="https://outside.invalid/preview.jpg"><img src="http://127.0.0.1/test">
            <img src="https://raw.githubusercontent.com.example/a.png">
            <img src="https://camo.githubusercontent.com/hash/$wrapped">
            <img src="data:image/png,abc">"""
        assertNull(explorePreview(repo, html).cover)
        assertNull(explorePreview(repo.copy(isPrivate = true), """<img src="preview.png">""").cover)
    }

    @Test fun channelsUseIndependentCachesAndConsistentPublicQueries() {
        val day = LocalDate.of(2026, 12, 21)
        assertEquals("is:public created:>2026-11-06 stars:>30", ExploreChannel.Recommended.query(day))
        assertEquals("explore-recommendations.json", ExploreChannel.Recommended.cacheFile)
        assertTrue(ExploreChannel.Android.query(day).contains("topic:android"))
        assertFalse(ExploreChannel.Recommended.query(day).contains("topic:"))
        val channels = ExploreChannel.entries
        assertEquals(channels.size, channels.distinctBy { it.cacheFile }.size)
        assertEquals(channels.size, channels.distinctBy { it.query(day) }.size)
        assertTrue(channels.all { "is:public" in it.query(day) })
    }
}
