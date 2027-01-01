package com.mobilegh.ui.screens

import com.mobilegh.data.Repo
import com.mobilegh.data.User
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ExplorePreviewTest {
    private val repo = Repo(id = 2, name = "demo", owner = User(login = "octo"), defaultBranch = "trunk")

    @Test fun coverUsesAnExplicitSmallVariantAndKeepsTheFullResolutionTarget() {
        val preview = explorePreview(repo, """<picture>
            <source srcset="https://other.test/icon.jpg 448w, /tmp/x.png 96w, shots/medium.webp 480w, shots/big.png 1200w">
            <img alt="Screen shot" src="shots/full.png"></picture>""")
        val base = "https://raw.githubusercontent.com/octo/demo/trunk/shots/"
        assertEquals(base + "medium.webp", preview.cover)
        assertEquals(base + "full.png", preview.originalCover)
        val external = explorePreview(repo, """<img src="shots/full.png" srcset="https://other.test/p.jpg 448w">""")
        assertEquals(base + "full.png", external.cover)
        assertNull(external.originalCover)
    }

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

    @Test fun pixelMovementKeepsTheSameKeysUntilTheVisibleCardsChange() {
        val viewport = ExploreVisibleIds()
        fun keys(vararg rows: Any) = viewport.update(rows.asList()) { it }
        val first = keys("header", 7L, 9L, 12L)
        assertEquals(listOf(7L, 9L, 12L), first)
        assertTrue(first === keys(7L, 9L, 12L, "footer"))
        assertEquals(listOf(7L, 10L, 12L), keys(7L, 10L, 12L))
        assertEquals(listOf(7L), keys(7L, "footer"))
        assertTrue(keys("header").isEmpty())
        assertEquals(listOf(7L, 9L, 12L), first)
    }

    @Test fun prefetchUsesTheGridPositionAndRecoversWhenThePageChanges() {
        var lookups = 0
        val repos = object : AbstractList<Repo>() {
            override val size = 10_000
            override fun get(index: Int): Repo {
                lookups++
                return repo.copy(id = index.toLong())
            }
        }
        val visible = listOf(9900L, 9901L, 9903L)
        val next = nearbyExploreRepos(repos, visible, false, 4, anchorIndex = 9903)
        assertEquals(listOf(9904L, 9905L, 9906L, 9907L), next.map { it.id })
        assertEquals(5, lookups)
        val changed = listOf(7L, 4L, 1L, 2L, 6L).map { repo.copy(id = it) }
        assertEquals(listOf(2L, 6L), nearbyExploreRepos(changed, listOf(1L), false, 2, 0).map { it.id })
        assertEquals(listOf(4L, 7L), nearbyExploreRepos(changed, listOf(1L), true, 2, 99).map { it.id })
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

    @Test fun onlyUnseenTilesCountAgainstTheLookaheadBudget() {
        val budget = ExploreLookahead()
        for (row in 0L..19L) {
            assertTrue(budget.reserve(row, 0L))
            budget.visible(listOf(row))
        }
        for (id in 20L..25L) assertTrue(budget.reserve(id, 5L))
        assertTrue(budget.reserve(20L, 10L))
        assertFalse(budget.reserve(26L, 60_004L))
        assertTrue(budget.reserve(26L, 60_005L))
    }

    @Test fun continuousScrollBatchesNewCardsWithoutHoldingUpTheNextRow() {
        val window = (1L..4L).map { repo.copy(id = it) }
        assertEquals(window, nextExploreReads(window, emptySet(), 2))
        assertTrue(nextExploreReads(window, window.take(3).toSet(), 2).isEmpty())
        assertEquals(window.drop(2), nextExploreReads(window, window.take(2).toSet(), 2))
        assertEquals(window.take(1), nextExploreReads(window, window.drop(1).toSet(), 2))
        assertEquals(window.takeLast(1), nextExploreReads(window, window.take(3).toSet(), 0))
    }

    @Test fun markdownUsesTheScreenshotAndKeepsAValidatedCustomCover() {
        val public = repo.copy(nodeId = "repo-2", visibility = "public")
        val custom = "https://repository-images.githubusercontent.com/2/abcd-1234"
        fun parse(image: String, markdown: String = "![demo](shots/screen.png)", truncated: Boolean = false) =
            Json.parseToJsonElement("""
                {"id":"repo-2","nameWithOwner":"octo/demo","isPrivate":false,
                 "usesCustomOpenGraphImage":true,"openGraphImageUrl":"$image",
                 "readme":{"text":"# Example\n\n![icon](icon.png)\n\n$markdown","isTruncated":$truncated}}
            """).jsonObject
        val node = parse(custom)
        val result = checkNotNull(exploreNodePreview(public, node))
        assertEquals("https://raw.githubusercontent.com/octo/demo/trunk/shots/screen.png", result.cover)
        assertEquals(custom, result.alternate)
        assertEquals("Example", result.text)
        assertEquals(custom, exploreNodePreview(public, parse(custom, "![demo](clip.gif)"))?.cover)
        assertNull(exploreNodePreview(public, parse(custom.replace("/2/", "/22/")))?.alternate)
        assertNull(exploreNodePreview(public, parse("https://external.invalid/cover", "No photo"))?.cover)
        assertNull(exploreNodePreview(public.copy(isPrivate = true), node))
        assertNull(exploreNodePreview(public.copy(name = "other"), node))
        assertNull(exploreNodePreview(public.copy(nodeId = "wrong"), node))
        assertNull(exploreNodePreview(public, parse(custom, truncated = true)))
        assertEquals(custom, customExploreCover(public, parse(custom, truncated = true)))
        assertNull(customExploreCover(public.copy(nodeId = null), node))
        assertNull(customExploreCover(public.copy(visibility = "internal"), node))
        assertNull(customExploreCover(public, parse("$custom/../another")))
        assertNull(customExploreCover(public, parse("https://external.invalid/cover")))
    }

    private fun longPreview(markdown: String): ExplorePreview {
        val node = Json.parseToJsonElement("""
            {"id":"repo-2","nameWithOwner":"octo/demo","isPrivate":false,
             "readme":{"text":${JsonPrimitive(markdown)},"isTruncated":false}}
        """).jsonObject
        return checkNotNull(exploreNodePreview(repo.copy(nodeId = "repo-2", visibility = "public"), node))
    }

    @Test fun longReadmeRetainsLateImagesAndReferenceDefinitions() {
        val prose = "A paragraph about this project.\n\n".repeat(400)
        val markdown = "![reference][screen]\n\n$prose\n[screen]: images/first.png\n\n" +
            prose + "<IMG alt='Screenshot' src='images/last.png'>\n\n" +
            "~~~md\n![demo](sample.png)\n~~~\n\n" + prose
        val preview = longPreview(markdown)
        assertEquals("https://raw.githubusercontent.com/octo/demo/trunk/images/last.png", preview.cover)
        assertEquals("https://raw.githubusercontent.com/octo/demo/trunk/images/first.png", preview.alternate)
        assertEquals(longPreview(prose).text, preview.text)
    }

    @Test fun longReadmeWithAnEmptyOpeningStillFindsTheSummary() {
        val markdown = "<!--" + "a".repeat(7200) + "-->\n\n" + "<!--" + "b".repeat(3400) + "-->\n\n# Introduction"
        assertEquals("Introduction", longPreview(markdown).text)
    }

    @Test fun backupsAreDistinctAndFollowTheSameImageRules() {
        val html = """<img src="shot.png"><img src="shot.png"><img src="demo.svg" height="10">
            <img src="https://outside.invalid/demo.jpg"><img src="alt.jpg">"""
        val preview = explorePreview(repo, html)
        assertEquals("https://raw.githubusercontent.com/octo/demo/trunk/shot.png", preview.cover)
        assertEquals("https://raw.githubusercontent.com/octo/demo/trunk/alt.jpg", preview.alternate)
    }

    @Test fun largeProjectIllustrationsAreNotTreatedAsSponsorsOrBadges() {
        val html = """<img src="assets/sponsors/ad-banner.png" width="900">
            <img src="badge.svg" width="640" alt="demo">
            <img src="small.svg"><img src="docs/hero-dark.svg" width="900">"""
        val preview = explorePreview(repo, html)
        assertEquals("https://raw.githubusercontent.com/octo/demo/trunk/docs/hero-dark.svg", preview.cover)
        assertNull(preview.alternate)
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
        assertEquals("is:public created:2026-09-23..2026-11-06 stars:>30", ExploreChannel.Recommended.query(day, 1))
        assertTrue(ExploreChannel.Android.query(day, 1).contains("pushed:2026-06-25..2026-09-22"))
        assertEquals("explore-recommendations.json", ExploreChannel.Recommended.cacheFile)
        assertTrue(ExploreChannel.Android.query(day).contains("topic:android"))
        assertFalse(ExploreChannel.Recommended.query(day).contains("topic:"))
        val channels = ExploreChannel.entries
        assertEquals(channels.size, channels.distinctBy { it.cacheFile }.size)
        assertEquals(channels.size, channels.distinctBy { it.query(day) }.size)
        assertTrue(channels.all { "is:public" in it.query(day) })
    }
}
