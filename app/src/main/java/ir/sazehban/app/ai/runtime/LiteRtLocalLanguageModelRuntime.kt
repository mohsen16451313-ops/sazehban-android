package ir.sazehban.app.ai.runtime

import android.app.ActivityManager
import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import com.google.ai.edge.litertlm.Tool
import com.google.ai.edge.litertlm.ToolParam
import com.google.ai.edge.litertlm.ToolSet
import com.google.ai.edge.litertlm.tool
import ir.sazehban.app.data.AiChatMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.Locale

/** Only exposes bounded, read-only evidence to the local model. */
class SazehbanReadOnlyToolSet(
    private val projectEvidence: String,
    private val specialistReports: String
) : ToolSet {
    @Tool(description = "Search the already-loaded, read-only project evidence. Never changes records.")
    fun searchProjectEvidence(
        @ToolParam(description = "A short Persian or English search phrase") query: String
    ): Map<String, Any> {
        val terms = query.lowercase(Locale.ROOT).split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 1 }.toSet()
        val matches = projectEvidence.lineSequence()
            .filter { line -> terms.isEmpty() || terms.any { line.lowercase(Locale.ROOT).contains(it) } }
            .take(12)
            .toList()
        return mapOf("readOnly" to true, "matches" to matches, "count" to matches.size)
    }

    @Tool(description = "Return the specialist analysis already prepared by Sazehban. Read-only.")
    fun getSpecialistReports(): String = specialistReports.take(12_000)
}

/**
 * Provider-independent inference boundary. LiteRT-LM is a replaceable local
 * runtime; project data access and permission checks remain outside this class.
 */
class LiteRtLocalLanguageModelRuntime(context: Context) : AutoCloseable {
    private val appContext = context.applicationContext
    private val mutex = Mutex()
    private var engine: Engine? = null
    private var loadedModelPath: String? = null
    @Volatile private var activeBackend = "NOT_INITIALIZED"
    private val verifiedHashes = mutableSetOf<String>()

    fun backendStatusText(): String = when (activeBackend) {
        "GPU" -> "GPU دستگاه"
        "CPU" -> "CPU دستگاه (جایگزین امن GPU)"
        else -> "موتور محلی هنوز راه‌اندازی نشده"
    }

    private fun initializeWithPreferredBackend(path: String): Engine {
        var gpuFailure: Throwable? = null
        var gpuCandidate: Engine? = null
        try {
            gpuCandidate = Engine(
                EngineConfig(
                    modelPath = path,
                    backend = Backend.GPU(),
                    cacheDir = appContext.cacheDir.absolutePath
                )
            )
            gpuCandidate.initialize()
            activeBackend = "GPU"
            return gpuCandidate
        } catch (error: Exception) {
            runCatching { gpuCandidate?.close() }
            gpuFailure = error
        } catch (error: LinkageError) {
            runCatching { gpuCandidate?.close() }
            gpuFailure = error
        }

        var cpuCandidate: Engine? = null
        try {
            cpuCandidate = Engine(
                EngineConfig(
                    modelPath = path,
                    backend = Backend.CPU(),
                    cacheDir = appContext.cacheDir.absolutePath
                )
            )
            cpuCandidate.initialize()
            activeBackend = "CPU"
            return cpuCandidate
        } catch (cpuError: Exception) {
            runCatching { cpuCandidate?.close() }
            activeBackend = "NOT_INITIALIZED"
            throw IllegalStateException(
                "راه‌اندازی مدل محلی با GPU و CPU ناموفق بود؛ سازگاری مدل و حافظه دستگاه را بررسی کنید.",
                cpuError
            ).also { failure -> gpuFailure?.let(failure::addSuppressed) }
        } catch (cpuError: LinkageError) {
            runCatching { cpuCandidate?.close() }
            activeBackend = "NOT_INITIALIZED"
            throw IllegalStateException(
                "کتابخانه بومی موتور محلی روی این دستگاه در دسترس نیست.",
                cpuError
            ).also { failure -> gpuFailure?.let(failure::addSuppressed) }
        }
    }

    suspend fun generate(
        model: InstalledLocalAiModel,
        systemInstruction: String,
        prompt: String,
        history: List<AiChatMessage>,
        projectEvidence: String,
        specialistReports: String
    ): String = withContext(Dispatchers.IO) {
        require(model.file.isFile && model.file.length() == model.sizeBytes) {
            "فایل مدل محلی معتبر یا کامل نیست."
        }
        require(prompt.isNotBlank()) { "درخواست مدل خالی است." }

        mutex.withLock {
            verifyModelHash(model)
            checkDeviceMemory(model.descriptor)
            val path = model.file.absolutePath
            if (engine == null || loadedModelPath != path) {
                engine?.close()
                engine = null
                loadedModelPath = null
                val initialized = initializeWithPreferredBackend(path)
                engine = initialized
                loadedModelPath = path
            }

            // Keep the most recent readable messages in chronological order.
            // Filter on the List first: Kotlin Sequence has no takeLast operator.
            val previousMessages = history
                .filter { it.readable && it.content.isNotBlank() }
                .takeLast(12)
                .map { message ->
                    if (message.role == "USER") Message.user(message.content)
                    else Message.model(message.content)
                }

            val configuration = ConversationConfig(
                systemInstruction = Contents.of(systemInstruction),
                initialMessages = previousMessages,
                tools = listOf(tool(SazehbanReadOnlyToolSet(projectEvidence, specialistReports))),
                samplerConfig = SamplerConfig(topK = 40, topP = 0.9, temperature = 0.25),
                thinkingConfig = ThinkingConfig(enableThinking = false, thinkingTokenBudget = 0),
                maxOutputToken = 1024
            )
            val activeEngine = requireNotNull(engine)
            activeEngine.createConversation(configuration).use { conversation ->
                conversation.sendMessage(prompt).toString().trim().ifBlank {
                    throw IllegalStateException("مدل پاسخی تولید نکرد؛ دوباره تلاش کنید.")
                }
            }
        }
    }

    private fun verifyModelHash(model: InstalledLocalAiModel) {
        val cacheKey = model.file.absolutePath + ":" + model.sha256
        if (cacheKey in verifiedHashes) return
        val digest = MessageDigest.getInstance("SHA-256")
        model.file.inputStream().buffered().use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 0xff) }
        require(actual.equals(model.sha256, ignoreCase = true)) {
            "صحت فایل مدل تأیید نشد؛ فایل را دوباره از منبع رسمی وارد کنید."
        }
        verifiedHashes += cacheKey
    }

    private fun checkDeviceMemory(descriptor: SazehbanLocalModelDescriptor) {
        val manager = appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memory = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(memory)
        require(memory.totalMem >= descriptor.minRecommendedRamBytes) {
            "این مدل برای گوشی دارای RAM کمتر از حد توصیه‌شده مناسب نیست؛ مدل کوچک‌تر را انتخاب کنید."
        }
        require(!memory.lowMemory && memory.availMem >= descriptor.minAvailableRamBytes) {
            "حافظه آزاد گوشی برای اجرای امن این مدل کافی نیست؛ مدل کوچک‌تر را انتخاب کنید یا بعداً دوباره تلاش کنید."
        }
    }

    override fun close() {
        runCatching { engine?.close() }
        engine = null
        loadedModelPath = null
        activeBackend = "NOT_INITIALIZED"
        verifiedHashes.clear()
    }
}
