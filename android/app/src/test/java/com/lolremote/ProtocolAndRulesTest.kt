package com.lolremote

import com.lolremote.data.network.PinnedTls
import com.lolremote.data.protocol.QrPairingPayload
import com.lolremote.data.protocol.ServerEventEnvelope
import com.lolremote.ui.runes.SecondaryRunePick
import com.lolremote.ui.runes.updateSecondarySelection
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class ProtocolAndRulesTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun secondary_rune_selection_rotates_oldest_row() {
        var picks = listOf(
            SecondaryRunePick(rowIndex = 0, perkId = 8226),
            SecondaryRunePick(rowIndex = 1, perkId = 8210)
        )
        // Picking a 3rd rune from row 2 drops oldest (row 0)
        picks = updateSecondarySelection(picks, rowIndex = 2, perkId = 8237)
        assertEquals(2, picks.size)
        assertEquals(8210, picks[0].perkId)
        assertEquals(8237, picks[1].perkId)

        // Picking another rune in row 1 replaces row 1 only
        picks = updateSecondarySelection(picks, rowIndex = 1, perkId = 8234)
        assertEquals(2, picks.size)
        assertTrue(picks.any { it.rowIndex == 2 && it.perkId == 8237 })
        assertTrue(picks.any { it.rowIndex == 1 && it.perkId == 8234 })
    }

    @Test
    fun pinned_tls_accepts_only_local_lan_hosts() {
        assertTrue(PinnedTls.isLocalLanHost("192.168.1.42"))
        assertTrue(PinnedTls.isLocalLanHost("10.0.0.5"))
        assertTrue(PinnedTls.isLocalLanHost("172.16.0.10"))
        assertTrue(PinnedTls.isLocalLanHost("lolremote.local"))
        assertFalse(PinnedTls.isLocalLanHost("8.8.8.8"))
        assertFalse(PinnedTls.isLocalLanHost("evil.example.com"))
    }

    @Test
    fun protocol_models_deserialize_cleanly() {
        val qrRaw = """
            {"v":1,"serverId":"550e8400-e29b-41d4-a716-446655440000","ip":"192.168.1.42","port":38443,"fp":"ABCD","code":"secret"}
        """.trimIndent()
        val qr = json.decodeFromString<QrPairingPayload>(qrRaw)
        assertEquals(38443, qr.port)
        assertEquals("secret", qr.code)

        val evtRaw = """{"type":"PING","serverTimeMs":1797529440000,"payload":null}"""
        val evt = json.decodeFromString<ServerEventEnvelope>(evtRaw)
        assertEquals("PING", evt.type)
    }
}
