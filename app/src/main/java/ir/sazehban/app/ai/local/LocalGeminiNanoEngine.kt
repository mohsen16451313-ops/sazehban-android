package ir.sazehban.app.ai.local

import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import kotlinx.coroutines.flow.Flow

/**
 * On-device text generation through Android AICore / Gemini Nano.
 * Model availability is checked at runtime; this wrapper never pretends that
 * an unsupported phone has a local model installed.
 */
class LocalGeminiNanoEngine {
    private val model = Generation.getClient()

    suspend fun checkStatus(): Int = model.checkStatus()

    fun download(): Flow<DownloadStatus> = model.download()

    suspend fun generate(prompt: String): String {
        require(prompt.isNotBlank()) { "متن درخواست خالی است." }
        check(checkStatus() == FeatureStatus.AVAILABLE) {
            "مدل هوش مصنوعی محلی هنوز آماده نیست یا روی این دستگاه پشتیبانی نمی‌شود."
        }
        val response = model.generateContent(prompt)
        return response.candidates.firstOrNull()?.text?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("موتور محلی پاسخ متنی معتبری برنگرداند.")
    }

    fun close() = model.close()
}
