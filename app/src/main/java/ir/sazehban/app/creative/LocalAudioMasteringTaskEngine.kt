package ir.sazehban.app.creative

import android.content.Context
import android.net.Uri
import ir.sazehban.app.ai.runtime.SazehbanPcmWav
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Locale

/** Offline PCM16 WAV mastering task engine; no audio is uploaded or streamed remotely. */
class LocalAudioMasteringTaskEngine(context: Context) : CreativeTaskEngine {
    private val app = context.applicationContext
    override val engineId: String = ENGINE_ID

    override fun execute(input: CreativeTaskInput): CreativeTaskOutput {
        val uris = input.task.parameters["clipUris"]
            ?.split("\n")?.filter(String::isNotBlank) ?: emptyList()
        require(uris.size in 1..8) { "تعداد قطعه‌های صوتی باید بین ۱ تا ۸ باشد." }
        val kinds = input.task.parameters["clipKinds"]
            ?.split("\n")?.filter(String::isNotBlank)
            ?: List(uris.size) { CreativeTrackKind.MUSIC.name }
        require(kinds.size == uris.size) { "نوع قطعه‌های صوتی با تعداد فایل‌ها مطابقت ندارد." }
        val starts = input.task.parameters["clipStartMs"]
            ?.split("\n")?.mapNotNull(String::toLongOrNull)
            ?: List(uris.size) { 0L }
        require(starts.size == uris.size && starts.all { it in 0L..14_400_000L }) {
            "زمان شروع قطعه‌های صوتی معتبر نیست."
        }
        val sampleRate = input.task.parameters["sampleRate"]?.toIntOrNull() ?: 48_000
        val channels = input.task.parameters["channels"]?.toIntOrNull() ?: 2
        val targetPeak = input.task.parameters["targetPeakDbfs"]?.toFloatOrNull() ?: -1f
        val ducking = input.task.parameters["musicDuckingDb"]?.toFloatOrNull() ?: -12f
        var totalInputBytes = 0
        val clips = uris.indices.map { index ->
            val kind = runCatching { CreativeTrackKind.valueOf(kinds[index]) }
                .getOrElse { throw IllegalArgumentException("نوع قطعه صوتی شماره ${index + 1} ناشناخته است.") }
            require(kind in setOf(CreativeTrackKind.NARRATION, CreativeTrackKind.DIALOGUE, CreativeTrackKind.MUSIC, CreativeTrackKind.SFX)) {
                "نوع ترک ویدئو یا تصویر را نمی‌توان به میکسر صوت داد."
            }
            val uri = Uri.parse(uris[index])
            val bytes = app.contentResolver.openInputStream(uri)?.use { stream ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(32 * 1024)
                var total = 0
                while (true) {
                    val count = stream.read(buffer)
                    if (count < 0) break
                    total += count
                    totalInputBytes += count
                    require(total <= MAX_INPUT_BYTES && totalInputBytes <= MAX_TOTAL_INPUT_BYTES) {
                        "حجم هر فایل یا مجموع ورودی‌های WAV از سقف ایمن ۲۴ مگابایت بیشتر است."
                    }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            } ?: error("خواندن قطعه صوتی شماره ${index + 1} ناموفق بود.")
            val decoded = SazehbanPcmWav.read(bytes, maxDurationSeconds = 600)
            val pcm = ByteArray(decoded.samples.size * 2)
            decoded.samples.forEachIndexed { sampleIndex, value ->
                val sample = (value.coerceIn(-1f, 1f) * 32767f).toInt().coerceIn(-32768, 32767)
                pcm[sampleIndex * 2] = (sample and 0xff).toByte()
                pcm[sampleIndex * 2 + 1] = ((sample ushr 8) and 0xff).toByte()
            }
            CreativeAudioClip(
                id = "clip-$index",
                kind = kind,
                startMs = starts[index],
                pcm16Le = pcm,
                sampleRate = decoded.sampleRate,
                channels = decoded.channels
            )
        }
        val mastered = CreativeAudioEngine.mix(
            clips = clips,
            outputSampleRate = sampleRate,
            outputChannels = channels,
            settings = CreativeMasteringSettings(
                targetPeakDbfs = targetPeak,
                musicDuckingDb = ducking
            )
        )
        val wav = writeWav(mastered.pcm16Le, mastered.sampleRate, mastered.channels)
        val directory = File(app.filesDir, "audio_mastered")
        require(directory.mkdirs() || directory.isDirectory)
        val requestId = input.task.idempotencyKey.replace(Regex("[^A-Za-z0-9._-]"), "_").take(64)
        val target = File(directory, "mastered_$requestId.wav")
        val temporary = File(directory, target.name + ".part")
        try {
            FileOutputStream(temporary).use { output ->
                output.write(wav)
                output.fd.sync()
            }
            check(temporary.length() == wav.size.toLong() && temporary.renameTo(target)) {
                "ذخیره اتمی صدای میکس‌شده ناموفق بود."
            }
        } finally {
            if (temporary.exists()) temporary.delete()
        }
        val digest = MessageDigest.getInstance("SHA-256")
        target.inputStream().buffered().use { stream ->
            val buffer = ByteArray(8_192)
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        val checksum = digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 0xff) }
        return CreativeTaskOutput(
            outputReference = Uri.fromFile(target).toString(),
            qualityScore = 90,
            metadata = mapOf(
                "engine" to engineId,
                "format" to "audio/wav",
                "sampleRate" to mastered.sampleRate.toString(),
                "channels" to mastered.channels.toString(),
                "durationMs" to mastered.durationMs.toString(),
                "peakBefore" to mastered.peakBefore.toString(),
                "peakAfter" to mastered.peakAfter.toString(),
                "appliedGain" to mastered.appliedGain.toString(),
                "bytes" to target.length().toString(),
                "sha256" to checksum,
                "offline" to "true"
            )
        ).also(CreativeTaskOutput::validate)
    }

    private fun writeWav(pcm: ByteArray, sampleRate: Int, channels: Int): ByteArray {
        require(pcm.isNotEmpty() && pcm.size <= MAX_OUTPUT_BYTES && pcm.size % (2 * channels) == 0)
        val byteRate = Math.multiplyExact(sampleRate, channels * 2)
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(36 + pcm.size)
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16)
        header.putShort(1)
        header.putShort(channels.toShort())
        header.putInt(sampleRate)
        header.putInt(byteRate)
        header.putShort((channels * 2).toShort())
        header.putShort(16)
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(pcm.size)
        return header.array() + pcm
    }

    companion object {
        const val ENGINE_ID = "audio.master.local"
        private const val MAX_INPUT_BYTES = 24 * 1024 * 1024
        private const val MAX_TOTAL_INPUT_BYTES = 24 * 1024 * 1024
        private const val MAX_OUTPUT_BYTES = 48 * 1024 * 1024
    }
}
