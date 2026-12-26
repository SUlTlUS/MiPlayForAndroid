package com.suitius.dlnacast.miplay

import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MiPlayRustCoreTest {
    @Test
    fun convertsIpv4ToBigEndianInt() {
        val addr = InetAddress.getByAddress(byteArrayOf(192.toByte(), 168.toByte(), 10, 99))
        assertEquals(0xC0A80A63.toInt(), ipv4ToBigEndianInt(addr))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsIpv6ForIpv4Conversion() {
        val ipv6 = InetAddress.getByName("::1")
        ipv4ToBigEndianInt(ipv6)
    }

    @Test
    fun mapsRustEnumsSafely() {
        assertEquals(MiPlayRustEngineState.Idle, MiPlayRustEngineState.fromCode(0))
        assertEquals(MiPlayRustEngineState.Listening, MiPlayRustEngineState.fromCode(1))
        assertEquals(MiPlayRustEngineState.Handshaking, MiPlayRustEngineState.fromCode(2))
        assertEquals(MiPlayRustEngineState.Streaming, MiPlayRustEngineState.fromCode(3))
        assertEquals(MiPlayRustEngineState.Stopped, MiPlayRustEngineState.fromCode(4))
        assertEquals(MiPlayRustEngineState.Error, MiPlayRustEngineState.fromCode(5))
        assertEquals(MiPlayRustEngineState.Error, MiPlayRustEngineState.fromCode(999))

        assertEquals(MiPlayAudioCodecPreference.AutoPreferLowLatency, MiPlayAudioCodecPreference.fromCode(0))
        assertEquals(MiPlayAudioCodecPreference.AacOnly, MiPlayAudioCodecPreference.fromCode(1))
        assertEquals(MiPlayAudioCodecPreference.LpcmPreferred, MiPlayAudioCodecPreference.fromCode(2))
        assertEquals(MiPlayAudioCodecPreference.AutoPreferLowLatency, MiPlayAudioCodecPreference.fromCode(-1))

        assertEquals(MiPlayAudioEncodeType.Lpcm, MiPlayAudioEncodeType.fromCode(0))
        assertEquals(MiPlayAudioEncodeType.Aac, MiPlayAudioEncodeType.fromCode(1))
        assertEquals(MiPlayAudioEncodeType.AacEld, MiPlayAudioEncodeType.fromCode(2))
        assertEquals(MiPlayAudioEncodeType.Flac, MiPlayAudioEncodeType.fromCode(3))
        assertEquals(MiPlayAudioEncodeType.Opus, MiPlayAudioEncodeType.fromCode(4))
        assertEquals(MiPlayAudioEncodeType.Lhdc, MiPlayAudioEncodeType.fromCode(5))
        assertNull(MiPlayAudioEncodeType.fromCode(42))
    }

    @Test
    fun unpacksEngineStatsCorrectly() {
        val longs = longArrayOf(
            3L,        // state = Streaming
            0L,        // negotiatedEncodeType = Lpcm
            48_000L,   // negotiatedSampleRate
            1L,        // negotiatedUseV2 = true
            50_000L,   // controlPort
            50_001L,   // timerPort
            0L,        // reserved
            120L,      // accessUnits
            240L,      // rtpFrames
            99_000L,   // wireBytes
            40L,       // historyCount
            1_250L,    // bestRttUs
            32L,       // receiverLatencyMs
            1_536_000L,// receiverBitrateBps
            238L,      // receiverRtpPackets
            5L,        // videoLatencyReports
            1L,        // mediaEncrypted = true
            180L,      // recommendedBufferMs
        )
        val stats = MiPlayRustEngineStats.unpack(longs, driftPpm = -2.5)
        assertEquals(MiPlayRustEngineState.Streaming, stats.state)
        assertEquals(MiPlayAudioEncodeType.Lpcm, stats.negotiatedEncodeType)
        assertEquals(48_000, stats.negotiatedSampleRate)
        assertTrue(stats.negotiatedUseV2)
        assertEquals(50_000, stats.controlPort)
        assertEquals(50_001, stats.timerPort)
        assertEquals(120L, stats.accessUnits)
        assertEquals(240L, stats.rtpFrames)
        assertEquals(99_000L, stats.wireBytes)
        assertEquals(40L, stats.historyCount)
        assertEquals(1_250L, stats.bestRttUs)
        assertEquals(-2.5, stats.driftPpm, 0.0001)
        assertEquals(32, stats.receiverLatencyMs)
        assertEquals(1_536_000, stats.receiverBitrateBps)
        assertEquals(238L, stats.receiverRtpPackets)
        assertEquals(5L, stats.videoLatencyReports)
        assertTrue(stats.mediaEncrypted)
        assertEquals(180, stats.recommendedBufferMs)
    }

    @Test
    fun unpacksDlnaStatsCorrectly() {
        val disconnected = MiPlayRustDlnaStats.unpack(longArrayOf(49_555L, 0L, 0L, 0L))
        assertEquals(49_555, disconnected.port)
        assertFalse(disconnected.connected)
        assertEquals(0L, disconnected.framesSent)
        assertEquals(0L, disconnected.bytesSent)

        val connected = MiPlayRustDlnaStats.unpack(longArrayOf(49_560L, 1L, 100L, 409_600L))
        assertEquals(49_560, connected.port)
        assertTrue(connected.connected)
        assertEquals(100L, connected.framesSent)
        assertEquals(409_600L, connected.bytesSent)
    }

    @Test
    fun wrapsRawAacLcWithValidAdtsHeaderAndIsIdempotent() {
        val raw = ByteArray(300) { (it and 0xFF).toByte() }
        val adts = wrapAacLcAdts48kStereo(raw)
        assertEquals(307, adts.size)
        assertEquals(0xFF.toByte(), adts[0])
        assertEquals(0xF1.toByte(), adts[1])
        val profile = (adts[2].toInt() and 0xFF) shr 6
        val freqIdx = ((adts[2].toInt() and 0xFF) shr 2) and 0x0F
        val channels = ((adts[2].toInt() and 0x01) shl 2) or ((adts[3].toInt() and 0xFF) shr 6)
        val frameLen = ((adts[3].toInt() and 0x03) shl 11) or
            ((adts[4].toInt() and 0xFF) shl 3) or
            ((adts[5].toInt() and 0xFF) shr 5)
        assertEquals(1, profile)
        assertEquals(3, freqIdx)
        assertEquals(2, channels)
        assertEquals(307, frameLen)

        val wrappedAgain = wrapAacLcAdts48kStereo(adts)
        assertEquals(307, wrappedAgain.size)
        assertTrue(adts.contentEquals(wrappedAgain))
    }
}
