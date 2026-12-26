package ir.sazehban.app.creative

import java.io.ByteArrayOutputStream
import java.io.OutputStream

/** One fully decoded ARGB frame. All frames in a GIF must have identical dimensions. */
data class GifArgbFrame(val width: Int, val height: Int, val pixels: IntArray)

/**
 * Small, dependency-free GIF89a encoder using a deterministic 3-3-2 global palette
 * and GIF LZW compression. It is an animation encoder, not a video codec.
 */
object LocalGifEncoder {
    fun encode(frames: List<GifArgbFrame>, output: OutputStream, frameDelayMs: Int = 500, loop: Boolean = true) {
        require(frames.size in 2..40) { "GIF باید بین ۲ تا ۴۰ فریم داشته باشد." }
        val width = frames.first().width
        val height = frames.first().height
        require(width in 1..1024 && height in 1..1024 && width.toLong() * height <= 1_048_576L) {
            "ابعاد GIF از محدوده امن بیشتر است."
        }
        require(frameDelayMs in 20..10_000) { "مدت هر فریم باید بین ۲۰ میلی‌ثانیه تا ۱۰ ثانیه باشد." }
        frames.forEach {
            require(it.width == width && it.height == height && it.pixels.size == width * height) {
                "ابعاد فریم‌های GIF باید یکسان و داده پیکسل کامل باشد."
            }
        }
        val out = output
        fun u8(value: Int) { out.write(value and 0xff) }
        fun u16(value: Int) { u8(value); u8(value ushr 8) }
        fun ascii(value: String) { out.write(value.toByteArray(Charsets.US_ASCII)) }

        ascii("GIF89a")
        u16(width); u16(height)
        u8(0xF7) // global color table, 8-bit color resolution, 256 entries
        u8(0); u8(0)
        for (index in 0 until 256) {
            val red = ((index ushr 5) and 7) * 255 / 7
            val green = ((index ushr 2) and 7) * 255 / 7
            val blue = (index and 3) * 255 / 3
            u8(red); u8(green); u8(blue)
        }
        if (loop) {
            u8(0x21); u8(0xFF); u8(11)
            ascii("NETSCAPE2.0")
            u8(3); u8(1); u16(0); u8(0)
        }
        val delay = ((frameDelayMs + 5) / 10).coerceIn(2, 1000)
        frames.forEach { frame ->
            u8(0x21); u8(0xF9); u8(4); u8(0); u16(delay); u8(0); u8(0)
            u8(0x2C); u16(0); u16(0); u16(width); u16(height); u8(0)
            u8(8) // LZW minimum code size for the 256-color palette
            val indexed = ByteArray(frame.pixels.size)
            frame.pixels.forEachIndexed { index, color ->
                val r = (color ushr 16) and 0xff
                val g = (color ushr 8) and 0xff
                val b = color and 0xff
                indexed[index] = (((r * 7 / 255) shl 5) or ((g * 7 / 255) shl 2) or (b * 3 / 255)).toByte()
            }
            val compressed = lzw(indexed)
            var offset = 0
            while (offset < compressed.size) {
                val count = minOf(255, compressed.size - offset)
                u8(count); out.write(compressed, offset, count); offset += count
            }
            u8(0)
        }
        u8(0x3B)
        out.flush()
    }

    private fun lzw(input: ByteArray): ByteArray {
        val output = ByteArrayOutputStream(input.size / 2)
        var bitBuffer = 0
        var bitCount = 0
        fun emit(code: Int, size: Int) {
            bitBuffer = bitBuffer or (code shl bitCount)
            bitCount += size
            while (bitCount >= 8) {
                output.write(bitBuffer and 0xff)
                bitBuffer = bitBuffer ushr 8
                bitCount -= 8
            }
        }
        val clear = 256
        val end = 257
        var codeSize = 9
        var nextCode = 258
        var dictionary = HashMap<Int, Int>(4096)
        emit(clear, codeSize)
        if (input.isNotEmpty()) {
            var prefix = input[0].toInt() and 0xff
            for (position in 1 until input.size) {
                val value = input[position].toInt() and 0xff
                val key = (prefix shl 8) or value
                val found = dictionary[key]
                if (found != null) {
                    prefix = found
                } else {
                    emit(prefix, codeSize)
                    if (nextCode < 4096) {
                        dictionary[key] = nextCode++
                        // The decoder's dictionary is one entry behind the encoder; grow only after
                        // crossing the current code-space boundary (GIF LZW early-change rule).
                        if (nextCode > (1 shl codeSize) && codeSize < 12) codeSize++
                    } else {
                        emit(clear, codeSize)
                        dictionary = HashMap(4096)
                        codeSize = 9
                        nextCode = 258
                    }
                    prefix = value
                }
            }
            emit(prefix, codeSize)
        }
        emit(end, codeSize)
        if (bitCount > 0) output.write(bitBuffer and 0xff)
        return output.toByteArray()
    }
}
