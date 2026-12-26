package com.suitius.dlnacast.miplay

import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.atomic.AtomicLong

enum class MiPlayRustEngineState(val code: Int) {
    Idle(0),
    Listening(1),
    Handshaking(2),
    Streaming(3),
    Stopped(4),
    Error(5);

    companion object {
        fun fromCode(code: Int): MiPlayRustEngineState =
            entries.firstOrNull { it.code == code } ?: Error
    }
}

enum class MiPlayAudioCodecPreference(val code: Int) {
    AutoPreferLowLatency(0),
    AacOnly(1),
    LpcmPreferred(2);

    companion object {
        fun fromCode(code: Int): MiPlayAudioCodecPreference =
            entries.firstOrNull { it.code == code } ?: AutoPreferLowLatency
    }
}

enum class MiPlayAudioEncodeType(val code: Int) {
    Lpcm(0),
    Aac(1),
    AacEld(2),
    Flac(3),
    Opus(4),
    Lhdc(5);

    companion object {
        fun fromCode(code: Int): MiPlayAudioEncodeType? =
            entries.firstOrNull { it.code == code }
    }
}

data class MiPlayRustEngineStats(
    val state: MiPlayRustEngineState,
    val negotiatedEncodeType: MiPlayAudioEncodeType?,
    val negotiatedSampleRate: Int,
    val negotiatedUseV2: Boolean,
    val controlPort: Int,
    val timerPort: Int,
    val accessUnits: Long,
    val rtpFrames: Long,
    val wireBytes: Long,
    val historyCount: Long,
    val bestRttUs: Long,
    val driftPpm: Double,
    val receiverLatencyMs: Int,
    val receiverBitrateBps: Int,
    val receiverRtpPackets: Long,
    val videoLatencyReports: Long,
    val mediaEncrypted: Boolean,
    val recommendedBufferMs: Int,
) {
    companion object {
        internal const val LONG_COUNT = 18

        internal fun unpack(longs: LongArray, driftPpm: Double): MiPlayRustEngineStats {
            require(longs.size >= LONG_COUNT) { "Expected $LONG_COUNT stat longs, got ${longs.size}" }
            return MiPlayRustEngineStats(
                state = MiPlayRustEngineState.fromCode(longs[0].toInt()),
                negotiatedEncodeType = MiPlayAudioEncodeType.fromCode(longs[1].toInt()),
                negotiatedSampleRate = longs[2].toInt(),
                negotiatedUseV2 = longs[3] != 0L,
                controlPort = longs[4].toInt() and 0xFFFF,
                timerPort = longs[5].toInt() and 0xFFFF,
                accessUnits = longs[7],
                rtpFrames = longs[8],
                wireBytes = longs[9],
                historyCount = longs[10],
                bestRttUs = longs[11],
                driftPpm = driftPpm,
                receiverLatencyMs = longs[12].toInt(),
                receiverBitrateBps = longs[13].toInt(),
                receiverRtpPackets = longs[14],
                videoLatencyReports = longs[15],
                mediaEncrypted = longs[16] != 0L,
                recommendedBufferMs = longs[17].toInt(),
            )
        }
    }
}

data class MiPlayRustDlnaStats(
    val port: Int,
    val connected: Boolean,
    val framesSent: Long,
    val bytesSent: Long,
) {
    companion object {
        internal const val LONG_COUNT = 4

        internal fun unpack(longs: LongArray): MiPlayRustDlnaStats {
            require(longs.size >= LONG_COUNT) { "Expected $LONG_COUNT DLNA stat longs, got ${longs.size}" }
            return MiPlayRustDlnaStats(
                port = longs[0].toInt() and 0xFFFF,
                connected = longs[1] != 0L,
                framesSent = longs[2],
                bytesSent = longs[3],
            )
        }
    }
}

internal fun ipv4ToBigEndianInt(address: InetAddress): Int {
    val bytes = address.address
    require(bytes.size == 4) { "Expected IPv4 address, got ${bytes.size} bytes: $address" }
    return ((bytes[0].toInt() and 0xFF) shl 24) or
        ((bytes[1].toInt() and 0xFF) shl 16) or
        ((bytes[2].toInt() and 0xFF) shl 8) or
        (bytes[3].toInt() and 0xFF)
}

internal fun resolveLocalIpv4For(remoteHost: String): InetAddress {
    val remote = InetAddress.getByName(remoteHost)
    runCatching {
        DatagramSocket().use { socket ->
            socket.connect(remote, 8899)
            val local = socket.localAddress
            if (local is Inet4Address && !local.isAnyLocalAddress && !local.isLoopbackAddress) {
                return local
            }
        }
    }
    val interfaces = NetworkInterface.getNetworkInterfaces()
    while (interfaces.hasMoreElements()) {
        val iface = interfaces.nextElement()
        if (!iface.isUp || iface.isLoopback) continue
        val addrs = iface.inetAddresses
        while (addrs.hasMoreElements()) {
            val addr = addrs.nextElement()
            if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                return addr
            }
        }
    }
    return InetAddress.getByAddress(byteArrayOf(0, 0, 0, 0))
}

object MiPlayRustCore {
    val loadError: String?
    val isAvailable: Boolean

    init {
        var error: String? = null
        val loaded = try {
            System.loadLibrary("miplay_core")
            System.loadLibrary("miplay_jni")
            true
        } catch (t: UnsatisfiedLinkError) {
            error = t.message ?: t.javaClass.simpleName
            false
        } catch (t: SecurityException) {
            error = t.message ?: t.javaClass.simpleName
            false
        }
        loadError = error
        isAvailable = loaded
    }

    fun coreVersion(): Int = nativeCoreVersion()

    fun buildMdnsPtrQuery(serviceName: String): ByteArray =
        nativeBuildMdnsPtrQuery(serviceName)
            ?: error("Rust miplay_build_mdns_ptr_query failed for $serviceName")

    fun parseMdnsResponseJson(packet: ByteArray): String =
        nativeParseMdnsResponseJson(packet)

    fun routePcmStereo(pcm: ByteArray, route: Int): ByteArray =
        nativePcmRouteStereo(pcm, route)
            ?: error("Rust miplay_pcm_route_stereo failed")

    external fun nativeCoreVersion(): Int

    external fun nativeEngineCreate(
        bindIpv4Be: Int,
        advertiseV2: Boolean,
        preference: Int,
        initialTimeOffsetUs: Long,
    ): Long

    external fun nativeEngineStart(
        handle: Long,
        requestedControlPort: Int,
        outPorts: IntArray,
    ): Int

    external fun nativeEngineConnectControl(
        handle: Long,
        receiverIpv4Be: Int,
        controlPort: Int,
    ): Int

    external fun nativeEngineSetAacEldSupported(handle: Long, enabled: Boolean): Int
    external fun nativeEngineSetMediaEncryption(handle: Long, enabled: Boolean): Int
    external fun nativeEnginePushAdts(handle: Long, adts: ByteArray, ptsUs: Long): Int
    external fun nativeEnginePushPcm16(
        handle: Long,
        pcm: ByteArray,
        sampleRate: Int,
        ptsUs: Long,
    ): Int

    external fun nativeEnginePause(handle: Long): Int
    external fun nativeEngineResume(handle: Long): Int
    external fun nativeEngineSetVolume(handle: Long, volume: Int): Int
    external fun nativeEngineGetVolume(handle: Long): Int
    external fun nativeEngineIsPaused(handle: Long): Int
    external fun nativeEngineUpdateTimeOffset(handle: Long, offsetUs: Long): Int
    external fun nativeEngineSendMediaMetadata(
        handle: Long,
        artist: String?,
        album: String?,
        title: String?,
        durationMs: Int,
        sourceName: String?,
        volume: Int,
    ): Int

    external fun nativeEngineGetStats(
        handle: Long,
        outLongs: LongArray,
        outDouble: DoubleArray,
    ): Int

    external fun nativeEngineLastError(handle: Long): String
    external fun nativeEngineLastNegotiation(handle: Long): String
    external fun nativeEngineStop(handle: Long)
    external fun nativeEngineDestroy(handle: Long)

    external fun nativeDlnaCreate(
        bindIpv4Be: Int,
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int,
    ): Long

    external fun nativeDlnaStart(handle: Long, requestedPort: Int): Int
    external fun nativeDlnaPushPcm(handle: Long, pcm: ByteArray): Int
    external fun nativeDlnaGetStats(handle: Long, outLongs: LongArray): Int
    external fun nativeDlnaStop(handle: Long)
    external fun nativeDlnaDestroy(handle: Long)

    external fun nativeBuildMdnsPtrQuery(serviceName: String): ByteArray?
    external fun nativeParseMdnsResponseJson(packet: ByteArray): String
    external fun nativePcmRouteStereo(pcm: ByteArray, route: Int): ByteArray?
}

class MiPlayRustEngine(
    bindAddress: InetAddress,
    advertiseV2: Boolean = true,
    preference: MiPlayAudioCodecPreference = MiPlayAudioCodecPreference.AutoPreferLowLatency,
    initialTimeOffsetUs: Long = 0L,
) : AutoCloseable {
    private val handle = AtomicLong(0L)

    init {
        check(MiPlayRustCore.isAvailable) {
            "Rust native core (libmiplay_core.so / libmiplay_jni.so) is not loaded" +
                MiPlayRustCore.loadError?.let { ": $it" }.orEmpty()
        }
        val ptr = MiPlayRustCore.nativeEngineCreate(
            ipv4ToBigEndianInt(bindAddress),
            advertiseV2,
            preference.code,
            initialTimeOffsetUs,
        )
        check(ptr != 0L) { "Failed to create Rust MiPlayStreamEngine" }
        handle.set(ptr)
    }

    var controlPort: Int = 0
        private set
    var timerPort: Int = 0
        private set

    private fun requireHandle(): Long {
        val ptr = handle.get()
        check(ptr != 0L) { "MiPlayRustEngine is closed" }
        return ptr
    }

    fun start(requestedControlPort: Int = 0) {
        val ports = IntArray(2)
        val rc = MiPlayRustCore.nativeEngineStart(requireHandle(), requestedControlPort, ports)
        check(rc == 0) { "Rust miplay_engine_start failed with code $rc" }
        controlPort = ports[0]
        timerPort = ports[1]
    }

    fun connectControl(receiverHost: String, controlPort: Int = 8899) {
        val addr = InetAddress.getByName(receiverHost)
        val rc = MiPlayRustCore.nativeEngineConnectControl(
            requireHandle(),
            ipv4ToBigEndianInt(addr),
            controlPort,
        )
        if (rc != 0) {
            val detail = lastError()
            error(
                if (detail.isNotEmpty()) {
                    "Rust miplay_engine_connect_control failed ($rc): $detail"
                } else {
                    "Rust miplay_engine_connect_control failed ($rc)"
                },
            )
        }
    }

    fun setAacEldSupported(enabled: Boolean) {
        val rc = MiPlayRustCore.nativeEngineSetAacEldSupported(requireHandle(), enabled)
        check(rc == 0) { "Rust miplay_engine_set_aac_eld_supported failed with code $rc" }
    }

    fun setMediaEncryptionEnabled(enabled: Boolean) {
        val rc = MiPlayRustCore.nativeEngineSetMediaEncryption(requireHandle(), enabled)
        check(rc == 0) { "Rust miplay_engine_set_media_encryption failed with code $rc" }
    }

    fun pushAdts(adts: ByteArray, ptsUs: Long): Boolean =
        MiPlayRustCore.nativeEnginePushAdts(requireHandle(), adts, ptsUs) == 0

    fun pushPcm16(pcm: ByteArray, sampleRate: Int, ptsUs: Long): Boolean =
        MiPlayRustCore.nativeEnginePushPcm16(requireHandle(), pcm, sampleRate, ptsUs) == 0

    fun pause() {
        val rc = MiPlayRustCore.nativeEnginePause(requireHandle())
        check(rc == 0) { "Rust miplay_engine_pause failed with code $rc" }
    }

    fun resume() {
        val rc = MiPlayRustCore.nativeEngineResume(requireHandle())
        check(rc == 0) { "Rust miplay_engine_resume failed with code $rc" }
    }

    fun setVolume(volume: Int) {
        val clamped = volume.coerceIn(0, 100)
        val rc = MiPlayRustCore.nativeEngineSetVolume(requireHandle(), clamped)
        check(rc == 0) { "Rust miplay_engine_set_volume failed with code $rc" }
    }

    fun getVolume(): Int? {
        val ptr = handle.get()
        if (ptr == 0L) return null
        val value = MiPlayRustCore.nativeEngineGetVolume(ptr)
        return value.takeIf { it in 0..100 }
    }

    fun isPaused(): Boolean {
        val ptr = handle.get()
        if (ptr == 0L) return false
        return MiPlayRustCore.nativeEngineIsPaused(ptr) != 0
    }

    fun updateTimeOffsetUs(offsetUs: Long) {
        val rc = MiPlayRustCore.nativeEngineUpdateTimeOffset(requireHandle(), offsetUs)
        check(rc == 0) { "Rust miplay_engine_update_time_offset failed with code $rc" }
    }

    fun sendMediaMetadata(
        artist: String?,
        album: String?,
        title: String?,
        durationMs: Int,
        sourceName: String?,
        volume: Int,
    ): Boolean = MiPlayRustCore.nativeEngineSendMediaMetadata(
        requireHandle(),
        artist,
        album,
        title,
        durationMs,
        sourceName,
        volume,
    ) == 0

    fun getStats(): MiPlayRustEngineStats {
        val longs = LongArray(MiPlayRustEngineStats.LONG_COUNT)
        val dbl = DoubleArray(1)
        val rc = MiPlayRustCore.nativeEngineGetStats(requireHandle(), longs, dbl)
        check(rc == 0) { "Rust miplay_engine_get_stats failed with code $rc" }
        return MiPlayRustEngineStats.unpack(longs, dbl[0])
    }

    fun lastError(): String {
        val ptr = handle.get()
        return if (ptr == 0L) "" else MiPlayRustCore.nativeEngineLastError(ptr)
    }

    fun lastNegotiation(): String {
        val ptr = handle.get()
        return if (ptr == 0L) "" else MiPlayRustCore.nativeEngineLastNegotiation(ptr)
    }

    fun stop() {
        val ptr = handle.get()
        if (ptr != 0L) {
            MiPlayRustCore.nativeEngineStop(ptr)
        }
    }

    override fun close() {
        val ptr = handle.getAndSet(0L)
        if (ptr != 0L) {
            MiPlayRustCore.nativeEngineStop(ptr)
            MiPlayRustCore.nativeEngineDestroy(ptr)
        }
    }
}

class MiPlayRustDlnaServer(
    bindAddress: InetAddress,
    sampleRate: Int = 48_000,
    channels: Int = 2,
    bitsPerSample: Int = 16,
) : AutoCloseable {
    private val handle = AtomicLong(0L)

    init {
        check(MiPlayRustCore.isAvailable) {
            "Rust native core (libmiplay_core.so / libmiplay_jni.so) is not loaded" +
                MiPlayRustCore.loadError?.let { ": $it" }.orEmpty()
        }
        val ptr = MiPlayRustCore.nativeDlnaCreate(
            ipv4ToBigEndianInt(bindAddress),
            sampleRate,
            channels,
            bitsPerSample,
        )
        check(ptr != 0L) { "Failed to create Rust DlnaHttpStreamServer" }
        handle.set(ptr)
    }

    var port: Int = 0
        private set

    private fun requireHandle(): Long {
        val ptr = handle.get()
        check(ptr != 0L) { "MiPlayRustDlnaServer is closed" }
        return ptr
    }

    fun start(requestedPort: Int = 0): Int {
        val boundPort = MiPlayRustCore.nativeDlnaStart(requireHandle(), requestedPort)
        check(boundPort > 0) { "Rust miplay_dlna_server_start failed with code $boundPort" }
        port = boundPort
        return boundPort
    }

    fun pushPcm(pcm: ByteArray): Boolean =
        MiPlayRustCore.nativeDlnaPushPcm(requireHandle(), pcm) == 0

    fun getStats(): MiPlayRustDlnaStats {
        val longs = LongArray(MiPlayRustDlnaStats.LONG_COUNT)
        val rc = MiPlayRustCore.nativeDlnaGetStats(requireHandle(), longs)
        check(rc == 0) { "Rust miplay_dlna_server_get_stats failed with code $rc" }
        return MiPlayRustDlnaStats.unpack(longs)
    }

    fun stop() {
        val ptr = handle.get()
        if (ptr != 0L) {
            MiPlayRustCore.nativeDlnaStop(ptr)
        }
    }

    override fun close() {
        val ptr = handle.getAndSet(0L)
        if (ptr != 0L) {
            MiPlayRustCore.nativeDlnaStop(ptr)
            MiPlayRustCore.nativeDlnaDestroy(ptr)
        }
    }
}
