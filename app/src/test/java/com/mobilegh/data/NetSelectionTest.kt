package com.mobilegh.data

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class NetSelectionTest {
    @Test fun readmeSkipsFailedProbesAndReplacesASlowMirrorWithAVerifiedCopy() = runTest {
        val repo = Repo(owner = User(login = "public-fixture"), name = "docs", visibility = "public")
        val bytes = "# Fast\n".encodeToByteArray()
        val file = Content("README.md", "README.md", GitUpload.blobSha(bytes), bytes.size.toLong())
        Net.rawMode = 0
        Net.bestRawId = "jsd-mirror"
        Net.latency.clear()
        Net.latency.putAll(mapOf("jsd-mirror" to -1L, "gh-proxy-org" to 30L, "gh-proxy" to 60L))
        val sources = Net.readmeSources(repo, "main", file)
        assertEquals(listOf("gh-proxy-org", "gh-proxy"), sources.take(2).map { it.first })
        assertFalse(sources.any { it.first == "jsd-mirror" })
        var cancelled = false
        try {
            val text = Net.readmeMarkdown(repo, "main", file) { url, limit ->
                assertEquals(bytes.size, limit)
                if (url == sources.first().second) {
                    try {
                        awaitCancellation()
                    } finally {
                        cancelled = true
                    }
                }
                assertEquals(sources[1].second, url)
                bytes
            }
            assertEquals("# Fast\n", text)
            assertEquals(150L, testScheduler.currentTime)
            assertTrue(cancelled)
            assertEquals("gh-proxy", Net.readmeSources(repo, "main", file).first().first)
            Net.onNetworkRouteChanged()
            val valid = Net.readmeMarkdown(repo, "main", file) { url, _ ->
                if (url == sources.first().second) "# Fake\n".encodeToByteArray() else bytes
            }
            assertEquals("# Fast\n", valid)
            assertEquals(150L, testScheduler.currentTime)
        } finally {
            Net.onNetworkRouteChanged()
        }
    }

    @Test fun readmeThirdRouteWinsWithoutWaitingForTwoTimeoutsAndIsReusedUntilRouteChange() = runTest {
        val repo = Repo(owner = User(login = "public-fixture"), name = "fallback", visibility = "public")
        val bytes = "# Hello".encodeToByteArray()
        val file = Content("README.md", "README.md", GitUpload.blobSha(bytes), bytes.size.toLong())
        Net.onNetworkRouteChanged()
        Net.rawMode = 0
        Net.bestRawId = "gh-proxy-org"
        Net.latency.clear()
        Net.latency.putAll(mapOf("gh-proxy-org" to 15L, "gh-proxy" to 30L, "direct" to 45L))
        try {
            val starts = mutableListOf<Long>()
            var cancelled = 0
            val text = Net.readmeMarkdown(repo, "main", file) { url, _ ->
                starts.add(testScheduler.currentTime)
                if (url.startsWith("https://raw.githubusercontent.com/")) bytes
                else try { awaitCancellation() } finally { cancelled++ }
            }
            assertEquals("# Hello", text)
            assertEquals(listOf(0L, 150L, 400L), starts)
            assertEquals(2, cancelled)
            assertEquals("direct", Net.readmeSources(repo, "main", file).first().first)
            Net.onNetworkRouteChanged()
            val beforeTimeout = Net.readmeSources(repo, "main", file)
            assertTrue(Net.latency.isEmpty())
            assertEquals(0L, Net.lastTest)
            assertEquals("jsd-mirror", beforeTimeout.first().first)
            assertNull(Net.readmeMarkdown(repo, "main", file) { _, _ -> awaitCancellation() })
            assertEquals(3400L, testScheduler.currentTime)
            val rotated = Net.readmeSources(repo, "main", file)
            assertTrue(rotated.isNotEmpty())
            assertTrue(rotated.none { it in beforeTimeout })
            Net.rawMode = 1
            Net.manualRawId = beforeTimeout.first().first
            assertEquals(listOf(beforeTimeout.first()), Net.readmeSources(repo, "main", file))
        } finally {
            Net.onNetworkRouteChanged()
        }
    }

    @Test fun verifiedReadmeInFlightSurvivesNewSpeedRankings() = runTest {
        val repo = Repo(owner = User(login = "public-fixture"), name = "docs", visibility = "public")
        val bytes = "# Ready".encodeToByteArray()
        val file = Content("README.md", "README.md", GitUpload.blobSha(bytes), bytes.size.toLong())
        Net.onNetworkRouteChanged()
        Net.rawMode = 0
        var requests = 0
        try {
            val text = Net.readmeMarkdown(repo, "main", file) { _, _ ->
                requests++
                Net.latency.putAll(mapOf("direct" to 2L, "gh-proxy-org" to 5L, "gh-proxy" to 10L))
                bytes
            }
            assertEquals("# Ready", text)
            assertEquals(1, requests)
        } finally {
            Net.onNetworkRouteChanged()
        }
    }

    @Test fun aRemovedCustomMirrorCannotSupplyAnInFlightPreview() = runTest {
        val repo = Repo(owner = User(login = "public-fixture"), name = "docs", visibility = "public")
        val bytes = "# Ready".encodeToByteArray()
        val file = Content("README.md", "README.md", GitUpload.blobSha(bytes), bytes.size.toLong())
        val node = CdnNode("c987654", "temporary", NodeType.Prefix, "https://mirror.example/", custom = true)
        Net.onNetworkRouteChanged()
        Net.custom.add(node)
        Net.bestRawId = node.id
        Net.rawMode = 0
        val hosts = mutableListOf<String>()
        try {
            assertEquals("# Ready", Net.readmeMarkdown(repo, "main", file) { url, _ ->
                hosts += url
                Net.custom.remove(node)
                bytes
            })
            assertTrue(hosts.first().startsWith(node.base))
            assertEquals(2, hosts.size)
        } finally {
            Net.custom.remove(node)
            Net.onNetworkRouteChanged()
        }
    }

    @Test fun readmeMirrorsRequirePublicMetadataAndExactGitBlob() {
        val repo = Repo(owner = User(login = "public-fixture"), name = "docs", visibility = "public")
        val bytes = "# Readme\n".encodeToByteArray()
        val file = Content("README.md", "README.md", GitUpload.blobSha(bytes), bytes.size.toLong())
        Net.rawMode = 1
        Net.manualRawId = "gh-proxy-org"
        assertEquals(listOf("gh-proxy-org" to "https://gh-proxy.org/https://raw.githubusercontent.com/public-fixture/docs/topic/demo/README.md"),
            Net.readmeSources(repo, "topic/demo", file))
        assertEquals("# Readme\n", Net.verifiedReadme(bytes, file))
        assertNull(Net.verifiedReadme("# Bad md\n".encodeToByteArray(), file))
        assertNull(Net.verifiedReadme(bytes, file.copy(size = 1)))
        assertTrue(Net.readmeSources(repo.copy(visibility = null), "main", file).isEmpty())
        assertTrue(Net.readmeSources(repo.copy(visibility = "internal"), "main", file).isEmpty())
        assertTrue(Net.readmeSources(repo.copy(isPrivate = true), "main", file).isEmpty())
        assertTrue(Net.readmeSources(repo, "main", file.copy(path = "other/README.md")).isEmpty())
        Net.rawMode = 2
        assertTrue(Net.readmeSources(repo, "main", file).isEmpty())
    }

    private lateinit var previous: SelectionSnapshot

    @Before fun saveSelection() {
        previous = SelectionSnapshot(
            Net.rawMode,
            Net.downloadMode,
            Net.manualRawId,
            Net.manualDownloadId,
            Net.bestRawId,
            Net.bestDlId,
            Net.lastTest,
            Net.latency.toMap(),
        )
    }

    @After fun restoreSelection() {
        Net.rawMode = previous.rawMode
        Net.downloadMode = previous.downloadMode
        Net.manualRawId = previous.manualRawId
        Net.manualDownloadId = previous.manualDownloadId
        Net.bestRawId = previous.bestRawId
        Net.bestDlId = previous.bestDlId
        Net.lastTest = previous.lastTest
        Net.latency.clear()
        Net.latency.putAll(previous.latency)
    }

    @Test fun launchSkipsProbesWhenNeitherSelectionIsAutomatic() {
        Net.lastTest = 0L
        for (rawMode in listOf(1, 2)) {
            Net.rawMode = rawMode
            for (downloadMode in listOf(1, 2)) {
                Net.downloadMode = downloadMode
                assertFalse(Net.shouldSpeedTestOnLaunch(NOW))
            }
        }
    }

    @Test fun launchReusesRecentProbeResultsIncludingMeasuredFailures() {
        Net.rawMode = 0
        Net.downloadMode = 0
        saveRecentProbe()

        assertFalse(Net.shouldSpeedTestOnLaunch(NOW))
    }

    @Test fun eitherAutomaticSelectionRefreshesStaleOrMissingTimestamps() {
        for ((rawMode, downloadMode) in listOf(0 to 1, 2 to 0)) {
            Net.rawMode = rawMode
            Net.downloadMode = downloadMode
            saveRecentProbe()
            for (timestamp in listOf(0L, NOW - 31 * 60_000L, NOW + 1L)) {
                Net.lastTest = timestamp
                assertTrue(Net.shouldSpeedTestOnLaunch(NOW))
            }
        }
    }

    @Test fun launchRechecksMissingResultsOnlyWhenAnAutomaticSelectorUsesThem() {
        saveRecentProbe()
        val cdn = Net.nodes.first { it.type == NodeType.JsDelivr }
        Net.latency.remove(cdn.id)
        Net.rawMode = 1
        Net.downloadMode = 0
        assertFalse(Net.shouldSpeedTestOnLaunch(NOW))

        Net.rawMode = 0
        Net.downloadMode = 2
        assertTrue(Net.shouldSpeedTestOnLaunch(NOW))

        Net.rawMode = 2
        Net.downloadMode = 0
        Net.latency.clear()
        assertTrue(Net.shouldSpeedTestOnLaunch(NOW))
    }

    @Test fun launchProbesUseTheFirstGoodResultAndKeepFourSlotsBusyWithoutWaitingForStragglers() = runTest {
        val candidates = Net.builtins.take(10)
        val started = mutableMapOf<String, Long>()
        var active = 0
        var peak = 0
        var firstSuccess: Long? = null
        val results = Net.probeForStartup(candidates, isCurrent = { true }, onProgress = { scores ->
            assertTrue(scores.values.any { it >= 0 })
            if (firstSuccess == null) firstSuccess = testScheduler.currentTime
        }) { node ->
            started[node.id] = testScheduler.currentTime
            active++
            peak = maxOf(peak, active)
            val slow = node == candidates.first()
            delay(if (slow) 6_000 else 50)
            active--
            if (slow) -1L else 50L
        }

        assertEquals(4, peak)
        assertEquals(50L, firstSuccess)
        assertEquals(50L, started[candidates[4].id])
        assertTrue(started.values.all { it <= 100L })
        assertEquals(candidates.map { it.id }.toSet(), results?.keys)
    }

    @Test fun launchProbeDiscardsResultsAndStopsProbingWhenRouteChanges() = runTest {
        var current = true
        var attempted = 0
        var cancelled = 0

        val results = Net.probeForStartup(Net.builtins, isCurrent = { current }, onProgress = { error("old network") }) { node ->
            attempted++
            if (node != Net.DIRECT) try { awaitCancellation() } finally { cancelled++ }
            delay(50)
            current = false
            100L
        }

        assertEquals(4, attempted)
        assertEquals(3, cancelled)
        assertNull(results)
    }

    @Test fun launchProbeDiscardsResultsWhenRouteChangesDuringFinalBatch() = runBlocking {
        var current = true

        val results = Net.probeForStartup(listOf(Net.DIRECT), isCurrent = { current }) {
            current = false
            100L
        }

        assertNull(results)
    }

    @Test fun launchProbeKeepsSavedRankingsWhenEveryCandidateFails() = runBlocking {
        val results = Net.probeForStartup(Net.builtins, isCurrent = { true }, onProgress = { error("no healthy routes") }) { -1L }

        assertNull(results)
    }

    private fun saveRecentProbe() {
        Net.lastTest = NOW - 60_000L
        Net.latency.clear()
        Net.nodes.forEach { Net.latency[it.id] = -1L }
        Net.latency[Net.DIRECT.id] = 100L
    }

    @Test fun manualFileAndDownloadSelectionsAreIndependent() {
        Net.rawMode = 1
        Net.downloadMode = 1
        Net.manualRawId = "jsd-mirror"
        Net.manualDownloadId = "gh-proxy-org"

        assertEquals("jsd-mirror", Net.rawNode().id)
        assertEquals("gh-proxy-org", Net.dlNode().id)

        Net.manualRawId = "jsd-fastly"
        assertEquals("jsd-fastly", Net.rawNode().id)
        assertEquals("gh-proxy-org", Net.dlNode().id)
    }

    @Test fun incompatibleSavedDownloadSelectionNeverFallsBackToAutomaticMirror() {
        Net.downloadMode = 1
        Net.manualDownloadId = "jsd-mirror"
        Net.bestDlId = "gh-proxy-org"

        assertEquals(Net.DIRECT.id, Net.dlNode().id)
    }

    @Test fun manualFileImagesDoNotWanderAcrossOtherMirrors() {
        Net.rawMode = 1
        Net.manualRawId = "jsd-mirror"

        val mirrorIds = Net.imageCandidates(
            "https://raw.githubusercontent.com/public-fixture/repository/main/photo.png",
        ).map { it.first }.filter { it != Net.DIRECT.id && it != Net.GITHUB_API_ID }

        assertEquals(listOf("jsd-mirror"), mirrorIds.distinct())
    }

    @Test fun freshSourceDoesNotBorrowTheIndependentDownloadMirror() {
        Net.rawMode = 1
        Net.manualRawId = "jsd-mirror"
        Net.downloadMode = 1
        Net.manualDownloadId = "gh-proxy-org"

        assertNull(Net.freshRawUrl("public-fixture", "repository", "main", "README.md"))
    }

    @Test fun disablingFilesDoesNotDisableManualDownloads() {
        Net.rawMode = 2
        Net.downloadMode = 1
        Net.manualDownloadId = "gh-proxy-org"

        assertEquals(Net.DIRECT.id, Net.rawNode().id)
        val targets = Net.downloadTargets("https://github.com/public-fixture/repository/releases/download/v1/app.apk")
        assertEquals(listOf("gh-proxy-org", Net.DIRECT.id), targets.map { it.nodeId })
    }

    @Test fun automaticFreshSourceUsesAHealthyFileProxyNotTheManualDownloadNode() {
        Net.rawMode = 0
        Net.bestRawId = "jsd-mirror"
        Net.downloadMode = 1
        Net.manualDownloadId = "gh-proxy-org"
        Net.latency.clear()
        Net.latency["gh-proxy-org"] = -1
        Net.latency["gh-proxy"] = 100

        val url = Net.freshRawUrl("public-fixture", "repository", "main", "README.md")

        assertTrue("expected a healthy file-class Prefix proxy, actual=$url", url?.startsWith("https://gh-proxy.com/") == true)
    }

    @Test fun automaticDirectChoiceIsActuallyTheFirstDownloadTarget() {
        Net.downloadMode = 0
        Net.bestDlId = Net.DIRECT.id

        val targets = Net.downloadTargets("https://github.com/public-fixture/repository/releases/download/v1/app.apk")

        assertEquals(Net.DIRECT.id, targets.first().nodeId)
    }

    @Test fun failedAutomaticDirectIsNotForcedFirst() {
        assertFalse(shouldPreferDirectFirst(0, Net.DIRECT, setOf(Net.DIRECT.id)))
        assertTrue(shouldPreferDirectFirst(0, Net.DIRECT, emptySet()))
        assertFalse(shouldPreferDirectFirst(1, Net.DIRECT, emptySet()))
    }

    @Test fun automaticDownloadBenchmarkCanPreferDirect() {
        val prefix = Net.builtins.first { it.type == NodeType.Prefix }
        val selected = selectAutoDownloadNode(
            listOf(Net.DIRECT, prefix),
            mapOf(Net.DIRECT.id to 100L, prefix.id to 150L),
        )

        assertEquals(Net.DIRECT.id, selected)
    }

    @Test fun cloneUrlRequiresAPrefixNodeAndKeepsTheFullUrl() {
        Net.downloadMode = 1
        Net.manualDownloadId = "gh-proxy-org"
        val url = "https://github.com/public-fixture/repository.git"

        assertEquals("gh-proxy.org" to "https://gh-proxy.org/$url", Net.cloneUrl(url))

        // jsDelivr 不转发 git 协议，手动选中它时只能直连，不能拼出无效的克隆地址。
        Net.manualDownloadId = "jsd-mirror"
        assertNull(Net.cloneUrl(url))

        // 关闭加速同样不代理克隆。
        Net.downloadMode = 2
        Net.manualDownloadId = "gh-proxy-org"
        assertNull(Net.cloneUrl(url))
    }

    @Test fun freshRawUrlFallsBackToTheDefaultProxyWhenNothingIsHealthy() {
        Net.rawMode = 0
        Net.latency.clear()
        Net.nodes.forEach { Net.latency[it.id] = -1 }

        val url = Net.freshRawUrl("public-fixture", "repository", "main", "README.md")

        val fallback = Net.nodes.first { it.id == Net.DEFAULT_DL }
        assertTrue("expected the default proxy, actual=$url", url?.startsWith(fallback.base) == true)
    }

    @Test fun markedSuccessIsPreferredAndMarkedFailureMovesToTheBack() {
        Net.downloadMode = 0
        Net.bestDlId = Net.DEFAULT_DL
        val url = "https://github.com/public-fixture/repository/releases/download/v1/app.apk"
        val candidates = Net.downloadTargets(url)
        val proxyOrg = candidates.first { it.nodeId == "gh-proxy-org" }
        try {
            Net.markDownloadFail(proxyOrg, url)
            val afterFailure = Net.downloadTargets(url).map { it.nodeId }
            // 失败节点排到所有未失败节点之后；候选链只保留前 8 个代理，所以它这次不会被尝试。
            assertFalse("a marked-failed node must not be tried in this download", "gh-proxy-org" in afterFailure)
            assertEquals(Net.DIRECT.id, afterFailure.last())

            Net.markDownloadOk(proxyOrg, url)
            assertEquals("gh-proxy-org", Net.downloadTargets(url).first().nodeId)
        } finally {
            // 恢复默认偏好，避免成功标记泄漏到其他测试的顺序断言。
            Net.markDownloadOk(candidates.first { it.nodeId == Net.DEFAULT_DL }, url)
        }
    }

    @Test fun camoBadgesIncludeHttpsCanonicalUrlFallback() {
        val canonical = "https://img.shields.io/github/license/cursimple/cursimple-app"
        val hex = canonical.toByteArray(Charsets.UTF_8).joinToString("") { "%02x".format(it) }
        val camo = "https://camo.githubusercontent.com/083e7b1e3ab411cf9ab78bb2a520ca0b275e5e5f02fd38bb636e1dec8bf6e669/$hex"

        assertEquals(canonical, ImageContent.decodeCamoCanonicalUrl(camo))
        val candidates = ImageFetch.raceCandidatesForTarget(camo, "test-key")
        assertEquals(listOf(Net.DIRECT.id to camo, "canonical" to canonical), candidates)

        // Non-HTTPS canonical URLs must never be added as a fallback.
        val httpCanonical = "http://example.com/badge.svg".toByteArray(Charsets.UTF_8).joinToString("") { "%02x".format(it) }
        val httpCamo = "https://camo.githubusercontent.com/083e7b1e3ab411cf9ab78bb2a520ca0b275e5e5f02fd38bb636e1dec8bf6e669/$httpCanonical"
        assertNull(ImageContent.decodeCamoCanonicalUrl(httpCamo))
        assertEquals(listOf(Net.DIRECT.id to httpCamo), ImageFetch.raceCandidatesForTarget(httpCamo, "test-key-2"))
    }

    @Test fun freshRawUrlSkipsMirrorsWhenAutoDirectIsHealthyAndRotatesOnFailure() {
        Net.rawMode = 0
        Net.bestRawId = Net.DIRECT.id
        Net.latency.clear()
        Net.latency[Net.DIRECT.id] = 120
        Net.latency["gh-proxy"] = 200
        assertNull(Net.freshRawUrl("public-fixture", "repository", "main", "README.md"))

        Net.bestRawId = "gh-proxy"
        Net.latency[Net.DIRECT.id] = -1
        Net.latency["gh-proxy"] = 100
        Net.latency["gh-proxy-org"] = 180
        val first = Net.freshRawUrl("public-fixture", "repository", "main", "README.md")
        assertTrue(first?.startsWith("https://gh-proxy.com/") == true)
        Net.markRawMirrorFailed(first!!)
        val second = Net.freshRawUrl("public-fixture", "repository", "main", "README.md")
        assertTrue("expected failover away from failed gh-proxy, actual=$second", second?.startsWith("https://gh-proxy.org/") == true)

        val beforeGen = Net.mirrorGeneration
        Net.onNetworkRouteChanged()
        assertTrue("route change must bump mirrorGeneration", Net.mirrorGeneration > beforeGen)
        val afterReset = Net.freshRawUrl("public-fixture", "repository", "main", "README.md")
        assertTrue("route change must clear raw mirror failure memory, actual=$afterReset", afterReset?.startsWith("https://gh-proxy.com/") == true)
    }

    @Test fun fastPublicReadmeRejectsHtmlAndPrivateRepos() = runTest {
        val repo = Repo(owner = User(login = "public-fixture"), name = "fast-readme", fullName = "public-fixture/fast-readme", visibility = "public")
        Net.onNetworkRouteChanged()
        Net.rawMode = 0
        Net.bestRawId = "gh-proxy-org"
        Net.latency.clear()
        Net.latency.putAll(mapOf("gh-proxy-org" to 20L, "gh-proxy" to 40L))
        try {
            assertTrue(Net.fastPublicReadmeSources(repo.copy(visibility = null), "main").isEmpty())
            assertTrue(Net.fastPublicReadmeSources(repo.copy(isPrivate = true), "main").isEmpty())
            assertTrue(Net.fastPublicReadmeSources(repo.copy(visibility = "internal"), "main").isEmpty())

            val sources = Net.fastPublicReadmeSources(repo, "main")
            assertEquals("gh-proxy-org", sources.first().first)
            // 自动模式下前两位同时覆盖 Prefix 与 JsDelivr，避免两个节点卡在同一上游 CDN
            assertTrue("expected diverse CDN families in top 2, actual=$sources",
                sources.take(2).mapNotNull { id -> Net.nodes.firstOrNull { it.id == id.first }?.type }.toSet().size == 2)
            val markdown = Net.fastPublicReadmeMarkdown(repo, "main") { url, _ ->
                if (url == sources.first().second) "<!doctype html><html>error</html>".encodeToByteArray()
                else "# Fast Public README\n".encodeToByteArray()
            }
            assertEquals("# Fast Public README\n", markdown)

            Net.rawMode = 2
            assertTrue(Net.fastPublicReadmeSources(repo, "main").isEmpty())
        } finally {
            Net.onNetworkRouteChanged()
        }
    }

    @Test fun freshWikiRawUrlAndPublicRepoConfirmationRespectVisibility() {
        Net.rawMode = 0
        Net.bestRawId = "gh-proxy"
        Net.latency.clear()
        Net.latency[Net.DIRECT.id] = -1
        Net.latency["gh-proxy"] = 80
        Net.confirmImageVisibility("public-fixture", "wiki-demo", privateRepo = false)
        assertTrue(Net.isConfirmedPublicRepoUrl("https://github.com/public-fixture/wiki-demo/"))
        val wikiMirror = Net.freshWikiRawUrl("public-fixture", "wiki-demo")
        assertTrue(wikiMirror?.startsWith("https://gh-proxy.com/https://raw.githubusercontent.com/wiki/public-fixture/wiki-demo/Home.md") == true)

        Net.confirmImageVisibility("public-fixture", "wiki-demo", privateRepo = true)
        assertFalse(Net.isConfirmedPublicRepoUrl("https://github.com/public-fixture/wiki-demo/"))
        assertNull(Net.freshWikiRawUrl("public-fixture", "wiki-demo"))
    }

    @Test fun fastPublicReadmeDoesNotPoisonMirrorOn404AndFallsBackToLowercaseReadme() = runTest {
        val repo = Repo(
            owner = User(login = "public-fixture"),
            name = "lower-readme",
            fullName = "public-fixture/lower-readme",
            defaultBranch = "main",
            visibility = "public",
        )
        Net.onNetworkRouteChanged()
        Net.rawMode = 0
        Net.bestRawId = "gh-proxy-org"
        Net.latency.clear()
        Net.latency.putAll(mapOf("gh-proxy-org" to 20L, "jsd-mirror" to 30L, "gh-proxy" to 40L))
        try {
            val requested = mutableListOf<String>()
            val markdown = Net.fastPublicReadmeMarkdownWithOutcome(repo, "main") { url, _ ->
                requested += url
                if (url.endsWith("/README.md")) Net.ReadmeReadOutcome.Missing
                else if (url.endsWith("/readme.md")) Net.ReadmeReadOutcome.Found("# Lowercase README\n".encodeToByteArray())
                else Net.ReadmeReadOutcome.Failed
            }
            assertEquals("# Lowercase README\n", markdown)
            assertTrue(requested.any { it.endsWith("/README.md") })
            assertTrue(requested.any { it.endsWith("/readme.md") })
            // 404 不应把健康镜像加入 rawMirrorFailed 冷却列表
            val nextSources = Net.fastPublicReadmeSources(repo, "main")
            assertEquals("gh-proxy-org", nextSources.first().first)
        } finally {
            Net.onNetworkRouteChanged()
        }
    }

    @Test fun trackRepoVisibilityCachesKnownPublicBranchAndClearsOnPrivate() {
        val publicRepo = Repo(
            owner = User(login = "public-fixture"),
            name = "branch-cache",
            fullName = "public-fixture/branch-cache",
            defaultBranch = "develop",
            visibility = "public",
            isPrivate = false,
        )
        Net.trackRepoVisibility(publicRepo)
        assertEquals("develop", Net.knownPublicBranch("public-fixture", "branch-cache"))

        Net.confirmImageVisibility("public-fixture", "branch-cache", privateRepo = true)
        assertNull(Net.knownPublicBranch("public-fixture", "branch-cache"))

        val internalRepo = publicRepo.copy(name = "internal-cache", fullName = "public-fixture/internal-cache", visibility = "internal")
        Net.trackRepoVisibility(internalRepo)
        assertNull(Net.knownPublicBranch("public-fixture", "internal-cache"))
    }

    private data class SelectionSnapshot(
        val rawMode: Int,
        val downloadMode: Int,
        val manualRawId: String,
        val manualDownloadId: String,
        val bestRawId: String,
        val bestDlId: String,
        val lastTest: Long,
        val latency: Map<String, Long>,
    )

    private companion object {
        const val NOW = 1_700_000_000_000L
    }
}
