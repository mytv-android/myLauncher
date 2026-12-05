package com.github.mytv.opt.localadb

import com.github.mytv.opt.localadb.AdbCodec.AUTH
import com.github.mytv.opt.localadb.AdbCodec.AUTH_RSAPUBLICKEY
import com.github.mytv.opt.localadb.AdbCodec.AUTH_SIGNATURE
import com.github.mytv.opt.localadb.AdbCodec.AUTH_TOKEN
import com.github.mytv.opt.localadb.AdbCodec.CLSE
import com.github.mytv.opt.localadb.AdbCodec.CNXN
import com.github.mytv.opt.localadb.AdbCodec.OKAY
import com.github.mytv.opt.localadb.AdbCodec.OPEN
import com.github.mytv.opt.localadb.AdbCodec.STLS
import com.github.mytv.opt.localadb.AdbCodec.WRTE
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Minimal ADB host for the device's own adbd. The address is fixed to 127.0.0.1;
 * every call is a one-shot session whose socket is closed before returning.
 * Only legacy RSA auth and the `shell:` service are implemented.
 */
class LoopbackAdb(private val signer: AdbSigner, private val port: Int = 5555) {

    suspend fun probe(timeoutMs: Int = 300): Boolean = withContext(Dispatchers.IO) {
        try {
            Socket().use { it.connect(InetSocketAddress(LOOPBACK, port), timeoutMs) }
            true
        } catch (e: IOException) {
            false
        }
    }

    /** One connection, authenticates, then runs each command on its own shell: stream sequentially (local ids 1,2,3…). */
    suspend fun run(
        commands: List<String>,
        onAwaitingUser: () -> Unit = {},
        authTimeoutMs: Int = 60_000,
        lastMayDisconnect: Boolean = false,
    ): List<String> = session(onAwaitingUser, authTimeoutMs) {
        commands.mapIndexed { i, cmd -> shell(cmd, mayDisconnect = lastMayDisconnect && i == commands.lastIndex) }
    }

    /**
     * One authenticated connection for [block]; the caller can check results between commands
     * (approval is per connection, so a second session would ask the user again).
     * Runs on the IO dispatcher; the socket is closed when [block] returns, throws or is cancelled.
     */
    suspend fun <T> session(
        onAwaitingUser: () -> Unit = {},
        authTimeoutMs: Int = 60_000,
        block: suspend AdbShell.() -> T,
    ): T = withContext(Dispatchers.IO) {
        Socket().use { socket ->
            // Closing the socket is the only way to unblock a read when the caller is cancelled.
            val closer = launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    socket.close()
                }
            }
            try {
                try {
                    socket.connect(InetSocketAddress(LOOPBACK, port), CONNECT_TIMEOUT_MS)
                    socket.tcpNoDelay = true
                } catch (e: IOException) {
                    throw AdbException.ConnectFailed("connect 127.0.0.1:$port failed", e)
                }
                val session = Session(socket, BufferedInputStream(socket.getInputStream()), socket.getOutputStream())
                session.authenticate(onAwaitingUser, authTimeoutMs)
                socket.soTimeout = COMMAND_TIMEOUT_MS
                var nextId = 1
                val shell = object : AdbShell {
                    override fun shell(command: String, mayDisconnect: Boolean): String =
                        session.shell(nextId++, command, mayDisconnect)
                }
                shell.block()
            } catch (e: IOException) {
                ensureActive()
                throw e
            } finally {
                closer.cancel()
            }
        }
    }

    private inner class Session(private val socket: Socket, private val input: InputStream, private val output: OutputStream) {
        private var peerMaxData = AdbCodec.MAX_DATA

        fun send(command: Int, arg0: Int, arg1: Int, data: ByteArray = AdbMessage.EMPTY) {
            output.write(AdbCodec.encode(command, arg0, arg1, data))
            output.flush()
        }

        fun authenticate(onAwaitingUser: () -> Unit, timeoutMs: Int) {
            socket.soTimeout = timeoutMs
            try {
                send(CNXN, AdbCodec.VERSION, AdbCodec.MAX_DATA, "host::\u0000".toByteArray(Charsets.UTF_8))
                var signed = false
                var keySent = false
                repeat(MAX_AUTH_MESSAGES) {
                    val m = AdbCodec.read(input)
                    when (m.command) {
                        CNXN -> {
                            if (m.arg1 > 0) peerMaxData = minOf(m.arg1, AdbCodec.MAX_DATA)
                            return
                        }
                        STLS -> throw AdbException.Protocol("adbd requires TLS")
                        AUTH -> when {
                            m.arg0 != AUTH_TOKEN -> throw AdbException.Protocol("auth type ${m.arg0}")
                            !signed -> {
                                send(AUTH, AUTH_SIGNATURE, 0, signer.sign(m.data))
                                signed = true
                            }
                            !keySent -> {
                                send(AUTH, AUTH_RSAPUBLICKEY, 0, signer.adbPublicKey())
                                keySent = true
                                onAwaitingUser()
                            }
                            else -> throw AdbException.Rejected("public key rejected")
                        }
                        else -> Unit
                    }
                }
                throw AdbException.Rejected("auth did not converge")
            } catch (e: AdbException) {
                throw e
            } catch (e: SocketTimeoutException) {
                throw AdbException.Timeout("no answer within $timeoutMs ms", e)
            } catch (e: IOException) {
                throw AdbException.Rejected("closed during auth", e)
            }
        }

        fun shell(localId: Int, command: String, mayDisconnect: Boolean): String {
            val payload = "shell:$command\u0000".toByteArray(Charsets.UTF_8)
            if (payload.size > peerMaxData) throw AdbException.Protocol("command longer than $peerMaxData")
            val out = ByteArrayOutputStream()
            try {
                send(OPEN, localId, 0, payload)
                var remoteId = 0
                while (true) {
                    val m = AdbCodec.read(input)
                    when (m.command) {
                        OKAY, WRTE, CLSE -> if (m.arg1 != localId) continue
                        STLS -> throw AdbException.Protocol("adbd requires TLS")
                        else -> throw AdbException.Protocol("unexpected 0x" + Integer.toHexString(m.command))
                    }
                    when (m.command) {
                        OKAY -> if (remoteId == 0) remoteId = m.arg0
                        WRTE -> {
                            if (remoteId == 0) remoteId = m.arg0
                            out.write(m.data)
                            send(OKAY, localId, m.arg0)
                        }
                        else -> {
                            // CLSE before OKAY means the service was refused: empty output.
                            if (remoteId != 0) send(CLSE, localId, remoteId)
                            break
                        }
                    }
                }
            } catch (e: AdbException) {
                throw e
            } catch (e: SocketTimeoutException) {
                throw AdbException.Timeout("command $localId stalled", e)
            } catch (e: IOException) {
                if (!mayDisconnect) throw AdbException.Protocol("connection closed during command $localId", e)
            }
            return String(out.toByteArray(), Charsets.UTF_8)
        }
    }

    private companion object {
        val LOOPBACK: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        const val CONNECT_TIMEOUT_MS = 1_000
        const val COMMAND_TIMEOUT_MS = 15_000
        const val MAX_AUTH_MESSAGES = 16
    }
}

/** Shell access inside one [LoopbackAdb.session]. Each call opens its own `shell:` stream. */
interface AdbShell {
    /** [mayDisconnect]: the command may end the connection (e.g. turning adb off); a closed socket is then success. */
    fun shell(command: String, mayDisconnect: Boolean = false): String
}
