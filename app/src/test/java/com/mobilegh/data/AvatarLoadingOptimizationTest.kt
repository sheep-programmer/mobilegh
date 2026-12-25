package com.mobilegh.data

import com.mobilegh.ui.components.avatarBucket
import com.mobilegh.ui.components.sizedAvatar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AvatarLoadingOptimizationTest {
    private val avatar = "https://avatars.githubusercontent.com/u/42?v=4&s=80"
    private val raw = "https://raw.githubusercontent.com/mobilegh/mobilegh/main/avatar.png"

    @Before
    fun resetAvatarRoute() {
        // Reset the class-level winner and the direct-failure cooldown without
        // relying on private test-only state in Net.
        Net.markImageOk(avatar, Net.DIRECT.id)
        Net.markImageFail(avatar, Net.DIRECT.id)
    }

    @Test
    fun avatarSizesUseTwoBucketsAndReplaceExistingSizeParameters() {
        listOf(48, 54, 72, 96, 120, 128).forEach { px ->
            assertEquals(128, avatarBucket(px))
            assertEquals("https://avatars.githubusercontent.com/u/42?v=4&s=128", sizedAvatar(avatar, px))
        }
        listOf(168, 192, 256).forEach { px ->
            assertEquals(256, avatarBucket(px))
            assertEquals("https://avatars.githubusercontent.com/u/42?v=4&s=256", sizedAvatar(avatar, px))
        }
        assertEquals(
            "https://avatars.githubusercontent.com/u/42?v=4&s=128",
            sizedAvatar("https://avatars.githubusercontent.com/u/42?s=400&size=72&v=4", 54),
        )
        assertEquals("https://example.com/u/42?s=400", sizedAvatar("https://example.com/u/42?s=400", 54))
    }

    @Test
    fun coldAvatarCandidatesKeepDirectFirstAndRaceAtMostOnePrefixMirror() {
        val candidates = Net.imageCandidates(avatar)
        assertEquals(Net.DIRECT.id, candidates.first().first)
        assertTrue(candidates.size <= 2)
        assertTrue(candidates.drop(1).all { Net.nodes.any { node -> node.id == it.first && node.type == NodeType.Prefix } })
    }

    @Test
    fun directWinnerUsesOnlyDirectAndMirrorWinnerKeepsDirectFallback() {
        Net.markImageOk(avatar, Net.DIRECT.id)
        assertEquals(listOf(Net.DIRECT.id), Net.imageCandidates(avatar).map { it.first })

        Net.markImageOk(avatar, "gh-proxy")
        val candidates = Net.imageCandidates(avatar)
        assertEquals("gh-proxy", candidates.first().first)
        assertEquals(Net.DIRECT.id, candidates.last().first)
    }

    @Test
    fun directFailureMovesDirectToTheEndOfASeveralMirrorFailoverRace() {
        Net.markAvatarDirectFailed()
        val candidates = Net.imageCandidates(avatar)
        assertTrue(candidates.size in 2..5)
        assertTrue(candidates.dropLast(1).all { Net.nodes.any { node -> node.id == it.first && node.type == NodeType.Prefix } })
        assertEquals(Net.DIRECT.id, candidates.last().first)
    }

    @Test
    fun avatar400And404QuarantineMirrorsWithoutChangingRawBehavior() {
        assertTrue(shouldQuarantineImageNodeForTarget(avatar, "gh-proxy", 400))
        assertTrue(shouldQuarantineImageNodeForTarget(avatar, "gh-proxy", 404))
        assertFalse(shouldQuarantineImageNodeForTarget(raw, "gh-proxy", 400))
        assertFalse(shouldQuarantineImageNodeForTarget(raw, "gh-proxy", 404))

        Net.markImageFail(avatar, "gh-proxy")
        assertFalse(Net.imageCandidates(avatar).any { it.first == "gh-proxy" })
        assertTrue(Net.imageCandidates(raw).any { it.first == "gh-proxy" })
    }

    @Test
    fun prefetchCanonicalizesSizeAndDeduplicatesUrls() {
        val urls = listOf(
            "",
            avatar,
            "https://avatars.githubusercontent.com/u/42?size=400&v=4",
            "https://avatars.githubusercontent.com/u/43?v=4&s=48",
            "https://example.com/avatar.png",
        )
        assertEquals(
            listOf(
                "https://avatars.githubusercontent.com/u/42?v=4&s=128",
                "https://avatars.githubusercontent.com/u/43?v=4&s=128",
            ),
            ImageFetch.canonicalAvatarPrefetchUrls(urls),
        )
        assertEquals(1, ImageFetch.canonicalAvatarPrefetchUrls(urls, maxCount = 1).size)
    }

    @Test
    fun sameAuthorAvatarUrlVariantsCollapseToSingleCacheKeyAndAliasLogin() {
        ImageContent.clearAvatarAliases()
        val variants = listOf(
            "https://avatars.githubusercontent.com/u/998877?",
            "https://avatars.githubusercontent.com/u/998877?v=4",
            "https://avatars.githubusercontent.com/u/998877?v=4&s=80",
            "https://avatars.githubusercontent.com/u/998877?v=4&s=128",
            "https://avatars.githubusercontent.com/u/998877?v=4&s=256",
            "https://avatars.githubusercontent.com/u/998877?u=deadbeef123456&v=4&s=128",
        )
        val keys = variants.map { ImageFetch.cacheKey(it) }.distinct()
        assertEquals(1, keys.size)
        val versions = variants.map { ImageFetch.version(it) }
        versions.forEach { assertEquals(versions.first().entry.fileName, it.entry.fileName) }

        // EventActor / User 构造后，用户名头像 URL 自动映射到同一数字 ID 缓存键
        EventActor(login = "Crosery", avatarUrl = "https://avatars.githubusercontent.com/u/998877?")
        assertEquals(keys.single(), ImageFetch.cacheKey("https://avatars.githubusercontent.com/Crosery"))
        assertEquals(keys.single(), ImageFetch.cacheKey("https://avatars.githubusercontent.com/crosery?s=128"))
        assertEquals(keys.single(), ImageFetch.cacheKey("https://github.com/Crosery.png"))

        // 302 重定向同样建立别名
        ImageContent.rememberAvatarRedirect(
            "https://avatars.githubusercontent.com/Tsoding?s=256",
            "https://avatars.githubusercontent.com/u/165283?v=4&s=256",
        )
        assertEquals(
            ImageFetch.cacheKey("https://avatars.githubusercontent.com/u/165283?v=4"),
            ImageFetch.cacheKey("https://avatars.githubusercontent.com/tsoding"),
        )
    }
}
