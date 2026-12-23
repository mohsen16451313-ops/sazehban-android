package ir.sazehban.app

import android.content.Intent
import android.graphics.Matrix
import android.media.MediaExtractor
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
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
import androidx.media3.transformer.Effects
import androidx.media3.effect.MatrixTransformation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import java.util.UUID
import ir.sazehban.app.creative.*

class MediaStudioActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val projectName = intent.getStringExtra("project_name").orEmpty()
        val projectId = intent.getStringExtra("project_id")
            ?.takeIf { it.isNotBlank() }
            ?: projectName.takeIf { it.isNotBlank() }
            ?: "sazehban-default-media-project"
        setContent { SazehbanTheme { MediaStudioScreen(projectName, projectId) } }
    }
}

private fun hasPersistedReadAccess(context: android.content.Context, uri: Uri): Boolean {
    if (uri.scheme == "file") {
        return runCatching {
            val root = File(context.filesDir, "media_exports").canonicalFile
            val candidate = File(uri.path ?: "").canonicalFile
            candidate.path.startsWith(root.path + File.separator) &&
                candidate.isFile && candidate.canRead()
        }.getOrDefault(false)
    }
    if (uri.scheme != "content") return false
    val granted = context.contentResolver.persistedUriPermissions.any {
        it.uri == uri && it.isReadPermission
    }
    if (!granted) return false
    return runCatching {
        context.contentResolver.openFileDescriptor(uri, "r")?.use { } ?: return false
        true
    }.getOrDefault(false)
}

fun validateMp4Output(file: File, audioRequired: Boolean): Pair<Boolean, String> {
    if (!file.exists() || file.length() <= 4096L) return false to "فایل وجود ندارد یا اندازه آن غیرعادی است"
    val extractor = MediaExtractor()
    return try {
        extractor.setDataSource(file.absolutePath)
        var videoFound = false
        var audioFound = false
        var videoDurationUs = 0L
        for (index in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(index)
            val mime = format.getString(android.media.MediaFormat.KEY_MIME).orEmpty()
            if (mime.startsWith("video/")) {
                videoFound = true
                if (format.containsKey(android.media.MediaFormat.KEY_DURATION)) {
                    videoDurationUs = maxOf(videoDurationUs, format.getLong(android.media.MediaFormat.KEY_DURATION))
                }
            }
            if (mime.startsWith("audio/")) audioFound = true
        }
        when {
            !videoFound -> false to "ترک ویدئو در فایل MP4 پیدا نشد"
            videoDurationUs <= 0L -> false to "مدت ترک ویدئو قابل تشخیص نیست"
            audioRequired && !audioFound -> false to "صدای درخواستی در فایل نهایی وجود ندارد"
            else -> true to "ترک ویدئو${if (audioFound) " و صوت" else ""} و مدت فایل تأیید شد"
        }
    } catch (error: Exception) {
        false to "خواندن ساختار MP4 ناموفق بود: ${error.message ?: "خطای رسانه"}"
    } finally {
        extractor.release()
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun MediaStudioScreen(projectName: String, projectId: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var images by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var audioUri by remember { mutableStateOf<Uri?>(null) }
    var narration by remember { mutableStateOf("") }
    var scenario by remember { mutableStateOf("") }
    var storyBible by remember(projectId) { mutableStateOf<CreativeStoryBible?>(null) }
    var storyBibleTitle by remember(projectId) {
        mutableStateOf(projectName.ifBlank { "دفتر داستان سازه‌بان" })
    }
    var storyBibleRulesText by remember(projectId) { mutableStateOf("") }
    var bibleCharacters by remember(projectId) { mutableStateOf<List<CreativeCharacterProfile>>(emptyList()) }
    var bibleLocations by remember(projectId) { mutableStateOf<List<CreativeLocationProfile>>(emptyList()) }
    var bibleProps by remember(projectId) { mutableStateOf<List<CreativePropProfile>>(emptyList()) }
    var newCharacterName by remember(projectId) { mutableStateOf("") }
    var newCharacterAppearance by remember(projectId) { mutableStateOf("") }
    var newCharacterWardrobe by remember(projectId) { mutableStateOf("") }
    var newCharacterVoiceProfile by remember(projectId) { mutableStateOf("") }
    var newCharacterWardrobeLocked by remember(projectId) { mutableStateOf(false) }
    var newLocationName by remember(projectId) { mutableStateOf("") }
    var newLocationDescription by remember(projectId) { mutableStateOf("") }
    var newPropName by remember(projectId) { mutableStateOf("") }
    var newPropDescription by remember(projectId) { mutableStateOf("") }
    var plannedScenes by remember { mutableStateOf<List<CreativePlannedScene>>(emptyList()) }
    var sceneContinuity by remember(projectId) { mutableStateOf<List<CreativeSceneContinuity>>(emptyList()) }
    var plannerWarnings by remember { mutableStateOf<List<String>>(emptyList()) }
    var secondsPerImage by remember { mutableIntStateOf(5) }
    var loopAudio by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("استودیو آماده است. تصاویر و در صورت نیاز فایل صوتی را انتخاب کنید.") }
    var exporting by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var outputFile by remember { mutableStateOf<File?>(null) }
    var ttsReady by remember { mutableStateOf(false) }
    var ttsEngine by remember { mutableStateOf<TextToSpeech?>(null) }
    var draftLoaded by remember(projectId) { mutableStateOf(false) }
    var draftStatus by remember(projectId) { mutableStateOf("در انتظار بازیابی پیش‌نویس…") }
    val draftStore = remember(context) { CreativeProjectDraftStore(context.applicationContext) }
    val currentStoryBible = remember(
        projectId, storyBibleTitle, storyBibleRulesText, bibleCharacters, bibleLocations, bibleProps, storyBible
    ) {
        CreativeStoryBible(
            storyId = projectId,
            version = storyBible?.version ?: 1,
            title = storyBibleTitle.trim().ifBlank { projectName.ifBlank { "دفتر داستان سازه‌بان" } },
            worldRules = storyBibleRulesText.lines().map(String::trim).filter(String::isNotBlank),
            characters = bibleCharacters,
            locations = bibleLocations,
            props = bibleProps
        )
    }

    LaunchedEffect(projectId, draftStore) {
        try {
            val draft = draftStore.load(projectId)
            if (draft != null) {
                scenario = draft.scenario
                narration = draft.narration
                storyBible = draft.storyBible
                bibleCharacters = draft.storyBible?.characters.orEmpty()
                bibleLocations = draft.storyBible?.locations.orEmpty()
                bibleProps = draft.storyBible?.props.orEmpty()
                sceneContinuity = draft.sceneContinuity
                storyBibleTitle = draft.storyBible?.title ?: projectName.ifBlank { "دفتر داستان سازه‌بان" }
                storyBibleRulesText = draft.storyBible?.worldRules?.joinToString("\n").orEmpty()
                val restoredImages = draft.imageUris.map(Uri::parse)
                    .filter { hasPersistedReadAccess(context, it) }
                images = restoredImages
                val restoredAudio = draft.audioUri?.let(Uri::parse)
                    ?.takeIf { hasPersistedReadAccess(context, it) }
                audioUri = restoredAudio
                secondsPerImage = draft.secondsPerImage
                loopAudio = draft.loopAudio
                if (scenario.isNotBlank()) {
                    runCatching {
                        CreativeScriptPlanner.compile(
                            CreativeScriptBrief(
                                title = projectName.ifBlank { "پروژه رسانه‌ای سازه‌بان" },
                                script = scenario,
                                targetDurationSeconds = 60,
                                framesPerSecond = 30,
                                width = 1280,
                                height = 720
                            )
                        )
                    }.onSuccess { plannedScenes = it.scenes; plannerWarnings = it.warnings }
                }
                status = when {
                    restoredImages.size != draft.imageUris.size ->
                        "پیش‌نویس بازیابی شد؛ برخی تصاویر دیگر در دسترس نیستند و باید دوباره انتخاب شوند."
                    draft.audioUri != null && restoredAudio == null ->
                        "پیش‌نویس بازیابی شد؛ فایل صوتی دیگر در دسترس نیست و باید دوباره انتخاب شود."
                    else -> "پیش‌نویس ذخیره‌شده پروژه بازیابی شد."
                }
            } else {
                status = "پروژه رسانه‌ای جدید است؛ پیش‌نویس قبلی پیدا نشد."
            }
            draftStatus = "وضعیت پیش‌نویس: بازیابی انجام شد"
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            status = "بازیابی پیش‌نویس انجام نشد: " + (error.message ?: "خطای ذخیره‌سازی")
            draftStatus = "وضعیت پیش‌نویس: خطا در بازیابی"
        } finally {
            draftLoaded = true
        }
    }

    LaunchedEffect(
        projectId, draftLoaded, scenario, narration, images, audioUri,
        secondsPerImage, loopAudio, storyBible, storyBibleTitle, storyBibleRulesText,
        bibleCharacters, bibleLocations, bibleProps, sceneContinuity
    ) {
        if (!draftLoaded) return@LaunchedEffect
        delay(650)
        draftStatus = "وضعیت پیش‌نویس: در حال ذخیره…"
        try {
            draftStore.save(
                CreativeProjectDraft(
                    projectId = projectId,
                    projectName = projectName,
                    scenario = scenario,
                    narration = narration,
                    imageUris = images.map(Uri::toString),
                    audioUri = audioUri?.takeIf { hasPersistedReadAccess(context, it) }?.toString(),
                    secondsPerImage = secondsPerImage,
                    loopAudio = loopAudio,
                    updatedAt = System.currentTimeMillis(),
                    storyBible = currentStoryBible,
                    sceneContinuity = sceneContinuity
                )
            )
            draftStatus = "وضعیت پیش‌نویس: ذخیره شد"
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            draftStatus = "وضعیت پیش‌نویس: ذخیره ناموفق — " + (error.message ?: "خطای ذخیره‌سازی")
        }
    }

    DisposableEffect(context) {
        val engine = TextToSpeech(context) { result ->
            ttsReady = result == TextToSpeech.SUCCESS
        }
        ttsEngine = engine
        onDispose {
            engine.stop()
            engine.shutdown()
            ttsEngine = null
        }
    }

    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { selected ->
        val accepted = selected.take(40)
        val persistable = accepted.filter { uri ->
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
                true
            }.getOrDefault(false)
        }
        images = persistable
        status = when {
            selected.isEmpty() -> "انتخاب تصویر لغو شد."
            persistable.size < accepted.size ->
                "${persistable.size} تصویر با مجوز ماندگار پذیرفته شد؛ ${accepted.size - persistable.size} مورد به دلیل نداشتن مجوز پایدار کنار گذاشته شد."
            selected.size > 40 ->
                "حداکثر ۴۰ تصویر انتخاب شد؛ تصاویر اضافه کنار گذاشته شدند."
            else -> "${persistable.size} تصویر با مجوز ماندگار انتخاب شد."
        }
    }

    val audioPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { selected ->
        audioUri = selected?.takeIf { uri ->
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
                true
            }.getOrDefault(false)
        }
        status = when {
            selected == null -> "انتخاب فایل صوتی لغو شد."
            audioUri == null -> "مجوز ماندگار فایل صوتی دریافت نشد؛ فایل انتخاب‌شده برای بازیابی بعدی ذخیره نمی‌شود."
            else -> "فایل صوتی با مجوز ماندگار انتخاب شد."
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

    fun createNarrationFile() {
        val text = narration.trim()
        if (text.isBlank()) {
            status = "ابتدا متن گویندگی را وارد کنید."
            return
        }
        val engine = ttsEngine
        if (!ttsReady || engine == null) {
            status = "موتور گفتار گوشی هنوز آماده نیست."
            return
        }
        val directory = File(context.filesDir, "media_exports").apply { mkdirs() }
        val target = File(directory, "narration_${System.currentTimeMillis()}.wav")
        val utteranceId = "sazehban-narration-${System.currentTimeMillis()}"
        val languageStatus = engine.setLanguage(Locale("fa", "IR"))
        if (languageStatus == TextToSpeech.LANG_MISSING_DATA ||
            languageStatus == TextToSpeech.LANG_NOT_SUPPORTED
        ) {
            status = "صدای فارسی روی موتور گفتار دستگاه نصب یا پشتیبانی نمی‌شود. از دکمه نصب بسته صدا استفاده کنید یا موتور گفتار دیگری در تنظیمات گوشی انتخاب کنید."
            return
        }
        val mainHandler = Handler(Looper.getMainLooper())
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {
                mainHandler.post { status = "در حال تبدیل متن فارسی به فایل صوتی…" }
            }
            override fun onDone(id: String?) {
                mainHandler.post {
                    if (id == utteranceId && target.exists() && target.length() > 1024L) {
                        audioUri = Uri.fromFile(target)
                        status = "گویندگی فارسی ساخته شد و به صدای ویدئو افزوده شد."
                    } else {
                        status = "موتور گفتار پایان را اعلام کرد، اما فایل صوتی معتبر تولید نشد."
                    }
                }
            }
            @Deprecated("Deprecated in Android")
            override fun onError(id: String?) {
                mainHandler.post { target.delete(); status = "موتور گفتار نتوانست فایل گویندگی را تولید کند." }
            }
            override fun onError(id: String?, errorCode: Int) {
                mainHandler.post { target.delete(); status = "خطای تولید گویندگی: کد " + errorCode }
            }
        })
        val result = engine.synthesizeToFile(text, Bundle(), target, utteranceId)
        if (result != TextToSpeech.SUCCESS) status = "شروع تولید فایل گویندگی ناموفق بود."
    }

    fun exportVideo() {
        if (exporting) return
        if (images.isEmpty()) {
            status = "برای ساخت ویدئو دست‌کم یک تصویر انتخاب کنید."
            return
        }
        val inaccessibleImages = images.filterNot { hasPersistedReadAccess(context, it) }
        if (inaccessibleImages.isNotEmpty()) {
            status = "${inaccessibleImages.size} تصویر دیگر قابل دسترسی نیست؛ آن‌ها را دوباره از حافظه انتخاب کنید."
            return
        }
        if (audioUri != null && !hasPersistedReadAccess(context, audioUri!!)) {
            status = "فایل صوتی دیگر قابل دسترسی نیست؛ آن را دوباره انتخاب کنید."
            return
        }
        exporting = true
        progress = 0
        outputFile = null
        status = "در حال آماده‌سازی تایم‌لاین و خروجی MP4 روی دستگاه…"
        val imageItems = images.map { uri ->
            val imageDurationMs = secondsPerImage * 1000L
            val image = MediaItem.Builder()
                .setUri(uri)
                .setImageDurationMs(imageDurationMs)
                .build()
            // Ken Burns motion turns each still into a moving shot.
            val zoom = MatrixTransformation { presentationTimeUs ->
                val matrix = Matrix()
                val progress = (presentationTimeUs / (imageDurationMs * 1000f)).coerceIn(0f, 1f)
                val eased = progress * progress * (3f - 2f * progress)
                val scale = 1f + 0.12f * eased
                matrix.postScale(scale, scale)
                matrix
            }
            EditedMediaItem.Builder(image)
                .setFrameRate(30)
                .setEffects(Effects(emptyList(), listOf(zoom)))
                .build()
        }
        val videoSequence = EditedMediaItemSequence.withVideoFrom(imageItems)
        val sequences = mutableListOf(videoSequence)
        audioUri?.let { selectedAudio ->
            val audioItem = EditedMediaItem.Builder(MediaItem.fromUri(selectedAudio))
                .setRemoveVideo(true)
                .build()
            sequences += EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
                .addItem(audioItem)
                .setIsLooping(loopAudio)
                .build()
        }
        val composition = Composition.Builder(sequences).build()
        val directory = File(context.cacheDir, "media_exports").apply { mkdirs() }
        val target = File(directory, "sazehban_video_${System.currentTimeMillis()}.mp4")
        val transformer = Transformer.Builder(context)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    exporting = false
                    progress = 100
                    val validation = validateMp4Output(target, audioUri != null)
                    outputFile = target.takeIf { validation.first }
                    status = if (validation.first) {
                        "خروجی MP4 ساخته و بررسی شد؛ ${validation.second}؛ حجم فایل: ${target.length() / 1024L} کیلوبایت."
                    } else {
                        target.delete()
                        "خروجی از کنترل کیفیت عبور نکرد: ${validation.second}"
                    }
                }
                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException
                ) {
                    exporting = false
                    status = "ساخت ویدئو ناموفق بود: ${exportException.message ?: "خطای موتور تدوین"}"
                    target.delete()
                }
            })
            .build()
        try {
            transformer.start(composition, target.absolutePath)
            scope.launch {
                val holder = ProgressHolder()
                while (exporting) {
                    val state = runCatching { transformer.getProgress(holder) }.getOrDefault(Transformer.PROGRESS_STATE_NOT_STARTED)
                    if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                        progress = holder.progress.coerceIn(0, 99)
                    }
                    delay(500)
                }
            }
        } catch (error: Exception) {
            exporting = false
            target.delete()
            status = "شروع تدوین ناموفق بود: ${error.message ?: "خطای نامشخص"}"
        }
    }


    fun compileScenario() {
        val text = scenario.trim()
        if (text.isBlank()) {
            status = "سناریو را وارد کنید تا به صحنه‌های قابل ویرایش تبدیل شود."
            return
        }
        runCatching {
            CreativeScriptPlanner.compile(
                CreativeScriptBrief(
                    title = projectName.ifBlank { "پروژه رسانه‌ای سازه‌بان" },
                    script = text,
                    targetDurationSeconds = 60,
                    framesPerSecond = 30,
                    width = 1280,
                    height = 720
                )
            )
        }.onSuccess { plan ->
            plannedScenes = plan.scenes
            val validSceneIds = plan.scenes.map { "scene-${it.index}" }.toSet()
            sceneContinuity = sceneContinuity.filter { it.sceneId in validSceneIds } +
                plan.scenes.filter { scene -> sceneContinuity.none { it.sceneId == "scene-${scene.index}" } }
                    .map { scene -> CreativeSceneContinuity("scene-${scene.index}", emptyList(), null, emptyList()) }
            plannerWarnings = plan.warnings
            status = "${plan.scenes.size} صحنه استخراج شد؛ پیوستگی هر صحنه را در دفتر داستان تنظیم کنید."
        }.onFailure {
            status = "ساخت برنامه صحنه ناموفق بود: ${it.message ?: "ورودی نامعتبر"}"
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
                    "با چند تصویر، یک فایل صوتی و متن گویندگی، ویدئوی MP4 بسازید؛ تدوین روی همین گوشی انجام می‌شود.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }
        Card {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("کارگردانی سناریو · ساخت برنامه صحنه", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = scenario,
                    onValueChange = { scenario = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 4,
                    label = { Text("سناریوی فیلم یا توضیح صحنه‌ها") },
                    placeholder = { Text("داستان را بنویسید؛ هر بخش را می‌توانید با «صحنه ۱: ...» جدا کنید.") }
                )
                Button(onClick = { compileScenario() }, enabled = !exporting && scenario.isNotBlank()) {
                    Text("تبدیل سناریو به برنامه صحنه")
                }
                if (plannedScenes.isNotEmpty()) {
                    Text("${plannedScenes.size} صحنه برنامه‌ریزی‌شده", style = MaterialTheme.typography.titleSmall)
                    plannedScenes.forEach { scene ->
                        val sceneId = "scene-${scene.index}"
                        val sceneData = sceneContinuity.firstOrNull { it.sceneId == sceneId }
                            ?: CreativeSceneContinuity(sceneId, emptyList(), null, emptyList())
                        Card {
                            Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("${scene.index}. ${scene.heading}", style = MaterialTheme.typography.titleSmall)
                                Text("${scene.durationMs / 1000}s · ${scene.visualDirection}", style = MaterialTheme.typography.bodySmall)
                                Text(scene.narration.take(220), style = MaterialTheme.typography.bodySmall)
                                if (bibleCharacters.isNotEmpty()) {
                                    Text("شخصیت‌های حاضر", style = MaterialTheme.typography.labelLarge)
                                    bibleCharacters.forEach { character ->
                                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                            Checkbox(
                                                checked = character.id in sceneData.characterIds,
                                                onCheckedChange = { checked ->
                                                    val ids = if (checked) sceneData.characterIds + character.id
                                                        else sceneData.characterIds - character.id
                                                    val wardrobes = sceneData.wardrobeByCharacterId.toMutableMap()
                                                    if (!checked) wardrobes.remove(character.id)
                                                    val updated = sceneData.copy(
                                                        characterIds = ids.distinct(),
                                                        wardrobeByCharacterId = wardrobes
                                                    )
                                                    sceneContinuity = sceneContinuity.filterNot { it.sceneId == sceneId } + updated
                                                }
                                            )
                                            Text(character.displayName)
                                        }
                                        if (character.id in sceneData.characterIds && !character.defaultWardrobe.isNullOrBlank()) {
                                            OutlinedTextField(
                                                value = sceneData.wardrobeByCharacterId[character.id] ?: character.defaultWardrobe.orEmpty(),
                                                onValueChange = { wardrobe ->
                                                    val map = sceneData.wardrobeByCharacterId.toMutableMap()
                                                    if (wardrobe.isBlank()) map.remove(character.id) else map[character.id] = wardrobe
                                                    val updated = sceneData.copy(wardrobeByCharacterId = map)
                                                    sceneContinuity = sceneContinuity.filterNot { it.sceneId == sceneId } + updated
                                                },
                                                modifier = Modifier.fillMaxWidth(),
                                                label = { Text("لباس این صحنه · ${character.displayName}") },
                                                singleLine = true
                                            )
                                        }
                                    }
                                }
                                if (bibleLocations.isNotEmpty()) {
                                    var locationMenuExpanded by remember(sceneId) { mutableStateOf(false) }
                                    Text("مکان صحنه", style = MaterialTheme.typography.labelLarge)
                                    Box {
                                        TextButton(onClick = { locationMenuExpanded = true }) {
                                            Text(bibleLocations.firstOrNull { it.id == sceneData.locationId }?.displayName ?: "انتخاب مکان")
                                        }
                                        DropdownMenu(expanded = locationMenuExpanded, onDismissRequest = { locationMenuExpanded = false }) {
                                            DropdownMenuItem(text = { Text("بدون مکان مشخص") }, onClick = {
                                                val updated = sceneData.copy(locationId = null)
                                                sceneContinuity = sceneContinuity.filterNot { it.sceneId == sceneId } + updated
                                                locationMenuExpanded = false
                                            })
                                            bibleLocations.forEach { location ->
                                                DropdownMenuItem(text = { Text(location.displayName) }, onClick = {
                                                    val updated = sceneData.copy(locationId = location.id)
                                                    sceneContinuity = sceneContinuity.filterNot { it.sceneId == sceneId } + updated
                                                    locationMenuExpanded = false
                                                })
                                            }
                                        }
                                    }
                                }
                                if (bibleProps.isNotEmpty()) {
                                    Text("اشیای کلیدی حاضر", style = MaterialTheme.typography.labelLarge)
                                    bibleProps.forEach { prop ->
                                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                            Checkbox(
                                                checked = prop.id in sceneData.propIds,
                                                onCheckedChange = { checked ->
                                                    val ids = if (checked) sceneData.propIds + prop.id else sceneData.propIds - prop.id
                                                    val updated = sceneData.copy(propIds = ids.distinct())
                                                    sceneContinuity = sceneContinuity.filterNot { it.sceneId == sceneId } + updated
                                                }
                                            )
                                            Text(prop.displayName)
                                        }
                                    }
                                }
                                val issues = runCatching {
                                    CreativeContinuityEngine.validateScene(currentStoryBible, sceneData)
                                }.getOrElse { emptyList() }
                                issues.forEach { issue ->
                                    Text(
                                        "${if (issue.severity == CreativeContinuitySeverity.BLOCKING) "خطا" else "هشدار"}: ${issue.message}",
                                        color = if (issue.severity == CreativeContinuitySeverity.BLOCKING)
                                            MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                                if (issues.isEmpty()) Text("ارجاعات این صحنه با دفتر داستان سازگار است.", style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                    plannerWarnings.forEach { warning ->
                        Text("نکته: $warning", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Text(
                    "برنامه صحنه، ساختار کارگردانی است؛ برای رندر تصویری هر نما هنوز باید تصویر/ویدئوی مرجع انتخاب یا موتور مولد نصب و فعال شود.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Card {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("دفتر داستان و پیوستگی پروژه", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(value = storyBibleTitle, onValueChange = { storyBibleTitle = it },
                    modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("عنوان دفتر داستان") })
                OutlinedTextField(value = storyBibleRulesText, onValueChange = { storyBibleRulesText = it },
                    modifier = Modifier.fillMaxWidth(), minLines = 3, label = { Text("قوانین ثابت جهان داستان") })
                HorizontalDivider()
                Text("افزودن شخصیت", style = MaterialTheme.typography.titleSmall)
                OutlinedTextField(value = newCharacterName, onValueChange = { newCharacterName = it },
                    modifier = Modifier.fillMaxWidth(), label = { Text("نام شخصیت") }, singleLine = true)
                OutlinedTextField(value = newCharacterAppearance, onValueChange = { newCharacterAppearance = it },
                    modifier = Modifier.fillMaxWidth(), label = { Text("چهره و ویژگی‌های ثابت") }, minLines = 2)
                OutlinedTextField(value = newCharacterWardrobe, onValueChange = { newCharacterWardrobe = it },
                    modifier = Modifier.fillMaxWidth(), label = { Text("لباس پیش‌فرض شخصیت (اختیاری)") }, minLines = 1)
                OutlinedTextField(value = newCharacterVoiceProfile, onValueChange = { newCharacterVoiceProfile = it },
                    modifier = Modifier.fillMaxWidth(), label = { Text("شناسه پروفایل صدا (اختیاری)") }, singleLine = true)
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(checked = newCharacterWardrobeLocked, onCheckedChange = { newCharacterWardrobeLocked = it })
                    Text("لباس پیش‌فرض در پیوستگی داستان قفل شود")
                }
                Button(onClick = {
                    val name = newCharacterName.trim()
                    val appearance = newCharacterAppearance.trim()
                    if (name.isNotBlank() && appearance.isNotBlank() && bibleCharacters.size < 100) {
                        val wardrobe = newCharacterWardrobe.trim().ifBlank { null }
                        bibleCharacters = bibleCharacters + CreativeCharacterProfile(
                            id = UUID.randomUUID().toString(),
                            displayName = name,
                            canonicalAppearance = appearance,
                            voiceProfileId = newCharacterVoiceProfile.trim().ifBlank { null },
                            defaultWardrobe = wardrobe,
                            lockedTraits = if (newCharacterWardrobeLocked && wardrobe != null) setOf("wardrobe") else emptySet()
                        )
                        newCharacterName = ""; newCharacterAppearance = ""; newCharacterWardrobe = ""
                        newCharacterVoiceProfile = ""; newCharacterWardrobeLocked = false
                    } else status = "نام و ویژگی‌های شخصیت را وارد کنید؛ سقف ۱۰۰ شخصیت است."
                }) { Text("ثبت شخصیت") }
                bibleCharacters.forEachIndexed { index, item ->
                    Card {
                        Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            OutlinedTextField(value = item.displayName, onValueChange = { value ->
                                bibleCharacters = bibleCharacters.toMutableList().also { it[index] = item.copy(displayName = value) }
                            }, modifier = Modifier.fillMaxWidth(), label = { Text("نام") }, singleLine = true)
                            OutlinedTextField(value = item.canonicalAppearance, onValueChange = { value ->
                                bibleCharacters = bibleCharacters.toMutableList().also { it[index] = item.copy(canonicalAppearance = value) }
                            }, modifier = Modifier.fillMaxWidth(), label = { Text("ویژگی‌های ثابت") }, minLines = 2)
                            OutlinedTextField(value = item.defaultWardrobe.orEmpty(), onValueChange = { value ->
                                val wardrobe = value.ifBlank { null }
                                bibleCharacters = bibleCharacters.toMutableList().also {
                                    it[index] = item.copy(
                                        defaultWardrobe = wardrobe,
                                        lockedTraits = if (wardrobe != null && "wardrobe" in item.lockedTraits) item.lockedTraits else item.lockedTraits - "wardrobe"
                                    )
                                }
                            }, modifier = Modifier.fillMaxWidth(), label = { Text("لباس پیش‌فرض") }, minLines = 1)
                            OutlinedTextField(value = item.voiceProfileId.orEmpty(), onValueChange = { value ->
                                bibleCharacters = bibleCharacters.toMutableList().also { it[index] = item.copy(voiceProfileId = value.ifBlank { null }) }
                            }, modifier = Modifier.fillMaxWidth(), label = { Text("شناسه پروفایل صدا") }, singleLine = true)
                            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Checkbox(
                                    checked = "wardrobe" in item.lockedTraits,
                                    onCheckedChange = { checked ->
                                        bibleCharacters = bibleCharacters.toMutableList().also {
                                            it[index] = item.copy(lockedTraits = if (checked && !item.defaultWardrobe.isNullOrBlank())
                                                item.lockedTraits + "wardrobe" else item.lockedTraits - "wardrobe")
                                        }
                                    },
                                    enabled = !item.defaultWardrobe.isNullOrBlank()
                                )
                                Text("قفل لباس برای پیوستگی")
                            }
                            TextButton(onClick = {
                                bibleCharacters = bibleCharacters.filterNot { it.id == item.id }
                                sceneContinuity = sceneContinuity.map { scene ->
                                    scene.copy(
                                        characterIds = scene.characterIds - item.id,
                                        wardrobeByCharacterId = scene.wardrobeByCharacterId - item.id
                                    )
                                }
                            }) { Text("حذف شخصیت") }
                        }
                    }
                }
                HorizontalDivider()
                Text("افزودن مکان", style = MaterialTheme.typography.titleSmall)
                OutlinedTextField(value = newLocationName, onValueChange = { newLocationName = it },
                    modifier = Modifier.fillMaxWidth(), label = { Text("نام مکان") }, singleLine = true)
                OutlinedTextField(value = newLocationDescription, onValueChange = { newLocationDescription = it },
                    modifier = Modifier.fillMaxWidth(), label = { Text("توصیف ثابت مکان") }, minLines = 2)
                Button(onClick = {
                    val name = newLocationName.trim()
                    val description = newLocationDescription.trim()
                    if (name.isNotBlank() && description.isNotBlank() && bibleLocations.size < 100) {
                        bibleLocations = bibleLocations + CreativeLocationProfile(UUID.randomUUID().toString(), name, description)
                        newLocationName = ""; newLocationDescription = ""
                    } else status = "نام و توصیف مکان را وارد کنید؛ سقف ۱۰۰ مکان است."
                }) { Text("ثبت مکان") }
                bibleLocations.forEachIndexed { index, item ->
                    Card {
                        Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            OutlinedTextField(value = item.displayName, onValueChange = { value ->
                                bibleLocations = bibleLocations.toMutableList().also { it[index] = item.copy(displayName = value) }
                            }, modifier = Modifier.fillMaxWidth(), label = { Text("نام مکان") }, singleLine = true)
                            OutlinedTextField(value = item.canonicalDescription, onValueChange = { value ->
                                bibleLocations = bibleLocations.toMutableList().also { it[index] = item.copy(canonicalDescription = value) }
                            }, modifier = Modifier.fillMaxWidth(), label = { Text("توصیف مکان") }, minLines = 2)
                            TextButton(onClick = {
                                bibleLocations = bibleLocations.filterNot { it.id == item.id }
                                sceneContinuity = sceneContinuity.map { scene ->
                                    if (scene.locationId == item.id) scene.copy(locationId = null) else scene
                                }
                            }) { Text("حذف مکان") }
                        }
                    }
                }
                HorizontalDivider()
                Text("افزودن شیء کلیدی", style = MaterialTheme.typography.titleSmall)
                OutlinedTextField(value = newPropName, onValueChange = { newPropName = it },
                    modifier = Modifier.fillMaxWidth(), label = { Text("نام شیء") }, singleLine = true)
                OutlinedTextField(value = newPropDescription, onValueChange = { newPropDescription = it },
                    modifier = Modifier.fillMaxWidth(), label = { Text("توصیف و مشخصات ثابت") }, minLines = 2)
                Button(onClick = {
                    val name = newPropName.trim()
                    val description = newPropDescription.trim()
                    if (name.isNotBlank() && description.isNotBlank() && bibleProps.size < 200) {
                        bibleProps = bibleProps + CreativePropProfile(UUID.randomUUID().toString(), name, description)
                        newPropName = ""; newPropDescription = ""
                    } else status = "نام و توصیف شیء را وارد کنید؛ سقف ۲۰۰ شیء است."
                }) { Text("ثبت شیء") }
                bibleProps.forEachIndexed { index, item ->
                    Card {
                        Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            OutlinedTextField(value = item.displayName, onValueChange = { value ->
                                bibleProps = bibleProps.toMutableList().also { it[index] = item.copy(displayName = value) }
                            }, modifier = Modifier.fillMaxWidth(), label = { Text("نام شیء") }, singleLine = true)
                            OutlinedTextField(value = item.canonicalDescription, onValueChange = { value ->
                                bibleProps = bibleProps.toMutableList().also { it[index] = item.copy(canonicalDescription = value) }
                            }, modifier = Modifier.fillMaxWidth(), label = { Text("توصیف شیء") }, minLines = 2)
                            TextButton(onClick = {
                                bibleProps = bibleProps.filterNot { it.id == item.id }
                                sceneContinuity = sceneContinuity.map { scene ->
                                    scene.copy(propIds = scene.propIds - item.id)
                                }
                            }) { Text("حذف شیء") }
                        }
                    }
                }
                Text("تغییرات دفتر داستان به‌صورت خودکار ذخیره می‌شوند. سقف مجاز: ۱۰۰ شخصیت، ۱۰۰ مکان و ۲۰۰ شیء.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                Text("مدت نمایش هر تصویر: ${secondsPerImage} ثانیه")
                Slider(
                    value = secondsPerImage.toFloat(),
                    onValueChange = { secondsPerImage = it.toInt().coerceIn(2, 15) },
                    valueRange = 2f..15f,
                    steps = 12,
                    enabled = !exporting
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
                Button(onClick = { createNarrationFile() }, enabled = !exporting && ttsReady && narration.isNotBlank()) {
                    Text("تبدیل متن به فایل صوتی فارسی")
                }
                OutlinedButton(
                    onClick = {
                        runCatching {
                            context.startActivity(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA))
                        }.onFailure {
                            status = "صفحه نصب بسته گفتار باز نشد؛ موتور گفتار را از تنظیمات گوشی بررسی کنید."
                        }
                    },
                    enabled = !exporting
                ) {
                    Text("بررسی و نصب بسته صدای فارسی")
                }
                OutlinedButton(onClick = { audioPicker.launch(arrayOf("audio/*")) }, enabled = !exporting) {
                    Text("انتخاب فایل صوتی یا موسیقی")
                }
                Text(
                    if (audioUri == null) "صدای جداگانه انتخاب نشده است."
                    else "یک فایل صوتی برای ترکیب با ویدئو انتخاب شده است.",
                    style = MaterialTheme.typography.bodySmall
                )
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(checked = loopAudio, onCheckedChange = { loopAudio = it }, enabled = !exporting)
                    Text("تکرار صدای پس‌زمینه تا پایان ویدئو (مناسب موسیقی)")
                }
                Text(
                    "پشتیبانی فارسی و کیفیت صدا به موتور TTS و بسته زبان نصب‌شده روی گوشی وابسته است. برای موسیقی، فقط از فایل‌هایی استفاده کنید که اجازه استفاده از آن‌ها را دارید.",
                    style = MaterialTheme.typography.bodySmall
                )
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
                    Text("پیشرفت تقریبی: $progress٪")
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
                Text(draftStatus, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text(
            "محدودیت شفاف: این موتور، تدوین ویدئوی واقعی از تصاویر و صدا را به‌صورت داخلی انجام می‌دهد؛ تولید مولد ویدئو از متن یا تبدیل یک عکس به حرکت سینمایی، هنوز موتور جداگانه و سازگار با سخت‌افزار یا سرویس استنتاجی لازم دارد.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
