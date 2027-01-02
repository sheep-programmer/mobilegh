package com.mobilegh.ui.screens

import com.mobilegh.data.LocalNotifications
import com.mobilegh.data.Notification
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreadWriteSafetyTest {
    @Test fun quotePreservesExistingDraftIncludingWhitespace() {
        val draft = "My unfinished reply  \n"
        assertEquals(
            draft + "\n\n@alice 写道：\n\n> first\n> second\n\n",
            appendQuotedReply(draft, "alice", "first\nsecond"),
        )
        assertEquals("> quoted\n\n", appendQuotedReply("", null, "quoted"))
        assertEquals("draft\n\n> quoted\n\n", appendQuotedReply("draft\n\n", null, "quoted"))
    }

    @Test fun replyQuoteStripsImagesAndComposesCleanJumpableMarkdown() {
        val raw = """
            > old nested quote
            ### 问题描述
            ![shot1.jpg](https://github.com/user-attachments/assets/11111111-1111-1111-1111-111111111111)
            <img src="https://private-user-images.githubusercontent.com/1/2-a.jpg?jwt=abc">
            每次打开都会一直转圈
        """.trimIndent()
        val quote = buildReplyQuote(
            author = "alice",
            rawBody = raw,
            sourceUrl = "https://github.com/o/r/issues/50#issuecomment-42",
            targetId = 42L,
        )
        assertEquals("alice", quote.author)
        assertEquals(2, quote.mediaCount)
        assertFalse("quoted excerpt must not embed raw image URLs", "github.com" in quote.excerpt)
        assertFalse("quoted excerpt must strip nested > lines", "old nested quote" in quote.excerpt)
        assertTrue(quote.excerpt.contains("每次打开都会一直转圈"))

        val composed = composeReplyWithQuote("已修复，请更新测试", quote)
        assertTrue(composed.startsWith("> **[@alice](https://github.com/o/r/issues/50#issuecomment-42)**\n> "))
        assertTrue(composed.endsWith("\n\n已修复，请更新测试"))
        assertFalse("submitted quote must not re-embed image URLs", "user-attachments" in composed)
    }

    @Test fun threadQuoteResolvesByCommentAnchorIssueLinkOrPlainTextFallback() {
        val body = QuotedSourceCandidate(
            key = "body",
            listIndex = 3,
            author = "reporter",
            rawText = "截图如下 ![s](https://github.com/user-attachments/assets/1)\n每次都会这样",
            html = "<p><img src=\"https://example.com/a.jpg\">每次都会这样</p>",
            commentId = null,
            isBody = true,
        )
        val c1 = QuotedSourceCandidate(
            key = "c101",
            listIndex = 4,
            author = "maintainer",
            rawText = "已定位到图片链接过期的问题",
            html = "<p>已定位到图片链接过期的问题</p>",
            commentId = 101L,
        )
        val candidates = listOf(body, c1)

        val linkedCommentQuote = com.mobilegh.ui.components.HtmlParser.parse(
            """<blockquote><p><strong><a href="https://github.com/o/r/issues/50#issuecomment-101">@maintainer</a></strong><br>已定位到图片链接过期的问题</p></blockquote>""",
            "https://github.com/o/r/",
        ).blocks.single() as com.mobilegh.ui.components.HtmlBlock.Quote
        assertEquals("c101", resolveThreadQuoteTarget(linkedCommentQuote, candidates, 50)?.key)

        val linkedBodyQuote = com.mobilegh.ui.components.HtmlParser.parse(
            """<blockquote><p><strong><a href="https://github.com/o/r/issues/50">@reporter</a></strong><br>[图片]</p></blockquote>""",
            "https://github.com/o/r/",
        ).blocks.single() as com.mobilegh.ui.components.HtmlBlock.Quote
        assertEquals("body", resolveThreadQuoteTarget(linkedBodyQuote, candidates, 50)?.key)

        // 兼容旧版或网页端不带锚点链接的纯文字/带图引用
        val legacyTextQuote = com.mobilegh.ui.components.HtmlParser.parse(
            """<blockquote><p>每次都会这样</p></blockquote>""",
            "https://github.com/o/r/",
        ).blocks.single() as com.mobilegh.ui.components.HtmlBlock.Quote
        assertEquals("body", resolveThreadQuoteTarget(legacyTextQuote, candidates, 50)?.key)

        val legacyMediaOnlyQuote = com.mobilegh.ui.components.HtmlParser.parse(
            """<blockquote><p><img src="https://example.com/a.jpg"></p></blockquote>""",
            "https://github.com/o/r/",
        ).blocks.single() as com.mobilegh.ui.components.HtmlBlock.Quote
        assertEquals("body", resolveThreadQuoteTarget(legacyMediaOnlyQuote, candidates, 50)?.key)

        // extractImageUrls(skipQuotes = true) 不再预热引用块中的重复图片
        val commentWithQuotedImg = com.mobilegh.ui.components.HtmlParser.parse(
            """<blockquote><p><img src="https://example.com/dup.jpg"></p></blockquote><p><img src="https://example.com/new.jpg"></p>""",
            "https://github.com/o/r/",
        ).blocks
        assertEquals(
            listOf("https://example.com/new.jpg"),
            com.mobilegh.ui.components.HtmlParser.extractImageUrls(commentWithQuotedImg, skipQuotes = true),
        )
    }

    @Test fun reactionCountsFollowServerStateWithoutDroppingOtherUsers() {
        assertEquals(4, settledReactionCount(3, false, true))
        assertEquals(3, settledReactionCount(3, true, true))
        assertEquals(2, settledReactionCount(3, true, false))
        // A pre-existing reaction unknown to this screen is removed by the server.
        assertEquals(2, settledReactionCount(3, false, false))
        assertEquals(0, settledReactionCount(0, false, false))
        assertEquals(false, optimisticReactionKnownMine(null, 0))
        assertEquals(null, optimisticReactionKnownMine(null, 3))
        assertEquals(true, optimisticReactionKnownMine(true, 3))
        assertEquals(false, optimisticReactionKnownMine(false, 3))
    }

    @Test fun failedCompletionRestoresLocalUnreadOverride() {
        val notification = Notification(id = "n", unread = false)
        val state = NotifState(LocalNotifications())
        state.markUnread(notification.id)
        state.pending[notification.id] = NotifState.Pending(wasRead = false, wasUnread = true)
        state.complete(notification)
        state.markRead(notification.id)
        assertFalse(state.unread(notification))
        state.restore(notification.id)
        assertTrue(state.unread(notification))
        assertTrue(state.done.isEmpty())
        assertTrue(state.doneItems.isEmpty())
        assertTrue(state.pending.isEmpty())
        assertFalse(notification.id in state.read)
    }

    @Test fun repeatedCompletionDoesNotDuplicateLocalRecords() {
        val state = NotifState(LocalNotifications())
        val notification = Notification(id = "n", unread = true)
        repeat(2) { state.complete(notification) }
        assertEquals(listOf("n"), state.done.toList())
        assertEquals(listOf(notification), state.doneItems.toList())
    }

    @Test fun reviewerRetryKeepsConfirmedAdditionAndRetriesOnlyRemoval() = runBlocking {
        val current = mutableListOf("alice")
        val requests = mutableListOf<List<String>>()
        val removals = mutableListOf<List<String>>()
        val confirmed = mutableListOf<List<String>>()
        try {
            updateReviewers(current, listOf("bob"), { requests.add(it) }, { error("denied") }, {
                confirmed.add(current.toList())
            })
            throw AssertionError("Removal failure was swallowed")
        } catch (_: IllegalStateException) {
            assertEquals(listOf("alice", "bob"), current)
        }
        updateReviewers(current, listOf("bob"), { requests.add(it) }, { removals.add(it) }, {
            confirmed.add(current.toList())
        })
        assertEquals(listOf(listOf("alice", "bob"), listOf("bob")), confirmed)
        assertEquals(listOf(listOf("bob")), requests)
        assertEquals(listOf(listOf("alice")), removals)
        assertEquals(listOf("bob"), current)
    }

    @Test fun reviewerCancellationKeepsConfirmedAddition() = runBlocking {
        val current = mutableListOf("alice")
        val started = CompletableDeferred<Unit>()
        val operation = async {
            updateReviewers(current, listOf("bob"), {}, {
                started.complete(Unit)
                awaitCancellation()
            })
        }
        withTimeout(5000) { started.await() }
        operation.cancel()
        try {
            operation.await()
            throw AssertionError("Cancellation was swallowed")
        } catch (_: CancellationException) {
            assertEquals(listOf("alice", "bob"), current)
        }
    }

    @Test fun bulkReportsPartialFailureAndKeepsSuccessfulWrites() = runBlocking {
        val committed = mutableListOf<String>()
        val progress = mutableListOf<Int>()
        val result = runBulk(listOf("ok", "failed", "also-ok"), { progress.add(it) }) { id ->
            if (id == "failed") error("denied")
            committed.add(id)
        }
        assertEquals(2, result.ok)
        assertEquals(1, result.failed)
        assertEquals(listOf("failed"), result.failedIds)
        assertEquals(setOf("ok", "also-ok"), committed.toSet())
        assertEquals(listOf(1, 2, 3), progress)
    }

    @Test fun bulkCancellationPropagatesWithoutErasingCompletedWrites() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val state = NotifState(LocalNotifications())
        val operation = async {
            runBulk(listOf("ok", "waiting"), {}) { id ->
                if (id == "ok") state.complete(Notification(id = id))
                else {
                    started.complete(Unit)
                    awaitCancellation()
                }
            }
        }
        withTimeout(5000) { started.await() }
        operation.cancel()
        try {
            operation.await()
            throw AssertionError("Cancellation was swallowed")
        } catch (_: CancellationException) {
            assertEquals(listOf("ok"), state.done.toList())
        }
    }
}
