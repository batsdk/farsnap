package app.farsnap.link

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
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
    class Media(val chunk: MediaChunk) : Incoming
}

/** One framed TCP connection to a peer. Safe to send from any coroutine. */
class LinkConnection(private val socket: Socket) : Closeable {
    private val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
    private val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
    private val writeLock = Mutex()

    /** Last time anything arrived; the watchdog closes the link after [DEAD_AFTER_MS] of silence. */
    @Volatile private var lastHeard = System.nanoTime()

    /** The peer's IP as seen on this link; a role swap connects back to it. */
    val peerAddress: String? get() = socket.inetAddress?.hostAddress

    init {
        socket.tcpNoDelay = true
    }

    suspend fun send(control: Control) = sendFrame(FrameType.CONTROL, control.encode())

    suspend fun sendFrame(type: Int, payload: ByteArray) = writeLock.withLock {
        withContext(Dispatchers.IO) { output.writeFrame(type, payload) }
    }

    suspend fun receive(): Frame = withContext(Dispatchers.IO) { readFrame() }

    private fun readFrame(): Frame = input.readFrame().also { lastHeard = System.nanoTime() }

    /** Reads until the socket closes; throws [IOException] on disconnect. Answers pings itself. */
    fun incoming(): Flow<Incoming> = flow {
        while (true) {
            val frame = readFrame()
            when (frame.type) {
                FrameType.CONTROL -> decodeControl(frame.payload)?.let { emit(Incoming.Message(it)) }
                FrameType.PREVIEW_FRAME -> emit(Incoming.Preview(PreviewFrame.decode(frame.payload)))
                FrameType.MEDIA_CHUNK -> emit(Incoming.Media(MediaChunk.decode(frame.payload)))
                FrameType.PING -> sendFrame(FrameType.PONG, ByteArray(0))
            }
        }
    }.flowOn(Dispatchers.IO)

    /**
     * Pings the peer and closes the link if it goes silent (killed, frozen in the background, out of
     * range). TCP alone can take minutes to notice. The watchdog is separate from the pinger because a
     * write to a dead peer can block; closing the socket is what unblocks it.
     */
    fun keepAlive(scope: CoroutineScope): Job = scope.launch(Dispatchers.IO) {
        launch {
            while (isActive) {
                delay(PING_INTERVAL_MS)
                try {
                    sendFrame(FrameType.PING, ByteArray(0))
                } catch (_: IOException) {
                    return@launch
                }
            }
        }
        while (isActive) {
            delay(WATCHDOG_INTERVAL_MS)
            if ((System.nanoTime() - lastHeard) / 1_000_000 > DEAD_AFTER_MS) {
                close()
                return@launch
            }
        }
    }

    override fun close() = socket.close()

    private companion object {
        const val PING_INTERVAL_MS = 2_000L
        const val WATCHDOG_INTERVAL_MS = 1_000L
        const val DEAD_AFTER_MS = 6_000L
    }
}

data class Identity(val name: String, val id: String)

private const val HANDSHAKE_TIMEOUT_MS = 10_000L
private const val CONNECT_TIMEOUT_MS = 3_000
/**
 * Pause after a wrong code before accepting the next remote. Nearby remotes can now type the code
 * (no QR), so this keeps guessing all 10^6 codes to days instead of minutes.
 */
private const val BAD_CODE_DELAY_MS = 1_000L

class LinkRejected(val reason: String) : IOException("Rejected: $reason")

private suspend fun LinkConnection.receiveControl(): Control? =
    withTimeout(HANDSHAKE_TIMEOUT_MS) { decodeControl(receive().payload) }

/**
 * Camera side: waits for a remote that either has this session's [code] (from the QR; it then gets a
 * fresh token to remember) or proves it holds a token from an earlier pairing. Others are rejected.
 */
suspend fun acceptRemote(server: ServerSocket, code: String, me: Identity, trust: TrustStore): Pair<LinkConnection, Hello> {
    while (true) {
        val conn = LinkConnection(withContext(Dispatchers.IO) { server.accept() })
        try {
            val hello = conn.receiveControl() as? Hello ?: throw IOException("Expected hello")
            if (hello.v != PROTOCOL_VERSION) {
                conn.send(Reject(RejectReason.VERSION))
                conn.close()
                continue
            }
            if (hello.code == code) {
                val token = Auth.newToken()
                trust.trustRemote(hello.id, hello.name, token)
                conn.send(Welcome(PROTOCOL_VERSION, me.name, me.id, "android", token))
                return conn to hello
            }
            val token = trust.remoteToken(hello.id)
            val nonce = Auth.newNonce()
            if (token != null) {
                conn.send(Challenge(nonce))
                val answer = conn.receiveControl() as? AuthResponse
                if (answer != null && Auth.verify(token, nonce, answer.mac)) {
                    conn.send(Welcome(PROTOCOL_VERSION, me.name, me.id, "android"))
                    return conn to hello
                }
            }
            conn.send(Reject(RejectReason.BAD_CODE))
            conn.close()
            delay(BAD_CODE_DELAY_MS)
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

/**
 * Remote side: connects to one camera address and completes the handshake. [code] is this session's
 * code from the QR (may be stale or empty); [token] answers the camera's challenge if the code fails.
 */
suspend fun connectToCamera(
    host: String,
    port: Int,
    code: String,
    token: String?,
    me: Identity,
    socketFactory: SocketFactory = SocketFactory.getDefault(),
): Pair<LinkConnection, Welcome> {
    val socket = withContext(Dispatchers.IO) {
        socketFactory.createSocket().apply { connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS) }
    }
    val conn = LinkConnection(socket)
    try {
        conn.send(Hello(PROTOCOL_VERSION, "remote", me.name, me.id, "android", code.ifEmpty { null }))
        while (true) {
            when (val reply = conn.receiveControl()) {
                is Welcome -> return conn to reply
                is Challenge -> conn.send(AuthResponse(Auth.mac(token ?: throw LinkRejected(RejectReason.BAD_CODE), reply.nonce)))
                is Reject -> throw LinkRejected(reply.reason)
                else -> throw IOException("Unexpected handshake reply")
            }
        }
    } catch (e: Throwable) {
        conn.close()
        throw e
    }
}

/** Tries each address from the QR code in order; a rejection stops the search. */
suspend fun connectToCamera(
    info: PairingInfo,
    token: String?,
    me: Identity,
    socketFactory: SocketFactory = SocketFactory.getDefault(),
): Pair<LinkConnection, Welcome> {
    var lastError: IOException = IOException("No address to try")
    for (host in info.hosts) {
        try {
            return connectToCamera(host, info.port, info.code, token, me, socketFactory)
        } catch (e: LinkRejected) {
            throw e
        } catch (e: IOException) {
            lastError = e
        }
    }
    throw lastError
}
