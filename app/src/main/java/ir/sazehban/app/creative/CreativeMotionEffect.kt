package ir.sazehban.app.creative

import android.graphics.Matrix
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.MatrixTransformation

/** Motion presets supported by the on-device MP4 renderer. */
enum class CreativeMotionPreset(val id: String, val label: String) {
    KEN_BURNS("ken_burns", "حرکت سینمایی ترکیبی"),
    ZOOM_IN("zoom_in", "نزدیک‌شدن آرام دوربین"),
    ZOOM_OUT("zoom_out", "عقب‌رفتن آرام دوربین"),
    PAN_LEFT_TO_RIGHT("pan_left_to_right", "حرکت دوربین از چپ به راست"),
    PAN_RIGHT_TO_LEFT("pan_right_to_left", "حرکت دوربین از راست به چپ"),
    PAN_BOTTOM_TO_TOP("pan_bottom_to_top", "حرکت دوربین از پایین به بالا"),
    PAN_TOP_TO_BOTTOM("pan_top_to_bottom", "حرکت دوربین از بالا به پایین");

    companion object {
        fun fromId(id: String): CreativeMotionPreset? = values().firstOrNull { it.id == id }
    }
}

/**
 * Produces a frame-time-dependent matrix, so a still image is rendered as a moving camera shot,
 * not as a static slideshow frame. Values are in normalized device coordinates.
 */
@OptIn(UnstableApi::class)
object CreativeMotionEffect {
    fun forPreset(preset: CreativeMotionPreset, durationMs: Long): MatrixTransformation {
        require(durationMs in 1_000L..240_000L) { "مدت صحنه برای حرکت دوربین معتبر نیست." }
        return MatrixTransformation { presentationTimeUs ->
            val raw = (presentationTimeUs.toDouble() / (durationMs * 1_000.0))
                .toFloat().coerceIn(0f, 1f)
            val progress = raw * raw * (3f - 2f * raw)

            val startScale: Float
            val endScale: Float
            val startX: Float
            val endX: Float
            val startY: Float
            val endY: Float
            when (preset) {
                CreativeMotionPreset.KEN_BURNS -> {
                    startScale = 1.06f; endScale = 1.14f
                    startX = -0.035f; endX = 0.035f
                    startY = 0.025f; endY = -0.025f
                }
                CreativeMotionPreset.ZOOM_IN -> {
                    startScale = 1.04f; endScale = 1.14f
                    startX = 0f; endX = 0f; startY = 0f; endY = 0f
                }
                CreativeMotionPreset.ZOOM_OUT -> {
                    startScale = 1.14f; endScale = 1.04f
                    startX = 0f; endX = 0f; startY = 0f; endY = 0f
                }
                CreativeMotionPreset.PAN_LEFT_TO_RIGHT -> {
                    startScale = 1.12f; endScale = 1.12f
                    startX = -0.075f; endX = 0.075f
                    startY = 0f; endY = 0f
                }
                CreativeMotionPreset.PAN_RIGHT_TO_LEFT -> {
                    startScale = 1.12f; endScale = 1.12f
                    startX = 0.075f; endX = -0.075f
                    startY = 0f; endY = 0f
                }
                CreativeMotionPreset.PAN_BOTTOM_TO_TOP -> {
                    startScale = 1.12f; endScale = 1.12f
                    startX = 0f; endX = 0f
                    startY = -0.075f; endY = 0.075f
                }
                CreativeMotionPreset.PAN_TOP_TO_BOTTOM -> {
                    startScale = 1.12f; endScale = 1.12f
                    startX = 0f; endX = 0f
                    startY = 0.075f; endY = -0.075f
                }
            }

            val scale = startScale + (endScale - startScale) * progress
            val translateX = startX + (endX - startX) * progress
            val translateY = startY + (endY - startY) * progress
            Matrix().apply {
                setScale(scale, scale)
                postTranslate(translateX, translateY)
            }
        }
    }
}
