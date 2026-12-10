package com.uacspoofer.mobile.engine.direct.shape

import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Local loopback TCP relay that applies [HelloShaper] to the first client->server write
 * (supporting either a fixed target or SOCKS5 CONNECT) and pipes both directions cleanly.
 */
class ShapingRelay(
    private val recipeProvider: () -> ShapeRecipe,
    private val protect: (Socket) -> Boolean = { true },
    private val fixedTarget: InetSocketAddress? = null,
    private val firstReadTimeoutMs: Int = DEFAULT_FIRST_READ_TIMEOUT_MS,
    private val connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
    private val maxConcurrentConnections: Int = DEFAULT_MAX_CONNECTIONS,
) {
    constructor(
        recipe: ShapeRecipe,
        protect: (Socket) -> Boolean = { true },
        fixedTarget: InetSocketAddress? = null,
        firstReadTimeoutMs: Int = DEFAULT_FIRST_READ_TIMEOUT_MS,
        connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
        maxConcurrentConnections: Int = DEFAULT_MAX_CONNECTIONS,
    ) : this(
        recipeProvider = { recipe },
        protect = protect,
        fixedTarget = fixedTarget,
        firstReadTimeoutMs = firstReadTimeoutMs,
        connectTimeoutMs = connectTimeoutMs,
        maxConcurrentConnections = maxConcurrentConnections,
    )

    private val job = SupervisorJob()
    private val scope = CoroutineScope(job + Dispatchers.IO)
    private val semaphore = Semaphore(maxConcurrentConnections.coerceAtLeast(1))
    private val liveSockets = Collections.synchronizedSet(mutableSetOf<Socket>())

    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var stopped = false

    val port: Int
        get() = serverSocket?.localPort ?: 0

    @Synchronized
    fun start(): Int {
        check(serverSocket == null) { "ShapingRelay already started" }
        stopped = false
        val server = ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"))
        serverSocket = server
        val boundPort = server.localPort
        scope.launch { acceptLoop(server) }
        return boundPort
    }

    fun stop() {
        stopped = true
        runCatching { serverSocket?.close() }
        serverSocket = null
        val snapshot = synchronized(liveSockets) { liveSockets.toList() }
        for (sock in snapshot) {
            runCatching { sock.close() }
        }
        liveSockets.clear()
        scope.cancel()
    }

    private suspend fun acceptLoop(server: ServerSocket) {
        while (!stopped && scope.isActive) {
            val client = try {
                server.accept()
            } catch (_: IOException) {
                break
            }
            if (stopped) {
                runCatching { client.close() }
                break
            }
            liveSockets += client
            scope.launch {
                semaphore.withPermit {
                    handleConnection(client)
                }
            }
        }
    }

    private suspend fun handleConnection(client: Socket) {
        var upstream: Socket? = null
        try {
            client.tcpNoDelay = true
            client.soTimeout = firstReadTimeoutMs

            val target = fixedTarget ?: negotiateSocks5(client)
            val remote = Socket()
            upstream = remote
            liveSockets += remote
            remote.tcpNoDelay = true
            if (!protect(remote)) {
                throw IOException("Protected socket rejected upstream connection")
            }
            remote.connect(target, connectTimeoutMs)
            if (fixedTarget == null) {
                sendSocks5Success(client.getOutputStream())
            }

            val firstWrite = readFirstClientHello(client.getInputStream())
            if (firstWrite != null && firstWrite.isNotEmpty()) {
                val chunks = HelloShaper.shape(firstWrite, recipeProvider())
                val out = remote.getOutputStream()
                for (chunk in chunks) {
                    if (chunk.delayBeforeMs > 0) {
                        delay(chunk.delayBeforeMs.toLong())
                    }
                    out.write(chunk.data)
                    out.flush()
                }
            }

            client.soTimeout = 0
            pipeBothDirections(client, remote)
        } catch (_: Throwable) {
            closeQuietly(client)
            closeQuietly(upstream)
        } finally {
            liveSockets.remove(client)
            if (upstream != null) liveSockets.remove(upstream)
            closeQuietly(client)
            closeQuietly(upstream)
        }
    }

    private fun negotiateSocks5(client: Socket): InetSocketAddress {
        val input = client.getInputStream()
        val output = client.getOutputStream()

        val ver = input.read()
        if (ver != 5) throw IOException("Unsupported SOCKS version: $ver")
        val nMethods = input.read()
        if (nMethods <= 0) throw IOException("Invalid SOCKS5 auth method count")
        val methods = readExact(input, nMethods)
        if (methods.none { it.toInt() == 0 }) {
            output.write(byteArrayOf(5, 0xFF.toByte()))
            output.flush()
            throw IOException("Client does not support SOCKS5 no-auth")
        }
        output.write(byteArrayOf(5, 0))
        output.flush()

        val header = readExact(input, 4)
        if ((header[0].toInt() and 0xFF) != 5 || (header[1].toInt() and 0xFF) != 1) {
            sendSocks5Failure(output)
            throw IOException("Unsupported SOCKS5 command")
        }
        val atyp = header[3].toInt() and 0xFF
        val host: InetAddress = when (atyp) {
            1 -> InetAddress.getByAddress(readExact(input, 4))
            3 -> {
                val len = input.read()
                if (len <= 0) throw IOException("Invalid SOCKS5 domain length")
                val domain = String(readExact(input, len), Charsets.US_ASCII)
                InetAddress.getByName(domain)
            }
            4 -> InetAddress.getByAddress(readExact(input, 16))
            else -> {
                sendSocks5Failure(output)
                throw IOException("Unsupported SOCKS5 ATYP: $atyp")
            }
        }
        val portBytes = readExact(input, 2)
        val targetPort = ((portBytes[0].toInt() and 0xFF) shl 8) or (portBytes[1].toInt() and 0xFF)
        return InetSocketAddress(host, targetPort)
    }

    private fun sendSocks5Success(output: OutputStream) {
        output.write(byteArrayOf(5, 0, 0, 1, 0, 0, 0, 0, 0, 0))
        output.flush()
    }

    private fun sendSocks5Failure(output: OutputStream) {
        runCatching {
            output.write(byteArrayOf(5, 1, 0, 1, 0, 0, 0, 0, 0, 0))
            output.flush()
        }
    }

    private fun readFirstClientHello(input: InputStream): ByteArray? {
        val buf = ByteArray(INITIAL_READ_BUFFER)
        val first = input.read(buf)
        if (first <= 0) return null
        if (first >= 5 && (buf[0].toInt() and 0xFF) == 0x16) {
            val recLen = ((buf[3].toInt() and 0xFF) shl 8) or (buf[4].toInt() and 0xFF)
            val expectedTotal = 5 + recLen
            if (expectedTotal in (first + 1)..MAX_CLIENT_HELLO_BYTES) {
                val full = ByteArray(expectedTotal)
                System.arraycopy(buf, 0, full, 0, first)
                var offset = first
                while (offset < expectedTotal) {
                    val read = input.read(full, offset, expectedTotal - offset)
                    if (read <= 0) break
                    offset += read
                }
                return if (offset == expectedTotal) full else full.copyOf(offset)
            }
        }
        return buf.copyOf(first)
    }

    private suspend fun pipeBothDirections(client: Socket, upstream: Socket) = coroutineScope {
        val c2u = launch(Dispatchers.IO) {
            try {
                copyStream(client.getInputStream(), upstream.getOutputStream())
                runCatching { upstream.shutdownOutput() }
            } catch (t: Throwable) {
                closeQuietly(client)
                closeQuietly(upstream)
                throw t
            }
        }
        val u2c = launch(Dispatchers.IO) {
            try {
                copyStream(upstream.getInputStream(), client.getOutputStream())
                runCatching { client.shutdownOutput() }
            } catch (t: Throwable) {
                closeQuietly(client)
                closeQuietly(upstream)
                throw t
            }
        }
        c2u.join()
        u2c.join()
    }

    private fun copyStream(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(PIPE_BUFFER_SIZE)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read > 0) {
                output.write(buffer, 0, read)
                output.flush()
            }
        }
    }

    private fun readExact(input: InputStream, length: Int): ByteArray {
        val out = ByteArray(length)
        var pos = 0
        while (pos < length) {
            val read = input.read(out, pos, length - pos)
            if (read < 0) throw EOFException("Unexpected EOF reading $length bytes")
            pos += read
        }
        return out
    }

    private fun closeQuietly(socket: Socket?) {
        if (socket != null) runCatching { socket.close() }
    }

    companion object {
        const val DEFAULT_FIRST_READ_TIMEOUT_MS = 5_000
        const val DEFAULT_CONNECT_TIMEOUT_MS = 5_000
        const val DEFAULT_MAX_CONNECTIONS = 32
        private const val INITIAL_READ_BUFFER = 4_096
        private const val MAX_CLIENT_HELLO_BYTES = 16_389
        private const val PIPE_BUFFER_SIZE = 16_384
    }
}
