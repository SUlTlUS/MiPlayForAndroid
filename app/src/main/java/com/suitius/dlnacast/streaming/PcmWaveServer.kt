package com.suitius.dlnacast.streaming

import com.suitius.dlnacast.audio.PcmFrameBuffer
import com.suitius.dlnacast.miplay.MiPlayRustDlnaServer
import com.suitius.dlnacast.miplay.resolveLocalIpv4For
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class PcmWaveServer private constructor(
    private val frames: PcmFrameBuffer,
    private val server: MiPlayRustDlnaServer,
    val streamUri: String,
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val closed = AtomicBoolean(false)
    private var pumpJob: Job? = null

    fun start() {
        frames.trimToLatest(DLNA_STARTUP_FRAMES)
        pumpJob = scope.launch {
            while (isActive && !closed.get()) {
                val frame = frames.readFrameOrSilence()
                server.pushPcm(frame)
            }
        }
    }

    suspend fun waitForClient(timeoutMillis: Long = 5_000): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (!closed.get() && System.currentTimeMillis() < deadline) {
            if (runCatching { server.getStats().connected }.getOrDefault(false)) {
                return true
            }
            delay(50)
        }
        return false
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        pumpJob?.cancel()
        scope.cancel()
        runCatching { server.close() }
    }

    companion object {
        private const val DLNA_STARTUP_FRAMES = 2

        fun create(rendererHost: String, frames: PcmFrameBuffer): PcmWaveServer {
            val localAddress = resolveLocalIpv4For(rendererHost)
            val rustServer = MiPlayRustDlnaServer(
                bindAddress = localAddress,
                sampleRate = PcmFrameBuffer.SAMPLE_RATE,
                channels = 2,
                bitsPerSample = 16,
            )
            val port = rustServer.start(0)
            val host = localAddress.hostAddress ?: "0.0.0.0"
            val uri = "http://$host:$port/stream.wav"
            return PcmWaveServer(frames, rustServer, uri)
        }
    }
}
