package app.decklink

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException

/**
 * The mirror stream: DriveDeck sends the front screen as H.264 video over TCP on
 * [Link.MIRROR_PORT]; KidsDeck shows it.
 *
 *  - First a header:  "DDM1" (int), width (int), height (int)
 *  - Then packets:    type (byte), presentation time in µs (long), length (int), bytes
 *    type 0 = codec config (SPS/PPS), 1 = frame, 2 = key frame, 3 = keep-alive (no bytes;
 *    sent when the screen hasn't changed for a second, so a quiet stream isn't a dead one).
 *
 * The sender starts every new viewer with the codec config and then a key frame.
 */
object MirrorStream {
    const val MAGIC = 0x44444D31 // "DDM1"
    const val CONFIG = 0
    const val FRAME = 1
    const val KEY = 2
    const val PING = 3
    private const val MAX_PACKET = 8 * 1024 * 1024

    class Packet(val type: Int, val ptsUs: Long, val data: ByteArray)

    fun header(width: Int, height: Int): ByteArray {
        val bytes = ByteArrayOutputStream(12)
        DataOutputStream(bytes).apply {
            writeInt(MAGIC)
            writeInt(width)
            writeInt(height)
            flush()
        }
        return bytes.toByteArray()
    }

    fun packet(type: Int, ptsUs: Long, data: ByteArray): ByteArray {
        val bytes = ByteArrayOutputStream(13 + data.size)
        DataOutputStream(bytes).apply {
            writeByte(type)
            writeLong(ptsUs)
            writeInt(data.size)
            write(data)
            flush()
        }
        return bytes.toByteArray()
    }

    /** Reads the header; returns width and height. */
    fun readHeader(input: DataInputStream): Pair<Int, Int> {
        if (input.readInt() != MAGIC) throw IOException("not a mirror stream")
        val w = input.readInt()
        val h = input.readInt()
        if (w !in 16..8192 || h !in 16..8192) throw IOException("bad size $w x $h")
        return w to h
    }

    fun readPacket(input: DataInputStream): Packet {
        val type = input.readUnsignedByte()
        val pts = input.readLong()
        val len = input.readInt()
        if (len < 0 || len > MAX_PACKET) throw IOException("bad packet length $len")
        val data = ByteArray(len)
        input.readFully(data)
        return Packet(type, pts, data)
    }
}
