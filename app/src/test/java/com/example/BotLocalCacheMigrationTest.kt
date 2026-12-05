package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.whatsapp.BotLocalCache
import com.example.whatsapp.BotUrlPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BotLocalCacheMigrationTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        BotLocalCache.clearAll(context)
    }

    @Test
    fun `migrates stale emulator AI proxy URL stored in SharedPreferences on first launch`() {
        val prefs = context.getSharedPreferences("sakhisafe_bot_cache", Context.MODE_PRIVATE)
        prefs.edit().putString("ai_proxy_url", "http://10.0.2.2:8787").commit()

        BotLocalCache.migrateStaleUrlsIfNeeded(context)

        val storedAfter = prefs.getString("ai_proxy_url", "")
        assertEquals(BotUrlPolicy.defaultAiProxyUrl(), storedAfter)
        assertEquals(BotUrlPolicy.defaultAiProxyUrl(), BotLocalCache.readAiProxyUrl(context))
    }

    @Test
    fun `clears invalid bridge placeholder and persists safety notice checkbox`() {
        BotLocalCache.saveBridgeUrl(context, "https://bridge-not-set.invalid")
        assertEquals("", BotLocalCache.readBridgeUrl(context))

        BotLocalCache.saveBridgeUrl(context, "https://bridge.myshop.pk/")
        assertEquals("https://bridge.myshop.pk", BotLocalCache.readBridgeUrl(context))

        assertFalse(BotLocalCache.readSafetyNoticeAccepted(context))
        BotLocalCache.saveSafetyNoticeAccepted(context, true)
        assertTrue(BotLocalCache.readSafetyNoticeAccepted(context))
    }
}
