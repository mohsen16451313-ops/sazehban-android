package ir.sazehban.app.creative

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONArray
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Durable WorkManager entry point for the local Media3 engine.
 * The orchestrator owns execution policy and Room checkpoint persistence.
 */
class Media3ExportWorker(appContext: Context, params: WorkerParameters) : Worker(appContext, params) {
    private val cancellation = AtomicBoolean(false)

    override fun onStopped() {
        cancellation.set(true)
        super.onStopped()
    }

    override fun doWork(): Result {
        val projectId = inputData.getString(KEY_PROJECT_ID) ?: return Result.failure()
        val organizationId = inputData.getString(KEY_ORGANIZATION_ID) ?: return Result.failure()
        val requestId = inputData.getString(KEY_REQUEST_ID) ?: return Result.failure()
        val imagesJson = inputData.getString(KEY_IMAGE_URIS) ?: return Result.failure()
        val seconds = inputData.getInt(KEY_SECONDS_PER_IMAGE, 5)
        val audio = inputData.getString(KEY_AUDIO_URI).orEmpty()
        val loop = inputData.getBoolean(KEY_LOOP_AUDIO, false)
        val images = runCatching {
            val array = JSONArray(imagesJson)
            require(array.length() in 1..40)
            List(array.length()) { index -> array.getString(index).also { require(it.length in 1..2048) } }
        }.getOrElse { return Result.failure() }
        if (seconds !in 2..15 || images.size * seconds > 240 ||
            !requestId.matches(Regex("[a-f0-9]{32}"))) return Result.failure()

        val engine = Media3ExportEngine(applicationContext, cancellation) { value ->
            setProgressAsync(androidx.work.Data.Builder().putInt(KEY_PROGRESS, value).build())
        }
        val registry = CreativeEngineRegistry().apply {
            register(engine, CreativeEngineDescriptor(
                engineId = Media3ExportEngine.ENGINE_ID,
                engineVersion = "1.0.0",
                capabilities = setOf("media.video.export"),
                priority = 10
            ))
        }
        val orchestrator = CreativeOrchestratorFactory.create(
            context = applicationContext,
            organizationId = organizationId,
            budget = CreativeResourceBudget(1, 1, 768, 0, 0),
            engineRegistry = registry
        )
        return try {
            val params = linkedMapOf(
                PARAM_IMAGES to images.joinToString("\n"),
                PARAM_SECONDS to seconds.toString(),
                PARAM_LOOP_AUDIO to loop.toString(),
                PARAM_OUTPUT_NAME to "$requestId.mp4"
            )
            if (audio.isNotBlank()) params[PARAM_AUDIO] = audio
            val task = CreativeTaskSpec(
                taskId = "media3-export",
                engineId = Media3ExportEngine.ENGINE_ID,
                demand = CreativeResourceDemand(cpuUnits = 1, ramMb = 512),
                maxAttempts = 2,
                idempotencyKey = requestId,
                parameters = params
            )
            val result = orchestrator.execute(projectId, listOf(task), cancellation)
            if (result.cancelled || cancellation.get() || isStopped) Result.failure()
            else if (result.successful) {
                val output = result.outputs[task.taskId] ?: return Result.failure()
                Result.success(androidx.work.Data.Builder()
                    .putString(KEY_OUTPUT_REFERENCE, output.outputReference)
                    .putLong(KEY_OUTPUT_BYTES, output.metadata["bytes"]?.toLongOrNull() ?: 0L)
                    .putString(KEY_SHA256, output.metadata["sha256"])
                    .build())
            } else Result.failure(androidx.work.Data.Builder()
                .putString(KEY_FAILURE_REASON, result.failures.joinToString("; ") { "${it.taskId}: ${it.reason}" }.take(1_000))
                .build())
        } catch (error: InterruptedException) {
            cancellation.set(true)
            Result.failure(androidx.work.Data.Builder()
                .putString(KEY_FAILURE_REASON, error.message ?: "تدوین لغو شد.")
                .build())
        } catch (error: Exception) {
            Result.failure(androidx.work.Data.Builder()
                .putString(KEY_FAILURE_REASON, "${error.javaClass.simpleName}: ${error.message}".take(1_000))
                .build())
        } finally {
            orchestrator.close()
        }
    }

    companion object {
        const val KEY_PROJECT_ID = "project_id"
        const val KEY_ORGANIZATION_ID = "organization_id"
        const val KEY_REQUEST_ID = "request_id"
        const val KEY_IMAGE_URIS = "image_uris"
        const val KEY_SECONDS_PER_IMAGE = "seconds_per_image"
        const val KEY_AUDIO_URI = "audio_uri"
        const val KEY_LOOP_AUDIO = "loop_audio"
        const val KEY_OUTPUT_REFERENCE = "output_reference"
        const val KEY_OUTPUT_BYTES = "output_bytes"
        const val KEY_SHA256 = "sha256"
        const val KEY_PROGRESS = "progress"
        const val KEY_FAILURE_REASON = "failure_reason"
        const val PARAM_IMAGES = "image_uris"
        const val PARAM_SECONDS = "seconds_per_image"
        const val PARAM_AUDIO = "audio_uri"
        const val PARAM_LOOP_AUDIO = "loop_audio"
        const val PARAM_OUTPUT_NAME = "output_name"
    }
}

@OptIn(UnstableApi::class)
private class Media3ExportEngine(
    private val context: Context,
    private val cancellation: AtomicBoolean,
    private val onProgress: (Int) -> Unit
) : CreativeTaskEngine {
    override val engineId = ENGINE_ID

    override fun execute(input: CreativeTaskInput): CreativeTaskOutput {
        val params = input.task.parameters
        val images = params[Media3ExportWorker.PARAM_IMAGES]
            ?.split("\n")?.filter(String::isNotBlank) ?: emptyList()
        require(images.isNotEmpty() && images.size <= 40)
        val seconds = params[Media3ExportWorker.PARAM_SECONDS]?.toIntOrNull() ?: 5
        require(seconds in 2..15)
        val audio = params[Media3ExportWorker.PARAM_AUDIO]?.takeIf(String::isNotBlank)
        val loopAudio = params[Media3ExportWorker.PARAM_LOOP_AUDIO].toBoolean()
        val outputName = params[Media3ExportWorker.PARAM_OUTPUT_NAME]
            ?: throw IllegalArgumentException("نام فایل خروجی مشخص نیست.")
        require(outputName.matches(Regex("[a-f0-9]{32}\\.mp4")))

        val outputDir = File(context.filesDir, "media_exports").apply { mkdirs() }
        val target = File(outputDir, outputName)
        // Never destroy a previously completed artifact when WorkManager retries.
        check(!target.exists()) { "خروجی معتبر با همین شناسه درخواست از قبل وجود دارد؛ فایل قبلی حفظ شد." }
        val working = File(outputDir, "${outputName.removeSuffix(".mp4")}.pending.mp4")
        // A pending file is never exposed as a completed result and can be safely
        // discarded when a previous process died before the atomic publish step.
        if (working.exists()) check(working.delete()) { "پاک‌سازی فایل موقت قبلی ممکن نشد." }
        val videoItems = images.map { raw ->
            val item = MediaItem.Builder().setUri(Uri.parse(raw))
                .setImageDurationMs(seconds * 1000L).build()
            EditedMediaItem.Builder(item).setFrameRate(30).build()
        }
        val sequences = mutableListOf(EditedMediaItemSequence.withVideoFrom(videoItems))
        audio?.let { raw ->
            val audioItem = EditedMediaItem.Builder(MediaItem.fromUri(Uri.parse(raw)))
                .setRemoveVideo(true).build()
            sequences += EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
                .addItem(audioItem).setIsLooping(loopAudio).build()
        }

        val mainHandler = Handler(Looper.getMainLooper())
        val latch = CountDownLatch(1)
        val failure = AtomicReference<ExportException?>(null)
        val transformer = onMainThread(mainHandler) {
            Transformer.Builder(context)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    latch.countDown()
                }
                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    failure.set(exportException)
                    latch.countDown()
                }
            }).build()
        }
        try {
            onMainThread(mainHandler) {
                transformer.start(Composition.Builder(sequences).build(), working.absolutePath)
            }
            val progressHolder = ProgressHolder()
            var lastProgress = 0
            while (!latch.await(500, TimeUnit.MILLISECONDS)) {
                if (cancellation.get() || Thread.currentThread().isInterrupted) {
                    onMainThread(mainHandler) { transformer.cancel() }
                    throw InterruptedException("تدوین لغو شد.")
                }
                val progressState = onMainThread(mainHandler) { transformer.getProgress(progressHolder) }
                if (progressState == Transformer.PROGRESS_STATE_AVAILABLE) {
                    lastProgress = progressHolder.progress.coerceIn(lastProgress, 99)
                    onProgress(lastProgress)
                }
            }
            failure.get()?.let { throw IllegalStateException("Media3 export: ${it.message}", it) }
            check(working.exists() && working.length() > 4096L) { "فایل MP4 موقت خروجی معتبر نیست." }
            val extractor = MediaExtractor()
            val videoFormat: MediaFormat
            var hasAudioTrack = false
            try {
                extractor.setDataSource(working.absolutePath)
                var detectedVideo: MediaFormat? = null
                for (index in 0 until extractor.trackCount) {
                    val format = extractor.getTrackFormat(index)
                    val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                    if (mime.startsWith("video/") && detectedVideo == null) detectedVideo = format
                    if (mime.startsWith("audio/")) hasAudioTrack = true
                }
                videoFormat = requireNotNull(detectedVideo) { "ترک ویدئویی در MP4 پیدا نشد." }
                val videoMime = videoFormat.getString(MediaFormat.KEY_MIME).orEmpty()
                require(videoMime == MimeTypes.VIDEO_H264) { "کدک ویدئو با H.264 مورد انتظار سازگار نیست: $videoMime" }
                val width = videoFormat.getInteger(MediaFormat.KEY_WIDTH)
                val height = videoFormat.getInteger(MediaFormat.KEY_HEIGHT)
                require(width > 0 && height > 0) { "ابعاد ویدئو معتبر نیست." }
                val durationUs = runCatching { videoFormat.getLong(MediaFormat.KEY_DURATION) }.getOrNull()
                    ?: error("مدت ترک ویدئو در MP4 موجود نیست.")
                val durationMs = durationUs / 1_000L
                val expectedDurationMs = images.size.toLong() * seconds.toLong() * 1_000L
                require(durationMs in (expectedDurationMs - 1_500L).coerceAtLeast(1L)..(expectedDurationMs + 5_000L)) {
                    "مدت واقعی ویدئو با زمان‌بندی تصاویر هم‌خوانی ندارد: ${durationMs}ms"
                }
                if (audio != null) require(hasAudioTrack) { "فایل صوتی انتخاب شده اما ترک صوتی در MP4 وجود ندارد." }
            } finally {
                extractor.release()
            }
            val videoMime = videoFormat.getString(MediaFormat.KEY_MIME).orEmpty()
            val width = videoFormat.getInteger(MediaFormat.KEY_WIDTH)
            val height = videoFormat.getInteger(MediaFormat.KEY_HEIGHT)
            val durationMs = videoFormat.getLong(MediaFormat.KEY_DURATION) / 1_000L
            val digest = MessageDigest.getInstance("SHA-256")
            working.inputStream().use { stream ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    if (cancellation.get() || Thread.currentThread().isInterrupted) {
                        throw InterruptedException("بررسی خروجی لغو شد.")
                    }
                    val read = stream.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            val checksum = digest.digest().joinToString("") { "%02x".format(it) }
            // Publish only after media QC and checksum complete.
            // Both files share app-private storage, so renameTo publishes atomically.
            check(working.renameTo(target)) { "انتشار اتمی فایل MP4 نهایی ناموفق بود." }
            onProgress(100)
            return CreativeTaskOutput(
                outputReference = Uri.fromFile(target).toString(),
                qualityScore = 100,
                metadata = mapOf(
                    "bytes" to target.length().toString(),
                    "sha256" to checksum,
                    "format" to "video/mp4",
                    "videoMime" to videoMime,
                    "width" to width.toString(),
                    "height" to height.toString(),
                    "durationMs" to durationMs.toString(),
                    "hasAudio" to hasAudioTrack.toString(),
                    "technicalQc" to "passed"
                )
            )
        } catch (error: Exception) {
            working.delete()
            throw error
        }
    }

    private fun <T> onMainThread(handler: Handler, action: () -> T): T {
        if (Looper.myLooper() == Looper.getMainLooper()) return action()
        val task = FutureTask<T> { action() }
        check(handler.post(task)) { "امکان ارسال عملیات Media3 به نخ اصلی وجود ندارد." }
        return task.get(15, TimeUnit.SECONDS)
    }

    companion object { const val ENGINE_ID = "media3.local.export" }
}
