package ir.sazehban.app.creative

import org.junit.Assert.*
import org.junit.Test

class CreativeTimelineEngineTest {
    @Test fun compilesOrderedTimelineAndFrameCount() {
        val project = CreativeProject("p1", "نمونه", 1920, 1080, 30, listOf(
            CreativeScene("b", "دوم", 1_000, 2_000),
            CreativeScene("a", "اول", 0, 1_500)
        ))
        val plan = CreativeTimelineEngine.compile(project)
        assertEquals(3_000L, plan.durationMs)
        assertEquals(90L, plan.totalFrames)
        assertEquals(listOf("a", "b"), plan.orderedScenes.map { it.id })
    }

    @Test fun rejectsDuplicateSceneIdsAndOddFrameDimensions() {
        val duplicate = CreativeProject("p", "x", 1280, 720, 24, listOf(
            CreativeScene("same", "a", 0, 100), CreativeScene("same", "b", 100, 100)
        ))
        assertThrows(IllegalArgumentException::class.java) { CreativeTimelineEngine.compile(duplicate) }
        val odd = duplicate.copy(width = 1279, scenes = listOf(CreativeScene("a", "a", 0, 100)))
        assertThrows(IllegalArgumentException::class.java) { CreativeTimelineEngine.compile(odd) }
    }

    @Test fun interpolatesMotionAndClampsOpacity() {
        val scene = CreativeScene("s", "حرکت", 0, 1_000, keyframes = listOf(
            CreativeKeyframe(0, 0f, 10f, opacity = 0f),
            CreativeKeyframe(1_000, 100f, 30f, opacity = 1f)
        ), easing = MotionEasing.LINEAR)
        val middle = CreativeTimelineEngine.motionAt(scene, 500)
        assertEquals(50f, middle.x, 0.001f)
        assertEquals(20f, middle.y, 0.001f)
        assertEquals(0.5f, middle.opacity, 0.001f)
        assertEquals(1f, CreativeTimelineEngine.motionAt(scene, 2_000).opacity, 0.001f)
    }

    @Test fun rejectsUnorderedKeyframes() {
        val scene = CreativeScene("s", "x", 0, 1_000, keyframes = listOf(
            CreativeKeyframe(500, 0f, 0f), CreativeKeyframe(400, 1f, 1f)
        ))
        val project = CreativeProject("p", "x", 640, 480, 24, listOf(scene))
        assertThrows(IllegalArgumentException::class.java) { CreativeTimelineEngine.compile(project) }
    }
}

class CreativeAudioEngineTest {
    private fun pcm(value: Short, frames: Int, channels: Int = 1): ByteArray {
        val bytes = ByteArray(frames * channels * 2)
        for (i in 0 until frames * channels) {
            bytes[i * 2] = (value.toInt() and 0xff).toByte()
            bytes[i * 2 + 1] = ((value.toInt() ushr 8) and 0xff).toByte()
        }
        return bytes
    }

    @Test fun mixesAndNormalizesPcmToTargetPeak() {
        val result = CreativeAudioEngine.mix(listOf(
            CreativeAudioClip("voice", CreativeTrackKind.NARRATION, 0, pcm(8_000, 480), 48_000),
            CreativeAudioClip("music", CreativeTrackKind.MUSIC, 0, pcm(8_000, 480), 48_000)
        ), outputChannels = 1)
        assertEquals(10L, result.durationMs)
        assertTrue(result.peakAfter <= 0.9f)
        assertTrue(result.peakAfter > 0.85f)
        assertEquals(960, result.pcm16Le.size)
    }

    @Test fun narrationDucksMusic() {
        val voice = CreativeAudioClip("v", CreativeTrackKind.NARRATION, 0, pcm(12_000, 480), 48_000)
        val music = CreativeAudioClip("m", CreativeTrackKind.MUSIC, 0, pcm(12_000, 480), 48_000)
        val mixed = CreativeAudioEngine.mix(listOf(voice, music), outputChannels = 1,
            settings = CreativeMasteringSettings(targetPeakDbfs = 0f, musicDuckingDb = -18f,
                narrationThreshold = 0.01f, attackMs = 0, releaseMs = 0, limiterCeiling = 1f))
        val noDucking = CreativeAudioEngine.mix(listOf(voice, music), outputChannels = 1,
            settings = CreativeMasteringSettings(targetPeakDbfs = 0f, musicDuckingDb = 0f,
                narrationThreshold = 0.01f, attackMs = 0, releaseMs = 0, limiterCeiling = 1f))
        assertTrue(mixed.appliedGain > noDucking.appliedGain)
    }

    @Test fun rejectsMalformedPcmAndEmptyInput() {
        assertThrows(IllegalArgumentException::class.java) {
            CreativeAudioEngine.mix(emptyList())
        }
        val broken = CreativeAudioClip("x", CreativeTrackKind.MUSIC, 0, byteArrayOf(1), 48_000)
        assertThrows(IllegalArgumentException::class.java) {
            CreativeAudioEngine.mix(listOf(broken))
        }
    }

    @Test fun rejectsDuplicateClipIdsAndOverflowingStartTimes() {
        val clip = CreativeAudioClip("same", CreativeTrackKind.NARRATION, 0, pcm(1_000, 32), 48_000)
        assertThrows(IllegalArgumentException::class.java) {
            CreativeAudioEngine.mix(listOf(clip, clip.copy(kind = CreativeTrackKind.MUSIC)))
        }
        val invalidStart = clip.copy(startMs = Long.MAX_VALUE)
        assertThrows(IllegalArgumentException::class.java) {
            CreativeAudioEngine.mix(listOf(invalidStart))
        }
    }

    @Test fun fadeOutReachesSilenceAtEnd() {
        val clip = CreativeAudioClip("v", CreativeTrackKind.NARRATION, 0, pcm(20_000, 100), 48_000,
            fadeOutMs = 2)
        val result = CreativeAudioEngine.mix(listOf(clip), outputChannels = 1,
            settings = CreativeMasteringSettings(targetPeakDbfs = 0f, limiterCeiling = 1f))
        val last = result.pcm16Le.takeLast(2)
        assertEquals(0, (last[0].toInt() and 0xff) or (last[1].toInt() shl 8))
    }
}
