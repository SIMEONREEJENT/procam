package com.example.procam.camera

import android.os.Handler
import android.os.Looper
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Opt-in LAN TCP server/client for remote control from a second phone & multi-camera sync recording.
 * Disabled by default. Zero external dependencies. Uses [RemoteProtocol] token authorization.
 */
class LanRemoteServer(
    private val port: Int = DEFAULT_PORT,
    private val authToken: String,
    private val onCommand: (RemotePacket) -> String,
) {
    private val running = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newCachedThreadPool { r ->
        Thread(r, "ProCam-RemoteSrv").apply { isDaemon = true }
    }
    private var serverSocket: ServerSocket? = null

    val isRunning: Boolean get() = running.get()

    fun start(): Result<Unit> {
        if (!running.compareAndSet(false, true)) return Result.success(Unit)
        return runCatching {
            val ss = ServerSocket(port)
            serverSocket = ss
            executor.execute {
                while (running.get()) {
                    val client = runCatching { ss.accept() }.getOrNull() ?: break
                    executor.execute { handleClient(client) }
                }
            }
        }.onFailure { running.set(false) }
    }

    fun stop() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
    }

    fun release() {
        stop()
        executor.shutdownNow()
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            runCatching {
                val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                val writer = BufferedWriter(OutputStreamWriter(s.getOutputStream()))
                while (running.get()) {
                    val line = reader.readLine() ?: break
                    val packet = RemoteProtocol.decode(line)
                    val reply = when {
                        packet == null -> "ERR|BAD_PACKET"
                        !RemoteProtocol.authorize(packet, authToken) -> "ERR|UNAUTHORIZED"
                        packet.command == RemoteCommand.PING -> {
                            val t1 = System.currentTimeMillis()
                            val t2 = System.currentTimeMillis()
                            "PONG|$t1|$t2"
                        }
                        else -> {
                            var result = "OK"
                            val latch = java.util.concurrent.CountDownLatch(1)
                            mainHandler.post {
                                result = runCatching { onCommand(packet) }.getOrElse { "ERR|${it.message}" }
                                latch.countDown()
                            }
                            latch.await(2, java.util.concurrent.TimeUnit.SECONDS)
                            result
                        }
                    }
                    writer.write(reply)
                    writer.newLine()
                    writer.flush()
                }
            }
        }
    }

    companion object {
        const val DEFAULT_PORT = 48621
    }
}

class LanRemoteClient(
    private val host: String,
    private val port: Int = LanRemoteServer.DEFAULT_PORT,
    private val authToken: String,
) {
    val syncEngine = MultiCamSyncEngine()

    fun send(command: RemoteCommand, argument: String? = null, timeoutMs: Int = 2000): Result<String> = runCatching {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(host, port), timeoutMs)
            socket.soTimeout = timeoutMs
            val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream()))
            val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
            val t0 = System.currentTimeMillis()
            val pkt = RemotePacket(authToken, command, argument, t0)
            writer.write(RemoteProtocol.encode(pkt))
            writer.newLine()
            writer.flush()
            val reply = reader.readLine() ?: error("No response from remote camera")
            val t3 = System.currentTimeMillis()
            if (command == RemoteCommand.PING && reply.startsWith("PONG|")) {
                val parts = reply.split("|")
                val t1 = parts.getOrNull(1)?.toLongOrNull() ?: t0
                val t2 = parts.getOrNull(2)?.toLongOrNull() ?: t3
                syncEngine.recordSyncSample(t0, t1, t2, t3)
            }
            reply
        }
    }
}
