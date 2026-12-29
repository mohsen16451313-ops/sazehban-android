package ir.sazehban.app.creative

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class CreativeTrackKind { VIDEO, IMAGE, NARRATION, DIALOGUE, MUSIC, SFX }
enum class MotionEasing { LINEAR, EASE_IN, EASE_OUT, EASE_IN_OUT }

data class CreativeKeyframe(
    val timeMs: Long,
    val x: Float,
    val y: Float,
    val scale: Float = 1f,
    val rotationDegrees: Float = 0f,
    val opacity: Float = 1f
)

data class CreativeScene(
    val id: String,
    val title: String,
    val startMs: Long,
    val durationMs: Long,
    val assetId: String? = null,
    val keyframes: List<CreativeKeyframe> = emptyList(),
    val easing: MotionEasing = MotionEasing.EASE_IN_OUT
) {
    val endMs: Long get() = Math.addExact(startMs, durationMs)
}

data class CreativeAudioClip(
    val id: String,
    val kind: CreativeTrackKind,
    val startMs: Long,
    val pcm16Le: ByteArray,
    val sampleRate: Int,
    val channels: Int = 1,
    val gain: Float = 1f,
    val fadeInMs: Long = 0L,
    val fadeOutMs: Long = 0L
)

data class CreativeProject(
    val id: String,
    val title: String,
    val width: Int,
    val height: Int,
    val framesPerSecond: Int,
    val scenes: List<CreativeScene>,
    val audio: List<CreativeAudioClip> = emptyList()
)

data class CreativeRenderPlan(
    val projectId: String,
    val width: Int,
    val height: Int,
    val framesPerSecond: Int,
    val durationMs: Long,
    val totalFrames: Long,
    val orderedScenes: List<CreativeScene>,
    val audioSampleRate: Int,
    val audioChannels: Int
)

data class CreativeMotionState(
    val x: Float,
    val y: Float,
    val scale: Float,
    val rotationDegrees: Float,
    val opacity: Float
)

object CreativeTimelineEngine {
    fun compile(project: CreativeProject, audioSampleRate: Int = 48_000, audioChannels: Int = 2): CreativeRenderPlan {
        require(project.id.isNotBlank()) { "شناسه پروژه رسانه‌ای خالی است." }
        require(project.title.isNotBlank()) { "عنوان پروژه رسانه‌ای خالی است." }
        require(project.width in 16..7680 && project.height in 16..4320) { "ابعاد خروجی معتبر نیست." }
        require(project.width % 2 == 0 && project.height % 2 == 0) { "ابعاد H.264 باید زوج باشند." }
        require(project.framesPerSecond in 1..60) { "نرخ فریم باید بین ۱ تا ۶۰ باشد." }
        require(audioSampleRate in setOf(22_050, 24_000, 32_000, 44_100, 48_000, 96_000))
        require(audioChannels in 1..2)
        require(project.scenes.isNotEmpty()) { "پروژه دست‌کم باید یک صحنه داشته باشد." }

        val ids = mutableSetOf<String>()
        project.scenes.forEach { scene ->
            require(scene.id.isNotBlank() && ids.add(scene.id)) { "شناسه صحنه خالی یا تکراری است." }
            require(scene.title.isNotBlank()) { "عنوان صحنه خالی است." }
            require(scene.startMs >= 0L && scene.durationMs > 0L) { "زمان‌بندی صحنه معتبر نیست." }
            require(scene.endMs <= 24L * 60L * 60L * 1000L) { "مدت پروژه از ۲۴ ساعت بیشتر است." }
            var previous = -1L
            scene.keyframes.forEach { key ->
                require(key.timeMs >= 0L && key.timeMs <= scene.durationMs) { "زمان keyframe خارج از محدوده صحنه است." }
                require(key.timeMs > previous) { "زمان keyframeها باید صعودی و یکتا باشد." }
                require(key.scale in 0.01f..100f && key.opacity in 0f..1f) { "مقدار scale یا opacity معتبر نیست." }
                require(key.x.isFinite() && key.y.isFinite() && key.rotationDegrees.isFinite()) { "مختصات keyframe معتبر نیست." }
                previous = key.timeMs
            }
        }
        val audioIds = mutableSetOf<String>()
        project.audio.forEach { clip ->
            require(clip.id.isNotBlank() && audioIds.add(clip.id)) { "شناسه قطعه صوتی خالی یا تکراری است." }
            require(clip.kind in setOf(CreativeTrackKind.NARRATION, CreativeTrackKind.DIALOGUE, CreativeTrackKind.MUSIC, CreativeTrackKind.SFX))
            require(clip.startMs in 0L..(24L * 60L * 60L * 1_000L) && clip.sampleRate in 8_000..96_000 && clip.channels in 1..2)
            require(clip.pcm16Le.isNotEmpty() && clip.pcm16Le.size % (2 * clip.channels) == 0) { "داده PCM ناقص یا نامعتبر است." }
            require(clip.gain.isFinite() && clip.gain in 0f..4f)
            require(clip.fadeInMs in 0L..(24L * 60L * 60L * 1_000L) && clip.fadeOutMs in 0L..(24L * 60L * 60L * 1_000L))
            val clipFrames = clip.pcm16Le.size.toLong() / (2L * clip.channels)
            val clipDuration = Math.multiplyExact(clipFrames, 1_000L) / clip.sampleRate
            require(Math.addExact(clip.startMs, clipDuration) <= 24L * 60L * 60L * 1_000L) {
                "زمان پایان قطعه صوتی از سقف ۲۴ ساعت بیشتر است."
            }
        }
        val ordered = project.scenes.sortedWith(compareBy<CreativeScene> { it.startMs }.thenBy { it.id })
        val duration = max(ordered.maxOf { it.endMs }, project.audio.maxOfOrNull {
            it.startMs + (it.pcm16Le.size / (2L * it.channels) * 1000L / it.sampleRate)
        } ?: 0L)
        val frames = ((duration * project.framesPerSecond + 999L) / 1000L).coerceAtLeast(1L)
        return CreativeRenderPlan(project.id, project.width, project.height, project.framesPerSecond,
            duration, frames, ordered, audioSampleRate, audioChannels)
    }

    fun motionAt(scene: CreativeScene, elapsedMs: Long): CreativeMotionState {
        require(scene.durationMs > 0L)
        val keys = scene.keyframes.sortedBy { it.timeMs }
        if (keys.isEmpty()) return CreativeMotionState(0f, 0f, 1f, 0f, 1f)
        val t = elapsedMs.coerceIn(0L, scene.durationMs)
        if (t <= keys.first().timeMs) return keys.first().toState()
        if (t >= keys.last().timeMs) return keys.last().toState()
        val rightIndex = keys.indexOfFirst { it.timeMs >= t }
        val left = keys[rightIndex - 1]
        val right = keys[rightIndex]
        val raw = (t - left.timeMs).toFloat() / (right.timeMs - left.timeMs).toFloat()
        val p = ease(raw, scene.easing)
        return CreativeMotionState(
            lerp(left.x, right.x, p), lerp(left.y, right.y, p),
            lerp(left.scale, right.scale, p), lerp(left.rotationDegrees, right.rotationDegrees, p),
            lerp(left.opacity, right.opacity, p).coerceIn(0f, 1f)
        )
    }

    private fun CreativeKeyframe.toState() = CreativeMotionState(x, y, scale, rotationDegrees, opacity)
    private fun lerp(a: Float, b: Float, p: Float) = a + (b - a) * p
    private fun ease(p: Float, easing: MotionEasing): Float = when (easing) {
        MotionEasing.LINEAR -> p
        MotionEasing.EASE_IN -> p * p
        MotionEasing.EASE_OUT -> 1f - (1f - p) * (1f - p)
        MotionEasing.EASE_IN_OUT -> if (p < 0.5f) 2f * p * p else 1f - (-2f * p + 2f).pow(2) / 2f
    }
}

data class CreativeMasteringSettings(
    val targetPeakDbfs: Float = -1f,
    val musicDuckingDb: Float = -12f,
    val narrationThreshold: Float = 0.025f,
    val attackMs: Long = 40L,
    val releaseMs: Long = 250L,
    val limiterCeiling: Float = 0.98f
)

data class CreativeMasteredAudio(
    val pcm16Le: ByteArray,
    val sampleRate: Int,
    val channels: Int,
    val peakBefore: Float,
    val peakAfter: Float,
    val appliedGain: Float,
    val durationMs: Long
)

/** Deterministic PCM16 mixer. It runs locally and does not upload audio. */
object CreativeAudioEngine {
    fun mix(
        clips: List<CreativeAudioClip>,
        outputSampleRate: Int = 48_000,
        outputChannels: Int = 2,
        settings: CreativeMasteringSettings = CreativeMasteringSettings()
    ): CreativeMasteredAudio {
        require(clips.isNotEmpty()) { "هیچ قطعه صوتی برای میکس وجود ندارد." }
        require(outputSampleRate in setOf(22_050, 24_000, 32_000, 44_100, 48_000, 96_000))
        require(outputChannels in 1..2)
        require(settings.targetPeakDbfs in -12f..0f)
        require(settings.musicDuckingDb in -36f..0f)
        require(settings.narrationThreshold in 0f..1f)
        require(settings.attackMs >= 0L && settings.releaseMs >= 0L)
        require(settings.limiterCeiling in 0.1f..1f)

        require(clips.map { it.id }.toSet().size == clips.size && clips.all { it.id.isNotBlank() }) {
            "شناسه قطعه‌های صوتی باید خالی‌نباشد و تکراری نباشد."
        }
        val normalized = clips.map { clip ->
            require(clip.startMs in 0L..(4L * 60L * 60L * 1_000L) && clip.sampleRate in 8_000..96_000 && clip.channels in 1..2)
            require(clip.pcm16Le.isNotEmpty() && clip.pcm16Le.size % (2 * clip.channels) == 0)
            require(clip.gain.isFinite() && clip.gain in 0f..4f)
            require(clip.fadeInMs in 0L..(4L * 60L * 60L * 1_000L) && clip.fadeOutMs in 0L..(4L * 60L * 60L * 1_000L))
            val inputFrames = clip.pcm16Le.size.toLong() / (2L * clip.channels)
            val durationMs = Math.multiplyExact(inputFrames, 1_000L) / clip.sampleRate
            require(Math.addExact(clip.startMs, durationMs) <= 4L * 60L * 60L * 1_000L) {
                "زمان قطعه صوتی از سقف چهار ساعت بیشتر است."
            }
            decodeAndResample(clip, outputSampleRate, outputChannels)
        }
        val totalFrames = normalized.maxOf { it.startFrame + it.samples.size / outputChannels }
        require(totalFrames in 1..(outputSampleRate.toLong() * 60L * 60L * 4L)) { "مدت صوت باید کمتر از چهار ساعت باشد." }
        require(totalFrames * outputChannels <= 24_000_000L) { "برای جلوگیری از مصرف بیش از حد حافظه، این نسخه میکس یکپارچه را به ۲۴ میلیون نمونه محدود می‌کند؛ پردازش قطعه‌ای در مرحله بعد اضافه می‌شود." }
        val mix = FloatArray(Math.multiplyExact(totalFrames.toInt(), outputChannels))
        val narrationEnvelope = FloatArray(totalFrames.toInt())
        normalized.filter { it.kind == CreativeTrackKind.NARRATION || it.kind == CreativeTrackKind.DIALOGUE }.forEach { track ->
            val count = track.samples.size / outputChannels
            for (frame in 0 until count) {
                val absolute = track.startFrame + frame
                var energy = 0f
                for (ch in 0 until outputChannels) energy += abs(track.samples[frame * outputChannels + ch])
                narrationEnvelope[absolute.toInt()] = max(narrationEnvelope[absolute.toInt()], energy / outputChannels)
            }
        }

        val attackFrames = (settings.attackMs * outputSampleRate / 1000L).toInt().coerceAtLeast(1)
        val releaseFrames = (settings.releaseMs * outputSampleRate / 1000L).toInt().coerceAtLeast(1)
        val duckGain = dbToLinear(settings.musicDuckingDb)
        normalized.forEach { track ->
            val frameCount = track.samples.size / outputChannels
            var duck = 1f
            for (frame in 0 until frameCount) {
                val absolute = track.startFrame + frame
                val isMusic = track.kind == CreativeTrackKind.MUSIC
                val target = if (isMusic && narrationEnvelope[absolute.toInt()] >= settings.narrationThreshold) duckGain else 1f
                val step = if (target < duck) 1f / attackFrames else 1f / releaseFrames
                duck += (target - duck).coerceIn(-step, step)
                val fadeIn = if (track.fadeInFrames <= 0L) 1f else (frame.toFloat() / track.fadeInFrames).coerceIn(0f, 1f)
                val remaining = frameCount - 1L - frame
                val fadeOut = if (track.fadeOutFrames <= 0L) 1f else (remaining.toFloat() / track.fadeOutFrames).coerceIn(0f, 1f)
                val envelope = min(fadeIn, fadeOut) * if (isMusic) duck else 1f
                for (ch in 0 until outputChannels) {
                    val index = frame * outputChannels + ch
                    mix[absolute.toInt() * outputChannels + ch] += track.samples[index] * envelope
                }
            }
        }

        var peak = 0f
        mix.forEach { peak = max(peak, abs(it)) }
        val targetLinear = dbToLinear(settings.targetPeakDbfs).coerceAtMost(settings.limiterCeiling)
        val gain = if (peak <= 0f) 1f else min(targetLinear / peak, 16f)
        val output = ByteArray(mix.size * 2)
        var finalPeak = 0f
        mix.forEachIndexed { index, sample ->
            val mastered = (sample * gain).coerceIn(-settings.limiterCeiling, settings.limiterCeiling)
            finalPeak = max(finalPeak, abs(mastered))
            val pcm = (mastered * 32767f).roundToInt().coerceIn(-32768, 32767)
            output[index * 2] = (pcm and 0xff).toByte()
            output[index * 2 + 1] = ((pcm ushr 8) and 0xff).toByte()
        }
        return CreativeMasteredAudio(output, outputSampleRate, outputChannels, peak, finalPeak, gain,
            totalFrames * 1000L / outputSampleRate)
    }

    private data class PreparedTrack(
        val kind: CreativeTrackKind,
        val samples: FloatArray,
        val startFrame: Long,
        val fadeInFrames: Long,
        val fadeOutFrames: Long
    )

    private fun decodeAndResample(clip: CreativeAudioClip, outputRate: Int, outputChannels: Int): PreparedTrack {
        val inputFrames = clip.pcm16Le.size / (2 * clip.channels)
        val source = FloatArray(inputFrames * clip.channels)
        for (i in source.indices) {
            val lo = clip.pcm16Le[i * 2].toInt() and 0xff
            val hi = clip.pcm16Le[i * 2 + 1].toInt()
            source[i] = ((hi shl 8) or lo).toShort() / 32768f * clip.gain
        }
        val outputFramesLong = (inputFrames.toLong() * outputRate / clip.sampleRate).coerceAtLeast(1L)
        require(outputFramesLong <= Int.MAX_VALUE.toLong() / outputChannels) {
            "اندازه صوت پس از تغییر نرخ نمونه‌برداری بیش از حد مجاز است."
        }
        val outputFrames = outputFramesLong.toInt()
        val resampled = FloatArray(Math.multiplyExact(outputFrames, outputChannels))
        for (frame in 0 until outputFrames) {
            val sourcePosition = frame.toDouble() * clip.sampleRate / outputRate
            val left = sourcePosition.toInt().coerceIn(0, inputFrames - 1)
            val right = min(left + 1, inputFrames - 1)
            val fraction = (sourcePosition - left).toFloat()
            for (ch in 0 until outputChannels) {
                fun sourceSample(sourceFrame: Int): Float = when {
                    clip.channels == 1 -> source[sourceFrame]
                    outputChannels == 1 -> {
                        val leftChannel = source[sourceFrame * clip.channels]
                        val rightChannel = source[sourceFrame * clip.channels + 1]
                        (leftChannel + rightChannel) * 0.5f
                    }
                    else -> source[sourceFrame * clip.channels + ch]
                }
                val a = sourceSample(left)
                val b = sourceSample(right)
                resampled[frame * outputChannels + ch] = a + (b - a) * fraction
            }
        }
        return PreparedTrack(clip.kind, resampled,
            Math.multiplyExact(clip.startMs, outputRate.toLong()) / 1000L,
            Math.multiplyExact(clip.fadeInMs, outputRate.toLong()) / 1000L,
            Math.multiplyExact(clip.fadeOutMs, outputRate.toLong()) / 1000L)
    }

    private fun dbToLinear(db: Float): Float = 10f.pow(db / 20f)
}
