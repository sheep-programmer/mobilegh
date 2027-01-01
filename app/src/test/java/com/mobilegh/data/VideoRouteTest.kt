package com.mobilegh.data

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

class VideoRouteTest {
    @Test fun firstRangeResponseDoesNotWaitForSlowerMirrors() = runBlocking {
        var released = false
        val result = withTimeout(3000) {
            VideoRoute.firstPlayable(listOf("slow", "bad", "ready")) { url ->
                when (url) {
                    "slow" -> try { awaitCancellation() } finally { released = true }
                    "bad" -> false
                    else -> true
                }
            }
        }
        assertEquals("ready", result)
        assertEquals(true, released)
        assertEquals(null, VideoRoute.firstPlayable(listOf("unavailable")) { false })
    }

    @Test fun ordinaryHostsPlayTheOriginalUrl() = runBlocking {
        val src = "https://example.com/clip.mp4"
        assertEquals(src, VideoRoute.pick(src))
    }

    @Test fun signedAttachmentLinksAreNeverSentToMirrors() = runBlocking {
        // 带 JWT 的签名地址是凭据，只能直连（与图片策略一致）
        val src = "https://private-user-images.githubusercontent.com/1/2.mp4?jwt=abc.def.ghi"
        assertEquals(src, VideoRoute.pick(src))
    }
}
