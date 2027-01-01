package com.mobilegh.ui.components

import org.junit.Assert.*
import org.junit.Test

class ReadmeMediaTest {
    private fun blocks(html: String) = HtmlParser.parse(html, "https://github.com/org/project/blob/main/").blocks

    @Test fun linkedDemoPicksTheOnlyVideoInItsOwnCaptionAndKeepsLinks() {
        fun demo(name: String) = """
            <p><a href="https://demo.example.org/#$name"><img src="demo/$name.jpg" alt="Play demo"></a></p>
            <p><a href="https://demo.example.org/#$name"><strong>Watch with captions</strong></a>
            · <a href="https://demo.example.org/$name.mp4?key=a%2Bb&amp;t=7">Download MP4</a>
            · <a href="#tests">Tests</a></p>
        """
        val list = blocks(demo("shopping") + demo("night"))
        assertEquals(4, list.size)
        val first = list[0] as HtmlBlock.Video
        assertEquals("https://demo.example.org/shopping.mp4?key=a%2Bb&t=7", first.src)
        assertEquals("https://demo.example.org/#shopping", first.watchUrl)
        assertEquals("https://github.com/org/project/blob/main/demo/shopping.jpg", first.poster)
        assertEquals(listOf(first.watchUrl, first.src, "#tests"), (list[1] as HtmlBlock.Paragraph).inlines
            .filterIsInstance<Inline.Text>().mapNotNull { it.style.link })
        val second = list[2] as HtmlBlock.Video
        assertEquals("https://demo.example.org/night.mp4?key=a%2Bb&t=7", second.src)
        assertEquals(listOf(first.poster, second.poster), HtmlParser.extractImageUrls(list))
    }

    @Test fun doesNotGuessFromUnrelatedPagesOrMultipleDownloads() {
        val poster = """<p><a href="https://demo.example.org/#a"><img src="screen.png"></a></p>"""
        val link = """<a href="https://demo.example.org/#a">Watch</a>"""
        val other = link.replace("#a", "#b")
        val download = """<a href="clip.mp4">MP4</a>"""
        for (caption in listOf(
            """<p>$download</p>""", """<p>$other $download</p>""",
            """<p>$link $download <a href="other.mp4">Other</a></p>""",
            """<hr><p>$link $download</p>""",
        )) assertTrue(blocks(poster + caption).first() is HtmlBlock.Image)
    }

    @Test fun nativeSourcesRespectPosterRelativePathsAndAttachmentUrls() {
        val tag = blocks("""<video poster="p.jpg"><source src="file:///bad"><source src="videos/test clip.MP4?q=x%2Fy"></video>""").single() as HtmlBlock.Video
        assertEquals("https://github.com/org/project/raw/main/videos/test%20clip.MP4?q=x%2Fy", tag.src)
        assertTrue(tag.poster!!.endsWith("/p.jpg"))
        val raw = "https://github.com/user-attachments/assets/0d1965"
        assertEquals(raw, (blocks("""<video data-canonical-src="$raw"></video>""").single() as HtmlBlock.Video).src)
        assertEquals(raw, (blocks("""<a href="$raw">demo.mp4</a>""").single() as HtmlBlock.Video).src)
        assertTrue(blocks("""<a href="$raw">download.pdf</a>""").single() is HtmlBlock.Paragraph)
        assertTrue(blocks("""<img src="demo.webm">""").single() is HtmlBlock.Video)
        val thumb = blocks("""<a href="demo.webm"><img width="70%" src="test.jpg"></a>""").single() as HtmlBlock.Video
        assertTrue(thumb.src.endsWith("/raw/main/demo.webm"))
        assertTrue(thumb.poster!!.endsWith("/test.jpg"))
        assertTrue(blocks("<p>https://example.org/raw.mov</p>").single() is HtmlBlock.Video)
    }

    @Test fun blocksLocalAndScriptSourcesAndKeepsDownloadLinks() {
        for (url in listOf("file:///bad.mp4", "content://files/1.mp4", "javascript:window.open(1)", "data:video/mp4,abc")) {
            assertNull(readmeVideo(url, null, "", explicit = true))
        }
        assertNull(readmeVideo("https://example.org/?next=bad.mp4", null, ""))
        assertTrue(blocks("""<a href="demo.mp4">Download MP4</a>""").single() is HtmlBlock.Paragraph)
        assertTrue(blocks("""<a href="demo.mp4">first</a> and <a href="more">second</a>""").single() is HtmlBlock.Paragraph)
    }

    @Test fun youtubeEmbedsRetainOffsetsAndSkipUnrelatedDomains() {
        val video = blocks("""<p><a href="https://youtu.be/M7lc1UVf-VE?t=1m32s">Video</a></p>""").single() as HtmlBlock.YouTube
        assertEquals(92, video.startSeconds)
        val iframe = blocks("""<iframe src="//www.youtube-nocookie.com/embed/M7lc1UVf-VE?start=10"></iframe>""")
        assertEquals(10, (iframe.single() as HtmlBlock.YouTube).startSeconds)
        assertNull(readmeVideo("https://www.youtube.com.example.org/watch?v=M7lc1UVf-VE", null, ""))
        assertTrue(blocks("""<iframe src="https://player.vimeo.com/video/213"></iframe>""").single() is HtmlBlock.Paragraph)
        val html = youTubeEmbedHtml(video.id, "https://com.mobilegh", 92)
        assertTrue(html.contains("origin:'https://com.mobilegh'") && html.contains("start:92"))
        assertThrows(IllegalArgumentException::class.java) { youTubeEmbedHtml("bad'code", "https://com.mobilegh", 0) }
    }
}
