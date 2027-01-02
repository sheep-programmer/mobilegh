package com.mobilegh.ui.components

import com.mobilegh.data.TranslationDisplayMode
import com.mobilegh.data.TranslationEngine
import com.mobilegh.data.TranslationProviderKind
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentTranslationTest {
    @Test fun outlineReadsABoundedWindowAroundTheSectionBeingViewed() {
        assertEquals(emptyList<Int>(), readmeTitleBatches(0, 0))
        assertEquals(listOf(0, 12), readmeTitleBatches(700, -1))
        assertEquals(listOf(12, 24, 0), readmeTitleBatches(31, 15))
        assertEquals(listOf(696, 684), readmeTitleBatches(700, 699))
    }

    @Test fun outlineAndBodyUseOneBatchAndReparsedBlocksRenderFromMemory() = runBlocking {
        val html = """<h2 id="user-content-misc">Misc commands</h2><h3 id="keys">Key Management</h3><h2 id="misc-1">Misc commands</h2>"""
        val document = RepoReadmeDocument(html, "main", "", HtmlParser.parseCached(html, ""))
        val headings = readmeHeadings(html)
        val cache = TranslationParagraphCache()
        val engine = DocumentTranslation(document.parsed, "zh", cache, "user")
        val old = TranslationEngine.provider
        val server = MockWebServer()
        server.start()
        try {
            TranslationEngine.invalidateCaches()
            TranslationEngine.selectProvider(TranslationProviderKind.Google)
            TranslationEngine.googleEndpointOverride = server.url("/translate_a/t").toString()
            TranslationEngine.httpOverride = OkHttpClient()
            server.enqueue(MockResponse.Builder().body("""["杂项命令","密钥管理"]""").build())
            val titles = engine.translatedHeadings(document, headings)
            assertEquals(listOf("杂项命令", "密钥管理", "杂项命令"), titles.map { it.text })
            assertEquals(headings.map { it.anchor }, titles.map { it.anchor })
            val nodes = buildReadmeScrollbarNodes(titles, 4, 10, document::chunkFor)
            assertEquals(listOf(5, 6, 7), nodes.map { it.itemIndex })
            assertEquals(listOf("misc", "keys", "misc-1"), nodes.map { it.id })
            val original = requireNotNull(document.headingFor("misc"))
            val translated = engine.translate(original)
            assertEquals(1, server.requestCount)
            val rebuilt = original.copy(inlines = listOf(Inline.Text("Misc commands")))
            assertEquals(translated, cache.readBlock("user", "zh", rebuilt))
            assertEquals(null, cache.readBlock("other", "zh", rebuilt))
            assertEquals(null, cache.readBlock("user", "fr", rebuilt))
            assertEquals(null, cache.readBlock("user", "zh", rebuilt.copy(anchors = listOf("other"))))
            assertEquals(null, cache.readBlock("user", "zh", rebuilt.copy(inlines = listOf(Inline.Text("Edited")))))
        } finally {
            engine.close()
            TranslationEngine.selectProvider(old)
            TranslationEngine.httpOverride = null
            TranslationEngine.googleEndpointOverride = null
            TranslationEngine.invalidateCaches()
            server.close()
        }
    }

    @Test fun readmeParagraphsAndNumberedListRowsHaveIndependentStablePositions() {
        val list = HtmlBlock.ListBlock(true, 8, listOf(
            listOf(HtmlBlock.Paragraph(listOf(Inline.Text("First")))),
            listOf(HtmlBlock.Paragraph(listOf(Inline.Text("Second")))),
        ), listOf(false, true))
        val paragraph = HtmlBlock.Paragraph(listOf(Inline.Text("Paragraph")))
        val document = RepoReadmeDocument("", "main", "", ParsedHtml(listOf(paragraph, paragraph.copy(), list)))
        assertEquals(4, document.chunks.size)
        assertTrue(document.chunks.all { it.size == 1 })
        val rows = document.renderedBlocks.filterIsInstance<HtmlBlock.ListBlock>()
        assertEquals(listOf(8, 9), rows.map { it.start })
        assertEquals(listOf(false, true), rows.flatMap { it.taskItems })
    }

    @Test fun bilingualCaptionKeepsLinksWithoutRepeatingTheIllustrations() {
        val link = Inline.Text("打开编辑器", InlineStyle(link = "https://example.org"))
        val badge = Inline.Image("https://example.org/mit", "MIT", 80, 20, null)
        val title = HtmlBlock.Heading(2, emptyList(), listOf(Inline.Text("支持项目")))
        val source = HtmlBlock.Aligned(BlockAlign.Center, listOf(
            HtmlBlock.Paragraph(listOf(link, badge)), HtmlBlock.ImageRow(listOf(badge)), title,
            HtmlBlock.Image("portrait.webp", "portrait", 120, 120),
        ))
        assertEquals(listOf(HtmlBlock.Paragraph(listOf(link)), title), bilingualAlignedText(source).blocks)
        assertEquals(4, source.blocks.size)
    }

    @Test fun currentScreenStatusTracksVisibleResultsIndependentlyOfTheSwitch() {
        val page = PageTranslation(TranslationDisplayMode.Bilingual, syncedToGlobal = false)
        val other = PageTranslation(TranslationDisplayMode.Bilingual, syncedToGlobal = false)
        val first = Any()
        val second = Any()
        assertTrue(page.active)
        assertEquals(TranslationDisplayMode.Off, page.displayedMode)
        page.setTranslationVisible(first, true)
        page.setTranslationVisible(first, true)
        page.setTranslationVisible(second, true)
        assertEquals(TranslationDisplayMode.Bilingual, page.displayedMode)
        assertEquals(TranslationDisplayMode.Off, other.displayedMode)
        page.setTranslationVisible(first, false)
        page.setTranslationVisible(first, false)
        page.mode = TranslationDisplayMode.Translated
        assertEquals(TranslationDisplayMode.Translated, page.displayedMode)
        page.setTranslationVisible(second, false)
        assertEquals(TranslationDisplayMode.Off, page.displayedMode)
        page.mode = TranslationDisplayMode.Off
        page.setTranslationVisible(second, true)
        assertEquals(TranslationDisplayMode.Off, page.displayedMode)
    }

    @Test fun cosmeticChangesAndEmptyResponsesAreNotTranslations() {
        assertFalse(hasTranslationChange("GitHub", "GitHub"))
        assertFalse(hasTranslationChange("GitHub Actions", " github  actions. "))
        assertFalse(hasTranslationChange("Install", " "))
        assertTrue(hasTranslationChange("Install", "安装"))
    }

    @Test fun sameLanguageAndUnchangedResultsStayOriginalEvenOnCacheHits() = runBlocking {
        val original = HtmlBlock.Paragraph(listOf(Inline.Text("已经是中文")))
        val name = HtmlBlock.Paragraph(listOf(Inline.Text("GitHub")))
        val guide = HtmlBlock.Paragraph(listOf(Inline.Text("Getting started")))
        val parsed = ParsedHtml(listOf(original, name, guide))
        val cache = TranslationParagraphCache()
        cache.write(TranslationParagraphCache.Key("scope", "en", "zh", "GitHub"), "GitHub.")
        cache.write(TranslationParagraphCache.Key("scope", "en", "zh", "Getting started"), "入门指南")
        val engine = DocumentTranslation(parsed, "zh", cache, "scope")
        try {
            assertEquals(original, engine.translate(original))
            assertEquals(name, engine.translate(name))
            assertEquals(name, engine.tryTranslateCached(name))
            val result = engine.translate(guide) as HtmlBlock.Paragraph
            assertTrue((result.inlines.single() as Inline.Text).translated)
            assertEquals(result, engine.tryTranslateCached(guide))
        } finally {
            engine.close()
        }
    }

    @Test fun preservesHeadingIdsLinksCodeAndMediaWhileTranslatingProse() = runBlocking {
        val heading = HtmlBlock.Heading(2, listOf("installation"), listOf(Inline.Text("Installation")))
        val style = InlineStyle(link = "https://example.org/doc", bold = true)
        val code = Inline.Text("run ./install.sh", InlineStyle(code = true))
        val image = Inline.Image("https://example.org/cover.png", "Cover", 80, 60, "https://example.org/")
        val details = HtmlBlock.Details(false, listOf(Inline.Text("More")), listOf(HtmlBlock.Paragraph(listOf(code, image))))
        val alert = HtmlBlock.Alert("tip", "Tip", listOf(HtmlBlock.Paragraph(listOf(Inline.Text("Use bilingual mode")))))
        val list = HtmlBlock.ListBlock(false, 1, listOf(listOf(HtmlBlock.Paragraph(listOf(Inline.Text("  Guide @octocat for owner/repo v1.2.3  ", style))))))
        val codeBlock = HtmlBlock.Code("sh", "make install")

        val result = translateDocumentBlocks(listOf(heading, list, details, alert, codeBlock)) { if ("[XQ" in it) "broken marker" else "[$it]" }

        assertEquals(heading.copy(inlines = listOf(Inline.Text("[Installation]"))), result[0])
        assertEquals(list.copy(items = listOf(listOf(HtmlBlock.Paragraph(listOf(
            Inline.Text("  [Guide] @octocat [for] owner/repo v1.2.3  ", style),
        ))))), result[1])
        assertEquals(details.copy(summary = listOf(Inline.Text("[More]"))), result[2])
        assertEquals(alert.copy(children = listOf(HtmlBlock.Paragraph(listOf(Inline.Text("[Use bilingual mode]"))))), result[3])
        assertEquals(codeBlock, result[4])
    }

    @Test fun translatesFormattedSentenceAsOneRunAndRestoresProtectedText() = runBlocking {
        val link = InlineStyle(bold = true, link = "https://github.com/owner/repo")
        val code = Inline.Text("git pull", InlineStyle(code = true))
        val block = HtmlBlock.Paragraph(listOf(
            Inline.Text("For owner/repo v1.2.3, read the "),
            Inline.Text("upgrade guide", link),
            Inline.Text(" before running "),
            code,
            Inline.Text("."),
        ))
        val requests = mutableListOf<String>()
        val result = translateDocumentBlocks(listOf(block)) { input ->
            requests += input
            "运行［xq 4 x］之前，请先阅读 [XQ0X] [XQ1X] 的 [XQ2X]升级指南[XQ3X]。"
        }

        assertEquals(listOf("For [XQ0X] [XQ1X], read the [XQ2X]upgrade guide[XQ3X] before running [XQ4X]."), requests)
        assertEquals(listOf(HtmlBlock.Paragraph(listOf(
            Inline.Text("运行"),
            code,
            Inline.Text("之前，请先阅读 owner/repo v1.2.3 的 "),
            Inline.Text("升级指南", link),
            Inline.Text("。"),
        ))), result)
    }

    @Test fun paragraphLanguageOverridesDocumentLanguageAndFallsBackOnlyWhenUncertain() = runBlocking {
        val sample = translationLanguageSample(sequenceOf("@octocat owner/repo v1.2.3", "Read the upgrade guide."))
        assertEquals("Read the upgrade guide.", sample)
        assertEquals("en", resolveTranslationLanguage(sample, { "en" }, { error("Document lookup is unnecessary") }))
        assertEquals("zh", resolveTranslationLanguage("简介", { "und" }, { "zh" }))
        assertEquals("en", resolveTranslationLanguage("Installation", { "zh-Latn" }, { "en" }))
        assertEquals("zh", normalizeTranslationLanguageTag("zh-Hant"))
        assertEquals(null, normalizeTranslationLanguageTag("zh-Latn"))
        assertEquals(null, resolveTranslationLanguage("", { error("Empty prose") }, { error("Empty prose") }))
    }

    @Test fun relativeReadmeLinksKeepTheQueryAndFragment() {
        val base = "https://github.com/example/project/blob/main/docs/README.md"
        assertEquals("$base#install", HtmlParser.safeResolve(base, "README.md#install"))
        assertEquals("https://github.com/example/project/blob/main/README.md?plain=1#install",
            HtmlParser.safeResolve(base, "../README.md?plain=1#install"))
    }

    @Test fun documentTableTranslatesInSingleBatchAndHitsSyncCache() = runBlocking {
        val server = MockWebServer()
        server.start()
        val prevProvider = TranslationEngine.provider
        try {
            TranslationEngine.httpOverride = OkHttpClient.Builder().build()
            TranslationEngine.googleEndpointOverride = server.url("/translate_a/t").toString()
            TranslationEngine.selectProvider(TranslationProviderKind.Google)
            TranslationEngine.invalidateCaches()

            val table = HtmlBlock.Table(
                header = listOf(listOf(Inline.Text("Feature")), listOf(Inline.Text("Usage"))),
                rows = listOf(
                    listOf(listOf(Inline.Text("Timetable")), listOf(Inline.Text("View by week or day"))),
                    listOf(listOf(Inline.Text("Reminders")), listOf(Inline.Text("Schedule class alarms"))),
                ),
                aligns = listOf(TableAlign.Left, TableAlign.Left),
            )
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .body("""["功能","用法","课表","按周或按天查看","提醒","设置上课闹钟"]""")
                    .build(),
            )

            val parsed = ParsedHtml(listOf(table))
            val cache = TranslationParagraphCache()
            val engine = DocumentTranslation(parsed, "zh", cache, "test:scope")

            val translated = engine.translate(table) as HtmlBlock.Table
            assertEquals(1, server.requestCount)
            assertEquals("功能", (translated.header[0][0] as Inline.Text).text)
            assertEquals("设置上课闹钟", (translated.rows[1][1][0] as Inline.Text).text)

            // 同步缓存命中：零网络请求直接返回整张翻译表
            val syncCached = engine.tryTranslateCached(table) as? HtmlBlock.Table
            assertNotNull(syncCached)
            assertEquals(translated, syncCached)
            assertEquals(1, server.requestCount)
            engine.close()
        } finally {
            TranslationEngine.selectProvider(prevProvider)
            TranslationEngine.httpOverride = null
            TranslationEngine.googleEndpointOverride = null
            TranslationEngine.invalidateCaches()
            server.close()
        }
    }

    @Test fun prefetchDoesNotScanPastTheReadingWindowOrRefetchCachedBlocks() = runBlocking {
        val blocks = (0 until 500).map { HtmlBlock.Paragraph(listOf(Inline.Text("Paragraph $it"))) }
        val cache = TranslationParagraphCache()
        for (i in blocks.indices) {
            cache.write(TranslationParagraphCache.Key("window", "en", "zh", "Paragraph $i"), "段落 $i")
        }
        val engine = DocumentTranslation(ParsedHtml(blocks), "zh", cache, "window")
        try {
            repeat(8) { engine.launchPrefetchAhead(blocks[it]) }
            kotlinx.coroutines.withTimeout(3000) {
                while (engine.tryTranslateCached(blocks[15]) == null) kotlinx.coroutines.delay(10)
            }
            assertEquals(null, engine.tryTranslateCached(blocks[16]))
            assertEquals(null, engine.tryTranslateCached(blocks[250]))
            engine.launchPrefetchAhead(blocks[300])
            kotlinx.coroutines.withTimeout(3000) {
                while (engine.tryTranslateCached(blocks[308]) == null) kotlinx.coroutines.delay(10)
            }
            assertEquals(null, engine.tryTranslateCached(blocks[297]))
            assertNotNull(engine.tryTranslateCached(blocks[298]))
            assertEquals(null, engine.tryTranslateCached(blocks[309]))
        } finally {
            engine.close()
        }
    }

    @Test
    fun prefetchAheadPreAssemblesUpcomingRenderedBlocksForInstantScrollHit() = runBlocking {
        val server = MockWebServer()
        server.start()
        val prevProvider = TranslationEngine.provider
        try {
            TranslationEngine.httpOverride = OkHttpClient.Builder().build()
            TranslationEngine.googleEndpointOverride = server.url("/translate_a/t").toString()
            TranslationEngine.selectProvider(TranslationProviderKind.Google)

            val b0 = HtmlBlock.Paragraph(listOf(Inline.Text("First block")))
            val b1 = HtmlBlock.Paragraph(listOf(Inline.Text("Second block")))
            val b2 = HtmlBlock.Paragraph(listOf(Inline.Text("Third block")))
            val parsed = ParsedHtml(listOf(b0))
            // 模拟分块切片后 renderedBlocks 中存在不在 parsed.blocks 引用内的切片块
            val rendered = listOf(b0, b1, b2)

            server.enqueue(MockResponse.Builder().code(200).body("""["第一块"]""").build())
            server.enqueue(MockResponse.Builder().code(200).body("""["第二块","第三块"]""").build())

            val cache = TranslationParagraphCache()
            val engine = DocumentTranslation(parsed, "zh", cache, "test:prefetch", renderedBlocks = rendered)
            try {
                val t0 = engine.translate(b0) as HtmlBlock.Paragraph
                assertEquals("第一块", (t0.inlines[0] as Inline.Text).text)

                // 触发后台预取并提前拼装后方渲染块
                engine.launchPrefetchAhead(b0, ahead = 4, behind = 0)
                val deadline = System.currentTimeMillis() + 3_000L
                while ((engine.tryTranslateCached(b1) == null || engine.tryTranslateCached(b2) == null) &&
                    System.currentTimeMillis() < deadline) {
                    kotlinx.coroutines.delay(15L)
                }

                val cached1 = engine.tryTranslateCached(b1) as? HtmlBlock.Paragraph
                val cached2 = engine.tryTranslateCached(b2) as? HtmlBlock.Paragraph
                assertNotNull(cached1)
                assertNotNull(cached2)
                assertEquals("第二块", (cached1!!.inlines[0] as Inline.Text).text)
                assertEquals("第三块", (cached2!!.inlines[0] as Inline.Text).text)
                assertEquals(2, server.requestCount)
            } finally {
                engine.close()
            }
        } finally {
            TranslationEngine.selectProvider(prevProvider)
            TranslationEngine.httpOverride = null
            TranslationEngine.googleEndpointOverride = null
            TranslationEngine.invalidateCaches()
            server.close()
        }
    }

    @Test fun unchangedMarkedParagraphFallsBackToBatchedProseTranslation() = runBlocking {
        val link = InlineStyle(link = "https://example.org/aa")
        val bold = InlineStyle(bold = true)
        val paragraph = HtmlBlock.Paragraph(listOf(
            Inline.Text("ACE Music v1 Flash", bold),
            Inline.Text(" is ranked first on "),
            Inline.Text("AA", link),
            Inline.Text(" for local inference."),
        ))
        val parsed = ParsedHtml(listOf(paragraph))
        val cache = TranslationParagraphCache()
        val engine = DocumentTranslation(parsed, "zh", cache, "test:marked-fallback")
        val old = TranslationEngine.provider
        val server = MockWebServer()
        server.start()
        try {
            TranslationEngine.invalidateCaches()
            TranslationEngine.selectProvider(TranslationProviderKind.Google)
            TranslationEngine.googleEndpointOverride = server.url("/translate_a/t").toString()
            TranslationEngine.httpOverride = OkHttpClient()
            // 模拟译文引擎遇到多标记串直接原样退回，引擎应自动降级为单次批量分段翻译，而不是永久卡在原文
            server.enqueue(
                MockResponse.Builder()
                    .body("""["[XQ0X]ACE Music v1 Flash[XQ1X] is ranked first on [XQ2X]AA[XQ3X] for local inference."]""")
                    .build(),
            )
            server.enqueue(
                MockResponse.Builder()
                    .body("""["ACE 音乐 v1 Flash","在","AA","上的本地推理排名第一。"]""")
                    .build(),
            )
            val translated = engine.translate(paragraph) as HtmlBlock.Paragraph
            val joined = translated.inlines.filterIsInstance<Inline.Text>().joinToString("") { it.text }
            assertTrue("expected Chinese fallback translation, actual=$joined", "排名第一" in joined)
            assertEquals(2, server.requestCount)
        } finally {
            engine.close()
            TranslationEngine.selectProvider(old)
            TranslationEngine.httpOverride = null
            TranslationEngine.googleEndpointOverride = null
            TranslationEngine.invalidateCaches()
            server.close()
        }
    }
}
