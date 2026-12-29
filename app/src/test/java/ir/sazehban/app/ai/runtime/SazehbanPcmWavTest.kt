package ir.sazehban.app.ai.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class SazehbanPcmWavTest {
    private fun wav(rate: Int = 16_000, channels: Int = 1, samples: ShortArray = shortArrayOf(0, 16384, -16384, 32767)): ByteArray {
        val data = ByteArrayOutputStream()
        fun ascii(s: String) = data.write(s.toByteArray(Charsets.US_ASCII))
        fun u16(v: Int) { data.write(v and 255); data.write((v ushr 8) and 255) }
        fun u32(v: Int) { repeat(4) { data.write((v ushr (8 * it)) and 255) } }
        val payload = ByteArray(samples.size * 2)
        val bb = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        samples.forEach { bb.putShort(it) }
        ascii("RIFF"); u32(36 + payload.size); ascii("WAVE")
        ascii("fmt "); u32(16); u16(1); u16(channels); u32(rate); u32(rate * channels * 2); u16(channels * 2); u16(16)
        ascii("data"); u32(payload.size); data.write(payload)
        return data.toByteArray()
    }

    @Test fun readsPcm16AndResamplesToMono16k() {
        val decoded = SazehbanPcmWav.read(wav())
        assertEquals(16_000, decoded.sampleRate)
        assertEquals(1, decoded.channels)
        assertEquals(4, decoded.samples.size)
        assertEquals(0.5f, decoded.samples[1], 0.0001f)
        assertEquals(-0.5f, decoded.samples[2], 0.0001f)
        assertEquals(4, SazehbanPcmWav.mono16k(decoded).size)
    }

    @Test fun rejectsNonWaveAndOversizedDuration() {
        assertThrows(IllegalArgumentException::class.java) { SazehbanPcmWav.read(byteArrayOf(1, 2, 3)) }
        assertThrows(IllegalArgumentException::class.java) { SazehbanPcmWav.read(wav(), maxDurationSeconds = 0) }
    }
}
