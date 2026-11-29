package com.example.network

import com.example.model.HeadPose
import com.example.model.TelemetryProtocol
import com.example.model.TrackerSettings
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.LockSupport

/**
 * Ultra-low-latency 6DoF telemetry streamer supporting:
 * 1) Dual-transport USB ADB TCP Bridge Server (127.0.0.1:port, TCP_NODELAY) for instant `adb forward`
 * 2) Direct UDP Datagram push (for USB RNDIS tethering or LAN fallback) with SVR1 (56B) or OpenTrack (48B) encoding
 */
class SteamVrTelemetryStreamer(
    private val latestPoseRef: AtomicReference<HeadPose>
) {

    data class StreamerMetrics(
        val packetsSent: Long = 0L,
        val actualHz: Int = 0,
        val rttMs: Float? = null,
        val activeTcpClients: Int = 0,
        val lastError: String? = null
    )

    private val running = AtomicBoolean(false)
    private var sendThread: Thread? = null
    private var tcpAcceptThread: Thread? = null
    private var udpAckThread: Thread? = null

    private var udpSocket: DatagramSocket? = null
    private var tcpServerSocket: ServerSocket? = null
    private val tcpClients = CopyOnWriteArrayList<ClientSession>()

    private val packetsSentCounter = AtomicLong(0L)
    @Volatile
    private var measuredHz: Int = 0
    @Volatile
    private var latestRttMs: Float? = null
    @Volatile
    private var lastError: String? = null

    private data class ClientSession(
        val socket: Socket,
        val out: OutputStream
    )

    fun start(
        settings: TrackerSettings,
        bindAddress: InetAddress?,
        allowUdpPush: Boolean
    ) {
        stop()
        running.set(true)
        packetsSentCounter.set(0L)
        measuredHz = 0
        latestRttMs = null
        lastError = null

        val targetAddr = runCatching { InetAddress.getByName(settings.targetHostIp.trim()) }
            .onFailure { lastError = "Invalid host IP: ${settings.targetHostIp}" }
            .getOrNull()

        // 1. Start USB ADB TCP server bound to loopback/USB IP (works with `adb forward tcp:5555 tcp:5555`)
        val server = runCatching {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(bindAddress ?: InetAddress.getByName("127.0.0.1"), settings.telemetryPort))
            }
        }.getOrNull()
        tcpServerSocket = server

        if (server != null) {
            tcpAcceptThread = Thread({
                while (running.get() && !server.isClosed) {
                    runCatching {
                        val client = server.accept().apply {
                            tcpNoDelay = true
                            trafficClass = 0x10 // IPTOS_LOWDELAY
                            soTimeout = 2000
                        }
                        tcpClients.add(ClientSession(client, client.getOutputStream()))
                    }
                }
            }, "WireVR-TCP-Accept").apply {
                isDaemon = true
                start()
            }
        }

        // 2. Setup UDP socket if target is RNDIS/LAN or loopback UDP listener
        val dgramSocket = if (allowUdpPush && targetAddr != null) {
            runCatching {
                if (bindAddress != null) {
                    DatagramSocket(0, bindAddress)
                } else {
                    DatagramSocket()
                }.apply {
                    trafficClass = 0x10 // IPTOS_LOWDELAY
                    soTimeout = 250
                }
            }.onFailure {
                lastError = it.message
            }.getOrNull()
        } else {
            null
        }
        udpSocket = dgramSocket

        if (dgramSocket != null) {
            udpAckThread = Thread({
                val ackBuf = ByteArray(16)
                val ackPkt = DatagramPacket(ackBuf, ackBuf.size)
                val bb = ByteBuffer.wrap(ackBuf).order(ByteOrder.LITTLE_ENDIAN)
                while (running.get() && !dgramSocket.isClosed) {
                    runCatching {
                        dgramSocket.receive(ackPkt)
                        if (ackPkt.length >= 12) {
                            bb.rewind()
                            val magic = bb.int
                            if (magic == ACK_MAGIC) {
                                val echoedNs = bb.long
                                val rtt = (System.nanoTime() - echoedNs) * 1e-6f
                                if (rtt in 0.01f..2000f) {
                                    latestRttMs = rtt
                                }
                            }
                        }
                    }
                }
            }, "WireVR-UDP-Ack").apply {
                isDaemon = true
                start()
            }
        }

        // 3. High-priority paced telemetry loop (zero allocation per packet)
        sendThread = Thread({
            val rateHz = settings.targetRateHz.coerceIn(60, 500)
            val periodNs = 1_000_000_000L / rateHz
            val bufferSize = settings.protocol.packetBytes
            val packetBytes = ByteArray(bufferSize)
            val bb = ByteBuffer.wrap(packetBytes).order(ByteOrder.LITTLE_ENDIAN)
            val udpPacket = if (targetAddr != null) {
                DatagramPacket(packetBytes, bufferSize, targetAddr, settings.telemetryPort)
            } else {
                null
            }

            var nextDeadlineNs = System.nanoTime()
            var rateWindowStartNs = nextDeadlineNs
            var windowSent = 0

            while (running.get()) {
                val pose = latestPoseRef.get()
                encodePosePacket(pose, settings.protocol, bb)

                var sentAny = false
                if (dgramSocket != null && udpPacket != null && !dgramSocket.isClosed) {
                    runCatching {
                        dgramSocket.send(udpPacket)
                        sentAny = true
                    }.onFailure {
                        lastError = it.message
                    }
                }

                if (tcpClients.isNotEmpty()) {
                    for (session in tcpClients) {
                        val ok = runCatching {
                            session.out.write(packetBytes, 0, bufferSize)
                            session.out.flush()
                            true
                        }.getOrDefault(false)
                        if (ok) {
                            sentAny = true
                        } else {
                            runCatching { session.socket.close() }
                            tcpClients.remove(session)
                        }
                    }
                }

                if (sentAny) {
                    packetsSentCounter.incrementAndGet()
                    windowSent++
                }

                val now = System.nanoTime()
                if (now - rateWindowStartNs >= 500_000_000L) {
                    val elapsedSec = (now - rateWindowStartNs) * 1e-9f
                    measuredHz = (windowSent / elapsedSec).toInt()
                    windowSent = 0
                    rateWindowStartNs = now
                }

                nextDeadlineNs += periodNs
                val sleepNs = nextDeadlineNs - System.nanoTime()
                if (sleepNs > 0L) {
                    LockSupport.parkNanos(sleepNs)
                } else {
                    // Resync deadline if OS scheduler delayed us > 2 periods
                    nextDeadlineNs = System.nanoTime()
                }
            }
        }, "WireVR-Telemetry").apply {
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    fun getMetrics(): StreamerMetrics = StreamerMetrics(
        packetsSent = packetsSentCounter.get(),
        actualHz = measuredHz,
        rttMs = latestRttMs,
        activeTcpClients = tcpClients.size,
        lastError = lastError
    )

    fun stop() {
        running.set(false)
        runCatching { udpSocket?.close() }
        udpSocket = null
        runCatching { tcpServerSocket?.close() }
        tcpServerSocket = null
        for (client in tcpClients) {
            runCatching { client.socket.close() }
        }
        tcpClients.clear()
        sendThread?.interrupt()
        sendThread = null
        tcpAcceptThread?.interrupt()
        tcpAcceptThread = null
        udpAckThread?.interrupt()
        udpAckThread = null
    }

    companion object {
        const val SVR1_MAGIC = 0x31525653 // "SVR1" little-endian
        const val ACK_MAGIC = 0x314B4341  // "ACK1" little-endian

        fun encodePosePacket(
            pose: HeadPose,
            protocol: TelemetryProtocol,
            bb: ByteBuffer
        ) {
            bb.clear()
            bb.order(ByteOrder.LITTLE_ENDIAN)
            when (protocol) {
                TelemetryProtocol.SVR1_BINARY -> {
                    bb.putInt(SVR1_MAGIC)
                    bb.putInt(pose.sequence.toInt())
                    bb.putLong(System.nanoTime())
                    bb.putFloat(pose.orientation.w)
                    bb.putFloat(pose.orientation.x)
                    bb.putFloat(pose.orientation.y)
                    bb.putFloat(pose.orientation.z)
                    bb.putFloat(pose.position.x)
                    bb.putFloat(pose.position.y)
                    bb.putFloat(pose.position.z)
                    bb.putFloat(pose.velocity.x)
                    bb.putFloat(pose.velocity.y)
                    bb.putFloat(pose.velocity.z)
                    bb.putFloat(pose.angularVelocity.x)
                    bb.putFloat(pose.angularVelocity.y)
                    bb.putFloat(pose.angularVelocity.z)
                }

                TelemetryProtocol.OPENTRACK_UDP -> {
                    // OpenTrack standard 6x float64: X(cm), Y(cm), Z(cm), Yaw(deg), Pitch(deg), Roll(deg)
                    bb.putDouble((pose.position.x * 100.0))
                    bb.putDouble((pose.position.y * 100.0))
                    bb.putDouble((pose.position.z * 100.0))
                    bb.putDouble(pose.eulerDeg.y.toDouble())
                    bb.putDouble(pose.eulerDeg.x.toDouble())
                    bb.putDouble(pose.eulerDeg.z.toDouble())
                }
            }
        }
    }
}
