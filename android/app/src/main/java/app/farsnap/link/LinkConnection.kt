package app.farsnap.link

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import javax.net.SocketFactory

sealed interface Incoming {
    data class Message(val control: Control) : Incoming
    class Preview(val frame: PreviewFrame) : Incoming
}

/** One framed TCP connection to a peer. Safe to send from any coroutine. */
class LinkConnection(private val socket: Socket) : Closeable {
    private val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
    private val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
    private val writeLock = Mutex()

    init {
        socket.tcpNoDelay = true
    }

    suspend fun send(control: Control) = sendFrame(FrameType.CONTROL, control.encode())

    suspend fun sendFrame(type: Int, payload: ByteArray) = writeLock.withLock {
        withContext(Dispatchers.IO) { output.writeFrame(type, payload) }
    }

    suspend fun receive(): Frame = withContext(Dispatchers.IO) { input.readFrame() }

    /** Reads until the socket closes; throws [IOException] on disconnect. Answers pings itself. */
    fun incoming(): Flow<Incoming> = flow {
        while (true) {
            val frame = input.readFrame()
            when (frame.type) {
                FrameType.CONTROL -> decodeControl(frame.payload)?.let { emit(Incoming.Message(it)) }
                FrameType.PREVIEW_FRAME -> emit(Incoming.Preview(PreviewFrame.decode(frame.payload)))
                FrameType.PING -> sendFrame(FrameType.PONG, ByteArray(0))
            }
        }
    }.flowOn(Dispatchers.IO)

    override fun close() = socket.close()
}

data class Identity(val name: String, val id: String)

private const val HANDSHAKE_TIMEOUT_MS = 10_000L
private const val CONNECT_TIMEOUT_MS = 3_000

class LinkRejected(val reason: String) : IOException("Rejected: $reason")

/** Camera side: waits for a remote whose hello carries [code]. Wrong codes are rejected and skipped. */
suspend fun acceptRemote(server: ServerSocket, code: String, me: Identity): Pair<LinkConnection, Hello> {
    while (true) {
        val conn = LinkConnection(withContext(Dispatchers.IO) { server.accept() })
        try {
            val hello = withTimeout(HANDSHAKE_TIMEOUT_MS) { decodeControl(conn.receive().payload) } as? Hello
                ?: throw IOException("Expected hello")
            val reject = when {
                hello.v != PROTOCOL_VERSION -> RejectReason.VERSION
                hello.code != code -> RejectReason.BAD_CODE
                else -> null
            }
            if (reject != null) {
                conn.send(Reject(reject))
                conn.close()
                continue
            }
            conn.send(Welcome(PROTOCOL_VERSION, me.name, me.id, "android"))
            return conn to hello
        } catch (_: TimeoutCancellationException) {
            conn.close() // silent peer; keep listening
        } catch (_: IOException) {
            conn.close()
        } catch (e: CancellationException) {
            conn.close()
            throw e
        }
    }
}

/** Remote side: connects to one camera address and completes the handshake. */
suspend fun connectToCamera(
    host: String,
    port: Int,
    code: String,
    me: Identity,
    socketFactory: SocketFactory = SocketFactory.getDefault(),
): Pair<LinkConnection, Welcome> {
    val socket = withContext(Dispatchers.IO) {
        socketFactory.createSocket().apply { connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS) }
    }
    val conn = LinkConnection(socket)
    try {
        conn.send(Hello(PROTOCOL_VERSION, "remote", me.name, me.id, "android", code))
        return when (val reply = withTimeout(HANDSHAKE_TIMEOUT_MS) { decodeControl(conn.receive().payload) }) {
            is Welcome -> conn to reply
            is Reject -> throw LinkRejected(reply.reason)
            else -> throw IOException("Unexpected handshake reply")
        }
    } catch (e: Throwable) {
        conn.close()
        throw e
    }
}

/** Tries each address from the QR code in order; a rejection stops the search. */
suspend fun connectToCamera(
    info: PairingInfo,
    me: Identity,
    socketFactory: SocketFactory = SocketFactory.getDefault(),
): Pair<LinkConnection, Welcome> {
    var lastError: IOException = IOException("No address to try")
    for (host in info.hosts) {
        try {
            return connectToCamera(host, info.port, info.code, me, socketFactory)
        } catch (e: LinkRejected) {
            throw e
        } catch (e: IOException) {
            lastError = e
        }
    }
    throw lastError
}
