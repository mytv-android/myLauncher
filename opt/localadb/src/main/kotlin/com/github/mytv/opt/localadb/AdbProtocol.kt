package com.github.mytv.opt.localadb

import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Failures of a loopback ADB session; the UI maps each kind to one recovery path. */
sealed class AdbException(message: String, cause: Throwable? = null) : IOException(message, cause) {
    /** Port closed, connection refused or unreachable. */
    class ConnectFailed(message: String, cause: Throwable? = null) : AdbException(message, cause)

    /** Peer closed during authentication (user pressed Cancel) or the auth exchange did not converge. */
    class Rejected(message: String, cause: Throwable? = null) : AdbException(message, cause)

    /** No answer in time (user did not respond to the system dialog, or a command stalled). */
    class Timeout(message: String, cause: Throwable? = null) : AdbException(message, cause)

    /** Unexpected message, TLS-only adbd, bad magic, or connection lost mid-command. */
    class Protocol(message: String, cause: Throwable? = null) : AdbException(message, cause)
}

/** One ADB transport message (AOSP packages/modules/adb/protocol.txt). */
internal class AdbMessage(val command: Int, val arg0: Int, val arg1: Int, val data: ByteArray = EMPTY) {
    companion object {
        val EMPTY = ByteArray(0)
    }
}

internal object AdbCodec {
    const val CNXN = 0x4e584e43
    const val AUTH = 0x48545541
    const val OPEN = 0x4e45504f
    const val OKAY = 0x59414b4f
    const val WRTE = 0x45545257
    const val CLSE = 0x45534c43
    const val STLS = 0x534c5453

    const val AUTH_TOKEN = 1
    const val AUTH_SIGNATURE = 2
    const val AUTH_RSAPUBLICKEY = 3

    const val VERSION = 0x01000001
    const val MAX_DATA = 256 * 1024
    const val HEADER_SIZE = 24
    private const val READ_LIMIT = 1024 * 1024

    fun checksum(data: ByteArray): Int {
        var sum = 0
        for (b in data) sum += b.toInt() and 0xff
        return sum
    }

    fun encode(command: Int, arg0: Int, arg1: Int, data: ByteArray = AdbMessage.EMPTY): ByteArray =
        ByteBuffer.allocate(HEADER_SIZE + data.size).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(command).putInt(arg0).putInt(arg1)
            .putInt(data.size).putInt(checksum(data)).putInt(command xor -1)
            .put(data)
            .array()

    /** Reads one message; EOFException on a closed stream, [AdbException.Protocol] on a malformed header. */
    fun read(input: InputStream): AdbMessage {
        val header = ByteBuffer.wrap(readFully(input, HEADER_SIZE)).order(ByteOrder.LITTLE_ENDIAN)
        val command = header.int
        val arg0 = header.int
        val arg1 = header.int
        val length = header.int
        header.int // data_check: adbd >= 0x01000001 sends 0, so it is not verified
        val magic = header.int
        if (magic != command xor -1) throw AdbException.Protocol("bad magic")
        if (length < 0 || length > READ_LIMIT) throw AdbException.Protocol("bad length $length")
        val data = if (length == 0) AdbMessage.EMPTY else readFully(input, length)
        return AdbMessage(command, arg0, arg1, data)
    }

    private fun readFully(input: InputStream, size: Int): ByteArray {
        val buf = ByteArray(size)
        var off = 0
        while (off < size) {
            val n = input.read(buf, off, size - off)
            if (n < 0) throw EOFException("closed")
            off += n
        }
        return buf
    }
}
