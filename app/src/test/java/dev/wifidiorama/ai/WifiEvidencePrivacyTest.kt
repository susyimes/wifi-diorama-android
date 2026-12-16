package dev.wifidiorama.ai

import dev.wifidiorama.FloorPlan
import dev.wifidiorama.Readings
import dev.wifidiorama.radio.RadioMap
import dev.wifidiorama.radio.WifiSurvey
import org.junit.Assert.*
import org.junit.Test

class WifiEvidencePrivacyTest {

    @Test
    fun homeSnapshotNeverContainsMacBssidSsidTokensOrGps() {
        val plan = FloorPlan.blank().apply {
            fillExample()
            setRouter(3.5f, 5.5f)
            setWallMaterial(0, 3, FloorPlan.WALL_CONCRETE)
        }
        val points = listOf(
            Readings.Point(3.0f, 5.5f, -46, 5180, 866, 1700000000000L),
            Readings.Point(9.2f, 6.2f, -79, 2437, 144, 1700000010000L)
        )
        val link = WifiSurvey.Link(-54, 5180, 866)
        val channel = WifiSurvey.ChannelSummary(
            8,
            5,
            3,
            0,
            -52,
            6,
            3,
            149,
            2,
            mapOf(1 to 1, 6 to 3, 11 to 1, 36 to 1, 149 to 2),
            1700000010000L
        )
        // Train RadioMap with real salted BSSIDs and verify diagnostics strips ALL hashes & MACs
        val map = RadioMap()
        val salt = ByteArray(16) { (it + 7).toByte() }
        val scanA = RadioMap.Scan(100, 200, salt).apply {
            add("aa:11:22:33:44:55", -44, 150)
            add("bb:cc:dd:ee:ff:01", -68, 160)
        }
        val scanB = RadioMap.Scan(200, 300, salt).apply {
            add("aa:11:22:33:44:55", -72, 250)
            add("bb:cc:dd:ee:ff:01", -48, 260)
        }
        val tokenSamplesA = scanA.strongest()
        val tokenSamplesB = scanB.strongest()
        map.learn(0, tokenSamplesA)
        map.learn(3, tokenSamplesB)
        val diag = map.diagnose(tokenSamplesA)

        val snapshot = WifiEvidence.buildHomeSnapshot(plan, points, link, null, channel, diag)
        assertFalse(WifiEvidence.containsSensitiveData(snapshot))
        assertFalse(snapshot.contains("aa:11:22:33:44:55", ignoreCase = true))
        assertFalse(snapshot.contains("bb:cc:dd:ee:ff:01", ignoreCase = true))
        for (hexToken in tokenSamplesA.keys + tokenSamplesB.keys) {
            assertFalse("Hashed AP token must never enter LLM payload", snapshot.contains(hexToken))
        }
        // Verify rich allowed spatial & RF telemetry IS present
        assertTrue(snapshot.contains("客厅"))
        assertTrue(snapshot.contains("承重混凝土墙"))
        assertTrue(snapshot.contains("-46"))
        assertTrue(snapshot.contains("CH6"))
        assertTrue(snapshot.contains("房间间最小指纹距离"))
    }

    @Test
    fun privacyFirewallBlocksMacBssidSsidHashGpsAndApiKeys() {
        val forbiddenPayloads = listOf(
            "路由器 MAC 是 aa:bb:cc:dd:ee:ff",
            "BSSID 12-34-56-78-9A-BC",
            "hashed token 0123456789abcdef0123456789abcdef",
            "SSID: MyHomeWiFi_5G",
            "bssid=11:22:33:44:55:66",
            "坐标 lat: 31.230416, lng: 121.473701",
            "位置 39.904211, 116.407395",
            "测试密钥 sk-proj-abcdefghijklmnopqrstuvwxyz1234"
        )
        for (payload in forbiddenPayloads) {
            assertTrue("Expected sensitive detection for: $payload", WifiEvidence.containsSensitiveData(payload))
            val err = runCatching { WifiEvidence.assertPrivacySafe(payload) }.exceptionOrNull()
            assertTrue("Expected OpenAiException for: $payload", err is OpenAiException)
        }
    }

    @Test
    fun sanitizeTextScrubsAccidentalSensitivePatterns() {
        val dirty = "客厅 SSID:HomeNet aa:bb:cc:dd:ee:ff 在 31.230416, 121.473701"
        val clean = WifiEvidence.sanitizeText(dirty, 200)
        assertFalse(WifiEvidence.containsSensitiveData(clean))
        assertTrue(clean.contains("客厅"))
    }

    @Test
    fun radioMapDiagnosticsExplainsTightMarginWithoutLeakingTokens() {
        val map = RadioMap()
        val s1 = mapOf("0123456789abcdef0123456789abcdef" to -50, "fedcba9876543210fedcba9876543210" to -65)
        val s2 = mapOf("0123456789abcdef0123456789abcdef" to -51, "fedcba9876543210fedcba9876543210" to -64)
        map.learn(0, s1)
        map.learn(1, s2)
        val diag = map.diagnose(s1)
        assertEquals(RadioMap.UNKNOWN, diag.acceptedRoom)
        assertEquals("MARGIN_TOO_SMALL", diag.rejectReason)
        assertEquals(2, diag.observedApCount)
        assertTrue(diag.pairwiseRoomDistance.containsKey("0-1"))

        val text = WifiEvidence.radioDiagnosticsSummary(FloorPlan.showroom(), diag)
        assertFalse(WifiEvidence.containsSensitiveData(text))
        assertTrue(text.contains("MARGIN_TOO_SMALL"))
    }
}
