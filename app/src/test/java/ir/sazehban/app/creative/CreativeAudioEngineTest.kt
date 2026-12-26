package ir.sazehban.app.creative

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CreativeAudioChannelConversionTest {
    @Test
    fun stereoToMonoDownmixUsesBothChannelsAndCancelsOppositePhase() {
        val clip = CreativeAudioClip(
            id = "stereo",
            kind = CreativeTrackKind.NARRATION,
            startMs = 0L,
            pcm16Le = pcm16(16_384, -16_384, 32_767, 32_767),
            sampleRate = 48_000,
            channels = 2
        )

        val mixed = CreativeAudioEngine.mix(
            clips = listOf(clip),
            outputSampleRate = 48_000,
            outputChannels = 1
        )

        assertEquals(1, mixed.channels)
        assertEquals(2, mixed.pcm16Le.size / 2)
        assertEquals(0.0, sampleAt(mixed.pcm16Le, 0).toDouble(), 2.0)
        assertTrue(sampleAt(mixed.pcm16Le, 1) > 20_000)
    }

    @Test
    fun monoToStereoDuplicatesMonoSignalToBothChannels() {
        val clip = CreativeAudioClip(
            id = "mono",
            kind = CreativeTrackKind.NARRATION,
            startMs = 0L,
            pcm16Le = pcm16(16_384, -16_384),
            sampleRate = 48_000,
            channels = 1
        )

        val mixed = CreativeAudioEngine.mix(
            clips = listOf(clip),
            outputSampleRate = 48_000,
            outputChannels = 2
        )

        assertEquals(2, mixed.channels)
        assertEquals(sampleAt(mixed.pcm16Le, 0), sampleAt(mixed.pcm16Le, 1))
        assertEquals(sampleAt(mixed.pcm16Le, 2), sampleAt(mixed.pcm16Le, 3))
    }

    private fun pcm16(vararg samples: Int): ByteArray = ByteArray(samples.size * 2).also { bytes ->
        samples.forEachIndexed { index, sample ->
            val value = sample.coerceIn(-32_768, 32_767)
            bytes[index * 2] = (value and 0xff).toByte()
            bytes[index * 2 + 1] = ((value ushr 8) and 0xff).toByte()
        }
    }

    private fun sampleAt(bytes: ByteArray, sampleIndex: Int): Int {
        val low = bytes[sampleIndex * 2].toInt() and 0xff
        val high = bytes[sampleIndex * 2 + 1].toInt()
        return ((high shl 8) or low).toShort().toInt()
    }
}
