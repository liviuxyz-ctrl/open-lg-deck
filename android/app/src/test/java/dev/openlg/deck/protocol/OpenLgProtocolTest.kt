package dev.openlg.deck.protocol

import dev.openlg.deck.data.TvProfileCodec
import dev.openlg.deck.data.isDifferentHardwareMac
import dev.openlg.deck.data.normalizeMac
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenLgProtocolTest {
    @Test
    fun extractYoutubeId_parsesAllFormats() {
        assertEquals("dQw4w9WgXcQ", extractYoutubeId("dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", extractYoutubeId("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=42s"))
        assertEquals("dQw4w9WgXcQ", extractYoutubeId("https://youtu.be/dQw4w9WgXcQ?si=abc"))
        assertEquals("dQw4w9WgXcQ", extractYoutubeId("https://youtube.com/shorts/dQw4w9WgXcQ"))
        assertNull(extractYoutubeId("lofi hip hop radio"))
    }

    @Test
    fun normalizeYouTubePairingCode_stripsFormatting() {
        assertEquals("123456789012", normalizeYouTubePairingCode("123 456-789 012"))
    }

    @Test
    fun channelFilter_dedupesHdAndHidesAdultAndRadio() {
        val list = listOf(
            TvChannel(id = "1", number = "1", name = "PRO TV", hd = false),
            TvChannel(id = "2", number = "101", name = "PRO TV HD", hd = true, serviceType = 25),
            TvChannel(id = "3", number = "103", name = "HBO HD", hd = true),
            TvChannel(id = "4", number = "215", name = "SuperONE HD", adult = true, hd = true),
            TvChannel(id = "5", number = "801", name = "Kiss FM Radio", radio = true)
        )

        val res = ChannelEpgHelper.filterChannels(
            all = list,
            query = "",
            dedupeHd = true,
            hideAdult = true,
            hideRadio = true,
            category = "all"
        )
        assertEquals(1, res.hiddenDupes)
        assertEquals(1, res.hiddenAdult)
        assertEquals(listOf("101", "103"), res.channels.map { it.number })

        val moviesOnly = ChannelEpgHelper.filterChannels(
            all = list,
            query = "",
            dedupeHd = true,
            hideAdult = true,
            hideRadio = true,
            category = "movies"
        )
        assertEquals(listOf("103"), moviesOnly.channels.map { it.number })
    }

    @Test
    fun parseEpg_extractsRfAndProgramTimings() {
        val cur = TvCurrentChannel(id = "ch1", number = "103", name = "HBO HD", isScrambled = true, isDescrambled = true)
        val raw = JSONObject()
            .put(
                "channel",
                JSONObject()
                    .put("Frequency", 442000L)
                    .put("physicalNumber", 50)
                    .put("TSID", 232)
                    .put("SVCID", 652)
            )
            .put(
                "programList",
                JSONArray().put(
                    JSONObject()
                        .put("programId", "p1")
                        .put("programName", "Dune")
                        .put("localStartTime", "2026,12,28,22,02,00")
                        .put("localEndTime", "2026,12,29,00,32,00")
                        .put("duration", 9000)
                )
            )
        val parsed = ChannelEpgHelper.parseEpg(cur, raw)
        assertEquals(442.0, parsed.channel.frequencyMhz!!, 0.01)
        assertEquals(50, parsed.channel.physicalNumber)
        assertEquals(1, parsed.programs.size)
        assertEquals("Dune", parsed.programs[0].title)
        assertEquals("22:02", parsed.programs[0].startClock)
        assertEquals("00:32", parsed.programs[0].endClock)
        assertEquals(150, parsed.programs[0].durationMin)
        assertTrue(parsed.channel.isScrambled)
        assertFalse(parsed.channel.isHevc)
    }

    @Test
    fun multiHomeTvProfiles_isolateSameIpByMacAndBindYouTubePerTv() {
        assertEquals("AA:BB:CC:11:22:33", normalizeMac("aa-bb-cc-11-22-33"))
        assertTrue(isDifferentHardwareMac("AA:BB:CC:11:22:33", "AA:BB:CC:44:55:66"))
        assertFalse(isDifferentHardwareMac("AA:BB:CC:11:22:33", ""))

        // Home 1 TV at 192.168.1.50 with its own YouTube Lounge link
        val (afterHome1, home1) = TvProfileCodec.upsertProfile(
            existingList = emptyList(),
            ip = "192.168.1.50",
            mac = "aa:bb:cc:11:22:33",
            nickname = "Living Room",
            clientKey = "key-home-1",
            ytScreenId = "yt-screen-home-1",
            ytLoungeToken = "tok-1",
            ytScreenName = "Living Room YT",
            nowMs = 1000L
        )
        assertEquals("AA:BB:CC:11:22:33", home1.id)
        assertTrue(home1.hasYouTube)

        // Home B (Cabin) ALSO gets 192.168.1.50 on its router, with a different hardware MAC!
        val (afterHome2, home2) = TvProfileCodec.upsertProfile(
            existingList = afterHome1,
            ip = "192.168.1.50",
            mac = "aa:bb:cc:44:55:66",
            nickname = "Cabin",
            clientKey = "key-home-2",
            nowMs = 2000L
        )
        // Both profiles MUST coexist without overwriting each other!
        assertEquals(2, afterHome2.size)
        assertEquals("AA:BB:CC:44:55:66", home2.id)
        assertFalse(home2.hasYouTube) // Cabin TV does NOT inherit Home 1's YouTube link!

        // DHCP shifts Home 1 to 192.168.1.99 -> MAC key preserves clientKey, nickname, AND YouTube link!
        val (afterDhcp, home1Moved) = TvProfileCodec.upsertProfile(
            existingList = afterHome2,
            ip = "192.168.1.99",
            mac = "AA:BB:CC:11:22:33",
            nowMs = 3000L
        )
        assertEquals(2, afterDhcp.size)
        assertEquals("192.168.1.99", home1Moved.ip)
        assertEquals("Living Room", home1Moved.nickname)
        assertEquals("key-home-1", home1Moved.clientKey)
        assertEquals("yt-screen-home-1", home1Moved.ytScreenId)

        // Round-trip JSON serialization preserves both profiles cleanly
        val roundTrip = TvProfileCodec.parse(TvProfileCodec.serialize(afterDhcp))
        assertEquals(2, roundTrip.size)
        assertEquals("yt-screen-home-1", roundTrip.first { it.id == "AA:BB:CC:11:22:33" }.ytScreenId)
        assertEquals("", roundTrip.first { it.id == "AA:BB:CC:44:55:66" }.ytScreenId)
    }

    @Test
    fun backupImport_supportsBothAndroidAndWebBridgeFormats() {
        val bridgeJson = """
            {
              "AA:BB:CC:11:22:33": {
                "host": "192.168.1.50",
                "mac": "AA:BB:CC:11:22:33",
                "nickname": "Living Room",
                "clientKey": "bridge-key-1",
                "useTls": true,
                "youtube": {
                  "screenId": "yt-bridge-1",
                  "loungeToken": "tok-b1",
                  "screenName": "YouTube on TV"
                }
              }
            }
        """.trimIndent()

        val (restored, count) = TvProfileCodec.importFromJson(emptyList(), bridgeJson, nowMs = 5000L)
        assertEquals(1, count)
        assertEquals("AA:BB:CC:11:22:33", restored[0].id)
        assertEquals("bridge-key-1", restored[0].clientKey)
        assertEquals("yt-bridge-1", restored[0].ytScreenId)

        val androidBackup = JSONObject().put("profiles", JSONArray(TvProfileCodec.serialize(restored))).toString()
        val (reimported, count2) = TvProfileCodec.importFromJson(emptyList(), androidBackup, nowMs = 6000L)
        assertEquals(1, count2)
        assertEquals("Living Room", reimported[0].nickname)
    }
}
