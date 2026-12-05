package com.github.mytv.opt.localadb

import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LoopbackAdbTest {
    private val signer = JvmSigner()

    private fun <T> withFake(script: FakeAdbd.Conn.() -> Unit, block: suspend (LoopbackAdb) -> T): T =
        FakeAdbd(script).use { fake ->
            val result = runBlocking { block(LoopbackAdb(signer, fake.port)) }
            fake.finish()
            result
        }

    private inline fun <reified E : AdbException> expectFailure(
        noinline script: FakeAdbd.Conn.() -> Unit,
        noinline block: suspend (LoopbackAdb) -> Unit,
    ): E {
        var caught: Throwable? = null
        withFake(script) { adb ->
            try {
                block(adb)
            } catch (t: Throwable) {
                caught = t
            }
        }
        val t = caught ?: run { fail("expected ${E::class.simpleName}"); error("unreachable") }
        assertTrue("got $t", t is E)
        return t as E
    }

    @Test
    fun acceptedSignatureRunsCommandsInOrderWithChunkedOutput() {
        val awaiting = AtomicInteger()
        val out = withFake({
            authAccepted()
            serveShell(1, "echo one", 101, "o", "ne\n")
            serveShell(2, "appwidget grantbind --package p --user current", 102, "par", "t-", "two")
            awaitClose()
        }) { it.run(listOf("echo one", "appwidget grantbind --package p --user current"), { awaiting.incrementAndGet() }) }
        assertEquals(listOf("one\n", "part-two"), out)
        assertEquals(0, awaiting.get())
    }

    @Test
    fun rejectedSignatureSendsPublicKeyAndWaitsForUser() {
        val awaiting = AtomicInteger()
        val out = withFake({
            authNeedsUser()
            deviceConnect()
            serveShell(1, "id", 7, "uid=2000(shell)")
            awaitClose()
        }) { it.run(listOf("id"), { awaiting.incrementAndGet() }) }
        assertEquals(listOf("uid=2000(shell)"), out)
        assertEquals(1, awaiting.get())
    }

    @Test
    fun peerClosingAfterPublicKeyIsRejected() {
        expectFailure<AdbException.Rejected>({ authNeedsUser() }) { it.run(listOf("id")) }
    }

    @Test
    fun secondTokenAfterPublicKeyIsRejected() {
        expectFailure<AdbException.Rejected>({
            authNeedsUser()
            send(AdbCodec.AUTH, AdbCodec.AUTH_TOKEN, 0, ByteArray(20))
            awaitClose()
        }) { it.run(listOf("id")) }
    }

    @Test
    fun noAnswerWithinAuthTimeoutIsTimeout() {
        val started = System.nanoTime()
        expectFailure<AdbException.Timeout>({
            authNeedsUser()
            awaitClose()
        }) { it.run(listOf("id"), authTimeoutMs = 300) }
        assertTrue((System.nanoTime() - started) / 1_000_000 < 5_000)
    }

    @Test
    fun tlsOnlyAdbdIsProtocolError() {
        expectFailure<AdbException.Protocol>({
            expectHostConnect()
            send(AdbCodec.STLS, 0x01000000, 0)
            awaitClose()
        }) { it.run(listOf("id")) }
    }

    @Test
    fun lastCommandMayDropTheConnection() {
        val out = withFake({
            authAccepted()
            serveShell(1, "pm grant p perm", 11)
            expect(AdbCodec.OPEN, 2, 0)
            send(AdbCodec.OKAY, 12, 2)
            send(AdbCodec.WRTE, 12, 2, "bye".toByteArray())
            expect(AdbCodec.OKAY, 2, 12)
            // adbd dies: socket closes without CLSE
        }) { it.run(listOf("pm grant p perm", "settings put global adb_enabled 0"), lastMayDisconnect = true) }
        assertEquals(listOf("", "bye"), out)
    }

    @Test
    fun droppedConnectionIsProtocolErrorUnlessAllowed() {
        expectFailure<AdbException.Protocol>({
            authAccepted()
            expect(AdbCodec.OPEN, 1, 0)
            send(AdbCodec.OKAY, 12, 1)
        }) { it.run(listOf("settings put global adb_enabled 0")) }
    }

    @Test
    fun refusedStreamYieldsEmptyOutputAndContinues() {
        val out = withFake({
            authAccepted()
            expect(AdbCodec.OPEN, 1, 0)
            send(AdbCodec.CLSE, 0, 1)
            serveShell(2, "echo ok", 30, "ok")
            awaitClose()
        }) { it.run(listOf("nosuch", "echo ok")) }
        assertEquals(listOf("", "ok"), out)
    }

    @Test
    fun strayMessagesForOtherStreamsAreIgnored() {
        val out = withFake({
            authAccepted()
            expect(AdbCodec.OPEN, 1, 0)
            send(AdbCodec.OKAY, 40, 1)
            send(AdbCodec.OKAY, 40, 1)
            send(AdbCodec.OKAY, 99, 77)
            send(AdbCodec.WRTE, 40, 1, "x".toByteArray())
            expect(AdbCodec.OKAY, 1, 40)
            send(AdbCodec.CLSE, 40, 1)
            expect(AdbCodec.CLSE, 1, 40)
            awaitClose()
        }) { it.run(listOf("echo x")) }
        assertEquals(listOf("x"), out)
    }

    @Test
    fun probeAndConnectFailure() = runBlocking<Unit> {
        FakeAdbd { awaitClose() }.use { fake ->
            assertTrue(LoopbackAdb(signer, fake.port).probe())
            fake.finish()
        }
        val closedPort = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        assertFalse(LoopbackAdb(signer, closedPort).probe())
        try {
            LoopbackAdb(signer, closedPort).run(listOf("id"))
            fail("expected ConnectFailed")
        } catch (e: AdbException.ConnectFailed) {
            // expected
        }
    }

    @Test
    fun cancellationClosesTheSocketPromptly() = runBlocking<Unit> {
        FakeAdbd {
            authNeedsUser()
            awaitClose()
        }.use { fake ->
            val awaiting = CompletableDeferred<Unit>()
            val job = launch(Dispatchers.Default) {
                LoopbackAdb(signer, fake.port).run(listOf("id"), { awaiting.complete(Unit) })
            }
            withTimeout(5_000) { awaiting.await() }
            val started = System.nanoTime()
            withTimeout(3_000) { job.cancelAndJoin() }
            assertTrue((System.nanoTime() - started) / 1_000_000 < 3_000)
            fake.finish()
        }
    }

    @Test
    fun signerProducesWhatAdbdVerifies() {
        val token = ByteArray(20) { it.toByte() }
        assertTrue(TestKeys.verifies(TestKeys.pair.public, token, signer.sign(token)))
        assertFalse(TestKeys.verifies(TestKeys.other.public, token, signer.sign(token)))
    }
}
