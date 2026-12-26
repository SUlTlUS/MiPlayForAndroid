package com.suitius.dlnacast.miplay

import android.content.Context
import android.media.projection.MediaProjection
import android.util.Log
import com.suitius.dlnacast.audio.AudioChannelRoute
import com.suitius.dlnacast.audio.PcmAudioCapture
import com.suitius.dlnacast.audio.PcmFrameBuffer
import com.suitius.dlnacast.audio.PlaybackAudioCapture
import com.suitius.dlnacast.audio.RootPlaybackAudioCapture
import com.suitius.dlnacast.audio.RoutedPcmOutput
import com.suitius.dlnacast.audio.applyToStereoPcm16
import com.suitius.dlnacast.model.DlnaRenderer
import com.suitius.dlnacast.service.CastSession
import com.suitius.dlnacast.service.ReceiverConnectionState
import com.suitius.dlnacast.service.ReceiverControlState
import com.suitius.dlnacast.service.ReceiverVolumeCoordinator
import com.suitius.dlnacast.service.ReceiverVolumeDispatch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.LockSupport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope

class MiPlayCastSession(
    context: Context,
    private val sessionId: String,
    private val renderers: List<DlnaRenderer>,
    projection: MediaProjection?,
    private val onProjectionStopped: () -> Unit,
    matchingUid: Int? = null,
    private val channelRoutes: List<AudioChannelRoute> = List(renderers.size) { AudioChannelRoute.Stereo },
    rootCapture: Boolean = false,
    private val report: (String) -> Unit,
    private val onStateChanged: () -> Unit = {},
) : CastSession {
    init {
        require(renderers.isNotEmpty()) { "至少需要选择一台 MiPlay 音箱" }
        require(renderers.size <= MAX_RECEIVERS) { "MiPlay 音箱数量超过协议组上限" }
        require(channelRoutes.size == renderers.size) { "每台 MiPlay 音箱都必须有对应的声道路由" }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sourceFrames = PcmFrameBuffer(
        MiPlayAudioPipeline.PCM_BUFFER_FRAMES,
        PcmFrameBuffer.MIPLAY_FRAME_BYTES,
    )
    private val capture: PcmAudioCapture = if (rootCapture) {
        RootPlaybackAudioCapture(
            context = context,
            outputs = listOf(RoutedPcmOutput(sourceFrames, AudioChannelRoute.Stereo)),
        )
    } else {
        PlaybackAudioCapture(
            context = context,
            projection = requireNotNull(projection) { "MediaProjection capture requires a projection token" },
            outputs = listOf(RoutedPcmOutput(sourceFrames, AudioChannelRoute.Stereo)),
            onProjectionStopped = onProjectionStopped,
            matchingUid = matchingUid,
        )
    }

    private val closed = AtomicBoolean(false)
    private val receivers = CopyOnWriteArrayList<ReceiverConnection>()
    private val aacPipelines = ConcurrentHashMap<AudioChannelRoute, AacRoutePipeline>()
    private val aacPipelineLock = Any()
    private val volumeCoordinator = ReceiverVolumeCoordinator(sessionId)
    @Volatile private var failure: String? = null
    @Volatile private var streamingStarted = false
    private var pcmJob: Job? = null

    override val bufferedMilliseconds: Int
        get() {
            val recommended = receivers.mapNotNull { it.cachedStats?.recommendedBufferMs }
                .filter { it > 0 }
                .maxOrNull()
            return recommended ?: maxOf(
                sourceFrames.bufferedMilliseconds,
                aacPipelines.values.maxOfOrNull { it.buffer.bufferedMilliseconds } ?: 0,
            )
        }
    override val protocolLabel: String get() = "MiPlay"
    override val codecLabel: String
        get() {
            val stats = receivers.firstOrNull { it.connectionState == ReceiverConnectionState.CONNECTED }?.cachedStats
                ?: receivers.firstNotNullOfOrNull { it.cachedStats }
                ?: return ""
            return when (stats.negotiatedEncodeType) {
                MiPlayAudioEncodeType.Lpcm -> "LPCM"
                MiPlayAudioEncodeType.AacEld -> "AAC-ELD"
                else -> "AAC"
            }
        }
    override val mediaEncrypted: Boolean
        get() = receivers.any { it.cachedStats?.mediaEncrypted == true }
    override val receiverLatencyMs: Int
        get() = receivers.mapNotNull { it.cachedStats?.receiverLatencyMs }
            .filter { it > 0 }
            .maxOrNull() ?: 0
    override val overruns: Long get() = sourceFrames.overruns
    override val supportsPlaybackControl: Boolean get() = true
    override val supportsCaptureSwitch: Boolean get() = capture.supportsUidFilter
    override val receiverPaused: Boolean
        get() = receiverControls.filter { it.connectionState == ReceiverConnectionState.CONNECTED }
            .let { ready -> ready.isNotEmpty() && ready.all { it.paused } }
    override val receiverVolume: Int?
        get() = receiverControls
            .filter { it.connectionState == ReceiverConnectionState.CONNECTED }
            .mapNotNull { it.volume }
            .maxOrNull()
    override val receiverControls: List<ReceiverControlState>
        get() {
            val volumeSnapshots = volumeCoordinator.snapshots().associateBy { it.rendererId }
            return receivers.map { receiver ->
                val volume = volumeSnapshots[receiver.volumeKey]
                val connected = receiver.connectionState == ReceiverConnectionState.CONNECTED
                ReceiverControlState(
                    name = receiver.renderer.name,
                    paused = connected && (receiver.engine?.isPaused() == true),
                    volume = volume?.confirmedVolume?.takeIf { connected },
                    rendererId = receiver.renderer.id,
                    rendererHost = receiver.renderer.host,
                    connectionState = receiver.connectionState,
                    pendingVolume = volume?.pendingVolume?.takeIf { connected },
                    error = receiver.error ?: volume?.error,
                    channelRoute = receiver.channelRoute,
                )
            }
        }
    override val failureMessage: String? get() = failure ?: capture.failureMessage

    override val streamDetail: String
        get() {
            val activeStats = receivers.firstOrNull { it.connectionState == ReceiverConnectionState.CONNECTED }?.cachedStats
                ?: receivers.firstNotNullOfOrNull { it.cachedStats }
            val parts = buildList {
                if (receivers.size > 1) add("${receivers.size} 台音箱")
                if (activeStats != null) {
                    val codec = when (activeStats.negotiatedEncodeType) {
                        MiPlayAudioEncodeType.Lpcm -> "LPCM"
                        MiPlayAudioEncodeType.AacEld -> "AAC-ELD"
                        else -> "AAC"
                    }
                    add(codec)
                    if (activeStats.mediaEncrypted) add("加密")
                    when {
                        activeStats.receiverLatencyMs > 0 -> add("延迟 ${activeStats.receiverLatencyMs} ms")
                        activeStats.recommendedBufferMs > 0 -> add("缓冲 ${activeStats.recommendedBufferMs} ms")
                    }
                } else {
                    add(receivers.firstOrNull()?.receiverState ?: "已连接")
                }
            }
            return parts.joinToString(" · ")
        }

    override val diagnosticDetail: String
        get() {
            var totalAu = 0L
            var totalRtp = 0L
            var totalWire = 0L
            val parts = receivers.map { receiver ->
                val stats = receiver.cachedStats
                if (stats != null) {
                    totalAu += stats.accessUnits
                    totalRtp += stats.rtpFrames
                    totalWire += stats.wireBytes
                    val proto = if (stats.negotiatedUseV2) "V2" else "V1"
                    val codec = when (stats.negotiatedEncodeType) {
                        MiPlayAudioEncodeType.Lpcm -> "LPCM"
                        MiPlayAudioEncodeType.AacEld -> "AAC-ELD"
                        else -> "AAC"
                    }
                    val enc = if (stats.mediaEncrypted) "加密" else "明文"
                    val latency = if (stats.receiverLatencyMs > 0) " 延迟${stats.receiverLatencyMs}ms" else ""
                    val buf = if (stats.recommendedBufferMs > 0) " 缓冲${stats.recommendedBufferMs}ms" else ""
                    "${receiver.renderer.name}: $proto/$codec/$enc$latency$buf"
                } else {
                    "${receiver.renderer.name}: ${receiver.receiverState}"
                }
            }
            return "MiPlay (Rust) ${receivers.size} 台 · AU $totalAu · RTP $totalRtp · $totalWire B · " +
                "PCM nonZero ${sourceFrames.nonZeroSampleCount}/${sourceFrames.sampleCount} · " +
                "peak ${"%.4f".format(sourceFrames.peakNormalized)} · " +
                "drop ${sourceFrames.overruns}/empty ${sourceFrames.underruns} · ${parts.joinToString(" · ")}"
        }

    override suspend fun start() {
        check(!closed.get()) { "MiPlay session is closed" }
        check(MiPlayRustCore.isAvailable) {
            "未能加载 Rust MiPlayCore 原生库（libmiplay_core.so / libmiplay_jni.so）" +
                MiPlayRustCore.loadError?.let { "：$it" }.orEmpty()
        }
        phaseReport("正在启动音频捕获…")
        capture.start()

        renderers.forEachIndexed { index, renderer ->
            receivers += ReceiverConnection(renderer, channelRoutes[index])
        }
        coroutineScope {
            receivers.mapIndexed { index, receiver ->
                async(Dispatchers.IO) {
                    phaseReport("正在连接 ${receiver.renderer.name}…")
                    receiver.start()
                }
            }.awaitAll()
        }

        streamingStarted = true
        pcmJob = scope.launch {
            runCatching { fanOutPcm() }.onFailure {
                if (!closed.get()) markFailure("Rust PCM 供帧", it)
            }
        }
        phaseReport("已连接 ${receivers.size} 台音箱")
    }

    override suspend fun pauseReceiver() {
        check(receivers.isNotEmpty()) { "MiPlay 控制连接尚未就绪" }
        coroutineScope {
            receivers.map { receiver ->
                async(Dispatchers.IO) {
                    receiver.engine?.pause()
                    Log.i(LOG_TAG, "pauseReceiver -> ${receiver.renderer.name}")
                    receiver.receiverState = "已暂停"
                }
            }.awaitAll()
        }
        onStateChanged()
    }

    override suspend fun resumeReceiver() {
        check(receivers.isNotEmpty()) { "MiPlay 控制连接尚未就绪" }
        coroutineScope {
            receivers.map { receiver ->
                async(Dispatchers.IO) {
                    receiver.engine?.resume()
                    Log.i(LOG_TAG, "resumeReceiver -> ${receiver.renderer.name}")
                    receiver.receiverState = "播放中"
                }
            }.awaitAll()
        }
        onStateChanged()
    }

    override suspend fun setReceiverVolume(volume: Int, rendererId: String?) {
        require(volume in 0..100) { "MiPlay 音量必须在 0 到 100 之间" }
        check(receivers.isNotEmpty()) { "MiPlay 控制连接尚未就绪" }
        val dispatches = if (rendererId != null) {
            val receiver = receivers.firstOrNull { it.renderer.id == rendererId }
                ?: error("找不到目标 MiPlay 音箱：$rendererId")
            check(receiver.connectionState == ReceiverConnectionState.CONNECTED) {
                "目标 MiPlay 音箱尚未 CONNECTED"
            }
            volumeCoordinator.requestDevice(receiver.volumeKey, volume)
        } else {
            check(receivers.any { it.connectionState == ReceiverConnectionState.CONNECTED }) {
                "没有已 CONNECTED 的 MiPlay 音箱"
            }
            volumeCoordinator.requestGroup(volume)
        }
        onStateChanged()
        supervisorScope {
            dispatches.map { dispatch ->
                launch(Dispatchers.IO) { executeVolumeDispatch(dispatch) }
            }.joinAll()
        }
    }

    private suspend fun executeVolumeDispatch(dispatch: ReceiverVolumeDispatch) {
        val receiver = receivers.firstOrNull { it.volumeKey == dispatch.rendererId } ?: return
        try {
            check(receiver.connectionState == ReceiverConnectionState.CONNECTED) {
                "目标 MiPlay 音箱已不再 CONNECTED"
            }
            val engine = receiver.engine ?: error("Rust MiPlay 引擎未就绪")
            engine.setVolume(dispatch.volume)
            val confirmed = engine.getVolume() ?: dispatch.volume
            receiver.receiverState = "音量 $confirmed"
            val next = volumeCoordinator.acknowledge(dispatch, confirmed)
            onStateChanged()
            for (nextDispatch in next) executeVolumeDispatch(nextDispatch)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (throwable: Throwable) {
            val message = throwable.message ?: throwable.javaClass.simpleName
            receiver.receiverState = "音量失败：$message"
            val next = volumeCoordinator.fail(dispatch, message)
            onStateChanged()
            for (nextDispatch in next) executeVolumeDispatch(nextDispatch)
        }
    }

    suspend fun addReceiver(renderer: DlnaRenderer, routeOverride: AudioChannelRoute? = null) {
        check(!closed.get()) { "MiPlay session is closed" }
        if (receivers.any { it.renderer.matchesIdentity(renderer) }) return
        check(receivers.size < MAX_RECEIVERS) { "MiPlay 音箱数量超过协议组上限" }
        check(streamingStarted) { "MiPlay 会话尚未开始，不能动态加入" }
        val route = routeOverride
            ?: receivers.firstOrNull()?.channelRoute
            ?: channelRoutes.firstOrNull()
            ?: AudioChannelRoute.Stereo
        val receiver = ReceiverConnection(renderer, route)
        receivers += receiver
        onStateChanged()
        phaseReport("正在加入第 ${receivers.size} 台音箱：${renderer.name}")
        try {
            receiver.start()
            phaseReport("${renderer.name} 已加入当前 MiPlay 会话")
        } catch (error: Throwable) {
            receivers.remove(receiver)
            receiver.close()
            volumeCoordinator.unregister(receiver.volumeKey)
            onStateChanged()
            throw error
        }
    }

    suspend fun removeReceiver(rendererId: String) {
        val receiver = receivers.firstOrNull { it.renderer.id == rendererId } ?: return
        check(receivers.size > 1) { "最后一台音箱应通过停止投送断开" }
        receivers.remove(receiver)
        receiver.close()
        volumeCoordinator.unregister(receiver.volumeKey)
        onStateChanged()
        phaseReport("${receiver.renderer.name} 已退出当前 MiPlay 会话")
    }

    override suspend fun setCaptureUid(uid: Int?) {
        capture.setMatchingUid(uid)
        phaseReport(if (uid == null) "已切换为全部可捕获音频" else "已切换到应用 UID $uid")
    }

    private fun ensureAacPipeline(route: AudioChannelRoute): AacRoutePipeline {
        synchronized(aacPipelineLock) {
            aacPipelines[route]?.let { return it }
            val buffer = PcmFrameBuffer(
                MiPlayAudioPipeline.PCM_BUFFER_FRAMES,
                PcmFrameBuffer.MIPLAY_FRAME_BYTES,
                preserveFrameSequence = true,
            )
            val encoder = MiPlayAacEncoder(buffer)
            val job = scope.launch {
                try {
                    while (!closed.get() && isActive) {
                        val au = encoder.nextAccessUnit()
                        receivers.forEach { receiver ->
                            if (receiver.channelRoute == route &&
                                receiver.connectionState == ReceiverConnectionState.CONNECTED &&
                                receiver.negotiatedEncodeType != MiPlayAudioEncodeType.Lpcm
                            ) {
                                receiver.engine?.pushAdts(au.bytes, au.presentationTimeUs)
                            }
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    if (!closed.get()) markFailure("AAC 编码供帧", error)
                }
            }
            return AacRoutePipeline(buffer, encoder, job).also { aacPipelines[route] = it }
        }
    }

    private fun fanOutPcm() {
        val cadence = MiPlayPcmCadence()
        val lpcmSampleCounts = mutableMapOf<ReceiverConnection, Long>()
        var statsTick = 0
        while (!closed.get() && scope.isActive) {
            waitUntil(cadence.nextDeadline(System.nanoTime()))
            if (closed.get()) return
            val rawFrame = sourceFrames.pollFrameOrSilence()
            val routedCache = mutableMapOf<AudioChannelRoute, ByteArray>()
            fun frameFor(route: AudioChannelRoute): ByteArray =
                routedCache.getOrPut(route) { route.applyToStereoPcm16(rawFrame) }

            aacPipelines.forEach { (route, pipeline) ->
                val hasAacReceiver = receivers.any {
                    it.channelRoute == route &&
                        it.connectionState == ReceiverConnectionState.CONNECTED &&
                        it.negotiatedEncodeType != MiPlayAudioEncodeType.Lpcm
                }
                if (hasAacReceiver) {
                    pipeline.buffer.offer(frameFor(route))
                }
            }

            receivers.forEach { receiver ->
                if (receiver.connectionState == ReceiverConnectionState.CONNECTED &&
                    receiver.negotiatedEncodeType == MiPlayAudioEncodeType.Lpcm
                ) {
                    val sampleRate = receiver.negotiatedSampleRate.coerceAtLeast(1)
                    val routed = frameFor(receiver.channelRoute)
                    val sentSamples = lpcmSampleCounts.getOrDefault(receiver, 0L)
                    val ptsUs = sentSamples * 1_000_000L / sampleRate.toLong()
                    lpcmSampleCounts[receiver] = sentSamples + (routed.size / 4L)
                    receiver.engine?.pushPcm16(routed, sampleRate, ptsUs)
                }
            }

            if (++statsTick >= STATS_POLL_FRAMES) {
                statsTick = 0
                var stateDirty = false
                receivers.forEach { receiver ->
                    val eng = receiver.engine ?: return@forEach
                    val st = runCatching { eng.getStats() }.getOrNull() ?: return@forEach
                    receiver.cachedStats = st
                    if (receiver.connectionState == ReceiverConnectionState.CONNECTED) {
                        eng.getVolume()?.let {
                            volumeCoordinator.observeConfirmed(receiver.volumeKey, it)
                        }
                        if (st.state == MiPlayRustEngineState.Error || st.state == MiPlayRustEngineState.Stopped) {
                            val detail = eng.lastError().ifBlank { st.state.name }
                            receiver.connectionState = ReceiverConnectionState.ERROR
                            receiver.error = detail
                            receiver.receiverState = "已断开：$detail"
                            volumeCoordinator.setConnected(receiver.volumeKey, false)
                            stateDirty = true
                        }
                    }
                }
                if (stateDirty) onStateChanged()
            }
        }
    }

    private fun waitUntil(deadlineNanos: Long) {
        while (!closed.get()) {
            val remaining = deadlineNanos - System.nanoTime()
            if (remaining <= 0L) return
            if (remaining > 2_000_000L) {
                Thread.sleep((remaining / 1_000_000L - 1L).coerceAtLeast(1L))
            } else {
                LockSupport.parkNanos(remaining)
            }
        }
    }

    private fun phaseReport(message: String) {
        Log.i(LOG_TAG, message)
        report(message)
    }

    private fun markFailure(stage: String, throwable: Throwable) {
        if (closed.get()) return
        val detail = throwable.message ?: throwable.javaClass.simpleName
        failure = "$stage 失败：$detail"
        Log.e(LOG_TAG, failure, throwable)
        report(failure!!)
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        receivers.forEach(ReceiverConnection::close)
        receivers.clear()
        pcmJob?.cancel()
        synchronized(aacPipelineLock) {
            aacPipelines.values.forEach { pipeline ->
                pipeline.job.cancel()
                pipeline.buffer.close()
                runCatching { pipeline.encoder.close() }
            }
            aacPipelines.clear()
        }
        scope.cancel()
        sourceFrames.close()
        runCatching { capture.close() }
    }

    private inner class ReceiverConnection(
        val renderer: DlnaRenderer,
        val channelRoute: AudioChannelRoute,
    ) : AutoCloseable {
        val volumeKey: String = renderer.volumeKey()

        init {
            volumeCoordinator.register(volumeKey, renderer.host)
        }

        @Volatile var engine: MiPlayRustEngine? = null
            private set
        @Volatile var connectionState = ReceiverConnectionState.CONNECTING
        @Volatile var error: String? = null
        @Volatile var receiverState = "等待握手"
        @Volatile var negotiatedEncodeType: MiPlayAudioEncodeType = MiPlayAudioEncodeType.Aac
        @Volatile var negotiatedSampleRate: Int = PcmFrameBuffer.SAMPLE_RATE
        @Volatile var cachedStats: MiPlayRustEngineStats? = null

        suspend fun start() {
            try {
                val localBind = resolveLocalIpv4For(renderer.host)
                val rustEngine = MiPlayRustEngine(
                    bindAddress = localBind,
                    advertiseV2 = true,
                    preference = MiPlayAudioCodecPreference.AutoPreferLowLatency,
                    initialTimeOffsetUs = 0L,
                )
                engine = rustEngine
                rustEngine.setAacEldSupported(false)
                rustEngine.start(0)
                reportReceiver("正在建立连接…")
                rustEngine.connectControl(renderer.host, CONTROL_PORT)

                val deadline = System.currentTimeMillis() + HANDSHAKE_TIMEOUT_MS
                var stats = rustEngine.getStats()
                while (System.currentTimeMillis() < deadline && !closed.get()) {
                    stats = rustEngine.getStats()
                    when (stats.state) {
                        MiPlayRustEngineState.Streaming -> break
                        MiPlayRustEngineState.Error, MiPlayRustEngineState.Stopped -> {
                            val detail = rustEngine.lastError().ifBlank { stats.state.name }
                            error("Rust MiPlay 握手失败：$detail")
                        }
                        else -> delay(10)
                    }
                }
                check(stats.state == MiPlayRustEngineState.Streaming) {
                    "${renderer.name} 在 10 秒内未完成 Rust MiPlay RTSP 握手（当前状态：${stats.state}）"
                }

                cachedStats = stats
                negotiatedEncodeType = stats.negotiatedEncodeType ?: MiPlayAudioEncodeType.Aac
                negotiatedSampleRate = stats.negotiatedSampleRate.takeIf { it > 0 } ?: PcmFrameBuffer.SAMPLE_RATE
                val negotiationSummary = rustEngine.lastNegotiation()
                val protoLabel = if (stats.negotiatedUseV2) "V2" else "V1"
                val codecLabel = when (negotiatedEncodeType) {
                    MiPlayAudioEncodeType.Lpcm -> "LPCM"
                    MiPlayAudioEncodeType.AacEld -> "AAC-ELD"
                    else -> "AAC"
                }
                Log.i(LOG_TAG, "${renderer.name} negotiated $protoLabel/$codecLabel ${negotiatedSampleRate}Hz enc=${stats.mediaEncrypted} $negotiationSummary")

                // Pre-warm 3 silent frames so legacy LX06 and V2 LPCM receivers flush immediately.
                if (negotiatedEncodeType == MiPlayAudioEncodeType.Lpcm) {
                    val silence = ByteArray(PcmFrameBuffer.MIPLAY_FRAME_BYTES)
                    var samples = 0L
                    repeat(PREWARM_FRAMES) {
                        val ptsUs = samples * 1_000_000L / negotiatedSampleRate.toLong()
                        samples += silence.size / 4L
                        rustEngine.pushPcm16(silence, negotiatedSampleRate, ptsUs)
                    }
                } else {
                    ensureAacPipeline(channelRoute)
                }

                receiverState = "$protoLabel/$codecLabel 已就绪"
                connectionState = ReceiverConnectionState.CONNECTED
                volumeCoordinator.setConnected(volumeKey, true, rustEngine.getVolume())
                onStateChanged()
            } catch (throwable: Throwable) {
                connectionState = ReceiverConnectionState.ERROR
                error = throwable.message ?: throwable.javaClass.simpleName
                receiverState = "失败：${error}"
                volumeCoordinator.setConnected(volumeKey, false)
                runCatching { engine?.close() }
                engine = null
                onStateChanged()
                throw throwable
            }
        }

        private fun reportReceiver(message: String) = phaseReport("${renderer.name}：$message")

        override fun close() {
            connectionState = ReceiverConnectionState.DISCONNECTED
            volumeCoordinator.setConnected(volumeKey, false)
            val eng = engine
            engine = null
            runCatching { eng?.close() }
        }
    }

    private data class AacRoutePipeline(
        val buffer: PcmFrameBuffer,
        val encoder: MiPlayAacEncoder,
        val job: Job,
    )

    private companion object {
        const val LOG_TAG = "DLNACast.MiPlay"
        const val MAX_RECEIVERS = 63
        const val CONTROL_PORT = 8899
        const val HANDSHAKE_TIMEOUT_MS = 10_000L
        const val PREWARM_FRAMES = 3
        const val STATS_POLL_FRAMES = 25 // ~533 ms at 48 kHz / 1024 samples
    }
}

private fun DlnaRenderer.matchesIdentity(other: DlnaRenderer): Boolean =
    (id.isNotBlank() && id == other.id) ||
        (host.isNotBlank() && host.equals(other.host, ignoreCase = true))

private fun DlnaRenderer.volumeKey(): String =
    id.takeIf(String::isNotBlank) ?: "host:${host.trim().lowercase()}"
