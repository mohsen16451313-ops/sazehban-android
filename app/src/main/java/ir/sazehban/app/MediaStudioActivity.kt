package ir.sazehban.app

import android.content.Intent
import android.os.Bundle
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.Image
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.lifecycle.Observer
import ir.sazehban.app.creative.Media3ExportWorker
import ir.sazehban.app.creative.AndroidGeometryPngRenderer
import ir.sazehban.app.creative.LocalGifTaskEngine
import ir.sazehban.app.creative.LocalAudioMasteringTaskEngine
import ir.sazehban.app.creative.CreativeOrchestratorFactory
import ir.sazehban.app.creative.CreativeEngineRegistry
import ir.sazehban.app.creative.CreativeResourceBudget
import ir.sazehban.app.creative.CreativeTaskSpec
import ir.sazehban.app.creative.CreativeMotionPreset
import ir.sazehban.app.data.CreativeMediaExportEntity
import ir.sazehban.app.data.CreativeMediaExportHistoryRepository
import ir.sazehban.app.data.SazehbanDatabase
import ir.sazehban.app.ai.runtime.BackendApiClient
import ir.sazehban.app.ai.runtime.BackendSecureStore
import ir.sazehban.app.ai.runtime.SazehbanSpeechModelInstaller
import ir.sazehban.app.ai.runtime.SazehbanWhisperModelInstaller
import ir.sazehban.app.ai.runtime.LocalWhisperAsrTaskEngine
import ir.sazehban.app.ai.runtime.PersianSpeechVoices
import ir.sazehban.app.ai.runtime.PersianSpeechVoiceSelector
import ir.sazehban.app.ai.runtime.SazehbanLocalDiffusionModelInstaller
import org.json.JSONArray
import java.util.UUID
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.security.MessageDigest

class MediaStudioActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val projectIdentity = ProjectIdentity.fromIntent(intent)
        val initialImagePrompt = intent.getStringExtra("initial_image_prompt").orEmpty()
        val initialMediaMode = intent.getStringExtra("initial_media_mode").orEmpty()
        setContent { SazehbanTheme { MediaStudioScreen(projectIdentity, initialImagePrompt, initialMediaMode) } }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun MediaStudioScreen(
    projectIdentity: ProjectIdentity,
    initialImagePrompt: String = "",
    initialMediaMode: String = ""
) {
    val projectName = projectIdentity.projectName
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val historyRepository = remember(context) {
        CreativeMediaExportHistoryRepository(SazehbanDatabase.get(context))
    }
    val historyFlow = remember(historyRepository, projectIdentity.organizationId, projectIdentity.projectId) {
        historyRepository.observeRecent(projectIdentity.organizationId, projectIdentity.projectId, 20)
    }
    val exportHistory by historyFlow.collectAsState(initial = emptyList())
    var images by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var imagePrompt by remember { mutableStateOf(initialImagePrompt) }
    val diffusionInstaller = remember(context) { SazehbanLocalDiffusionModelInstaller(context.applicationContext) }
    var installedDiffusionModel by remember { mutableStateOf(diffusionInstaller.installedModel()) }
    var diffusionModelStatus by remember { mutableStateOf(diffusionInstaller.statusText()) }
    var generatingImage by remember { mutableStateOf(false) }
    var generatedImageFile by remember { mutableStateOf<File?>(null) }
    var generatedImageBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var audioUri by remember { mutableStateOf<Uri?>(null) }
    var musicUri by remember { mutableStateOf<Uri?>(null) }
    var audioMixBusy by remember { mutableStateOf(false) }
    var audioMixStatus by remember { mutableStateOf("برای میکس، یک فایل گویندگی و یک فایل موسیقی انتخاب کنید.") }
    var narration by remember { mutableStateOf("") }
    var secondsPerImage by remember { mutableIntStateOf(5) }
    var motionPreset by remember { mutableStateOf(CreativeMotionPreset.KEN_BURNS) }
    var motionMenuExpanded by remember { mutableStateOf(false) }
    var loopAudio by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf(
        when {
            initialImagePrompt.isNotBlank() -> "درخواست تصویر از دستیار دریافت شد؛ مدل محلی و سازگاری دستگاه را بررسی کنید و سپس رندر واقعی را اجرا کنید."
            initialMediaMode == "GIF" -> "برای GIF، بین ۲ تا ۲۴ فریم تصویری انتخاب کنید؛ تولید مستقیم GIF از متن هنوز فعال نیست."
            else -> "استودیو آماده است. تصاویر و در صورت نیاز فایل صوتی را انتخاب کنید."
        }
    ) }
    var exporting by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var outputFile by remember { mutableStateOf<File?>(null) }
    val geometryRenderer = remember(context) { AndroidGeometryPngRenderer(context.applicationContext) }
    var geometryWidth by remember { mutableStateOf("4.0") }
    var geometryDepth by remember { mutableStateOf("5.0") }
    var geometryHeight by remember { mutableStateOf("2.7") }
    var geometryBusy by remember { mutableStateOf(false) }
    var geometryStatus by remember { mutableStateOf("مدل هندسی پارامتریک آماده است؛ ابعاد بر حسب متر هستند.") }
    var geometryBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var geometryFile by remember { mutableStateOf<File?>(null) }
    var gifBusy by remember { mutableStateOf(false) }
    var gifStatus by remember { mutableStateOf("موتور GIF محلی آماده است؛ حداقل دو تصویر لازم است.") }
    var gifFile by remember { mutableStateOf<File?>(null) }
    DisposableEffect(generatedImageBitmap) {
        onDispose { generatedImageBitmap?.recycle() }
    }
    DisposableEffect(geometryBitmap) {
        onDispose { geometryBitmap?.recycle() }
    }
    val speechInstaller = remember(context) { SazehbanSpeechModelInstaller(context.applicationContext) }
    var selectedSpeechVoiceId by remember { mutableStateOf(PersianSpeechVoices.DEFAULT_ID) }
    var installedSpeechVoiceIds by remember { mutableStateOf(speechInstaller.installedVoiceIds()) }
    var speechModelReady by remember { mutableStateOf(speechInstaller.hasInstalledModel(selectedSpeechVoiceId)) }
    var speechModelStatus by remember { mutableStateOf(speechInstaller.statusText(selectedSpeechVoiceId)) }
    val asrInstaller = remember(context) { SazehbanWhisperModelInstaller(context.applicationContext) }
    var asrModelReady by remember { mutableStateOf(asrInstaller.hasInstalledModel()) }
    var asrStatus by remember { mutableStateOf("برای تشخیص گفتار آفلاین، مدل چندزبانه Whisper را وارد کنید.") }
    var asrAudioUri by remember { mutableStateOf<Uri?>(null) }
    var asrBusy by remember { mutableStateOf(false) }
    var transcript by remember { mutableStateOf("") }
    var exportWorkId by remember { mutableStateOf<UUID?>(null) }
    var pendingDelete by remember { mutableStateOf<CreativeMediaExportEntity?>(null) }

    DisposableEffect(exportWorkId) {
        val id = exportWorkId
        if (id == null) {
            onDispose { }
        } else {
            val liveData = WorkManager.getInstance(context).getWorkInfoByIdLiveData(id)
            val observer = Observer<WorkInfo?> { info ->
                if (info != null) when (info.state) {
                    WorkInfo.State.SUCCEEDED -> {
                        val reference = info.outputData.getString(Media3ExportWorker.KEY_OUTPUT_REFERENCE)
                        val file = reference?.let { File(Uri.parse(it).path ?: "") }
                        outputFile = file?.takeIf { it.exists() && it.length() > 4096L }
                        exporting = false
                        progress = 100
                        status = if (outputFile != null) {
                            "خروجی MP4 با هماهنگ‌کننده سازه‌بان ساخته و checkpoint شد؛ حجم: ${outputFile!!.length() / 1024L} کیلوبایت."
                        } else "وظیفه پایان یافت اما فایل خروجی معتبر پیدا نشد."
                    }
                    WorkInfo.State.FAILED -> {
                        exporting = false
                        val reason = info.outputData.getString(Media3ExportWorker.KEY_FAILURE_REASON)
                        status = if (reason.isNullOrBlank()) {
                            "ساخت ویدئو ناموفق بود؛ علت در گزارش Worker موجود نیست."
                        } else {
                            "ساخت ویدئو ناموفق بود: $reason"
                        }
                    }
                    WorkInfo.State.CANCELLED -> {
                        exporting = false
                        status = "ساخت ویدئو لغو شد."
                    }
                    WorkInfo.State.RUNNING -> {
                        exporting = true
                        progress = info.progress.getInt(Media3ExportWorker.KEY_PROGRESS, progress).coerceIn(0, 99)
                        status = "موتور Media3 در حال تدوین روی گوشی است…"
                    }
                    WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> {
                        exporting = true
                        status = "درخواست در صف پایدار پردازش قرار گرفت."
                    }
                }
            }
            liveData.observeForever(observer)
            onDispose { liveData.removeObserver(observer) }
        }
    }

    DisposableEffect(context, projectIdentity.projectId) {
        val workManager = WorkManager.getInstance(context)
        val liveData = workManager.getWorkInfosByTagLiveData("project-" + projectIdentity.projectId)
        val observer = Observer<List<WorkInfo>> { workInfos ->
            val active = workInfos.firstOrNull { info ->
                info.state == WorkInfo.State.ENQUEUED ||
                    info.state == WorkInfo.State.BLOCKED ||
                    info.state == WorkInfo.State.RUNNING
            }
            if (active != null) {
                exportWorkId = active.id
                exporting = true
            }
        }
        liveData.observeForever(observer)
        onDispose { liveData.removeObserver(observer) }
    }

    val speechModelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
        if (treeUri != null) {
            scope.launch {
                speechModelStatus = "در حال واردکردن مدل گفتار به حافظه خصوصی سازه‌بان…"
                runCatching { speechInstaller.importModelFolder(treeUri, selectedSpeechVoiceId) }
                    .onSuccess {
                        installedSpeechVoiceIds = speechInstaller.installedVoiceIds()
                        speechModelReady = speechInstaller.hasInstalledModel(selectedSpeechVoiceId)
                        speechModelStatus = speechInstaller.statusText(selectedSpeechVoiceId)
                        status = "مدل صدای انتخاب‌شده وارد شد؛ برای تأیید کیفیت و سازگاری، اجرای واقعی آن باید آزمایش شود."
                    }
                    .onFailure {
                        installedSpeechVoiceIds = speechInstaller.installedVoiceIds()
                        speechModelReady = speechInstaller.hasInstalledModel(selectedSpeechVoiceId)
                        speechModelStatus = it.message ?: "ورود مدل گفتار ناموفق بود."
                        status = speechModelStatus
                    }
            }
        }
    }

    val asrModelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null) scope.launch {
            asrStatus = "در حال اعتبارسنجی و ورود مدل Whisper…"
            runCatching { asrInstaller.importFolder(tree) }
                .onSuccess { asrModelReady = true; asrStatus = "مدل Whisper وارد شد؛ سازگاری و دقت آن باید با آزمون صوت واقعی تأیید شود." }
                .onFailure { asrModelReady = asrInstaller.hasInstalledModel(); asrStatus = it.message ?: "ورود مدل ASR ناموفق بود." }
        }
    }
    val asrAudioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        asrAudioUri = uri
        uri?.let { runCatching { context.contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
        asrStatus = if (uri == null) "انتخاب فایل صوتی لغو شد." else "فایل انتخاب شد؛ ورودی باید WAV PCM شانزده‌بیتی باشد."
    }
    fun transcribeSelectedAudio() {
        val uri = asrAudioUri ?: return
        if (!asrModelReady || asrBusy) return
        asrBusy = true
        asrStatus = "در حال تشخیص گفتار فارسی با مدل محلی…"
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching {
                val orchestrator = CreativeOrchestratorFactory.create(context.applicationContext, projectIdentity.organizationId, CreativeResourceBudget(1, 2, 2048, 0, 0), CreativeEngineRegistry())
                try {
                    val task = CreativeTaskSpec(taskId = "asr-transcribe", engineId = LocalWhisperAsrTaskEngine.ENGINE_ID, maxAttempts = 1, idempotencyKey = UUID.randomUUID().toString().replace("-", ""), parameters = mapOf("audioUri" to uri.toString(), "language" to "fa"))
                    val execution = orchestrator.execute(projectIdentity.projectId, listOf(task))
                    check(execution.successful) { execution.failures.joinToString("; ") { it.reason }.ifBlank { "تشخیص گفتار ناموفق بود." } }
                    val file = execution.outputs[task.taskId]?.outputReference?.let(::File) ?: error("فایل متن خروجی ایجاد نشد.")
                    require(file.isFile && file.length() > 0L)
                    file.readText(Charsets.UTF_8)
                } finally { orchestrator.close() }
            } }
            result.onSuccess { transcript = it; asrStatus = "پیاده‌سازی گفتار کامل شد؛ متن در حافظه خصوصی ذخیره شد." }
                .onFailure { asrStatus = "تشخیص گفتار انجام نشد: " + (it.message ?: "خطای موتور") }
            asrBusy = false
        }
    }
    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { selected ->
        val accepted = selected.take(40)
        images = accepted
        status = if (selected.size > 40) {
            "حداکثر ۴۰ تصویر انتخاب شد؛ برای پایداری خروجی، تصاویر اضافه کنار گذاشته شدند."
        } else {
            "${accepted.size} تصویر انتخاب شده است."
        }
        selected.forEach { uri ->
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
        }
    }

    val audioPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { selected ->
        audioUri = selected
        selected?.let { uri ->
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
        }
        status = if (selected == null) "انتخاب فایل صوتی لغو شد." else "فایل صوتی انتخاب شد."
    }

    val musicPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { selected ->
        musicUri = selected
        selected?.let { uri ->
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
        }
        audioMixStatus = if (selected == null) "انتخاب موسیقی لغو شد." else "موسیقی انتخاب شد؛ برای میکس محلی آماده است."
    }

    fun mixAudioTracks() {
        val narrationSource = audioUri ?: return
        val musicSource = musicUri ?: return
        if (audioMixBusy) return
        audioMixBusy = true
        audioMixStatus = "در حال میکس و تنظیم سطح گویندگی و موسیقی روی دستگاه…"
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val orchestrator = CreativeOrchestratorFactory.create(
                        context = context.applicationContext,
                        organizationId = projectIdentity.organizationId,
                        budget = CreativeResourceBudget(1, 2, 1024, 0, 0),
                        engineRegistry = CreativeEngineRegistry()
                    )
                    try {
                        val task = CreativeTaskSpec(
                            taskId = "audio-master",
                            engineId = LocalAudioMasteringTaskEngine.ENGINE_ID,
                            maxAttempts = 1,
                            idempotencyKey = UUID.randomUUID().toString().replace("-", ""),
                            parameters = mapOf(
                                "clipUris" to listOf(narrationSource.toString(), musicSource.toString()).joinToString(System.lineSeparator()),
                                "clipKinds" to listOf("NARRATION", "MUSIC").joinToString(System.lineSeparator()),
                                "clipStartMs" to listOf("0", "0").joinToString(System.lineSeparator()),
                                "sampleRate" to "48000",
                                "channels" to "2",
                                "targetPeakDbfs" to "-1",
                                "musicDuckingDb" to "-12"
                            )
                        )
                        val execution = orchestrator.execute(projectIdentity.projectId, listOf(task))
                        check(execution.successful) {
                            execution.failures.joinToString("; ") { it.reason }.ifBlank { "میکس صوتی ناموفق بود." }
                        }
                        val output = execution.outputs[task.taskId]
                            ?: error("فایل WAV میکس‌شده ایجاد نشد.")
                        val uri = Uri.parse(output.outputReference)
                        require(uri.scheme == "file" && File(uri.path.orEmpty()).let { it.isFile && it.length() > 44L }) {
                            "فایل WAV خروجی معتبر نیست."
                        }
                        uri
                    } finally {
                        orchestrator.close()
                    }
                }
            }
            result.onSuccess { mixed ->
                audioUri = mixed
                musicUri = null
                audioMixStatus = "میکس محلی آماده شد؛ گویندگی و موسیقی در WAV نهایی ترکیب شده‌اند."
                status = "میکس صوتی با موتور محلی انجام شد و به پروژه ویدئو متصل شد."
            }.onFailure { error ->
                audioMixStatus = "میکس صوتی ناموفق بود: ${error.message ?: "خطای موتور"}"
            }
            audioMixBusy = false
        }
    }

    val diffusionModelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                diffusionModelStatus = "در حال واردکردن فایل وزن‌های مدل به حافظه خصوصی دستگاه…"
                runCatching { diffusionInstaller.importModel(uri) }
                    .onSuccess { model ->
                        installedDiffusionModel = model
                        diffusionModelStatus = diffusionInstaller.statusText()
                        status = "فایل مدل وارد شد. برای تأیید سازگاری، یک رندر واقعی اجرا کنید."
                    }
                    .onFailure {
                        installedDiffusionModel = diffusionInstaller.installedModel()
                        diffusionModelStatus = it.message ?: "ورود مدل ناموفق بود."
                    }
            }
        }
    }

    val saveImageLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("image/png")
    ) { destination ->
        val source = generatedImageFile
        if (destination == null) {
            status = "ذخیره تصویر لغو شد."
        } else if (source == null || !source.isFile || source.length() <= 4_096L) {
            status = "فایل PNG واقعی و معتبر برای ذخیره پیدا نشد."
        } else {
            val result = runCatching {
                context.contentResolver.openOutputStream(destination, "w")?.use { output ->
                    source.inputStream().use { input -> input.copyTo(output) }
                } ?: error("فضای ذخیره‌سازی در دسترس نیست.")
            }
            status = if (result.isSuccess) "تصویر PNG در محل انتخابی ذخیره شد."
            else "ذخیره تصویر ناموفق بود: ${result.exceptionOrNull()?.message ?: "خطای نوشتن"}"
        }
    }

    val saveGeometryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("image/png")
    ) { destination ->
        val source = geometryFile
        if (destination == null) {
            geometryStatus = "ذخیره رندر هندسی لغو شد."
        } else if (source == null || !source.isFile || source.length() <= 128L) {
            geometryStatus = "فایل رندر هندسی معتبر پیدا نشد."
        } else {
            val copied = runCatching {
                context.contentResolver.openOutputStream(destination, "w")?.use { output ->
                    source.inputStream().use { input -> input.copyTo(output) }
                } ?: error("فضای ذخیره‌سازی در دسترس نیست.")
            }
            geometryStatus = if (copied.isSuccess) "رندر هندسی PNG ذخیره شد."
            else "ذخیره رندر ناموفق بود: ${copied.exceptionOrNull()?.message ?: "خطای نوشتن"}"
        }
    }

    fun renderParametricRoom() {
        if (geometryBusy) return
        val w = geometryWidth.toDoubleOrNull()
        val d = geometryDepth.toDoubleOrNull()
        val h = geometryHeight.toDoubleOrNull()
        if (w == null || d == null || h == null) {
            geometryStatus = "ابعاد را به‌صورت عدد معتبر وارد کنید."
            return
        }
        geometryBusy = true
        geometryStatus = "در حال ساخت هندسه سه‌بعدی واقعی و رندر CPU روی دستگاه…"
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) { geometryRenderer.renderRoom(w, d, h, 1280, 720) }
            }.onSuccess { result ->
                val bitmap = withContext(Dispatchers.IO) {
                    BitmapFactory.decodeFile(result.file.absolutePath)
                        ?: error("PNG رندر هندسی قابل بازخوانی نیست.")
                }
                geometryBitmap?.recycle()
                geometryBitmap = bitmap
                geometryFile = result.file
                geometryStatus = "رندر هندسی موفق: ${result.width}×${result.height}، ${result.visibleTriangles} مثلث قابل مشاهده، SHA-256: ${result.sha256.take(16)}…"
            }.onFailure { error ->
                geometryStatus = "رندر هندسی ناموفق: ${error.message ?: "خطای موتور"}"
            }
            geometryBusy = false
        }
    }

    val saveGifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("image/gif")
    ) { destination ->
        val source = gifFile
        if (destination == null) {
            gifStatus = "ذخیره GIF لغو شد."
        } else if (source == null || !source.isFile || source.length() <= 64L) {
            gifStatus = "فایل GIF معتبر در دسترس نیست."
        } else {
            val result = runCatching {
                context.contentResolver.openOutputStream(destination, "w")?.use { output ->
                    source.inputStream().use { input -> input.copyTo(output) }
                } ?: error("فضای ذخیره‌سازی در دسترس نیست.")
            }
            gifStatus = if (result.isSuccess) "GIF در محل انتخابی ذخیره شد؛ SHA-256 فایل در موتور کنترل شده است."
            else "ذخیره GIF ناموفق بود: ${result.exceptionOrNull()?.message ?: "خطای نوشتن"}"
        }
    }

    fun createAnimatedGif() {
        if (gifBusy) return
        if (images.size !in 2..24) {
            gifStatus = "برای ساخت GIF بین ۲ تا ۲۴ تصویر انتخاب کنید."
            return
        }
        gifBusy = true
        gifStatus = "در حال رمزگشایی فریم‌ها و ساخت GIF محلی…"
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val orchestrator = CreativeOrchestratorFactory.create(
                        context = context.applicationContext,
                        organizationId = projectIdentity.organizationId,
                        budget = CreativeResourceBudget(1, 1, 768, 0, 0),
                        engineRegistry = CreativeEngineRegistry()
                    )
                    try {
                        val task = CreativeTaskSpec(
                            taskId = "gif-encode",
                            engineId = LocalGifTaskEngine.ENGINE_ID,
                            maxAttempts = 1,
                            idempotencyKey = UUID.randomUUID().toString().replace("-", ""),
                            parameters = mapOf(
                                "frameUris" to images.take(24).joinToString("\n") { it.toString() },
                                "frameDelayMs" to "600"
                            )
                        )
                        val execution = orchestrator.execute(projectIdentity.projectId, listOf(task))
                        check(execution.successful) {
                            execution.failures.joinToString("; ") { it.reason }.ifBlank { "اجرای موتور GIF ناموفق بود." }
                        }
                        execution.outputs[task.taskId]?.outputReference
                            ?.let(::File)?.also { require(it.isFile && it.length() > 64L) }
                            ?: error("موتور GIF فایل خروجی معتبر برنگرداند.")
                    } finally {
                        orchestrator.close()
                    }
                }
            }
            result.onSuccess { file ->
                gifFile = file
                gifStatus = "GIF ساخته شد: ${images.size.coerceAtMost(24)} فریم، ${file.length() / 1024L} کیلوبایت."
            }.onFailure { error ->
                gifStatus = "ساخت GIF ناموفق بود: ${error.message ?: "خطای موتور"}"
            }
            gifBusy = false
        }
    }

    val saveVideoLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("video/mp4")
    ) { destination ->
        val source = outputFile
        if (destination == null) {
            status = "ذخیره فایل لغو شد."
        } else if (source == null || !source.exists() || source.length() <= 4096L) {
            status = "فایل خروجی معتبر برای ذخیره پیدا نشد."
        } else {
            val copied = runCatching {
                context.contentResolver.openOutputStream(destination, "w")?.use { output ->
                    source.inputStream().use { input -> input.copyTo(output) }
                } ?: error("فضای ذخیره‌سازی در دسترس نیست.")
            }
            status = if (copied.isSuccess) {
                "ویدئو در محل انتخابی شما ذخیره شد."
            } else {
                "ذخیره فایل ناموفق بود: ${copied.exceptionOrNull()?.message ?: "خطای نوشتن"}"
            }
        }
    }

    fun generateImageFromPrompt() {
        if (generatingImage) return
        val prompt = imagePrompt.trim()
        if (prompt.isBlank()) {
            status = "شرح تصویر را بنویسید."
            return
        }
        val model = installedDiffusionModel
        val remoteEnabled = BackendSecureStore.isRemoteEnabled(context)
        if (model == null && !remoteEnabled) {
            diffusionModelStatus = diffusionInstaller.statusText()
            status = "مدل محلی نصب نیست و اتصال هوش مصنوعی سازمانی نیز فعال نشده است. از بخش تنظیم اتصال، سرور و موتور تصویر را فعال کنید."
            return
        }
        generatingImage = true
        generatedImageFile = null
        generatedImageBitmap = null
        status = if (remoteEnabled && model == null) {
            "در حال ارسال درخواست به موتور تصویر سازمانی…"
        } else {
            "در حال بارگذاری مدل بومی و تولید تصویر روی همین دستگاه…"
        }
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    if (remoteEnabled && model == null) {
                        val uri = BackendApiClient.generateImage(context, prompt, 512, 512) { percent ->
                            context.mainExecutor.execute {
                                status = "تولید تصویر روی موتور سازمانی: ${percent.coerceIn(0, 100)}٪"
                            }
                        }
                        val file = File(context.cacheDir, "sazehban-generated-${UUID.randomUUID()}.png")
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            file.outputStream().use { output -> input.copyTo(output) }
                        } ?: error("فایل PNG دریافتی از موتور تصویر قابل خواندن نیست.")
                        require(file.isFile && file.length() > 4096L) { "فایل PNG دریافتی معتبر نیست." }
                        file
                    } else {
                        val orchestrator = CreativeOrchestratorFactory.create(
                            context = context.applicationContext,
                            organizationId = projectIdentity.organizationId,
                            budget = CreativeResourceBudget(1, 4, 3072, 0, 0),
                            engineRegistry = CreativeEngineRegistry()
                        )
                        try {
                            val task = CreativeTaskSpec(
                                taskId = "image-generate",
                                engineId = "image.diffusion.local",
                                demand = ir.sazehban.app.creative.CreativeResourceDemand(
                                    cpuUnits = 4,
                                    ramMb = 3072
                                ),
                                maxAttempts = 1,
                                idempotencyKey = UUID.randomUUID().toString().replace("-", ""),
                                parameters = mapOf(
                                    "prompt" to prompt,
                                    "width" to "512",
                                    "height" to "512",
                                    "steps" to "20",
                                    "cfgScale" to "7.0",
                                    "seed" to "-1"
                                )
                            )
                            val execution = orchestrator.execute(projectIdentity.projectId, listOf(task))
                            check(execution.successful) {
                                execution.failures.joinToString("; ") { it.reason }.ifBlank { "تولید تصویر ناموفق بود." }
                            }
                            val reference = execution.outputs[task.taskId]?.outputReference
                                ?: error("موتور تصویر مرجع خروجی برنگرداند.")
                            val file = File(Uri.parse(reference).path ?: error("نشانی خروجی تصویر معتبر نیست."))
                            require(file.isFile && file.length() > 4096L) { "فایل PNG خروجی معتبر نیست." }
                            file
                        } finally {
                            orchestrator.close()
                        }
                    }
                }
                val bitmap = withContext(Dispatchers.IO) {
                    BitmapFactory.decodeFile(result.absolutePath)
                        ?: throw IllegalStateException("PNG تولیدشده قابل بازخوانی نیست.")
                }
                require(bitmap.width in 256..768 && bitmap.height in 256..768) {
                    "ابعاد تصویر بازخوانی‌شده خارج از محدوده معتبر است."
                }
                generatedImageFile = result
                generatedImageBitmap = bitmap
                status = if (remoteEnabled && model == null) {
                    "تولید تصویر از موتور سازمانی موفق شد: ${bitmap.width}×${bitmap.height}؛ فایل PNG آماده ذخیره است."
                } else {
                    "تولید تصویر مولد محلی موفق شد: ${bitmap.width}×${bitmap.height}؛ فایل PNG آماده ذخیره است."
                }
            } catch (error: Exception) {
                status = "تولید تصویر انجام نشد و خروجی موفقی ثبت نشد: ${error.message ?: "خطای موتور"}"
            } finally {
                generatingImage = false
            }
        }
    }

    fun createNarrationFile() {
        val text = narration.trim()
        if (text.isBlank()) {
            status = "ابتدا متن گویندگی را وارد کنید."
            return
        }
        if (!speechInstaller.hasInstalledModel(selectedSpeechVoiceId)) {
            speechModelReady = false
            speechModelStatus = speechInstaller.statusText(selectedSpeechVoiceId)
            status = "برای گویندگی آفلاین، ابتدا پوشه مدل فارسی را وارد کنید."
            return
        }
        scope.launch {
            status = "در حال تولید گفتار فارسی از مسیر هماهنگ‌کننده مرکزی…"
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val orchestrator = CreativeOrchestratorFactory.create(
                        context = context.applicationContext,
                        organizationId = projectIdentity.organizationId,
                        budget = CreativeResourceBudget(1, 2, 1024, 0, 0),
                        engineRegistry = CreativeEngineRegistry()
                    )
                    try {
                        val task = CreativeTaskSpec(
                            taskId = "speech-synthesize",
                            engineId = "speech.tts.persian.local",
                            maxAttempts = 1,
                            idempotencyKey = UUID.randomUUID().toString().replace("-", ""),
                            parameters = mapOf(
                                "text" to text,
                                "voiceId" to selectedSpeechVoiceId,
                                "speed" to "1.0"
                            )
                        )
                        val execution = orchestrator.execute(projectIdentity.projectId, listOf(task))
                        check(execution.successful) {
                            execution.failures.joinToString("; ") { it.reason }.ifBlank { "تولید گفتار ناموفق بود." }
                        }
                        val reference = execution.outputs[task.taskId]?.outputReference
                            ?: error("موتور گفتار مرجع فایل WAV برنگرداند.")
                        val file = File(Uri.parse(reference).path ?: error("نشانی فایل WAV معتبر نیست."))
                        require(file.isFile && file.length() > 1024L) { "فایل WAV خروجی معتبر نیست." }
                        file
                    } finally {
                        orchestrator.close()
                    }
                }
            }
            result.onSuccess {
                audioUri = Uri.fromFile(it)
                status = "گویندگی فارسی آفلاین از مسیر هماهنگ‌کننده مرکزی تولید و به پروژه اضافه شد."
            }.onFailure {
                status = "تولید گویندگی ناموفق بود: ${it.message ?: "خطای موتور صوتی"}"
            }
        }
    }

    fun exportVideo() {
        if (exporting) return
        if (images.isEmpty()) {
            status = "برای ساخت ویدئو دست‌کم یک تصویر انتخاب کنید."
            return
        }
        if (images.size * secondsPerImage > 240) {
            status = "برای پایداری پردازش پس‌زمینه، مدت هر خروجی حداکثر ۴ دقیقه است؛ تعداد تصاویر یا زمان نمایش را کاهش دهید."
            return
        }
        val requestId = UUID.randomUUID().toString().replace("-", "")
        val request = OneTimeWorkRequestBuilder<Media3ExportWorker>()
            .setInputData(Data.Builder()
                .putString(Media3ExportWorker.KEY_PROJECT_ID, projectIdentity.projectId)
                .putString(Media3ExportWorker.KEY_ORGANIZATION_ID, projectIdentity.organizationId)
                .putString(Media3ExportWorker.KEY_REQUEST_ID, requestId)
                .build())
            .addTag("sazehban-media-export")
            .addTag("project-${projectIdentity.projectId}")
            .build()
        exporting = true
        progress = 0
        outputFile = null
        exportWorkId = request.id
        status = "در حال ثبت امن ورودی‌ها در حافظه داخلی برنامه…"
        scope.launch {
            val persisted = runCatching {
                withContext(Dispatchers.IO) {
                    Media3ExportWorker.persistRequest(
                        context = context,
                        requestId = requestId,
                        projectId = projectIdentity.projectId,
                        organizationId = projectIdentity.organizationId,
                        imageUris = images.map(Uri::toString),
                        secondsPerImage = secondsPerImage,
                        audioUri = audioUri?.toString(),
                        loopAudio = loopAudio,
                        motionPreset = motionPreset.id
                    )
                    historyRepository.enqueue(
                        requestId = requestId,
                        organizationId = projectIdentity.organizationId,
                        projectId = projectIdentity.projectId,
                        now = System.currentTimeMillis()
                    )
                }
            }
            if (persisted.isFailure) {
                exporting = false
                exportWorkId = null
                status = "ثبت پایدار درخواست ناموفق بود: ${persisted.exceptionOrNull()?.message ?: "خطای ذخیره‌سازی"}"
                return@launch
            }
            status = "ورودی‌ها در حافظه داخلی ثبت شد؛ درخواست به صف پردازش سپرده می‌شود…"
            WorkManager.getInstance(context).enqueueUniqueWork(
                "media3-export-${projectIdentity.projectId}-$requestId",
                ExistingWorkPolicy.KEEP,
                request
            )
        }
    }

    fun shareOutput() {
        val file = outputFile ?: return
        if (!file.exists()) {
            status = "فایل خروجی دیگر در دسترس نیست؛ دوباره خروجی بگیرید."
            outputFile = null
            return
        }
        val uri = FileProvider.getUriForFile(
            context, "${context.packageName}.fileprovider", file
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "اشتراک‌گذاری ویدئوی سازه‌بان"))
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
            shape = MaterialTheme.shapes.large
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("استودیوی رسانه سازه‌بان", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                if (projectName.isNotBlank()) {
                    Text("پروژه فعال: $projectName", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
                }
                Text(
                    "از تصاویر انتخابی، حرکت دوربین روی تصویر، گویندگی و موسیقی یک فایل MP4 تدوین کنید. این ابزار تدوین محلی است؛ تولید تصویر تازه یا انیمیشن مولد شخصیت در این نسخه فعال نیست.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }
        Card {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("تولید تصویر مولد روی دستگاه", style = MaterialTheme.typography.titleMedium)
                Text(
                    "مدل تصویر را یک‌بار وارد کنید؛ وزن‌ها در حافظه خصوصی برنامه می‌مانند و تولید تصویر بدون سرور انجام می‌شود. فایل واردشده تا بارگذاری موفق موتور، مدل تأییدشده محسوب نمی‌شود.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(diffusionModelStatus, style = MaterialTheme.typography.bodySmall)
                OutlinedButton(
                    onClick = { diffusionModelPicker.launch(arrayOf("*/*")) },
                    enabled = !generatingImage,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("واردکردن مدل Stable Diffusion با قالب safetensors") }
                OutlinedTextField(
                    value = imagePrompt,
                    onValueChange = { imagePrompt = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                    enabled = !generatingImage,
                    label = { Text("شرح تصویر") },
                    placeholder = { Text("برای نمونه: نمای معماری ایرانی، حیاط مرکزی، نور طلوع…") }
                )
                Button(
                    onClick = { generateImageFromPrompt() },
                    enabled = !generatingImage && imagePrompt.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (generatingImage) "در حال رندر محلی…" else "تولید تصویر با مدل مولد")
                }
                if (generatingImage) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text("موتور بومی در حال تولید تصویر است؛ درصد پیشرفت از این نسخه گزارش نمی‌شود.", style = MaterialTheme.typography.bodySmall)
                }
                generatedImageBitmap?.let { bitmap ->
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = "خروجی مدل مولد تصویر محلی",
                        modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp),
                        contentScale = ContentScale.Fit
                    )
                    Text("تصویر PNG مدل مولد در حافظه خصوصی ذخیره شد؛ ابعاد و هندسه آن نقشه اجرایی یا مدل BIM محسوب نمی‌شود.")
                    OutlinedButton(
                        onClick = { saveImageLauncher.launch("sazehban-local-render.png") },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("ذخیره تصویر PNG") }
                }
            }
        }
        Card {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("رندر سه‌بعدی هندسی بر پایه ابعاد واقعی", style = MaterialTheme.typography.titleMedium)
                Text(
                    "این موتور از هندسه پارامتریک بر حسب متر، دوربین پرسپکتیو، مثلث‌بندی، بافر عمق و نوردهی سطح استفاده می‌کند؛ خروجی آن تصویر هندسی قابل‌اندازه‌گیری است، نه تصویر تخمینی هوش مصنوعی و نه هنوز فایل CAD/BIM.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = geometryWidth, onValueChange = { geometryWidth = it }, modifier = Modifier.weight(1f), label = { Text("عرض (متر)") }, enabled = !geometryBusy, singleLine = true)
                    OutlinedTextField(value = geometryDepth, onValueChange = { geometryDepth = it }, modifier = Modifier.weight(1f), label = { Text("طول (متر)") }, enabled = !geometryBusy, singleLine = true)
                    OutlinedTextField(value = geometryHeight, onValueChange = { geometryHeight = it }, modifier = Modifier.weight(1f), label = { Text("ارتفاع (متر)") }, enabled = !geometryBusy, singleLine = true)
                }
                Button(onClick = { renderParametricRoom() }, enabled = !geometryBusy, modifier = Modifier.fillMaxWidth()) {
                    Text(if (geometryBusy) "در حال رندر هندسی…" else "ساخت و رندر فضای سه‌بعدی")
                }
                if (geometryBusy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(geometryStatus, style = MaterialTheme.typography.bodySmall)
                geometryBitmap?.let { bitmap ->
                    Image(bitmap = bitmap.asImageBitmap(), contentDescription = "رندر هندسی پارامتریک سازه‌بان", modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp), contentScale = ContentScale.Fit)
                    OutlinedButton(onClick = { saveGeometryLauncher.launch("sazehban-geometry-render.png") }, modifier = Modifier.fillMaxWidth()) {
                        Text("ذخیره رندر هندسی PNG")
                    }
                }
            }
        }
        Card {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("گام اول · انتخاب تصاویر", style = MaterialTheme.typography.titleMedium)
                Button(onClick = { imagePicker.launch(arrayOf("image/*")) }, enabled = !exporting) {
                    Text("انتخاب تصاویر")
                }
                Text(if (images.isEmpty()) "هنوز تصویری انتخاب نشده است." else "${images.size} تصویر انتخاب شده است.")
                Text("ترتیب خروجی مطابق ترتیب انتخاب فایل‌ها خواهد بود.", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(
                    onClick = { createAnimatedGif() },
                    enabled = !gifBusy && images.size in 2..24,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (gifBusy) "در حال ساخت GIF…" else "ساخت انیمیشن GIF محلی") }
                if (gifBusy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(gifStatus, style = MaterialTheme.typography.bodySmall)
                OutlinedButton(
                    onClick = { saveGifLauncher.launch("${projectName.ifBlank { "sazehban" }}_animation.gif") },
                    enabled = !gifBusy && gifFile != null,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("ذخیره GIF") }
                Text("مدت نمایش هر تصویر: ${secondsPerImage} ثانیه")
                Slider(
                    value = secondsPerImage.toFloat(),
                    onValueChange = { secondsPerImage = it.toInt().coerceIn(2, 15) },
                    valueRange = 2f..15f,
                    steps = 12,
                    enabled = !exporting
                )
                Text("حرکت دوربین در هر صحنه", style = MaterialTheme.typography.titleSmall)
                Box {
                    OutlinedButton(onClick = { motionMenuExpanded = true }, enabled = !exporting) {
                        Text(motionPreset.label)
                    }
                    DropdownMenu(
                        expanded = motionMenuExpanded,
                        onDismissRequest = { motionMenuExpanded = false }
                    ) {
                        CreativeMotionPreset.values().forEach { preset ->
                            DropdownMenuItem(
                                text = { Text(preset.label) },
                                onClick = {
                                    motionPreset = preset
                                    motionMenuExpanded = false
                                }
                            )
                        }
                    }
                }
                Text(
                    "حرکت با منحنی نرم در تمام مدت هر تصویر اعمال می‌شود؛ این قابلیت حرکت دوربین روی تصویر است، نه تولید خودکار حرکت بدن و چهره شخصیت‌ها.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Card {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("گام دوم · صدا و گویندگی", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = narration,
                    onValueChange = { narration = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                    label = { Text("متن گویندگی فارسی") },
                    placeholder = { Text("متن روایت یا توضیح ویدئو را بنویسید…") }
                )
                PersianSpeechVoiceSelector(
                    selectedVoiceId = selectedSpeechVoiceId,
                    installedVoiceIds = installedSpeechVoiceIds,
                    enabled = !exporting,
                    onVoiceSelected = { voiceId ->
                        selectedSpeechVoiceId = voiceId
                        speechModelReady = speechInstaller.hasInstalledModel(voiceId)
                        speechModelStatus = speechInstaller.statusText(voiceId)
                    }
                )
                OutlinedButton(onClick = { speechModelPicker.launch(null) }, enabled = !exporting) {
                    Text(if (speechModelReady) "تغییر مدل صدای فارسی" else "واردکردن پوشه مدل صدای فارسی")
                }
                Text(speechModelStatus, style = MaterialTheme.typography.bodySmall)
                Button(onClick = { createNarrationFile() }, enabled = !exporting && narration.isNotBlank()) {
                    Text("تولید گویندگی آفلاین")
                }
                OutlinedButton(onClick = { audioPicker.launch(arrayOf("audio/wav", "audio/x-wav", "audio/*")) }, enabled = !exporting && !audioMixBusy) {
                    Text("انتخاب گویندگی یا ترک اصلی (WAV)")
                }
                Text(
                    if (audioUri == null) "گویندگی یا ترک اصلی انتخاب نشده است."
                    else "ترک اصلی انتخاب شده است.",
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedButton(onClick = { musicPicker.launch(arrayOf("audio/wav", "audio/x-wav", "audio/*")) }, enabled = !exporting && !audioMixBusy) {
                    Text("انتخاب موسیقی پس‌زمینه (WAV)")
                }
                Text(if (musicUri == null) "موسیقی جداگانه انتخاب نشده است." else "موسیقی پس‌زمینه انتخاب شده است.", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(
                    onClick = { mixAudioTracks() },
                    enabled = !exporting && !audioMixBusy && audioUri != null && musicUri != null,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (audioMixBusy) "در حال میکس صدا…" else "میکس گویندگی و موسیقی با موتور محلی") }
                if (audioMixBusy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(audioMixStatus, style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(checked = loopAudio, onCheckedChange = { loopAudio = it }, enabled = !exporting)
                    Text("تکرار صدای پس‌زمینه تا پایان ویدئو (مناسب موسیقی)")
                }
                Text(
                    "گویندگی با مدل عصبی فارسی درون سازه‌بان و بدون سرویس ابری انجام می‌شود. برای موسیقی، فقط از فایل‌هایی استفاده کنید که اجازه استفاده از آن‌ها را دارید.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
        Card {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("تشخیص گفتار فارسی آفلاین (ASR)", style = MaterialTheme.typography.titleMedium)
                Text("ورودی WAV PCM شانزده‌بیتی mono/stereo است. مدل Whisper چندزبانه را جداگانه وارد کنید؛ فایل صوتی به سرور ارسال نمی‌شود.", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { asrModelPicker.launch(null) }, enabled = !asrBusy, modifier = Modifier.fillMaxWidth()) { Text(if (asrModelReady) "جایگزینی مدل Whisper" else "واردکردن پوشه مدل Whisper") }
                Text(if (asrModelReady) "فایل‌های مدل Whisper شناسایی شدند." else "مدل Whisper هنوز نصب نشده است.", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { asrAudioPicker.launch(arrayOf("audio/wav", "audio/x-wav", "audio/*")) }, enabled = !asrBusy, modifier = Modifier.fillMaxWidth()) { Text("انتخاب فایل صوتی WAV") }
                Text(asrAudioUri?.lastPathSegment ?: "فایل صوتی انتخاب نشده است.", style = MaterialTheme.typography.bodySmall)
                Button(onClick = { transcribeSelectedAudio() }, enabled = asrModelReady && asrAudioUri != null && !asrBusy, modifier = Modifier.fillMaxWidth()) { Text(if (asrBusy) "در حال تبدیل گفتار به متن…" else "تبدیل گفتار فارسی به متن") }
                if (asrBusy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(asrStatus, style = MaterialTheme.typography.bodySmall)
                if (transcript.isNotBlank()) OutlinedTextField(value = transcript, onValueChange = {}, readOnly = true, modifier = Modifier.fillMaxWidth(), minLines = 4, label = { Text("متن تشخیص‌داده‌شده") })
                if (transcript.isNotBlank()) OutlinedButton(onClick = { (context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("Sazehban transcript", transcript)) }, modifier = Modifier.fillMaxWidth()) { Text("کپی متن پیاده‌سازی‌شده") }
            }
        }
        Card {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("گام سوم · ساخت و دریافت ویدئو", style = MaterialTheme.typography.titleMedium)
                Button(
                    onClick = { exportVideo() },
                    enabled = !exporting && images.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (exporting) "در حال ساخت ویدئو…" else "ساخت ویدئوی MP4 روی گوشی") }
                if (exporting) {
                    LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
                    Text("پیشرفت واقعی تدوین: $progress٪")
                    OutlinedButton(
                        onClick = { exportWorkId?.let { WorkManager.getInstance(context).cancelWorkById(it) } },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("لغو پردازش") }
                }
                Button(
                    onClick = { shareOutput() },
                    enabled = !exporting && outputFile != null,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("اشتراک‌گذاری فایل MP4") }
                OutlinedButton(
                    onClick = {
                        val projectSlug = projectName.ifBlank { "sazehban" }
                            .replace(Regex("[^\\p{L}\\p{N}_-]"), "_")
                            .take(32)
                        saveVideoLauncher.launch("${projectSlug}_video.mp4")
                    },
                    enabled = !exporting && outputFile != null,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("ذخیره دائمی در حافظه گوشی") }
                Text(status, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (exportHistory.isNotEmpty()) {
            Card {
                Column(
                    Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("سوابق ویدئوهای این پروژه", style = MaterialTheme.typography.titleMedium)
                    exportHistory.forEach { item ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Text(
                                    when (item.status) {
                                        CreativeMediaExportEntity.ENQUEUED -> "در صف پردازش"
                                        CreativeMediaExportEntity.RUNNING -> "در حال پردازش"
                                        CreativeMediaExportEntity.COMPLETED -> "تکمیل‌شده · MP4"
                                        CreativeMediaExportEntity.FAILED -> "پردازش ناموفق"
                                        CreativeMediaExportEntity.CANCELLED -> "لغوشده"
                                        else -> item.status
                                    },
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                if (item.status == CreativeMediaExportEntity.COMPLETED) {
                                    Text(
                                        "${item.durationMs ?: 0L} میلی‌ثانیه · ${((item.byteCount ?: 0L) / 1024L)} کیلوبایت",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                } else if (!item.failureReason.isNullOrBlank()) {
                                    Text(item.failureReason, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            if (item.status == CreativeMediaExportEntity.COMPLETED) {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    OutlinedButton(onClick = {
                                        scope.launch {
                                            val candidate = withContext(Dispatchers.IO) {
                                                verifiedExportFile(context, item)
                                            }
                                            if (candidate != null) {
                                                val uri = FileProvider.getUriForFile(
                                                    context,
                                                    "${context.packageName}.fileprovider",
                                                    candidate
                                                )
                                                val viewIntent = Intent(Intent.ACTION_VIEW)
                                                    .setDataAndType(uri, item.mimeType ?: "video/mp4")
                                                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                runCatching {
                                                    context.startActivity(Intent.createChooser(viewIntent, "پخش ویدئوی سازه‌بان"))
                                                }.onFailure {
                                                    status = "برنامه‌ای برای پخش این فایل پیدا نشد: ${it.message}"
                                                }
                                            } else {
                                                status = "فایل موجود نیست یا کنترل اندازه و SHA-256 آن ناموفق بود."
                                            }
                                        }
                                    }) { Text("پخش") }
                                    OutlinedButton(onClick = {
                                        scope.launch {
                                            val candidate = withContext(Dispatchers.IO) {
                                                verifiedExportFile(context, item)
                                            }
                                            if (candidate != null) {
                                                outputFile = candidate
                                                status = "صحت فایل و SHA-256 تأیید شد؛ خروجی قبلی آماده اشتراک‌گذاری است."
                                                withContext(Dispatchers.IO) {
                                                    historyRepository.markAccessed(
                                                        item.requestId,
                                                        projectIdentity.organizationId,
                                                        projectIdentity.projectId,
                                                        System.currentTimeMillis()
                                                    )
                                                }
                                            } else {
                                                outputFile = null
                                                status = "فایل خروجی موجود نیست یا اندازه/اثر انگشت آن معتبر نیست."
                                            }
                                        }
                                    }) { Text("بازیابی") }
                                    OutlinedButton(onClick = { pendingDelete = item }) { Text("حذف") }
                                }
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
        Text(
            "محدودیت شفاف: حرکت دوربین و تدوین MP4 درون‌برنامه‌ای است؛ تولید مولد صحنه و حرکت طبیعی شخصیت‌ها از متن یا تصویر هنوز به موتور ویدئوساز جداگانه نیاز دارد.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    val deleteItem = pendingDelete
    if (deleteItem != null) {
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("حذف خروجی و سابقه") },
            text = { Text("فایل MP4 و رکورد تاریخچه این پروژه حذف شوند؟ این عملیات قابل بازگشت نیست.") },
            confirmButton = {
                Button(onClick = {
                    pendingDelete = null
                    scope.launch {
                        val fileRemovedOrMissing = withContext(Dispatchers.IO) {
                            val file = managedExportFile(context, deleteItem)
                            when {
                                file == null -> false
                                !file.exists() -> true
                                !file.isFile || file.length() != deleteItem.byteCount -> false
                                deleteItem.sha256.isNullOrBlank() || sha256File(file) != deleteItem.sha256 -> false
                                else -> file.delete()
                            }
                        }
                        if (fileRemovedOrMissing) {
                            val rowRemoved = withContext(Dispatchers.IO) {
                                historyRepository.deleteCompleted(
                                    deleteItem.requestId,
                                    projectIdentity.organizationId,
                                    projectIdentity.projectId
                                )
                            }
                            if (rowRemoved) {
                                outputFile = null
                                status = "فایل و سابقه خروجی حذف شدند."
                            } else {
                                status = "فایل بررسی و حذف شد، اما رکورد تاریخچه تغییر نکرد؛ صفحه را تازه‌سازی کنید."
                            }
                        } else {
                            status = "حذف انجام نشد؛ مسیر فایل یا اندازه و SHA-256 با سابقه معتبر تطبیق نداشت."
                        }
                    }
                }) { Text("حذف قطعی") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("انصراف") }
            }
        )
    }
}


/** Resolve only a managed export in this app's private media_exports directory. */
private fun managedExportFile(context: android.content.Context, item: CreativeMediaExportEntity): File? {
    return runCatching {
        val reference = item.outputReference ?: return null
        val uri = Uri.parse(reference)
        if (uri.scheme != "file") return null
        val file = File(uri.path ?: return null).canonicalFile
        val expectedDirectory = File(context.filesDir, "media_exports").canonicalFile
        file.takeIf { it.parentFile == expectedDirectory }
    }.getOrNull()
}

/** Recompute the persisted digest before trusting a recovered private media file. */
private fun verifiedExportFile(context: android.content.Context, item: CreativeMediaExportEntity): File? {
    val file = managedExportFile(context, item) ?: return null
    if (!file.isFile || file.length() != item.byteCount) return null
    val expected = item.sha256?.takeIf { it.matches(Regex("[a-f0-9]{64}")) } ?: return null
    return file.takeIf { runCatching { sha256File(it) == expected }.getOrDefault(false) }
}

private fun sha256File(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().buffered().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { byte -> "%02x".format(byte) }
}
