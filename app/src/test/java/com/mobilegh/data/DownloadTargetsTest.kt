package com.mobilegh.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 下载候选链的顺序：上次成功的/当前选中的节点优先，失败过的排到最后，
 * 直连 GitHub 永远兜底；jsDelivr 这类不转发 Release 资源的节点不能进候选。
 */
class DownloadTargetsTest {
    private val direct = CdnNode("direct", "直连 GitHub", NodeType.Direct, "")
    private val nodeA = CdnNode("a", "节点 A", NodeType.Prefix, "https://a.example/")
    private val nodeB = CdnNode("b", "节点 B", NodeType.Prefix, "https://b.example/")
    private val nodeC = CdnNode("c", "节点 C", NodeType.Prefix, "https://c.example/")
    private val jsdelivr = CdnNode("jsd", "jsDelivr", NodeType.JsDelivr, "https://cdn.jsdelivr.net")
    private val url = "https://github.com/me/app/releases/download/v1/app.apk"

    private fun order(
        candidates: List<CdnNode>,
        latency: Map<String, Long> = emptyMap(),
        failed: Set<String> = emptySet(),
        preferred: String = "a",
        speeds: Map<String, Long> = emptyMap(),
    ) = orderDownloadTargets(candidates, url, latency, failed, preferred, direct, speeds).map { it.nodeId }

    @Test fun issueAttachmentsAreDirectOnly() {
        // 实测所有公共代理对 user-attachments 附件返回 404 / 403 / 301 / HTML 错误页，不能进候选
        assertFalse(isProxyableDownloadUrl("https://github.com/user-attachments/files/34461663/bilisail_pid.sanitized.log.txt"))
        assertTrue(isProxyableDownloadUrl("https://github.com/owner/repo/releases/download/v1/app.apk"))
        assertTrue(isProxyableDownloadUrl("https://raw.githubusercontent.com/owner/repo/main/a.txt"))
        assertFalse(isProxyableDownloadUrl("https://example.com/file.zip"))
    }

    @Test fun directIsAlwaysTheLastResort() {
        assertEquals(listOf("a", "direct"), order(listOf(nodeA)))
    }

    @Test fun jsDelivrNeverProxiesDownloads() {
        assertEquals(listOf("a", "direct"), order(listOf(jsdelivr, nodeA)))
    }

    @Test fun fastestNodeComesFirst() {
        assertEquals(listOf("a", "b", "direct"), order(listOf(nodeA, nodeB), latency = mapOf("a" to 120L, "b" to 340L)))
        assertEquals(listOf("b", "a", "direct"), order(listOf(nodeA, nodeB), latency = mapOf("a" to 900L, "b" to 150L), preferred = "x"))
    }

    @Test fun currentNodeWinsOverAFasterOne() {
        assertEquals(listOf("b", "a", "direct"), order(listOf(nodeA, nodeB), latency = mapOf("a" to 20L, "b" to 500L), preferred = "b"))
    }

    @Test fun nodesThatFailedGoLastButAreStillTriedBeforeDirect() {
        assertEquals(listOf("b", "a", "direct"), order(listOf(nodeA, nodeB), failed = setOf("a")))
    }

    @Test fun untestedNodesComeAfterTestedOnes() {
        // preferred 指向一个不存在的节点时，排序完全由测速结果决定：测过的优先，没测过的排后面
        assertEquals(listOf("a", "b", "direct"), order(listOf(nodeA, nodeB), latency = mapOf("a" to 200L), preferred = "x"))
    }

    @Test fun measuredThroughputBeatsLatency() {
        // a 延迟最低但实测很慢，b 延迟高却跑得快：按实测速度排，b 在前
        assertEquals(
            listOf("b", "a", "direct"),
            order(listOf(nodeA, nodeB), latency = mapOf("a" to 40L, "b" to 600L), speeds = mapOf("a" to 60_000L, "b" to 2_000_000L), preferred = "x"),
        )
    }

    @Test fun measuredThroughputOutranksTheLastSuccessfulNode() {
        assertEquals(
            listOf("b", "a", "direct"),
            order(listOf(nodeA, nodeB), speeds = mapOf("a" to 60_000L, "b" to 2_000_000L), preferred = "a"),
        )
    }

    @Test fun unmeasuredNodesFallBackToLatencyAfterMeasuredOnes() {
        assertEquals(
            listOf("a", "c", "b", "direct"),
            order(listOf(nodeA, nodeB, nodeC), latency = mapOf("b" to 900L, "c" to 100L), speeds = mapOf("a" to 1_000_000L), preferred = "x"),
        )
    }

    @Test fun failedNodeStaysLastEvenWhenItWasFastest() {
        assertEquals(
            listOf("b", "a", "direct"),
            order(listOf(nodeA, nodeB), failed = setOf("a"), speeds = mapOf("a" to 5_000_000L, "b" to 100_000L)),
        )
    }

    @Test fun failedProbeOutweighsAnOldSpeedMeasurementAndPreferredNode() {
        val targets = order(listOf(nodeA, nodeB, nodeC), latency = mapOf("a" to -1L, "b" to 280L),
            speeds = mapOf("a" to 5_000_000L))
        assertEquals(listOf("b", "c", "a", "direct"), targets)
    }

    @Test fun prefixNodeKeepsTheOriginalUrlAsItsPath() {
        val targets = orderDownloadTargets(listOf(nodeA), url, emptyMap(), emptySet(), "a", direct)
        assertEquals(
            listOf("https://a.example/$url", url),
            targets.map { it.url },
        )
        assertEquals(listOf("节点 A", "直连 GitHub"), targets.map { it.nodeName })
    }
}
