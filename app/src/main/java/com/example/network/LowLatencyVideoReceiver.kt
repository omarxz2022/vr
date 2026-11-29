package com.example.network

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.view.Surface
import java.io.DataInputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Low-latency H.264 Annex-B video frame receiver and hardware MediaCodec decoder.
 * Listens on TCP [videoPort] (compatible with `adb reverse tcp:5556 tcp:5556` or direct USB RNDIS)
 * using 4-byte Big-Endian length-prefixed Annex-B NAL chunks and renders directly onto an
 * OpenGL SurfaceTexture Surface for zero-copy stereo VR display.
 */
class LowLatencyVideoReceiver {

    data class VideoMetrics(
        val isStreamConnected: Boolean = false,
        val fps: Int = 0,
        val framesDecoded: Long = 0L
    )

    private val running = AtomicBoolean(false)
    private val streamConnected = AtomicBoolean(false)
    private val framesDecoded = AtomicLong(0L)
    @Volatile
    private var measuredFps: Int = 0

    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var outputSurface: Surface? = null

    fun attachSurface(surface: Surface?) {
        outputSurface = surface
    }

    fun start(port: Int, bindAddress: InetAddress?) {
        stop()
        running.set(true)
        framesDecoded.set(0L)
        measuredFps = 0
        streamConnected.set(false)

        acceptThread = Thread({
            val server = runCatching {
                ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(bindAddress ?: InetAddress.getByName("0.0.0.0"), port))
                }
            }.getOrNull() ?: return@Thread
            serverSocket = server

            while (running.get() && !server.isClosed) {
                runCatching {
                    val client = server.accept().apply {
                        tcpNoDelay = true
                        receiveBufferSize = 512 * 1024
                    }
                    handleClientStream(client)
                }
                streamConnected.set(false)
                measuredFps = 0
            }
        }, "WireVR-VideoRx").apply {
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    private fun handleClientStream(client: Socket) {
        val surface = outputSurface ?: run {
            client.close()
            return
        }

        var codec: MediaCodec? = null
        try {
            val dis = DataInputStream(client.getInputStream())
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, 1920, 1080).apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                }
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 512 * 1024)
            }

            codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
                configure(format, surface, null, 0)
                start()
            }

            streamConnected.set(true)
            val bufferInfo = MediaCodec.BufferInfo()
            var fpsCounter = 0
            var fpsWindowStartNs = System.nanoTime()

            while (running.get() && !client.isClosed) {
                val frameLen = dis.readInt()
                if (frameLen <= 0 || frameLen > 2_000_000) break
                val nalBytes = ByteArray(frameLen)
                dis.readFully(nalBytes)

                val inIdx = codec.dequeueInputBuffer(10_000L)
                if (inIdx >= 0) {
                    val inBuf = codec.getInputBuffer(inIdx)
                    if (inBuf != null) {
                        inBuf.clear()
                        inBuf.put(nalBytes)
                        codec.queueInputBuffer(inIdx, 0, frameLen, System.nanoTime() / 1000L, 0)
                    }
                }

                var outIdx = codec.dequeueOutputBuffer(bufferInfo, 0L)
                while (outIdx >= 0) {
                    codec.releaseOutputBuffer(outIdx, true)
                    framesDecoded.incrementAndGet()
                    fpsCounter++
                    outIdx = codec.dequeueOutputBuffer(bufferInfo, 0L)
                }

                val now = System.nanoTime()
                if (now - fpsWindowStartNs >= 1_000_000_000L) {
                    measuredFps = fpsCounter
                    fpsCounter = 0
                    fpsWindowStartNs = now
                }
            }
        } catch (_: Throwable) {
            // Stream closed or decoder reset
        } finally {
            streamConnected.set(false)
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { client.close() }
        }
    }

    fun getMetrics(): VideoMetrics = VideoMetrics(
        isStreamConnected = streamConnected.get(),
        fps = measuredFps,
        framesDecoded = framesDecoded.get()
    )

    fun stop() {
        running.set(false)
        streamConnected.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptThread?.interrupt()
        acceptThread = null
    }
}
