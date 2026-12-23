package ir.sazehban.app.ai.runtime

/**
 * Curated on-device model catalog. The first supported model is intentionally
 * small enough for phones, Apache-2.0 licensed, and published in LiteRT-LM format.
 */
object SazehbanLocalModelCatalog {
    const val MODEL_ID = "qwen3-0.6b-int4"
    const val DISPLAY_NAME = "Qwen3 0.6B · INT4"
    const val FILE_NAME = "Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm"
    const val MODEL_CARD_URL = "https://huggingface.co/litert-community/Qwen3-0.6B"
    const val LICENSE = "Apache-2.0"
    const val ESTIMATED_SIZE_LABEL = "حدود ۳۲۸ مگابایت"
    const val MIN_FILE_BYTES = 250_000_000L
    const val MAX_FILE_BYTES = 400_000_000L
    const val MIN_RECOMMENDED_RAM_BYTES = 4L * 1024L * 1024L * 1024L
    const val MIN_AVAILABLE_RAM_BYTES = 1_200L * 1024L * 1024L

    fun isCandidate(fileName: String, sizeBytes: Long): Boolean =
        fileName == FILE_NAME && sizeBytes in MIN_FILE_BYTES..MAX_FILE_BYTES
}
