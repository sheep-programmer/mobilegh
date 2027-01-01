package com.mobilegh.data

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AiChannelStoreDeviceTest {
    @Test fun migrationAndReopeningKeepKeysEncryptedAndDeletionRemovesOnlyOne() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = ctx.getSharedPreferences("test_channels_only", Context.MODE_PRIVATE)
        try {
            prefs.edit().clear().putString("ai_base_url", "https://legacy.example/v1")
                .putString("ai_model", "legacy-model").putBoolean("ai_streaming", true)
                .putString("ai_reasoning", "Low").putString("ai_api_key_enc", Crypto.encrypt("legacy-fixture")).commit()
            val store = AiChannelStore(prefs)
            val old = store.load().single()
            assertEquals("legacy-model", old.model)
            assertTrue(old.streaming)
            assertEquals(AiReasoningEffort.Low, old.reasoning)
            assertEquals(old, store.selected(listOf(old)))
            assertFalse(prefs.contains("ai_api_key_enc"))
            val next = old.copy(id = "second", name = "Second", reasoning = AiReasoningEffort.High)
            store.persist(listOf(old, next), next.id, AiCredentials(next, "another-fixture"))
            assertTrue(prefs.all.values.none { it.toString().contains("-fixture") })
            val reopened = AiChannelStore(prefs)
            assertEquals(next, reopened.selected(reopened.load()))
            assertEquals("legacy-fixture", reopened.readKey(old.id))
            assertEquals("another-fixture", reopened.readKey(next.id))
            reopened.persist(listOf(next), next.id, removed = old.id)
            assertEquals("", store.readKey(old.id))
            assertEquals("another-fixture", store.readKey(next.id))
            assertEquals(listOf(next), store.load())
        } finally {
            prefs.edit().clear().commit()
        }
    }
}
