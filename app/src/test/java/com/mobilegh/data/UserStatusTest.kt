package com.mobilegh.data

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class UserStatusTest {
    @Test
    fun userStatusEmptyDetection() {
        val empty1 = UserStatus()
        assertTrue(empty1.isEmpty)

        val empty2 = UserStatus(emoji = "", message = "  ")
        assertTrue(empty2.isEmpty)

        val withEmoji = UserStatus(emoji = "🎯", message = "")
        assertFalse(withEmoji.isEmpty)

        val withMessage = UserStatus(emoji = null, message = "Focusing")
        assertFalse(withMessage.isEmpty)
    }

    @Test
    fun userStatusSerialization() {
        val json = Json { ignoreUnknownKeys = true }
        val status = UserStatus(
            emoji = "🌴",
            message = "On vacation",
            indicatesLimitedAvailability = true,
            expiresAt = "2026-11-10T00:00:00Z"
        )
        val encoded = json.encodeToString(status)
        val decoded = json.decodeFromString<UserStatus>(encoded)

        assertEquals("🌴", decoded.emoji)
        assertEquals("On vacation", decoded.message)
        assertTrue(decoded.indicatesLimitedAvailability)
        assertEquals("2026-11-10T00:00:00Z", decoded.expiresAt)
    }

    @Test
    fun cachedStatusWithoutRenderedEmojiStillDisplaysOtter() {
        val status = Json.decodeFromString<UserStatus>("""{"emoji":":otter:","message":"Reading"}""")
        assertEquals("🦦", status.displayEmoji)
        assertEquals(":otter:", status.emoji)
        assertEquals("Reading", status.message)
    }

    @Test
    fun githubRendersShortcodesOutsideTheLocalMapAndCacheKeepsTheOriginal() {
        val data = Json.parseToJsonElement(
            """{"emoji":":future_alias:","emojiHTML":"<div><g-emoji>👩&#x200d;💻</g-emoji></div>"}"""
        ).jsonObject
        val status = UserStatusApi.parse(data)
        assertEquals("👩\u200D💻", status.displayEmoji)
        val cached = Json.decodeFromString<UserStatus>(Json.encodeToString(status))
        assertEquals(":future_alias:", cached.emoji)
        assertEquals(status.displayEmoji, cached.displayEmoji)
    }

    @Test
    fun missingOrEmptyHtmlFallsBackToTheOriginalEmoji() {
        fun display(json: String) = UserStatusApi.parse(Json.parseToJsonElement(json).jsonObject).displayEmoji
        assertEquals("🦦", display("""{"emoji":":otter:","emojiHTML":"<div> </div>"}"""))
        assertEquals("🦦", display("""{"emoji":":otter:","emojiHTML":"<div>:otter:</div>"}"""))
        assertEquals("🦔", display("""{"emojiHTML":"<div>🦔</div>"}"""))
        assertEquals(":octocat:", display("""{"emoji":":octocat:","emojiHTML":"<img src='https://example.org/bad'>"}"""))
        assertEquals("🎯", display("""{"emoji":"🎯","emojiHTML":null}"""))
        assertEquals(":unknown:", display("""{"emoji":":unknown:","emojiHTML":"<div><img alt=':unknown:'></div>"}"""))
        assertEquals("", display("""{"message":"Reading"}"""))
    }

    @Test fun onlyAcknowledgedChangesReplaceThePreviousStatus() {
        fun change(json: String, clearing: Boolean = false) =
            UserStatusApi.parseChange(Json.parseToJsonElement(json).jsonObject, clearing)
        val cleared = """{"data":{"changeUserStatus":{"status":null}}}"""
        assertNull(change(cleared, clearing = true))
        assertThrows(ApiException::class.java) { change(cleared) }
        assertThrows(ApiException::class.java) { change("""{"data":{"changeUserStatus":{}}}""", clearing = true) }
        val partial = """{"data":{"changeUserStatus":{"status":null}},"errors":[{"message":"Try again"}]}"""
        assertEquals("Try again", assertThrows(ApiException::class.java) { change(partial, true) }.message)
        val busy = change("""{"data":{"changeUserStatus":{"status":{"indicatesLimitedAvailability":true}}}}""")
        assertFalse(busy!!.isEmpty)
    }

    @Test
    fun colonEmojiDecodedCorrectly() {
        val s1 = UserStatus(emoji = ":yum:", message = "eating grass now...")
        assertEquals("😋", s1.displayEmoji)

        val s2 = UserStatus(emoji = ":palm_tree:")
        assertEquals("🌴", s2.displayEmoji)

        val s3 = UserStatus(emoji = "🎯")
        assertEquals("🎯", s3.displayEmoji)

        assertEquals("🚀", GitHubEmoji.decode(":rocket:"))
        assertEquals("😋", GitHubEmoji.decode("yum"))
        assertEquals("💻", GitHubEmoji.decode(":computer:"))
    }
}
