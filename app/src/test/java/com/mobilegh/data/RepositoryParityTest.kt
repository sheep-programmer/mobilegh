package com.mobilegh.data

import com.mobilegh.nav.Links
import com.mobilegh.nav.Screen
import com.mobilegh.ui.screens.CommentTarget
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.util.Base64

class RepositoryParityTest {
    @Test fun suggestionChangesExactlyTheSelectedLines() {
        assertEquals("one\nnew\nthree", applySuggestionPatch("one\ntwo\nthree", 2, 2, "new"))
        assertEquals("one\na\nb\n", applySuggestionPatch("one\ntwo\nthree\n", 2, 3, "a\nb"))
        assertEquals("a\r\nb\r\nc\r\n", applySuggestionPatch("a\r\nold\r\n", 2, 2, "b\nc"))
        assertEquals("one\nthree\n", applySuggestionPatch("one\ntwo\nthree\n", 2, 2, ""))
        assertEquals("one\n", applySuggestionPatch("one\ntwo", 2, 2, ""))
        assertEquals("", applySuggestionPatch("one\n", 1, 1, ""))
        assertEquals("a\r\nnew\nc\r\n", applySuggestionPatch("a\r\nold\nc\r\n", 2, 2, "new"))
    }

    @Test fun invalidOrStaleSuggestionCannotOverwriteCurrentCode() {
        for ((from, to) in listOf(0 to 1, 2 to 1, 1 to 4, 3 to 3)) {
            assertThrows(IllegalArgumentException::class.java) { applySuggestionPatch("1\n2\n", from, to, "x") }
        }
        val conflict = assertThrows(ApiException::class.java) {
            applySuggestionPatch("1\n2\n", 2, 2, "x", listOf("previous"))
        }
        assertEquals(409, conflict.code)
    }

    @Test fun multilineCommentsKeepTheChosenPathAndSide() {
        val target = CommentTarget("file", 18, "LEFT", startLine = 12)
        assertTrue(target.includes("file", "LEFT", 12))
        assertTrue(target.includes("file", "LEFT", 18))
        assertFalse(target.includes("file", "RIGHT", 12))
        assertFalse(target.includes("other", "LEFT", 14))
        assertFalse(target.includes("file", "LEFT", 19))
        val json = ReviewApi.commentBody("body", "head", target.path, target.line, target.side, target.startLine, target.side)
        assertEquals(12, json.int("start_line"))
        assertEquals(18, json.int("line"))
        assertEquals("LEFT", json.str("start_side"))
    }

    @Test fun commentModerationUsesSeparateViewerPermissions() {
        fun visibility(json: String) = CommentVisibility.parse(Api.plain.parseToJsonElement(json).jsonObject)
        assertEquals(CommentVisibility(true, "OFF_TOPIC", true),
            visibility("""{"isMinimized":true,"minimizedReason":"off-topic","viewerCanMinimize":false,"viewerCanUnminimize":true}"""))
        assertEquals(CommentVisibility(false, null, true),
            visibility("""{"isMinimized":false,"minimizedReason":"spam","viewerCanMinimize":true}"""))
        assertFalse(visibility("""{"isMinimized":true,"viewerCanMinimize":true}""")!!.canChange)
        assertNull(visibility("{}"))
        assertEquals(setOf("SPAM", "OFF_TOPIC", "OUTDATED", "RESOLVED", "DUPLICATE", "ABUSE"),
            CommentClassifier.entries.map { it.name }.toSet())
    }

    @Test fun lightweightTagsPreserveSlashesAndEncodeSpecialCharacters() {
        val sha = "a".repeat(40)
        assertEquals("refs/tags/rc/v1+2", tagRefBody("rc/v1+2", sha).str("ref"))
        assertEquals(sha, tagRefBody("v2", sha).str("sha"))
        assertEquals("tags/rc/v1%2B2", tagRefPath("rc/v1+2"))
        for (bad in listOf("", "test tag", "/a", "test..a", "test/.git", "foo.lock/bar", "v1~2")) {
            assertFalse(validTagName(bad))
        }
        assertThrows(IllegalArgumentException::class.java) { tagRefBody("v2", "main") }
    }

    @Test fun dismissalsUseTheCorrectStateAndReasonVocabulary() {
        val dependabot = AlertCategory.Dependabot.dismissBody("fix_started", " working ")
        assertEquals("dismissed", dependabot.str("state"))
        assertEquals("fix_started", dependabot.str("dismissed_reason"))
        assertEquals("working", dependabot.str("dismissed_comment"))
        val code = AlertCategory.Code.dismissBody("won't fix", "")
        assertEquals("won't fix", code.str("dismissed_reason"))
        assertFalse("dismissed_comment" in code)
        val secret = AlertCategory.Secret.dismissBody("revoked", "rotated")
        assertEquals("resolved", secret.str("state"))
        assertEquals("revoked", secret.str("resolution"))
        assertEquals("rotated", secret.str("resolution_comment"))
        assertFalse("dismissed_reason" in secret)
        assertThrows(IllegalArgumentException::class.java) { AlertCategory.Code.dismissBody("false_positive", "") }
        assertThrows(IllegalArgumentException::class.java) { AlertCategory.Secret.dismissBody("false positive", "") }
    }

    @Test fun deploymentAndPagesDataUseGitHubFieldNames() {
        val site = Api.json.decodeFromString<PagesSite>(
            """{"html_url":"https://o.github.io/r","source":{"branch":"main","path":"/docs"},"build_type":"legacy","https_enforced":true}""")
        assertEquals("main", site.source?.branch)
        assertEquals("/docs", site.source?.path)
        assertEquals("legacy", site.buildType)
        assertEquals(true, site.httpsEnforced)
        assertEquals("https://o.github.io/r", site.htmlUrl)
        val deployment = Api.json.decodeFromString<Deployment>(
            """{"id":123,"sha":"abc","environment":"prod","creator":{"login":"octo"}}""")
        assertEquals("octo", deployment.creator?.login)
        val status = Api.json.decodeFromString<DeploymentStatus>(
            """{"state":"success","environment_url":"https://example.org","target_url":"https://example.org/log"}""")
        assertEquals("https://example.org", status.destination)
        assertNull(DeploymentStatus(targetUrl = "javascript:alert(1)").destination)
        assertEquals("abc", Api.json.decodeFromString<PagesBuild>("""{"commit":"abc","status":"built"}""").commit)
        assertEquals(Screen.Deployments("octo", "app"), Links.route("https://github.com/octo/app/deployments"))
    }

    @Test fun publicKeysRequireMatchingTypeAndCompletePayload() {
        val type = "ssh-ed25519"
        val bytes = ByteBuffer.allocate(8 + type.length + 32).putInt(type.length).put(type.toByteArray())
            .putInt(32).put(ByteArray(32) { it.toByte() }).array()
        val ssh = "$type ${Base64.getEncoder().encodeToString(bytes)} laptop"
        assertTrue(KeyCategory.Signing.valid(ssh))
        assertEquals(ssh, KeyCategory.Authentication.body("Test", ssh).str("key"))
        assertFalse(KeyCategory.Signing.valid(ssh.replace(type, "ssh-rsa")))
        assertFalse(KeyCategory.Authentication.valid("$ssh\n$ssh"))
        assertFalse(KeyCategory.Authentication.valid("ssh-rsa AAAA"))
        assertFalse(KeyCategory.Authentication.valid("-----BEGIN OPENSSH PRIVATE KEY-----"))
        val gpg = "-----BEGIN PGP PUBLIC KEY BLOCK-----\nVersion: GnuPG\n\nmQANBFnZ2ZIBEADQ2Z7Z7w==\n-----END PGP PUBLIC KEY BLOCK-----"
        assertTrue(KeyCategory.Gpg.valid(gpg))
        assertFalse(KeyCategory.Gpg.valid(gpg.replace("PUBLIC", "PRIVATE")))
        assertFalse(KeyCategory.Gpg.valid(gpg.replace("mQAN", "mQIN")))
        assertFalse(KeyCategory.Gpg.valid(gpg.replace("mQAN", "lQAN")))
        assertFalse(KeyCategory.Gpg.valid(ssh))
        val payload = KeyCategory.Gpg.body("Test", gpg)
        assertEquals(gpg, payload.str("armored_public_key"))
        assertEquals("Test", payload.str("name"))
        assertFalse("key" in payload)
    }
}
