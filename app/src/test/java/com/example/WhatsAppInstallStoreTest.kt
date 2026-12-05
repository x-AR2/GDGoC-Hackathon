package com.example

import com.example.whatsapp.WhatsAppInstallState
import com.example.whatsapp.WhatsAppInstallStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsAppInstallStoreTest {

    @Test
    fun `fresh install state has no bridge setup even if uid is present`() {
        val fresh = WhatsAppInstallState(installId = "inst_new_1")
        assertEquals("", fresh.bridgeUrl)
        assertEquals("", fresh.sessionId)
        assertFalse(WhatsAppInstallStore.isSetupPresentForUid(fresh, "seller_uid_1"))
    }

    @Test
    fun `stale or localhost bridge urls do not satisfy per-install setup`() {
        val stale = WhatsAppInstallState(
            installId = "inst_1",
            bridgeUrl = "http://10.0.2.2:3000",
            pairedUid = "seller_uid_1"
        )
        assertFalse(WhatsAppInstallStore.isSetupPresentForUid(stale, "seller_uid_1"))
    }

    @Test
    fun `valid https bridge setup matches bound uid or unset uid and rejects different uid`() {
        val bound = WhatsAppInstallState(
            installId = "inst_1",
            bridgeUrl = "https://sakhisafe-bridge.trycloudflare.com",
            sessionId = "sess_1",
            pairedUid = "seller_uid_1"
        )
        assertTrue(WhatsAppInstallStore.isSetupPresentForUid(bound, "seller_uid_1"))
        assertFalse(WhatsAppInstallStore.isSetupPresentForUid(bound, "seller_uid_2"))
        assertFalse(WhatsAppInstallStore.isSetupPresentForUid(bound, ""))
    }
}
