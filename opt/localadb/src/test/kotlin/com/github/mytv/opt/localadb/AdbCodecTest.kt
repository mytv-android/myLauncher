package com.github.mytv.opt.localadb

import java.io.ByteArrayInputStream
import java.io.EOFException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class AdbCodecTest {
    @Test
    fun roundTripKeepsAllFields() {
        val data = byteArrayOf(0x01, 0x7f, 0x80.toByte(), 0xff.toByte(), 0x00, 0x41)
        val bytes = AdbCodec.encode(AdbCodec.WRTE, 0x12345678, -2, data)
        assertEquals(AdbCodec.HEADER_SIZE + data.size, bytes.size)
        assertEquals("WRTE", String(bytes, 0, 4, Charsets.US_ASCII))

        val m = AdbCodec.read(ByteArrayInputStream(bytes))
        assertEquals(AdbCodec.WRTE, m.command)
        assertEquals(0x12345678, m.arg0)
        assertEquals(-2, m.arg1)
        assertArrayEquals(data, m.data)
    }

    @Test
    fun headerCarriesLengthUnsignedChecksumAndMagic() {
        val data = byteArrayOf(0x01, 0x7f, 0x80.toByte(), 0xff.toByte())
        val header = ByteBuffer.wrap(AdbCodec.encode(AdbCodec.OPEN, 1, 0, data)).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(AdbCodec.OPEN, header.getInt(0))
        assertEquals(4, header.getInt(12))
        assertEquals(1 + 0x7f + 0x80 + 0xff, header.getInt(16))
        assertEquals(AdbCodec.OPEN.toLong() xor 0xFFFFFFFFL, header.getInt(20).toLong() and 0xFFFFFFFFL)
        assertEquals(0, AdbCodec.checksum(ByteArray(0)))
    }

    @Test
    fun emptyPayloadRoundTrips() {
        val m = AdbCodec.read(ByteArrayInputStream(AdbCodec.encode(AdbCodec.OKAY, 3, 4)))
        assertEquals(AdbCodec.OKAY, m.command)
        assertEquals(0, m.data.size)
    }

    @Test
    fun badMagicIsProtocolError() {
        val bytes = AdbCodec.encode(AdbCodec.CNXN, AdbCodec.VERSION, AdbCodec.MAX_DATA, "host::\u0000".toByteArray())
        bytes[20] = (bytes[20] + 1).toByte()
        try {
            AdbCodec.read(ByteArrayInputStream(bytes))
            fail("expected Protocol")
        } catch (e: AdbException.Protocol) {
            // expected
        }
    }

    @Test(expected = EOFException::class)
    fun truncatedMessageIsEof() {
        val bytes = AdbCodec.encode(AdbCodec.WRTE, 1, 2, ByteArray(10))
        AdbCodec.read(ByteArrayInputStream(bytes.copyOf(bytes.size - 3)))
    }
}
