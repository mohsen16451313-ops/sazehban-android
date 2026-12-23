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
import ir.sazehban.app.data.AiChatMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Provider-independent local inference boundary. LiteRT-LM is one replaceable
 * implementation; the app's business rules and data access stay outside it.
 */
class LiteRtLocalLanguageModelRuntime(context: Context) : AutoCloseable {
    private val appContext = context.applicationContext
    private val mutex = Mutex()
    private var engine: Engine? = null
    private var loadedModelPath: String? = null

    suspend fun generate(
        modelFile: File,
        systemInstruction: String,
        prompt: String,
        history: List<AiChatMessage>
    ): String = withContext(Dispatchers.IO) {
        require(modelFile.isFile && modelFile.length() in
            SazehbanLocalModelCatalog.MIN_FILE_BYTES..SazehbanLocalModelCatalog.MAX_FILE_BYTES) {
            "فایل مدل محلی معتبر یا کامل نیست."
        }
        require(prompt.isNotBlank()) { "درخواست مدل خالی است." }
        checkDeviceMemory()

        mutex.withLock {
            val path = modelFile.absolutePath
            if (engine == null || loadedModelPath != path) {
                engine?.close()
                engine = null
                loadedModelPath = null
                val candidate = Engine(
                    EngineConfig(
                        modelPath = path,
                        backend = Backend.CPU(),
                        cacheDir = appContext.cacheDir.absolutePath
                    )
                )
                try {
                    candidate.initialize()
                    engine = candidate
                    loadedModelPath = path
                } catch (error: Exception) {
                    candidate.close()
                    throw IllegalStateException(
                        "بارگذاری مدل محلی ناموفق بود؛ فضای حافظه یا سازگاری مدل را بررسی کنید.",
                        error
                    )
                }
            }

            val previousMessages = history.asSequence()
                .filter { it.readable && it.content.isNotBlank() }
                .takeLast(12)
                .map { message ->
                    if (message.role == "USER") Message.user(message.content)
                    else Message.model(message.content)
                }
                .toList()

            val configuration = ConversationConfig(
                systemInstruction = Contents.of(systemInstruction),
                initialMessages = previousMessages,
                samplerConfig = SamplerConfig(topK = 40, topP = 0.9, temperature = 0.25),
                thinkingConfig = ThinkingConfig(enableThinking = false, thinkingTokenBudget = 0),
                maxOutputToken = 1024
            )
            val activeEngine = requireNotNull(engine)
            activeEngine.createConversation(configuration).use { conversation ->
                conversation.sendMessage(prompt).text.trim().ifBlank {
                    throw IllegalStateException("مدل پاسخی تولید نکرد؛ دوباره تلاش کنید.")
                }
            }
        }
    }

    private fun checkDeviceMemory() {
        val manager = appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memory = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(memory)
        require(memory.totalMem >= SazehbanLocalModelCatalog.MIN_RECOMMENDED_RAM_BYTES) {
            "این مدل برای گوشی‌های دارای حداقل ۴ گیگابایت RAM طراحی شده است؛ موتور محلی سبک سازه‌بان در دسترس می‌ماند."
        }
        require(!memory.lowMemory && memory.availMem >= SazehbanLocalModelCatalog.MIN_AVAILABLE_RAM_BYTES) {
            "حافظه آزاد گوشی برای اجرای امن مدل کافی نیست؛ برنامه‌های غیرضروری را ببندید و دوباره تلاش کنید."
        }
    }

    override fun close() {
        runCatching { engine?.close() }
        engine = null
        loadedModelPath = null
    }
}
