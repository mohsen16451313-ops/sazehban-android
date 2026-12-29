package ir.sazehban.app.ai.runtime

import android.content.Context
import android.net.Uri
import ir.sazehban.app.creative.CreativeTaskEngine
import ir.sazehban.app.creative.CreativeTaskInput
import ir.sazehban.app.creative.CreativeTaskOutput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

/**
 * Synchronous orchestrator adapters for the existing suspend-based on-device
 * runtimes. CreativeOrchestrator invokes engines on its bounded worker pool,
 * never on the Android main thread.
 */
class LocalSpeechSynthesisTaskEngine(context: Context) : CreativeTaskEngine {
    private val app = context.applicationContext
    private val installer = SazehbanSpeechModelInstaller(app)
    private val runtime = SazehbanLocalSpeechRuntime()

    override val engineId: String = ENGINE_ID

    override fun execute(input: CreativeTaskInput): CreativeTaskOutput {
        val parameters = input.task.parameters
        val text = parameters["text"] ?: error("متن گویندگی در پارامتر text مشخص نشده است.")
        require(text.isNotBlank() && text.length <= 8_000) { "متن گویندگی خالی یا بیش از حد طولانی است." }
        val voiceId = parameters["voiceId"] ?: PersianSpeechVoices.DEFAULT_ID
        require(PersianSpeechVoices.all.any { it.id == voiceId }) { "شناسه صدای فارسی ناشناخته است." }
        val speed = parameters["speed"]?.toFloatOrNull() ?: 1.0f
        require(speed.isFinite() && speed in 0.80f..1.20f) { "سرعت گفتار خارج از محدوده مجاز است." }
        val model = installer.installedModel(voiceId)
            ?: error("مدل صدای انتخاب‌شده نصب نیست؛ ابتدا مدل فارسی را وارد کنید.")
        val directory = File(app.filesDir, "creative_speech").apply {
            require(mkdirs() || isDirectory) { "ساخت پوشه خروجی گفتار ناموفق بود." }
        }
        val safeId = input.task.idempotencyKey.replace(Regex("[^A-Za-z0-9._-]"), "_").take(64)
        val output = File(directory, "speech_$safeId.wav")
        val temporary = File(directory, "speech_$safeId.${UUID.randomUUID()}.part.wav")
        val backup = File(directory, "speech_$safeId.previous.wav")
        try {
            runBlocking(Dispatchers.IO) {
                runtime.synthesizeToWav(model, text, temporary, speed = speed, threads = 2)
            }
            require(temporary.isFile && temporary.length() > 1_024L) { "فایل WAV گفتار معتبر نیست." }
            var previousMoved = false
            var newOutputInstalled = false
            try {
                if (output.exists()) {
                    require(!backup.exists() || backup.delete()) { "پاک‌سازی نسخه موقت قبلی گفتار ناموفق بود." }
                    require(output.renameTo(backup)) { "نگهداری خروجی قبلی گفتار ناموفق بود." }
                    previousMoved = true
                }
                require(temporary.renameTo(output)) { "ثبت اتمیک خروجی گفتار ناموفق بود." }
                newOutputInstalled = true
                runCatching { backup.delete() }
            } catch (error: Exception) {
                if (newOutputInstalled && output.exists()) runCatching { output.delete() }
                if (previousMoved && backup.exists() && !backup.renameTo(output)) {
                    error.addSuppressed(IllegalStateException("بازیابی خروجی قبلی گفتار ناموفق بود."))
                }
                throw error
            }
        } finally {
            if (temporary.exists()) temporary.delete()
        }
        val digest = sha256(output)
        return CreativeTaskOutput(
            outputReference = Uri.fromFile(output).toString(),
            qualityScore = 85,
            metadata = mapOf(
                "engine" to engineId,
                "format" to "audio/wav",
                "voiceId" to voiceId,
                "bytes" to output.length().toString(),
                "sha256" to digest,
                "offline" to "true"
            )
        ).also(CreativeTaskOutput::validate)
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 0xff) }
    }

    companion object {
        const val ENGINE_ID = "speech.tts.persian.local"
    }
}

class LocalDiffusionImageTaskEngine(context: Context) : CreativeTaskEngine {
    private val app = context.applicationContext
    private val installer = SazehbanLocalDiffusionModelInstaller(app)

    override val engineId: String = ENGINE_ID

    override fun execute(input: CreativeTaskInput): CreativeTaskOutput {
        val parameters = input.task.parameters
        val prompt = parameters["prompt"] ?: error("شرح تصویر در پارامتر prompt مشخص نشده است.")
        require(prompt.isNotBlank() && prompt.length <= 8_000) { "شرح تصویر خالی یا بیش از حد طولانی است." }
        val negativePrompt = parameters["negativePrompt"]
            ?: "blurry, low quality, distorted geometry, watermark, text artifacts"
        require(negativePrompt.length <= 8_000) { "شرح منفی تصویر بیش از حد طولانی است." }
        val width = parameters["width"]?.toIntOrNull() ?: 512
        val height = parameters["height"]?.toIntOrNull() ?: 512
        val steps = parameters["steps"]?.toIntOrNull() ?: 20
        val cfgScale = parameters["cfgScale"]?.toFloatOrNull() ?: 7.0f
        val seed = parameters["seed"]?.toLongOrNull() ?: -1L
        require(width in 256..768 && height in 256..768 && width % 64 == 0 && height % 64 == 0) {
            "ابعاد تصویر باید مضرب ۶۴ و بین ۲۵۶ تا ۷۶۸ پیکسل باشد."
        }
        require(steps in 4..40 && cfgScale.isFinite() && cfgScale in 0.5f..15.0f) {
            "تنظیمات تولید تصویر خارج از محدوده مجاز است."
        }
        val model = installer.installedModel()
            ?: error("مدل مولد تصویر محلی نصب نشده است؛ ابتدا فایل مدل سازگار را وارد کنید.")
        val result = SazehbanLocalDiffusionRuntime(app).use { runtime ->
            runBlocking(Dispatchers.IO) {
                runtime.generate(
                    model = model,
                    prompt = prompt,
                    negativePrompt = negativePrompt,
                    width = width,
                    height = height,
                    steps = steps,
                    cfgScale = cfgScale,
                    seed = seed,
                    threads = input.task.demand.cpuUnits.coerceIn(1, 6)
                )
            }
        }
        return CreativeTaskOutput(
            outputReference = Uri.fromFile(result.file).toString(),
            qualityScore = 85,
            metadata = mapOf(
                "engine" to engineId,
                "format" to "image/png",
                "width" to result.width.toString(),
                "height" to result.height.toString(),
                "seed" to result.seed.toString(),
                "elapsedMs" to result.elapsedMs.toString(),
                "bytes" to result.file.length().toString(),
                "sha256" to result.sha256,
                "offline" to "true"
            )
        ).also(CreativeTaskOutput::validate)
    }

    companion object {
        const val ENGINE_ID = "image.diffusion.local"
    }
}
