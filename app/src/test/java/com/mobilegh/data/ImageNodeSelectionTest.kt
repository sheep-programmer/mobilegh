package com.mobilegh.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 图片节点的记忆必须按资源类型分开：同一个代理可能只支持 raw 文件，对头像返回 403，
 * 对 camo 返回 404。另外 camo 只有 GitHub 自己能提供，应当直连优先。
 */
class ImageNodeSelectionTest {
    private val avatar = "https://avatars.githubusercontent.com/u/1?v=4&s=80"
    private val raw = "https://raw.githubusercontent.com/o/r/main/photo.png"
    private val camo = "https://camo.githubusercontent.com/abc123/68747470733a2f2f6578616d706c652e636f6d2f612e706e67"

    @Test fun urlsAreClassifiedByHost() {
        assertEquals("avatar", Net.imageClass(avatar))
        assertEquals("raw", Net.imageClass(raw))
        assertEquals("camo", Net.imageClass(camo))
        assertEquals("other", Net.imageClass("https://example.com/a.png"))
    }

    @Test fun avatarFailuresDoNotRemoveTheNodeFromRawCandidates() {
        Net.markImageFail(avatar, "gh-proxy-org")
        assertFalse(Net.imageCandidates(avatar).any { it.first == "gh-proxy-org" })
        assertTrue(Net.imageCandidates(raw).any { it.first == "gh-proxy-org" })
    }

    @Test fun transientMirrorFailureIsTemporarilySkippedForTheSameImageClass() {
        Net.markImageTransientFail(raw, "gh-proxy-org")
        assertFalse(Net.imageCandidates(raw).any { it.first == "gh-proxy-org" })
        val otherRaw = "https://raw.githubusercontent.com/o/other/main/diagram.svg"
        assertFalse(Net.imageCandidates(otherRaw).any { it.first == "gh-proxy-org" })
    }

    @Test fun lastGoodNodeIsTriedFirstForTheSameKindOfImage() {
        Net.markImageOk(avatar, "gh-proxy")
        val first = Net.imageCandidates(avatar).first().first
        // 直连永远排在候选最后；这里只验证成功过的节点被提到加速节点里的第一位
        assertEquals("gh-proxy", first)
    }

    @Test fun camoIsFetchedDirectlyFirst() {
        // 公共代理对 camo 一律 403/404，先试代理只会给每张 README 图片加几秒延迟
        assertEquals(Net.DIRECT.id, Net.imageCandidates(camo).first().first)
    }

    @Test fun camoDoesNotFanOutToPublicMirrors() {
        // Camo 地址本身已经是 GitHub 的签名代理结果，多个公共镜像只会增加失败请求。
        assertEquals(listOf(Net.DIRECT.id), Net.imageCandidates(camo).map { it.first })
    }

    @Test fun githubUserAttachmentsRacePrefixMirrorsAndDirect() {
        val prevMode = Net.rawMode
        try {
            Net.rawMode = 0
            val attachment = "https://github.com/user-attachments/assets/123e4567-e89b-12d3-a456-426614174000"
            assertEquals("attachment", Net.imageClass(attachment))
            val candidates = Net.imageCandidates(attachment)
            assertTrue("public attachment should include prefix mirrors", candidates.size > 1)
            assertTrue(candidates.any { it.first == Net.DIRECT.id && it.second == attachment })
            assertTrue(candidates.any { it.first != Net.DIRECT.id && it.second.endsWith(attachment) })

            Net.rawMode = 2
            assertEquals(listOf(Net.DIRECT.id to attachment), Net.imageCandidates(attachment))
        } finally {
            Net.rawMode = prevMode
        }
    }

    @Test fun attachmentMirrorsReturning400Or404AreQuarantined() {
        val attachment = "https://github.com/user-attachments/assets/123e4567-e89b-12d3-a456-426614174000"
        assertTrue(shouldQuarantineImageNodeForTarget(attachment, "monlor", 404))
        assertTrue(shouldQuarantineImageNodeForTarget(attachment, "ghgo", 400))
        assertFalse(shouldQuarantineImageNodeForTarget(attachment, Net.DIRECT.id, 404))
        assertFalse(shouldQuarantineImageNodeForTarget(attachment, "attachment-direct", 404))
    }

    @Test fun githubApiSuccessDoesNotPoisonRawMirrorPreference() {
        val prevMode = Net.rawMode
        try {
            Net.rawMode = 0
            Net.markImageOk(raw, "gh-proxy")
            assertEquals("gh-proxy", Net.lastImageNode(raw))
            Net.markImageOk(raw, Net.GITHUB_API_ID)
            assertEquals("gh-proxy", Net.lastImageNode(raw))
        } finally {
            Net.rawMode = prevMode
        }
    }

    @Test fun rawImageCandidatesMixJsDelivrAndPrefixInTopTwo() {
        val prevMode = Net.rawMode
        try {
            Net.rawMode = 0
            Net.onNetworkRouteChanged()
            Net.latency["jsd-mirror"] = 20L
            Net.latency["jsd-mirror-cn"] = 25L
            Net.latency["gh-proxy-edge"] = 40L
            val topTwoTypes = Net.imageCandidates(raw)
                .take(2)
                .mapNotNull { (id, _) -> Net.nodes.firstOrNull { it.id == id }?.type }
                .toSet()
            assertEquals(setOf(NodeType.JsDelivr, NodeType.Prefix), topTwoTypes)
        } finally {
            Net.onNetworkRouteChanged()
            Net.rawMode = prevMode
        }
    }

    @Test fun privateUserImagesStableKeyAndPublicFallbackRespectVisibility() {
        val prevMode = Net.rawMode
        val validJwt = "eyJ0eXAiOiJKV1QiLCJhbGciOiJIUzI1NiJ9.eyJleHAiOjQxMDI0NDQ4MDB9.sig"
        val expiredJwt = "eyJ0eXAiOiJKV1QiLCJhbGciOiJIUzI1NiJ9.eyJleHAiOjEwMDB9.sig"
        val base = "https://private-user-images.githubusercontent.com/300401932/769348719-8b20535d-c188-4b25-90db-4bba3c51c5f9.jpg"
        val freshUrl = "$base?jwt=$validJwt"
        val expiredUrl = "$base?jwt=$expiredJwt"
        val expectedPublic = "https://github.com/user-attachments/assets/8b20535d-c188-4b25-90db-4bba3c51c5f9"
        try {
            Net.rawMode = 0
            ImageFetch.clearCache()
            assertEquals(expectedPublic, ImageContent.publicUserAttachmentUrl(freshUrl))
            assertEquals(base, ImageContent.stableSignedImageKey(freshUrl))
            assertEquals(ImageFetch.cacheKey(freshUrl), ImageFetch.cacheKey(expiredUrl))

            // 未确认公开仓库（或私有仓库）不会走公共镜像，且过期 JWT 不发必败 404 请求
            assertEquals(listOf(Net.DIRECT.id to freshUrl), ImageFetch.raceCandidatesForTarget(freshUrl))
            assertTrue(ImageFetch.raceCandidatesForTarget(expiredUrl).isEmpty())

            // 确认公开仓库并登记兜底后，有效 JWT 与不含令牌的公开附件镜像并行竞速，且绝不把 JWT 传给镜像；
            // 首轮 4 个槽位由 1 个直连签名 + 3 个独立镜像占满，冗余的 attachment-direct 排到末尾兜底。
            ImageFetch.rememberPublicAttachment(freshUrl)
            val freshCandidates = ImageFetch.raceCandidatesForTarget(freshUrl)
            assertEquals(Net.DIRECT.id to freshUrl, freshCandidates.first())
            assertTrue(freshCandidates.size > 4)
            assertTrue(freshCandidates.drop(1).none { "jwt=" in it.second })
            assertTrue(freshCandidates.subList(1, 4).none { it.first == "attachment-direct" || it.first == Net.DIRECT.id })
            assertEquals("attachment-direct" to expectedPublic, freshCandidates.last())
            assertTrue(freshCandidates.any { it.first != Net.DIRECT.id && it.second.endsWith(expectedPublic) })

            // 缓存中 JWT 已过期时，跳过已过期的 404 直连，直接用不含 JWT 的公开附件地址和镜像加载
            val expiredCandidates = ImageFetch.raceCandidatesForTarget(expiredUrl)
            assertTrue(expiredCandidates.isNotEmpty())
            assertTrue(expiredCandidates.none { "jwt=" in it.second })
            assertTrue(expiredCandidates.any { it.second.endsWith(expectedPublic) })

            // 关闭加速时不再附加公共镜像
            Net.rawMode = 2
            assertEquals(listOf(Net.DIRECT.id to freshUrl), ImageFetch.raceCandidatesForTarget(freshUrl))
            assertTrue(ImageFetch.raceCandidatesForTarget(expiredUrl).isEmpty())
        } finally {
            ImageFetch.clearCache()
            Net.rawMode = prevMode
        }
    }

    @Test fun avatarDoesNotFanOutBeforeAWorkingNodeIsKnown() {
        val freshAvatar = "https://avatars.githubusercontent.com/u/987654321?v=4&s=80"
        assertEquals(Net.DIRECT.id, Net.imageCandidates(freshAvatar).first().first)
        assertTrue(Net.imageCandidates(freshAvatar).size <= 2)
    }

    @Test fun aSuccessfulOfficialAvatarDoesNotEnablePublicMirrorsForTheNextAvatar() {
        Net.markImageOk(avatar, Net.DIRECT.id)
        assertEquals(listOf(Net.DIRECT.id), Net.imageCandidates(avatar).map { it.first })
    }

    @Test fun avatarIsFetchedDirectlyFirstWhenNoNodeMemorized() {
        // 头像在没有历史成功节点时直连优先，百毫秒直出，免去镜像 403 导致的长时等待
        Net.markImageFail(avatar, "gh-proxy")
        val candidates = Net.imageCandidates("https://avatars.githubusercontent.com/u/9999?v=4")
        assertEquals(Net.DIRECT.id, candidates.first().first)
    }

    @Test fun directIsInInitialRaceWindow() {
        val candidates = listOf(
            "cdn1" to "https://cdn1.example.com/img.png",
            "cdn2" to "https://cdn2.example.com/img.png",
            "cdn3" to "https://cdn3.example.com/img.png",
            "cdn4" to "https://cdn4.example.com/img.png",
            "cdn5" to "https://cdn5.example.com/img.png",
            Net.DIRECT.id to "https://raw.githubusercontent.com/img.png"
        )
        val prioritized = ImageFetch.prioritizeRaceCandidates(candidates, "cdn2")
        assertEquals("cdn2", prioritized[0].first)
        assertEquals(Net.DIRECT.id, prioritized[1].first)
    }

    @Test fun exploreKeepsThePreferredRouteAndAnAlternativeWithinTwoSlots() {
        val direct = Net.DIRECT.id to raw
        val api = Net.GITHUB_API_ID to "https://api.github.com/repos/o/r/contents/photo.png"
        val cdn = "cdn" to "https://cdn.example.com/photo.png"
        val other = "other" to "https://other.example.com/photo.png"
        assertEquals(listOf(direct, cdn, api, other), ImageFetch.exploreCandidates(listOf(direct, api, cdn, other)))
        assertEquals(listOf(cdn, direct, other, api), ImageFetch.exploreCandidates(listOf(cdn, other, direct, api)))
        assertEquals(listOf(api, direct), ImageFetch.exploreCandidates(listOf(api, direct)))
        assertEquals(listOf(direct), ImageFetch.exploreCandidates(listOf(direct)))
    }

    @Test fun githubApiCandidateIsInInitialRaceWindow() {
        val candidates = listOf(
            "cdn1" to "https://cdn1.example.com/img.png",
            "cdn2" to "https://cdn2.example.com/img.png",
            "cdn3" to "https://cdn3.example.com/img.png",
            "cdn4" to "https://cdn4.example.com/img.png",
            "cdn5" to "https://cdn5.example.com/img.png",
            Net.GITHUB_API_ID to "https://api.github.com/repos/o/r/contents/img.png",
            Net.DIRECT.id to "https://raw.githubusercontent.com/o/r/main/img.png"
        )
        val prioritized = ImageFetch.prioritizeRaceCandidates(candidates, null)
        assertTrue(prioritized.take(4).any { it.first == Net.DIRECT.id })
        assertTrue(prioritized.take(4).any { it.first == Net.GITHUB_API_ID })
    }

    @Test fun githubApiContentsUrlEncodesSegmentsAndRef() {
        val raw = listOf("owner", "repo", "main", "docs", "Screenshot", "全键盘_下滑_light.jpg")
        val url = Net.githubApiContentsUrl(raw)
        assertTrue(url.startsWith("https://api.github.com/repos/owner/repo/contents/docs/Screenshot/"))
        assertTrue(url.contains("%E5%85%A8%E9%94%AE%E7%9B%98_%E4%B8%8B%E6%BB%91_light.jpg"))
        assertTrue(url.endsWith("?ref=main"))
    }

    @Test fun publicGitHubWorkflowBadgeUsesMirrorCandidatesWhilePrivateStaysDirect() {
        val prevMode = Net.rawMode
        try {
            Net.rawMode = 0
            val pubUrl = "https://github.com/public-owner/public-repo/actions/workflows/ci.yml/badge.svg"
            val pubCandidates = Net.imageCandidates(pubUrl)
            assertTrue("public workflow badge should include prefix mirrors", pubCandidates.size > 1)
            assertTrue(pubCandidates.any { it.first == Net.DIRECT.id && it.second == pubUrl })
            assertEquals("badge", Net.imageClass(pubUrl))

            Net.markPrivate("priv-owner/priv-repo")
            val privUrl = "https://github.com/priv-owner/priv-repo/actions/workflows/ci.yml/badge.svg"
            val privCandidates = Net.imageCandidates(privUrl)
            assertEquals(listOf(Net.DIRECT.id to privUrl), privCandidates)
        } finally {
            Net.rawMode = prevMode
        }
    }

    @Test fun camoWrappedGitHubBadgeExpandsCanonicalMirrorCandidates() {
        val prevMode = Net.rawMode
        try {
            Net.rawMode = 0
            val canonical = "https://github.com/public-owner/public-repo/actions/workflows/ci.yml/badge.svg"
            val hex = canonical.toByteArray(Charsets.UTF_8).joinToString("") { "%02x".format(it) }
            val camoUrl = "https://camo.githubusercontent.com/0123456789abcdef/$hex"
            val candidates = ImageFetch.raceCandidatesForTarget(camoUrl)
            assertTrue(candidates.any { it.second == camoUrl })
            assertTrue(candidates.any { it.second == canonical })
            assertTrue("camo-wrapped GitHub badge should expand mirror candidates", candidates.size > 2)
        } finally {
            Net.rawMode = prevMode
        }
    }
}

/** 内置节点列表要保持可用：下线节点留在列表里会让测速和图片回退白等一轮超时 */
class NetBuiltinNodesTest {
    @Test fun everyBuiltinNodeHasAHttpsBaseExceptDirect() {
        Net.builtins.forEach {
            if (it.type == NodeType.Direct) assertEquals("", it.base) else assertTrue(it.base.startsWith("https://"))
        }
    }

    @Test fun defaultNodesExistInBuiltins() {
        // 默认值只能在 builtins 里，否则 rawNode()/dlNode() 会一直回退到其它节点
        assertTrue(Net.nodes.any { it.id == "jsd-gcore" && it.type == NodeType.JsDelivr })
        assertTrue(Net.nodes.any { it.id == "gh-proxy" && it.type == NodeType.Prefix })
    }

    @Test fun unpublishedNodeIsGone() {
        assertTrue(Net.builtins.none { it.base.contains("jasonzeng") })
    }

    @Test fun downloadDefaultsToAPrefixProxy() {
        // 下载必须走能转发 release 资源的代理节点；jsDelivr 不支持二进制资源
        assertEquals(NodeType.Prefix, Net.dlNode().type)
    }
}
