package ir.sazehban.app.creative

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import javax.imageio.stream.MemoryCacheImageInputStream

class LocalGifEncoderTest {
    @Test fun writesMultiFrameGifThatStandardDecoderCanRead() {
        val first = IntArray(32 * 24) { 0xFFFF0000.toInt() }
        val second = IntArray(32 * 24) { 0xFF0000FF.toInt() }
        val bytes = ByteArrayOutputStream()
        LocalGifEncoder.encode(listOf(GifArgbFrame(32, 24, first), GifArgbFrame(32, 24, second)), bytes, 250)
        val input = MemoryCacheImageInputStream(ByteArrayInputStream(bytes.toByteArray()))
        val reader = ImageIO.getImageReaders(input).asSequence().first()
        reader.input = input
        assertEquals(2, reader.getNumImages(true))
        assertEquals(32, reader.getWidth(0))
        assertEquals(24, reader.getHeight(1))
        assertNotEquals(reader.read(0).getRGB(10, 10), reader.read(1).getRGB(10, 10))
        reader.dispose()
        input.close()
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
