package ir.sazehban.app.creative

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Random

class LocalGifEncoderTest {
    private data class ParsedGif(val width: Int, val height: Int, val frameCount: Int, val delays: List<Int>)

    private fun parseStructure(bytes: ByteArray): ParsedGif {
        var p = 0
        fun u8(): Int { check(p < bytes.size) { "Unexpected end of GIF" }; return bytes[p++].toInt() and 0xff }
        fun u16(): Int = u8() or (u8() shl 8)
        fun skip(count: Int) { check(count >= 0 && p + count <= bytes.size); p += count }
        fun subBlocks(): Int {
            var total = 0
            while (true) {
                val n = u8()
                if (n == 0) return total
                skip(n)
                total += n
            }
        }
        fun ascii(count: Int): String = buildString { repeat(count) { append(u8().toChar()) } }

        require(ascii(6) == "GIF89a")
        val width = u16()
        val height = u16()
        val packed = u8()
        u8(); u8()
        if ((packed and 0x80) != 0) skip(3 * (1 shl ((packed and 7) + 1)))
        var frames = 0
        val delays = mutableListOf<Int>()
        while (p < bytes.size) {
            when (val marker = u8()) {
                0x3B -> { check(p == bytes.size); return ParsedGif(width, height, frames, delays) }
                0x21 -> {
                    val label = u8()
                    if (label == 0xF9) {
                        check(u8() == 4)
                        u8()
                        delays += u16()
                        u8()
                        check(u8() == 0)
                    } else {
                        subBlocks()
                    }
                }
                0x2C -> {
                    u16(); u16()
                    val frameWidth = u16()
                    val frameHeight = u16()
                    val imagePacked = u8()
                    check(frameWidth == width && frameHeight == height)
                    if ((imagePacked and 0x80) != 0) skip(3 * (1 shl ((imagePacked and 7) + 1)))
                    check(u8() == 8) { "Unexpected LZW minimum code size" }
                    check(subBlocks() > 0) { "Empty image data" }
                    frames++
                }
                else -> error("Unknown GIF block 0x${marker.toString(16)} at ${p - 1}")
            }
        }
        error("GIF trailer missing")
    }

    @Test fun writesMultiFrameGif89aWithImageDataAndTiming() {
        val first = IntArray(32 * 24) { 0xFFFF0000.toInt() }
        val second = IntArray(32 * 24) { 0xFF0000FF.toInt() }
        val bytes = ByteArrayOutputStream()
        LocalGifEncoder.encode(listOf(GifArgbFrame(32, 24, first), GifArgbFrame(32, 24, second)), bytes, 250)
        val encoded = bytes.toByteArray()
        assertTrue(encoded.size > 800)
        assertEquals(0x3B, encoded.last().toInt() and 0xff)
        val parsed = parseStructure(encoded)
        assertEquals(32, parsed.width)
        assertEquals(24, parsed.height)
        assertEquals(2, parsed.frameCount)
        assertEquals(listOf(25, 25), parsed.delays)
    }


    private fun decodeFirstFrameIndices(bytes: ByteArray): IntArray {
        var p = 0
        fun u8(): Int { check(p < bytes.size) { "Unexpected end of GIF" }; return bytes[p++].toInt() and 0xff }
        fun u16(): Int = u8() or (u8() shl 8)
        fun skipSubBlocks() {
            while (true) {
                val count = u8()
                if (count == 0) return
                check(p + count <= bytes.size)
                p += count
            }
        }
        check(String(ByteArray(6) { u8().toByte() }, Charsets.US_ASCII) == "GIF89a")
        u16(); u16()
        val packed = u8()
        u8(); u8()
        if ((packed and 0x80) != 0) p += 3 * (1 shl ((packed and 7) + 1))
        while (true) {
            when (u8()) {
                0x21 -> {
                    val label = u8()
                    if (label == 0xF9) {
                        val size = u8()
                        p += size
                        check(u8() == 0)
                    } else {
                        skipSubBlocks()
                    }
                }
                0x2C -> {
                    u16(); u16()
                    val width = u16()
                    val height = u16()
                    val imagePacked = u8()
                    if ((imagePacked and 0x80) != 0) p += 3 * (1 shl ((imagePacked and 7) + 1))
                    val minimumCodeSize = u8()
                    val compressed = ByteArrayOutputStream()
                    while (true) {
                        val count = u8()
                        if (count == 0) break
                        repeat(count) { compressed.write(u8()) }
                    }
                    val clear = 1 shl minimumCodeSize
                    val end = clear + 1
                    var codeSize = minimumCodeSize + 1
                    var nextCode = end + 1
                    var bitPosition = 0
                    val data = compressed.toByteArray()
                    fun readCode(size: Int): Int {
                        check(bitPosition + size <= data.size * 8) { "Truncated GIF LZW stream" }
                        var value = 0
                        repeat(size) { bit ->
                            val absolute = bitPosition++
                            if (((data[absolute ushr 3].toInt() ushr (absolute and 7)) and 1) != 0) {
                                value = value or (1 shl bit)
                            }
                        }
                        return value
                    }
                    var dictionary = Array(4096) { ByteArray(0) }
                    fun resetDictionary() {
                        for (index in 0 until clear) dictionary[index] = byteArrayOf(index.toByte())
                        codeSize = minimumCodeSize + 1
                        nextCode = end + 1
                    }
                    resetDictionary()
                    var previous: ByteArray? = null
                    val decoded = ByteArrayOutputStream(width * height)
                    while (true) {
                        val code = readCode(codeSize)
                        if (code == clear) {
                            resetDictionary()
                            previous = null
                            continue
                        }
                        if (code == end) break
                        val entry = when {
                            code < nextCode && dictionary[code].isNotEmpty() -> dictionary[code]
                            code == nextCode && previous != null -> previous + previous[0]
                            else -> error("Invalid GIF LZW code $code")
                        }
                        decoded.write(entry)
                        if (previous != null && nextCode < 4096) {
                            dictionary[nextCode++] = previous + entry[0]
                            if (nextCode == (1 shl codeSize) && codeSize < 12) codeSize++
                        }
                        previous = entry
                    }
                    return decoded.toByteArray().map { it.toInt() and 0xff }.toIntArray()
                }
                0x3B -> error("GIF ended before first image")
                else -> error("Unknown GIF block")
            }
        }
    }

    @Test fun largeFramesDecodeAcrossLzwCodeSizeBoundaries() {
        val width = 128
        val height = 128
        val random = Random(42L)
        fun paletteColor(index: Int): Int {
            val red = ((index ushr 5) and 7) * 255 / 7
            val green = ((index ushr 2) and 7) * 255 / 7
            val blue = (index and 3) * 255 / 3
            return (0xFF shl 24) or (red shl 16) or (green shl 8) or blue
        }
        val indices = IntArray(width * height) { random.nextInt(256) }
        val first = IntArray(indices.size) { paletteColor(indices[it]) }
        val second = IntArray(indices.size) { paletteColor(indices[indices.lastIndex - it]) }
        // Palette quantization is lossy by design; compare against the exact 3-3-2 indices
        // produced by the encoder, not the pre-quantized random source values.
        val expectedPaletteIndices = IntArray(first.size) { index ->
            val color = first[index]
            ((((color ushr 16) and 0xff) * 7 / 255) shl 5) or
                ((((color ushr 8) and 0xff) * 7 / 255) shl 2) or
                ((color and 0xff) * 3 / 255)
        }
        val output = ByteArrayOutputStream()
        LocalGifEncoder.encode(
            listOf(GifArgbFrame(width, height, first), GifArgbFrame(width, height, second)),
            output,
            frameDelayMs = 120
        )
        val parsed = parseStructure(output.toByteArray())
        assertEquals(2, parsed.frameCount)
        assertArrayEquals("Decoded palette indices must match the quantized frame", expectedPaletteIndices, decodeFirstFrameIndices(output.toByteArray()))
    }

    @Test fun rejectsMismatchedFramesAndOversizedInput() {
        assertThrows(IllegalArgumentException::class.java) {
            LocalGifEncoder.encode(listOf(GifArgbFrame(4, 4, IntArray(16)), GifArgbFrame(5, 4, IntArray(20))),
                ByteArrayOutputStream())
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalGifEncoder.encode(listOf(GifArgbFrame(1, 1, intArrayOf(0)), GifArgbFrame(1, 1, intArrayOf(0))),
                ByteArrayOutputStream(), 1)
        }
    }
}
