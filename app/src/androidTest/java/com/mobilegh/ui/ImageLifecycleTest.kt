package com.mobilegh.ui

import android.graphics.Bitmap
import android.util.Base64
import android.util.LruCache
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mobilegh.data.ImageFetch
import com.mobilegh.i18n.tr
import com.mobilegh.nav.LocalNav
import com.mobilegh.nav.Navigator
import com.mobilegh.ui.components.HtmlView
import com.mobilegh.ui.components.ImageViewerHost
import com.mobilegh.ui.components.Images
import com.mobilegh.ui.components.NetImage
import com.mobilegh.ui.components.ImageViewer
import com.mobilegh.ui.components.ZoomImage
import com.mobilegh.ui.theme.MobileGhTheme
import java.io.ByteArrayOutputStream
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ImageLifecycleTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val animatedGif = "R0lGODlhDAAIAIEAAP8AAAAAAAAAAAAAACH/C05FVFNDQVBFMi4wAwEAAAAh+QQAHgAAACwAAAAADAAIAAAIEgABCBxIsKDBgwgTKlzIsGHBgAAh+QQBHgABACwAAAAADAAIAIEAAP8AAAAAAAAAAAAIEgABCBxIsKDBgwgTKlzIsGHBgAA7"
    private val stillGif = Base64.decode("R0lGODlhAQABAIAAAAAAAP///ywAAAAAAQABAAACAUwAOw==", Base64.DEFAULT)

    @Test fun tallReadmePreviewKeepsTheOriginalWidthDespiteACachedThumbnail() {
        val bitmap = Bitmap.createBitmap(607, 2317, Bitmap.Config.ARGB_8888)
        val bytes = ByteArrayOutputStream().use { output ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
            bitmap.recycle()
            output.toByteArray()
        }
        LoopbackApi.media { LoopbackApi.Response(200, "image/png", bytes) }.use { server ->
            val source = "${server.base}/${UUID.randomUUID()}.png"
            val thumbnail = kotlinx.coroutines.runBlocking { requireNotNull(Images.load(source, 1024)) }
            assertTrue(thumbnail.width < 200)
            val nav = Navigator()
            try {
                compose.setContent {
                    CompositionLocalProvider(LocalNav provides nav) {
                        MobileGhTheme {
                            HtmlView("""<p align="center"><img src="$source" alt="flow" width="340"></p>""", allowTranslation = false)
                        }
                    }
                }
                compose.waitUntil(5_000) { compose.onNodeWithContentDescription("flow").isDisplayed() }
                val preview = requireNotNull(Images.cached(source, 64, fitWidth = true))
                assertEquals(607, preview.width)
                assertEquals(2317, preview.height)
                assertEquals(1, server.requests.size)
            } finally {
                compose.runOnUiThread { nav.dispose() }
            }
        }
    }

    @Test fun veryTallPreviewRespectsPixelAndEdgeLimits() {
        val svg = """<svg xmlns="http://www.w3.org/2000/svg" width="600" height="16000"></svg>"""
        val preview = requireNotNull(Images.decode(svg.toByteArray(), 1024, fitWidth = true))
        assertTrue(preview.width * preview.height <= 4_194_304)
        assertTrue(preview.height in 8000..8192)
    }

    @Test fun singleTapOpensThenClosesTheFullScreenPhoto() = withViewer {
        closeWithTap()
    }

    @Test fun widePhotoCannotBeDraggedOffScreenVerticallyAfterZoom() {
        val photo = Bitmap.createBitmap(600, 100, Bitmap.Config.ARGB_8888)
        photo.eraseColor(android.graphics.Color.RED)
        val bytes = ByteArrayOutputStream().use { output ->
            photo.compress(Bitmap.CompressFormat.PNG, 100, output)
            photo.recycle()
            output.toByteArray()
        }
        withViewer(bytes = bytes) {
            val viewer = compose.onNode(isDialog())
            viewer.performTouchInput { doubleClick() }
            compose.mainClock.advanceTimeBy(350)
            viewer.performTouchInput { swipeUp() }
            compose.waitForIdle()
            val frame = viewer.captureToImage().toPixelMap()
            assertEquals(Color.Red, frame[frame.width / 2, frame.height / 2])
            closeWithTap()
        }
    }

    @Test fun bothEndsOfATallPhotoRemainReachableWhenZoomed() {
        val photo = Bitmap.createBitmap(100, 600, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(photo)
        val paint = android.graphics.Paint()
        photo.eraseColor(android.graphics.Color.WHITE)
        paint.color = android.graphics.Color.RED
        canvas.drawRect(0f, 0f, 100f, 160f, paint)
        paint.color = android.graphics.Color.BLUE
        canvas.drawRect(0f, 440f, 100f, 600f, paint)
        val bytes = ByteArrayOutputStream().use { output ->
            photo.compress(Bitmap.CompressFormat.PNG, 100, output)
            photo.recycle()
            output.toByteArray()
        }
        withViewer(bytes = bytes) {
            val viewer = compose.onNode(isDialog())
            viewer.performTouchInput { doubleClick() }
            compose.mainClock.advanceTimeBy(350)
            repeat(4) { viewer.performTouchInput { swipeDown() } }
            val top = viewer.captureToImage().toPixelMap()
            assertEquals(Color.Red, top[top.width / 2, top.height / 3])
            repeat(7) { viewer.performTouchInput { swipeUp() } }
            val bottom = viewer.captureToImage().toPixelMap()
            assertEquals(Color.Blue, bottom[bottom.width / 2, bottom.height * 2 / 3])
            closeWithTap()
        }
    }

    @Test fun doubleTapZoomsAndResetsAndPinchingDoesNotDismiss() = withViewer {
        val viewer = compose.onNode(isDialog())
        fun expectColor(color: Color) {
            compose.waitUntil(3_000) {
                val frame = viewer.captureToImage().toPixelMap()
                val sample = frame.width / 2 + minOf(frame.width, frame.height) / 6
                frame[sample, frame.height / 2] == color
            }
        }
        expectColor(Color.Blue)
        viewer.performTouchInput { doubleClick() }
        expectColor(Color.Red)
        viewer.performTouchInput { doubleClick() }
        expectColor(Color.Blue)
        viewer.performTouchInput {
            val spread = Offset(width * 0.06f, 0f)
            pinch(
                start0 = center - spread,
                start1 = center + spread,
                end0 = center - spread * 4f,
                end1 = center + spread * 4f,
            )
        }
        expectColor(Color.Red)
        viewer.performTouchInput { swipeLeft() }
        closeWithTap()
    }

    @Test fun gifRecognizesDoubleTapBeforeClosingOnASingleTap() {
        withViewer("gif", stillGif) {
            compose.onNode(isDialog()).performTouchInput { doubleClick() }
            compose.mainClock.advanceTimeBy(500)
            compose.onNode(isDialog()).assertIsDisplayed()
            closeWithTap()
        }
    }

    @Test fun extensionlessGifKeepsPlayingWhenZoomedAndReopened() = checkReadmeAnimation("", animatedGif)

    @Test fun linkedExtensionlessGifSavesTheOriginalAnimationToPictures() = checkGalleryGif(large = false)

    @Test fun oversizedGifStreamsOnceAndSavesEveryByteToPictures() = checkGalleryGif(large = true)

    private fun checkGalleryGif(large: Boolean) {
        assumeTrue(android.os.Build.VERSION.SDK_INT >= 29)
        val original = Base64.decode(animatedGif, Base64.DEFAULT)
        // Extend the two-frame GIF with a legal comment containing 255-byte sub-blocks.
        val bytes = if (!large) original else {
            val start = original.size - 1
            val body = 24 * 1024 * 1024
            ByteArray(start + body + 4).also { out ->
                original.copyInto(out, endIndex = start)
                out[start] = 0x21
                out[start + 1] = 0xfe.toByte()
                for (i in 0 until body step 256) out[start + 2 + i] = 0xff.toByte()
                out[out.lastIndex] = 0x3b
            }
        }
        val name = "motion-" + UUID.randomUUID()
        val resolver = compose.activity.contentResolver
        val collection = android.provider.MediaStore.Images.Media.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY)
        fun findSaved(): android.net.Uri? = resolver.query(
            collection, arrayOf("_id"), "_display_name LIKE ? AND is_pending=0", arrayOf("$name%.gif"), null,
        )?.use { if (it.moveToFirst()) android.content.ContentUris.withAppendedId(collection, it.getLong(0)) else null }
        LoopbackApi.media { LoopbackApi.Response(200, "application/octet-stream", bytes) }.use { server ->
            val source = "${server.base}/$name"
            val nav = Navigator()
            compose.setContent {
                CompositionLocalProvider(LocalNav provides nav) {
                    MobileGhTheme {
                        HtmlView("""<a href="${server.base}/watch"><img src="$source" alt="motion" width="100%"></a>""",
                            Modifier.testTag("motion"), linkedImagesOpenLink = true, allowTranslation = false)
                        ImageViewerHost()
                    }
                }
            }
            try {
                compose.waitUntil(20_000) {
                    compose.runOnIdle { findView<android.widget.ImageView>(compose.activity.window.decorView)
                        ?.drawable is android.graphics.drawable.AnimatedImageDrawable }
                }
                val thumbnail = compose.onNodeWithTag("motion")
                assertFramesChange(thumbnail)
                openThumbnail(thumbnail)
                assertEquals(source, ImageViewer.url)
                compose.onNodeWithText(tr("保存到相册")).performClick()
                compose.waitUntil(15_000) { findSaved() != null }
                val uri = checkNotNull(findSaved())
                assertEquals("image/gif", resolver.getType(uri))
                resolver.openInputStream(uri)!!.use { stream ->
                    val buf = ByteArray(65536)
                    var offset = 0
                    while (true) {
                        val size = stream.read(buf)
                        if (size < 0) break
                        assertTrue(java.util.Arrays.equals(bytes, offset, offset + size, buf, 0, size))
                        offset += size
                    }
                    assertEquals(bytes.size, offset)
                }
                assertEquals(listOf("GET /$name"), server.requests)
            } finally {
                findSaved()?.let { resolver.delete(it, null, null) }
                compose.runOnUiThread { ImageViewer.close(); nav.dispose() }
            }
        }
    }

    @Test fun linkedPosterDoesNotReplacePlayingGif() {
        assumeTrue(android.os.Build.VERSION.SDK_INT >= 28)
        checkReadmeAnimation(".gif", animatedGif, linkedPoster = true)
    }

    @Test fun singleFrameGifThumbnailStillOpensLinkedPhoto() {
        LoopbackApi.media { path ->
            if (path.endsWith(".png")) LoopbackApi.Response(200, "image/png", stripedPhoto())
            else LoopbackApi.Response(200, "image/gif", stillGif)
        }.use { server ->
            val photo = "${server.base}/photo.png"
            withReadmeThumbnail("${server.base}/thumb.gif", photo) { thumbnail ->
                openThumbnail(thumbnail)
                assertEquals(photo, ImageViewer.url)
                closeWithTap()
            }
        }
    }

    @Test fun filePreviewKeepsPlayingGifAfterClosingViewerAndZooming() {
        assumeTrue(android.os.Build.VERSION.SDK_INT >= 28)
        withViewer("gif", Base64.decode(animatedGif, Base64.DEFAULT)) {
            closeWithTap()
            val file = compose.onNodeWithTag("thumbnail")
            assertFramesChange(file)
            file.performTouchInput { doubleClick() }
            compose.mainClock.advanceTimeBy(350)
            assertFramesChange(file)
        }
    }

    @Test fun pinchedGifResumesAfterReturningToForeground() {
        withViewer("gif", Base64.decode(animatedGif, Base64.DEFAULT)) {
            val viewer = compose.onNode(isDialog())
            viewer.performTouchInput {
                val spread = Offset(width * 0.08f, 0f)
                pinch(center - spread, center + spread, center - spread * 3f, center + spread * 3f)
            }
            assertFramesChange(viewer)
            compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
            compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
            assertFramesChange(viewer)
            closeWithTap()
        }
    }

    @Test fun animatedWebpAtGifUrlKeepsPlayingWhenZoomedAndReopened() = checkReadmeAnimation(
        ".gif",
        "UklGRoQAAABXRUJQVlA4WAoAAAACAAAACwAABwAAQU5JTQYAAAAAAAAAAABBTk1GKAAAAAAAAAAAAAsAAAcAACwBAAJWUDhMDwAAAC8LwAEABxD9j/4HIqL/AQBBTk1GKAAAAAAAAAAAAAsAAAcAACwBAABWUDhMDwAAAC8LwAEABxDR//4HIqL/AQA=",
    )

    private fun checkReadmeAnimation(suffix: String, encoded: String, linkedPoster: Boolean = false) {
        val bytes = Base64.decode(encoded, Base64.DEFAULT)
        LoopbackApi.media { path ->
            if (path.endsWith(".png")) LoopbackApi.Response(200, "image/png", stripedPhoto())
            else LoopbackApi.Response(200, "image/gif", bytes)
        }.use { server ->
            val source = "${server.base}/${UUID.randomUUID()}$suffix"
            val poster = if (linkedPoster) "${server.base}/poster.png" else null
            withReadmeThumbnail(source, poster) { thumbnail ->
                if (android.os.Build.VERSION.SDK_INT >= 28) assertFramesChange(thumbnail)
                repeat(2) {
                    openThumbnail(thumbnail)
                    assertEquals(source, ImageViewer.url)
                    assertEquals(poster, ImageViewer.linkUrl)
                    val viewer = compose.onNode(isDialog())
                    assertFramesChange(viewer)
                    viewer.performTouchInput { doubleClick() }
                    compose.mainClock.advanceTimeBy(350)
                    assertFramesChange(viewer)
                    closeWithTap()
                }
                if (android.os.Build.VERSION.SDK_INT >= 28) assertFramesChange(thumbnail)
                assertEquals(1, server.requests.size)
            }
        }
    }

    private fun withReadmeThumbnail(source: String, link: String?, check: (SemanticsNodeInteraction) -> Unit) {
        val nav = Navigator()
        val image = """<img src="$source" alt="thumbnail" width="100%">"""
        val html = if (link != null) """<a href="$link">$image</a>""" else image
        compose.setContent {
            CompositionLocalProvider(LocalNav provides nav) {
                MobileGhTheme {
                    HtmlView(html, Modifier.testTag("readme"), allowTranslation = false)
                    ImageViewerHost()
                }
            }
        }
        try {
            compose.waitUntil(5_000) { Images.cached(source, 64, fitWidth = true) != null }
            compose.waitForIdle()
            check(compose.onNodeWithTag("readme"))
        } finally {
            compose.runOnUiThread {
                ImageViewer.close()
                nav.dispose()
            }
        }
    }

    private fun assertFramesChange(node: SemanticsNodeInteraction) {
        val seen = mutableSetOf<Color>()
        compose.waitUntil(5_000) {
            val frame = node.captureToImage().toPixelMap()
            seen += frame[frame.width / 2, frame.height / 2]
            Color.Red in seen && Color.Blue in seen
        }
    }

    @Test fun longPressTogglesControlsWithoutDismissing() = withViewer {
        val viewer = compose.onNode(isDialog())
        viewer.performTouchInput { longClick() }
        compose.onNodeWithText(tr("保存到相册")).assertDoesNotExist()
        viewer.performTouchInput { longClick() }
        compose.onNodeWithText(tr("保存到相册")).assertIsDisplayed()
        closeWithTap()
    }

    private fun closeWithTap() {
        compose.onNode(isDialog()).performTouchInput { click() }
        compose.waitUntil(2_000) { ImageViewer.url == null }
        compose.onNode(isDialog()).assertDoesNotExist()
    }

    private fun openThumbnail(thumbnail: SemanticsNodeInteraction) {
        thumbnail.performTouchInput { click() }
        compose.waitUntil(8_000) {
            compose.onAllNodesWithText(tr("保存到相册")).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun withViewer(format: String = "png", bytes: ByteArray = stripedPhoto(), check: () -> Unit) {
        LoopbackApi.media { LoopbackApi.Response(200, "image/$format", bytes) }.use { server ->
            val source = "${server.base}/${UUID.randomUUID()}.$format"
            compose.setContent {
                MobileGhTheme {
                    ZoomImage(source, Modifier.size(80.dp).testTag("thumbnail"))
                    ImageViewerHost()
                }
            }
            try {
                openThumbnail(compose.onNodeWithTag("thumbnail"))
                assertEquals(source, ImageViewer.url)
                check()
            } finally {
                compose.runOnUiThread { ImageViewer.close() }
            }
        }
    }

    private fun stripedPhoto(): ByteArray {
        val bitmap = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.BLUE)
        android.graphics.Canvas(bitmap).drawRect(40f, 0f, 60f, 100f, android.graphics.Paint().apply {
            color = android.graphics.Color.RED
        })
        return ByteArrayOutputStream().use { output ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
            bitmap.recycle()
            output.toByteArray()
        }
    }

    @Test fun changingUrlReplacesTheBitmapAndNullClearsIt() {
        val first = "https://example.invalid/first.png"
        val second = "https://example.invalid/second.png"
        val url = mutableStateOf<String?>(first)
        // Seed only the real memory cache; this test performs no network requests.
        @Suppress("UNCHECKED_CAST")
        val cache = Images::class.java.getDeclaredField("mem").apply { isAccessible = true }
            .get(Images) as LruCache<String, ImageBitmap>
        fun bitmap(color: Int) = android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888)
            .apply { eraseColor(color) }.asImageBitmap()
        val maxDim = (40 * compose.activity.resources.displayMetrics.density).toInt().coerceIn(64, 2048)
        val firstKey = "${ImageFetch.cacheKey(first)}#$maxDim"
        val secondKey = "${ImageFetch.cacheKey(second)}#$maxDim"
        cache.put(firstKey, bitmap(android.graphics.Color.RED))
        cache.put(secondKey, bitmap(android.graphics.Color.BLUE))
        try {
            compose.setContent { MobileGhTheme { NetImage(url.value, Modifier.size(40.dp).testTag("image"), placeholder = false) } }
            fun pixel() = compose.onNodeWithTag("image").captureToImage().toPixelMap().let { it[it.width / 2, it.height / 2] }
            assertEquals(Color.Red, pixel())
            compose.runOnIdle { url.value = second }
            assertEquals(Color.Blue, pixel())
            compose.runOnIdle { url.value = null }
            org.junit.Assert.assertNotEquals(Color.Blue, pixel())
        } finally {
            cache.remove(firstKey)
            cache.remove(secondKey)
        }
    }

    @Test fun zoomImageTapUsesTheCurrentUrlAfterRecomposition() {
        val url = mutableStateOf("https://example.invalid/first.png")
        compose.setContent { MobileGhTheme { ZoomImage(url.value, Modifier.size(80.dp).testTag("zoom")) } }
        compose.runOnIdle { url.value = "https://example.invalid/second.png" }
        try {
            compose.onNodeWithTag("zoom").performTouchInput { click() }
            compose.waitUntil(2_000) { ImageViewer.url != null }
            compose.runOnIdle { assertEquals("https://example.invalid/second.png", ImageViewer.url) }
        } finally {
            compose.runOnIdle { ImageViewer.close() }
        }
    }
}
