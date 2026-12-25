package ir.sazehban.app.creative

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.ByteArrayInputStream
import java.util.Random
import javax.imageio.ImageIO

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


    @Test fun largeFramesDecodeInStandardGifReaderAcrossLzwCodeSizeBoundaries() {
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
        val output = ByteArrayOutputStream()
        LocalGifEncoder.encode(
            listOf(GifArgbFrame(width, height, first), GifArgbFrame(width, height, second)),
            output,
            frameDelayMs = 120
        )

        val imageInput = ImageIO.createImageInputStream(ByteArrayInputStream(output.toByteArray()))
        requireNotNull(imageInput).use { stream ->
            val readers = ImageIO.getImageReaders(stream)
            assertTrue("A standard GIF decoder must recognize the output", readers.hasNext())
            val reader = readers.next()
            try {
                reader.input = stream
                assertEquals(2, reader.getNumImages(true))
                val decoded = reader.read(0)
                assertEquals(width, decoded.width)
                assertEquals(height, decoded.height)
                for (index in indices.indices) {
                    assertEquals(
                        "Decoded pixel mismatch at index $index",
                        first[index],
                        decoded.getRGB(index % width, index / width)
                    )
                }
            } finally {
                reader.dispose()
            }
        }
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
