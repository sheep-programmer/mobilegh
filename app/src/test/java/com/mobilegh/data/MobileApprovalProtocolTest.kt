package com.mobilegh.data

import com.mobilegh.MainDispatcherRule
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

class MobileApprovalProtocolTest {
    @get:Rule val mainDispatcherRule = MainDispatcherRule()
    private val request = MobileApprovalRequest(123, "AAH/gA==", true, "TWO_FACTOR_LOGIN")

    @Test fun signingBytesMatchPythonAndOfficialApkIncludingIntegerNormalization() {
        val expected = byteArrayOf(49, 124, 0, 1, -1, -128, 124, 55)
        assertArrayEquals(expected, MobileApprovalProtocol.signingMessage(request, "007"))
        assertArrayEquals(expected.copyOf(6), MobileApprovalProtocol.signingMessage(request.copy(challengeRequired = false), ""))
    }

    @Test fun missingUnicodeOrOversizedDigitsCannotBeSigned() {
        for (digits in listOf("", "１２", "-1", "1.0", "123456")) {
            assertThrows(IllegalArgumentException::class.java) { MobileApprovalProtocol.signingMessage(request, digits) }
        }
    }

    @Test fun requestBindingRejectsExpiryAndChangesToIdPayloadOrChallenge() {
        assertTrue(MobileApprovalProtocol.sameRequest(request, request))
        for (active in listOf(null, request.copy(id = 124), request.copy(payload = "Y2hhbmdlZA=="),
            request.copy(challengeRequired = false), request.copy(type = "TWO_FACTOR_SUDO_CHALLENGE"))) {
            assertFalse(MobileApprovalProtocol.sameRequest(request, active))
        }
    }

    @Test fun malformedChallengesAndIncompleteImportsAreRejected() {
        for (payload in listOf("", "bad!")) {
            assertThrows(IllegalArgumentException::class.java) { MobileApprovalProtocol.signingMessage(request.copy(payload = payload), "7") }
        }
        for (bundle in listOf("{}", """{"version":2}""", """{"version":1,"login":"alice"}""")) {
            assertThrows(IllegalArgumentException::class.java) { MobileApprovalProtocol.parseBundle(bundle) }
        }
    }

    @Test fun graphqlPendingAndEmptyStatesDecodeWithoutInventingRequests() {
        assertNull(MobileApprovalProtocol.parseRequest(Json.parseToJsonElement("""{"activeAuthRequest":null}""").jsonObject))
        assertEquals(request, MobileApprovalProtocol.parseRequest(Json.parseToJsonElement(
            """{"activeAuthRequest":{"id":123,"payload":"AAH/gA==","challengeRequired":true,"type":"TWO_FACTOR_LOGIN"}}""").jsonObject))
    }

    @Test fun derEcdsaSignatureVerifiesOnlyForTheExactNumberAndKey() {
        val key = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val message = MobileApprovalProtocol.signingMessage(request, "7")
        val signature = Signature.getInstance("SHA256withECDSA").run { initSign(key.private); update(message); sign() }
        val encoded = Base64.getMimeEncoder(76, byteArrayOf(10)).encodeToString(signature) + "\n"
        fun verify(bytes: ByteArray): Boolean = Signature.getInstance("SHA256withECDSA").run {
            initVerify(key.public); update(bytes); this.verify(Base64.getMimeDecoder().decode(encoded))
        }
        assertTrue(verify(message))
        assertFalse(verify(MobileApprovalProtocol.signingMessage(request, "8")))
    }

    @Test fun sameRequestIgnoresDisplayTimestampAndPushContext() {
        val enriched = request.copy(
            receivedAtMs = 1_798_000_123_000L,
            context = MobileApprovalRequestContext(
                receivedAtMs = 1_798_000_120_000L,
                pushReceived = true,
                device = "Chrome · macOS",
                ip = "203.0.113.42",
                location = "Tokyo, Japan",
            ),
        )
        assertTrue(MobileApprovalProtocol.sameRequest(enriched, request))
        assertTrue(MobileApprovalProtocol.sameRequest(request, enriched))
        assertEquals(1_798_000_120_000L, enriched.effectiveTimeMs)
    }

    @Test fun pushContextExtractsStructuredAndInlineMetadataWithoutFabricatingMissingFields() {
        val structured = Json.parseToJsonElement(
            """{
                "type":"mobile_device_auth",
                "thread_id":"901",
                "created_at":"2026-12-25T04:15:30Z",
                "browser":"Chrome 132",
                "os":"macOS",
                "ip_address":"198.51.100.7",
                "city":"San Francisco",
                "country":"US",
                "body":"Approve sign-in"
            }""",
        ).jsonObject
        val parsed = MobilePushCodec.parseAuthContext(structured, sentAtMs = 1_700_000_000_000L, fallbackNowMs = 1_700_000_001_000L)
        assertEquals(java.time.Instant.parse("2026-12-25T04:15:30Z").toEpochMilli(), parsed.receivedAtMs)
        assertEquals("Chrome 132 · macOS", parsed.device)
        assertEquals("198.51.100.7", parsed.ip)
        assertEquals("San Francisco, US", parsed.location)
        assertTrue(parsed.pushReceived)

        val inlineText = Json.parseToJsonElement(
            """{
                "type":"mobile_device_auth",
                "thread_id":"902",
                "body":"Sign-in request from Chrome on Windows near Berlin, Germany (203.0.113.88)"
            }""",
        ).jsonObject
        val fromBody = MobilePushCodec.parseAuthContext(inlineText, sentAtMs = 1_766_636_130_000L)
        assertEquals(1_766_636_130_000L, fromBody.receivedAtMs)
        assertEquals("203.0.113.88", fromBody.ip)
        assertEquals("Chrome on Windows", fromBody.device)
        assertEquals("Berlin, Germany", fromBody.location)

        val minimal = Json.parseToJsonElement(
            """{"type":"mobile_device_auth","thread_id":"903","thread_type":"2fa_sudo_challenge"}""",
        ).jsonObject
        val empty = MobilePushCodec.parseAuthContext(minimal, sentAtMs = null, fallbackNowMs = 1_766_636_200_000L)
        assertEquals(1_766_636_200_000L, empty.receivedAtMs)
        assertNull(empty.device)
        assertNull(empty.ip)
        assertNull(empty.location)
    }

    @Test fun monitorEnrichPreservesFirstSeenTimeAndMergesPushContext() {
        val raw = MobileApprovalRequest(555, "AAH/gA==", true, "TWO_FACTOR_LOGIN")
        val first = MobileApprovalMonitor.enrichRequest(raw, existing = null, nowMs = 1_766_636_000_000L)
        assertEquals(1_766_636_000_000L, first.effectiveTimeMs)
        assertNull(first.context)

        // 后续 4 秒轮询仍保持首次检测到的时间，不随每次轮询跳动
        val second = MobileApprovalMonitor.enrichRequest(raw, existing = first, nowMs = 1_766_636_008_000L)
        assertEquals(1_766_636_000_000L, second.effectiveTimeMs)

        // 记录推送上下文后立即合并设备/IP/时间
        MobileApprovalMonitor.recordPushContext(
            555,
            MobileApprovalRequestContext(
                receivedAtMs = 1_766_635_999_000L,
                pushReceived = true,
                device = "Firefox · Linux",
                ip = "192.0.2.99",
            ),
        )
        val merged = MobileApprovalMonitor.enrichRequest(raw, existing = second, nowMs = 1_766_636_012_000L)
        assertEquals(1_766_635_999_000L, merged.effectiveTimeMs)
        assertEquals("Firefox · Linux", merged.context?.device)
        assertEquals("192.0.2.99", merged.context?.ip)
    }

    @Test fun viewerEmailPrefersPrimaryEmailAndPushCombinesSubtitleAndBody() {
        val viewerBoth = Json.parseToJsonElement(
            """{"email":"public@example.com","primaryEmail":"primary@example.com"}""",
        ).jsonObject
        assertEquals("primary@example.com", MobileApprovalProtocol.parseViewerEmail(viewerBoth))

        val viewerFallback = Json.parseToJsonElement(
            """{"email":"public@example.com","primaryEmail":""}""",
        ).jsonObject
        assertEquals("public@example.com", MobileApprovalProtocol.parseViewerEmail(viewerFallback))

        val withEmail = MobileApprovalProtocol.parseRequest(
            Json.parseToJsonElement(
                """{"activeAuthRequest":{"id":777,"payload":"AAH/gA==","challengeRequired":true,"type":"TWO_FACTOR_LOGIN"}}""",
            ).jsonObject,
            userEmail = "primary@example.com",
        )!!
        assertEquals("primary@example.com", withEmail.userEmail)
        // sameRequest ignores email metadata
        assertTrue(MobileApprovalProtocol.sameRequest(withEmail, withEmail.copy(userEmail = null)))

        // Push notification containing BOTH subtitle and body merges both like official PushNotificationsService.c
        val subtitleAndBody = Json.parseToJsonElement(
            """{
                "type":"mobile_device_auth",
                "thread_id":"777",
                "title":"Sign-in request",
                "subtitle":"Safari on macOS near Tokyo, Japan",
                "body":"Open GitHub Mobile to approve (203.0.113.55)"
            }""",
        ).jsonObject
        val ctx = MobilePushCodec.parseAuthContext(subtitleAndBody, sentAtMs = 1_766_636_500_000L)
        assertEquals("Safari on macOS near Tokyo, Japan\nOpen GitHub Mobile to approve (203.0.113.55)", ctx.pushBody)
        assertEquals("203.0.113.55", ctx.ip)
        assertEquals("Tokyo, Japan", ctx.location)
    }
}
