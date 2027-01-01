package com.mobilegh.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ImageContentTest {
    @Test fun progressiveCoverStopsAtACompleteScanAndOrdinaryJpegStaysIntact() {
        // APP 段内含伪标记，扫描间包含转义 FF 和重启标记，都不能作为截断位置。
        val header = byteArrayOf(-1, -40, -1, -31, 0, 6, -1, -38, -1, -39,
            -1, -62, 0, 11, 8, 3, 32, 5, 0, 1, 1, 17, 0)
        val scan = byteArrayOf(-1, -38, 0, 8, 1, 1, 0, 0, 0, 1, 10, -1, 0, 5, -1, -48, 7)
        val prefix = header + scan + scan + scan + scan
        val progressive = prefix + scan + ByteArray(160_000) + byteArrayOf(-1, -39)
        val input = progressive.inputStream()
        val probe = CoverPrefix()
        val bytes = checkNotNull(ImageContent.readLimited(input, progressive.size,
            contentLength = progressive.size.toLong(), cover = probe))
        assertTrue(probe.partial && input.available() > progressive.size / 2)
        assertArrayEquals(prefix + byteArrayOf(-1, -39), bytes)
        val split = CoverPrefix()
        val incremental = (2..bytes.size + 100).firstNotNullOf { split.jpeg(progressive, it) }
        assertArrayEquals(bytes, incremental)
        val original = progressive.copyOf().apply { this[11] = -64 }
        val full = CoverPrefix()
        assertArrayEquals(original, ImageContent.readLimited(original.inputStream(), original.size, cover = full))
        assertFalse(full.partial)
        assertArrayEquals(progressive, ImageContent.readLimited(progressive.inputStream(), progressive.size))
    }

    @Test fun mirrorErrorPagesAreRejectedEvenWithAnImageExtension() {
        listOf(
            "<!doctype html><html>upstream failed</html>",
            "\uFEFF<!-- proxy error --><html>try again</html>",
            "upstream temporarily unavailable",
            "{\"error\":\"rate limited\"}",
        ).forEach { assertNull(ImageContent.mimeOf("https://mirror.test/photo.png", it.toByteArray())) }
    }

    @Test fun actualContentDeterminesTypeInsteadOfTheUrlExtension() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0, 0, 0, 0)
        assertEquals("image/png", ImageContent.mimeOf("https://mirror.test/photo.jpg", png))
        assertEquals("image/svg+xml", ImageContent.mimeOf("https://mirror.test/image", "\uFEFF<?xml version=\"1.0\"?><!-- icon --><svg xmlns=\"http://www.w3.org/2000/svg\"></svg>".toByteArray()))
        assertNull(ImageContent.mimeOf("https://mirror.test/image.svg", "<html><svg></svg></html>".toByteArray()))
    }

    @Test fun unknownLengthStreamsHaveAHardLimit() {
        assertNull(ImageContent.readLimited(ByteArray(65).inputStream(), 64))
        val exactly = ByteArray(64) { it.toByte() }
        assertArrayEquals(exactly, ImageContent.readLimited(exactly.inputStream(), 64))
    }

    @Test fun imageBufferGrowthPreservesEveryByteAndChecksDeclaredLength() {
        for (size in listOf(0, 1, 8191, 8192, 8193, 16384, 32769, 100000)) {
            val bytes = ByteArray(size) { (it * 17).toByte() }
            assertArrayEquals(bytes, ImageContent.readLimited(bytes.inputStream(), size))
            assertArrayEquals(bytes, ImageContent.readLimited(bytes.inputStream(), size + 1, contentLength = size.toLong()))
            assertNull(ImageContent.readLimited(bytes.inputStream(), size + 1, contentLength = size + 1L))
            if (size > 0) assertNull(ImageContent.readLimited(bytes.inputStream(), size, contentLength = size - 1L))
        }
        val input = ByteArray(1).inputStream()
        assertNull(ImageContent.readLimited(input, 8192, contentLength = Long.MAX_VALUE))
        assertEquals(1, input.available())
    }

    @Test fun imageQueryEndsAtTheFragment() {
        assertEquals(Triple("example.org", "/img", null),
            ImageContent.parseUrl("https://example.org:443/img#section?other"))
        assertEquals(Triple("example.org", "/img", "x=1&y=2"),
            ImageContent.parseUrl("https://example.org/img?x=1&y=2#section"))
    }

    @Test fun blobNormalizationKeepsSignedQueryAndEncodedPaths() {
        assertEquals(
            "https://raw.githubusercontent.com/owner/repo/main/docs/my%20photo.png?token=example&raw=true",
            ImageContent.normalize("https://github.com/owner/repo/blob/main/docs/my%20photo.png?token=example&raw=true"),
        )
        val attachment = "https://private-user-images.githubusercontent.com/1/image.png?jwt=example"
        assertEquals(attachment, ImageContent.normalize(attachment))
    }

    @Test fun parseDataUriHandlesBase64SvgLogoFromShieldsBadges() {
        // Shields.io Safari badge logo
        val safariDataUri = "data:image/svg+xml;base64,PHN2ZyBmaWxsPSJ3aGl0ZSIgcm9sZT0iaW1nIiB2aWV3Qm94PSIwIDAgMjQgMjQiIHhtbG5zPSJodHRwOi8vd3d3LnczLm9yZy8yMDAwL3N2ZyI+PHRpdGxlPlNhZmFyaTwvdGl0bGU+PC9zdmc+"
        val parsed = ImageContent.parseDataUri(safariDataUri)
        org.junit.Assert.assertNotNull(parsed)
        assertEquals("image/svg+xml", parsed?.mime)
        assertEquals(true, parsed?.isSvg)
        assertEquals(true, parsed?.bytes?.toString(Charsets.UTF_8)?.contains("<title>Safari</title>"))
    }

    @Test fun parseDataUriHandlesUrlEncodedSvg() {
        val encodedUri = "data:image/svg+xml,%3Csvg%20xmlns%3D%22http%3A%2F%2Fwww.w3.org%2F2000%2Fsvg%22%3E%3Ctitle%3EAndroid%3C%2Ftitle%3E%3C%2Fsvg%3E"
        val parsed = ImageContent.parseDataUri(encodedUri)
        org.junit.Assert.assertNotNull(parsed)
        assertEquals("image/svg+xml", parsed?.mime)
        assertEquals(true, parsed?.isSvg)
        assertEquals(true, parsed?.bytes?.toString(Charsets.UTF_8)?.contains("<title>Android</title>"))
    }

    @Test fun parseDataUriHandlesBase64Png() {
        // 1x1 transparent PNG
        val pngDataUri = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNkYAAAAAYAAjCB0C8AAAAASUVORK5CYII="
        val parsed = ImageContent.parseDataUri(pngDataUri)
        org.junit.Assert.assertNotNull(parsed)
        assertEquals("image/png", parsed?.mime)
        assertEquals(false, parsed?.isSvg)
        assertEquals("image/png", ImageContent.mimeOf("", parsed?.bytes))
    }

    @Test fun parseDataUriRejectsMalformedUris() {
        assertNull(ImageContent.parseDataUri("https://example.com/not-data.png"))
        assertNull(ImageContent.parseDataUri("data:no-comma"))
        assertNull(ImageContent.parseDataUri("data:image/svg+xml;base64,???not_base64!!!"))
    }

    @Test fun parseUrlHandlesCjkAndSpacesWithoutThrowing() {
        val url = "https://raw.githubusercontent.com/owner/repo/main/docs/Screenshot/全键盘_下滑_light.jpg"
        val parsed = ImageContent.parseUrl(url)
        org.junit.Assert.assertNotNull(parsed)
        assertEquals("raw.githubusercontent.com", parsed?.first)
        assertEquals("/owner/repo/main/docs/Screenshot/全键盘_下滑_light.jpg", parsed?.second)
        assertNull(parsed?.third)

        val urlWithQuery = "https://github.com/a/b/blob/main/path with space/图 片.png?raw=true&token=abc#hash"
        val parsedWithQuery = ImageContent.parseUrl(urlWithQuery)
        org.junit.Assert.assertNotNull(parsedWithQuery)
        assertEquals("github.com", parsedWithQuery?.first)
        assertEquals("/a/b/blob/main/path with space/图 片.png", parsedWithQuery?.second)
        assertEquals("raw=true&token=abc", parsedWithQuery?.third)

        val normalized = ImageContent.normalize(urlWithQuery)
        assertEquals("https://raw.githubusercontent.com/a/b/main/path with space/图 片.png?raw=true&token=abc", normalized)
    }

    @Test fun isAnimatedImageDetectsGifAndAnimatedWebpOnly() {
        val gif89a = "GIF89a\u0001\u0000\u0001\u0000\u0000\u0000\u0000".toByteArray(Charsets.ISO_8859_1)
        val gif87a = "GIF87a\u0001\u0000\u0001\u0000\u0000\u0000\u0000".toByteArray(Charsets.ISO_8859_1)
        val animWebp = "RIFF\u0020\u0000\u0000\u0000WEBPVP8X\u000a\u0000\u0000\u0000\u0002\u0000\u0000\u0000ANIM\u0006\u0000".toByteArray(Charsets.ISO_8859_1)
        val staticWebp = "RIFF\u0010\u0000\u0000\u0000WEBPVP8 \u0004\u0000\u0000\u0000xxxx".toByteArray(Charsets.ISO_8859_1)
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0, 0, 0, 0)
        org.junit.Assert.assertTrue(ImageContent.isAnimatedImage(gif89a))
        org.junit.Assert.assertTrue(ImageContent.isAnimatedImage(gif87a))
        org.junit.Assert.assertTrue(ImageContent.isAnimatedImage(animWebp))
        org.junit.Assert.assertFalse(ImageContent.isAnimatedImage(staticWebp))
        org.junit.Assert.assertFalse(ImageContent.isAnimatedImage(png))
    }

    @Test fun isAnimatedSvgDetectsSmilKeyframesCssVarsAndExtractsAspectRatio() {
        val smilSvg = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 423 170"><rect width="10" height="10"><animate attributeName="opacity" values="0;1" dur="1s"/></rect></svg>""".toByteArray()
        val snakeSvg = """<svg viewBox="-16 -32 880 192" xmlns="http://www.w3.org/2000/svg"><style>:root{--c1:#f0cf8f}@keyframes c0{5%{fill:var(--c1)}}</style></svg>""".toByteArray()
        val staticSvg = """<svg xmlns="http://www.w3.org/2000/svg" width="80" height="20"><rect width="80" height="20" fill="#0969da"/></svg>""".toByteArray()
        org.junit.Assert.assertTrue(ImageContent.isAnimatedSvg(smilSvg))
        org.junit.Assert.assertTrue(ImageContent.isAnimatedSvg(snakeSvg))
        org.junit.Assert.assertFalse(ImageContent.isAnimatedSvg(staticSvg))
        assertEquals(423f / 170f, ImageContent.svgAspectRatio(smilSvg)!!, 0.01f)
        assertEquals(880f / 192f, ImageContent.svgAspectRatio(snakeSvg)!!, 0.01f)
        assertEquals(4f, ImageContent.svgAspectRatio(staticSvg)!!, 0.01f)
    }

    @Test fun responsiveSvgNeedsCssLayoutEvenWithoutAnimation() {
        val css = """<svg width="100%" height="76"><style>g {transform: translate(50%, 38px)} @media(max-width:90px) { text {font-size:11px} }</style></svg>""".toByteArray()
        assertTrue(ImageContent.requiresSvgWebView(css))
        assertFalse(ImageContent.isAnimatedSvg(css))
        assertFalse(ImageContent.requiresSvgWebView("""<svg width="80" height="20"><rect width="80" height="20"/></svg>""".toByteArray()))
    }
}
