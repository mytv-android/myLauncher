package com.github.mytv.opt.localadb

import java.io.BufferedInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.security.interfaces.RSAPublicKey
import kotlin.concurrent.thread
import kotlin.io.encoding.Base64
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/** A scripted adbd on 127.0.0.1:<ephemeral> serving exactly one connection. */
internal class FakeAdbd(private val script: Conn.() -> Unit) : AutoCloseable {
    private val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
    val port: Int = server.localPort

    @Volatile
    private var failure: Throwable? = null
    private val worker = thread(isDaemon = true, name = "fake-adbd") {
        try {
            server.accept().use { Conn(it).script() }
        } catch (t: Throwable) {
            failure = t
        }
    }

    /** Waits for the script to end and rethrows any assertion it hit. */
    fun finish() {
        worker.join(10_000)
        check(!worker.isAlive) { "fake adbd still running" }
        failure?.let { throw AssertionError("fake adbd failed: $it", it) }
    }

    override fun close() = server.close()

    class Conn(private val socket: Socket) {
        private val input = BufferedInputStream(socket.getInputStream())
        private val random = SecureRandom()

        fun read(): AdbMessage = AdbCodec.read(input)

        fun send(command: Int, arg0: Int, arg1: Int, data: ByteArray = AdbMessage.EMPTY) {
            socket.getOutputStream().write(AdbCodec.encode(command, arg0, arg1, data))
            socket.getOutputStream().flush()
        }

        fun expect(command: Int, arg0: Int? = null, arg1: Int? = null): AdbMessage {
            val m = read()
            assertEquals("command", Integer.toHexString(command), Integer.toHexString(m.command))
            if (arg0 != null) assertEquals("arg0", arg0, m.arg0)
            if (arg1 != null) assertEquals("arg1", arg1, m.arg1)
            return m
        }

        fun expectHostConnect() {
            val m = expect(AdbCodec.CNXN, AdbCodec.VERSION, AdbCodec.MAX_DATA)
            assertEquals("host::\u0000", String(m.data, Charsets.UTF_8))
        }

        /** Sends a token, reads the signature and returns (token, signature). */
        fun challenge(): Pair<ByteArray, ByteArray> {
            val token = ByteArray(20).also(random::nextBytes)
            send(AdbCodec.AUTH, AdbCodec.AUTH_TOKEN, 0, token)
            return token to expect(AdbCodec.AUTH, AdbCodec.AUTH_SIGNATURE).data
        }

        fun expectPublicKey(key: RSAPublicKey = TestKeys.pair.public as RSAPublicKey) {
            val text = String(expect(AdbCodec.AUTH, AdbCodec.AUTH_RSAPUBLICKEY).data, Charsets.UTF_8)
            assertTrue(text, text.endsWith(" mylauncher@tv\u0000"))
            val struct = Base64.Default.decode(text.substringBefore(' '))
            assertArrayEquals(AdbPublicKeyCodec.struct(key.modulus, key.publicExponent.toInt()), struct)
        }

        fun deviceConnect(maxData: Int = 4096) =
            send(AdbCodec.CNXN, AdbCodec.VERSION, maxData, "device::ro.product.name=fake;\u0000".toByteArray())

        /** Accepts the signature after checking it against the test key. */
        fun authAccepted() {
            expectHostConnect()
            val (token, sig) = challenge()
            TestKeys.assertAdbSignature(TestKeys.pair.public, token, sig)
            deviceConnect()
        }

        /** Rejects the signature, then expects the public key (the system dialog would show now). */
        fun authNeedsUser() {
            expectHostConnect()
            challenge()
            send(AdbCodec.AUTH, AdbCodec.AUTH_TOKEN, 0, ByteArray(20).also(random::nextBytes))
            expectPublicKey()
        }

        /** Serves one shell stream: OPEN → OKAY → WRTE chunks (each acked) → CLSE ↔ CLSE. */
        fun serveShell(localId: Int, command: String, remoteId: Int, vararg chunks: String) {
            val open = expect(AdbCodec.OPEN, localId, 0)
            assertEquals("shell:$command\u0000", String(open.data, Charsets.UTF_8))
            send(AdbCodec.OKAY, remoteId, localId)
            for (chunk in chunks) {
                send(AdbCodec.WRTE, remoteId, localId, chunk.toByteArray())
                expect(AdbCodec.OKAY, localId, remoteId)
            }
            send(AdbCodec.CLSE, remoteId, localId)
            expect(AdbCodec.CLSE, localId, remoteId)
        }

        /** Holds the connection until the client goes away. */
        fun awaitClose() {
            try {
                while (true) read()
            } catch (e: IOException) {
                // client closed
            }
        }
    }
}
