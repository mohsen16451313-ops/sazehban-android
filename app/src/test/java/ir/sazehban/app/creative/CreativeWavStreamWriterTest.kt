package ir.sazehban.app.creative

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CreativeWavStreamWriterTest {
    @Test
    fun writesValidLittleEndianPcm16HeaderAndPayloadAcrossChunks() {
        val output = File.createTempFile("sazehban-wav-", ".wav")
        try {
            val first = byteArrayOf(0x01, 0x02, 0x03, 0x04)
            val second = byteArrayOf(0x05, 0x06, 0x07, 0x08)
            CreativeWavStreamWriter(output, 48_000, 2).use { writer ->
                writer.append(first)
                writer.append(byteArrayOf(99, 99) + second, 2, second.size)
                assertEquals(output, writer.finish())
            }
            val bytes = output.readBytes()
            assertEquals("RIFF", String(bytes, 0, 4, Charsets.US_ASCII))
            assertEquals("WAVE", String(bytes, 8, 4, Charsets.US_ASCII))
            assertEquals("fmt ", String(bytes, 12, 4, Charsets.US_ASCII))
            assertEquals(1, le16(bytes, 20))
            assertEquals(2, le16(bytes, 22))
            assertEquals(48_000, le32(bytes, 24))
            assertEquals(192_000, le32(bytes, 28))
            assertEquals(4, le16(bytes, 32))
            assertEquals(16, le16(bytes, 34))
            assertEquals("data", String(bytes, 36, 4, Charsets.US_ASCII))
            assertEquals(8, le32(bytes, 40))
            assertEquals(44, bytes.size - 8)
            assertTrue(bytes.copyOfRange(44, 52).contentEquals(first + second))
        } finally {
            output.delete()
        }
    }

    @Test
    fun rejectsIncompleteInterleavedFrameAndDeletesUnfinalizedOutput() {
        val output = File.createTempFile("sazehban-wav-", ".wav")
        val writer = CreativeWavStreamWriter(output, 44_100, 2)
        var rejected = false
        try {
            writer.append(byteArrayOf(1, 2))
        } catch (_: IllegalArgumentException) {
            rejected = true
        } finally {
            writer.close()
        }
        assertTrue(rejected)
        assertFalse(output.exists())
    }

    @Test
    fun refusesAppendAfterFinish() {
        val output = File.createTempFile("sazehban-wav-", ".wav")
        try {
            val writer = CreativeWavStreamWriter(output, 22_050, 1)
            writer.append(byteArrayOf(0, 0))
            writer.finish()
            var rejected = false
            try { writer.append(byteArrayOf(0, 0)) } catch (_: IllegalStateException) { rejected = true }
            assertTrue(rejected)
        } finally {
            output.delete()
        }
    }

    private fun le16(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xff) or ((bytes[offset + 1].toInt() and 0xff) shl 8)

    private fun le32(bytes: ByteArray, offset: Int): Int =
        le16(bytes, offset) or (le16(bytes, offset + 2) shl 16)
}
