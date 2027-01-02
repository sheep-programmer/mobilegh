package com.mobilegh.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ClipboardLinkTrackerTest {
    private val text = "https://github.com/octocat/Hello-World"

    @Test fun sameLinkDoesNotRepeatByDefaultAcrossBackgroundReturns() {
        val tracker = ClipboardLinkTracker()
        assertEquals("octocat/Hello-World", tracker.inspect(listOf(text), repeatSameLink = false)?.link?.label)
        tracker.onBackground()
        assertNull(tracker.inspect(listOf(text), repeatSameLink = false))
    }

    @Test fun returningFromAnotherAppPromptsAgainWhenRepeatIsEnabled() {
        val tracker = ClipboardLinkTracker()
        assertEquals("octocat/Hello-World", tracker.inspect(listOf(text), repeatSameLink = true)?.link?.label)
        // 开启重复提示时，切到别的应用再切回来，同一条链接会再提示
        tracker.onBackground()
        assertEquals("octocat/Hello-World", tracker.inspect(listOf(text), repeatSameLink = true)?.link?.label)
    }

    @Test fun oneForegroundSessionPromptsOnlyOnce() {
        val tracker = ClipboardLinkTracker()
        assertNotNull(tracker.inspect(listOf(text), repeatSameLink = true)?.link)
        // 弹窗拿走焦点又回来，同一次前台会话不重复提示
        assertNull(tracker.inspect(listOf(text), repeatSameLink = true))
        assertNull(tracker.inspect(listOf("https://github.com/octocat/Other"), repeatSameLink = true))
    }

    @Test fun ordinaryTextDoesNotPromptAndClearsPreviousLinkDedup() {
        val tracker = ClipboardLinkTracker()
        assertNull(tracker.inspect(listOf("hello")))
        assertNull(tracker.inspect(emptyList()))
        // 普通文字之后复制的链接仍然可以提示
        assertNotNull(tracker.inspect(listOf(text))?.link)
        // 切到后台换成普通文字再回来，清除已记录的链接；之后重新复制同一条链接可以再次提示
        tracker.onBackground()
        assertNull(tracker.inspect(listOf("ordinary text")))
        tracker.onBackground()
        assertEquals("octocat/Hello-World", tracker.inspect(listOf(text))?.link?.label)
    }

    @Test fun inAppCopySkipsOnReturnWhenRepeatIsOffAndPromptsWhenRepeatIsOn() {
        val noRepeat = ClipboardLinkTracker()
        noRepeat.note(listOf(text))
        assertNull(noRepeat.inspect(listOf(text), repeatSameLink = false))
        noRepeat.onBackground()
        assertNull(noRepeat.inspect(listOf(text), repeatSameLink = false))

        val repeat = ClipboardLinkTracker()
        repeat.note(listOf(text))
        assertNull(repeat.inspect(listOf(text), repeatSameLink = true))
        repeat.onBackground()
        assertEquals("octocat/Hello-World", repeat.inspect(listOf(text), repeatSameLink = true)?.link?.label)
    }

    @Test fun resetAllowsPromptingTheSameLinkAgain() {
        val tracker = ClipboardLinkTracker()
        assertNotNull(tracker.inspect(listOf(text), repeatSameLink = false)?.link)
        tracker.reset()
        assertEquals("octocat/Hello-World", tracker.inspect(listOf(text), repeatSameLink = false)?.link?.label)
    }

    @Test fun aLinkCopiedInAnotherAppIsOfferedOnReturn() {
        val tracker = ClipboardLinkTracker()
        assertNotNull(tracker.inspect(listOf(text))?.link)
        tracker.onBackground()
        assertEquals(
            "octocat/Hello-World#31",
            tracker.inspect(listOf("https://github.com/octocat/Hello-World/issues/31"))?.link?.targetLabel,
        )
    }

    @Test fun onlyCompleteOrShortGithubLinksAreSuggested() {
        listOf(
            "https://github.com/octocat/Hello-World" to "octocat/Hello-World",
            "github.com/octocat/Hello-World" to "octocat/Hello-World",
            "octocat/Hello-World" to "octocat/Hello-World",
            "git@github.com:octocat/Hello-World.git" to "octocat/Hello-World",
            "https://github.com/octocat/Hello-World/issues/42" to "octocat/Hello-World",
        ).forEach { (input, expected) ->
            assertEquals(expected, ClipboardLinkTracker().inspect(listOf(input))?.link?.label)
        }
        listOf("hello", "看看这个仓库", "Hello-World", "github.com/octocat", "https://gitlab.com/octocat/Hello-World")
            .forEach { assertNull(it, ClipboardLinkTracker().inspect(listOf(it))?.link) }
    }
}
