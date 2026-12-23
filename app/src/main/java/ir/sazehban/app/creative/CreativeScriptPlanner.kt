package ir.sazehban.app.creative

/**
 * Deterministic, fully local first-pass scenario compiler.
 *
 * It turns a user brief into an editable scene/narration plan without a network
 * provider. It does not pretend to generate photorealistic video: visual assets
 * must be supplied by the local renderer/model pipeline in later stages.
 */
data class CreativeScriptBrief(
    val title: String,
    val script: String,
    val targetDurationSeconds: Int = 60,
    val framesPerSecond: Int = 30,
    val width: Int = 1920,
    val height: Int = 1080
)

data class CreativePlannedScene(
    val index: Int,
    val heading: String,
    val narration: String,
    val visualDirection: String,
    val durationMs: Long,
    val startMs: Long
)

data class CreativeScriptPlan(
    val title: String,
    val width: Int,
    val height: Int,
    val framesPerSecond: Int,
    val scenes: List<CreativePlannedScene>,
    val totalDurationMs: Long,
    val warnings: List<String>
)

object CreativeScriptPlanner {
    private val headingPattern = Regex("(?m)^\\s*(?:صحنه|سکانس|scene)\\s*[0-9۰-۹٠-٩]*\\s*[:：-]\\s*(.+)$", RegexOption.IGNORE_CASE)

    fun compile(brief: CreativeScriptBrief): CreativeScriptPlan {
        require(brief.title.isNotBlank()) { "عنوان فیلم خالی است." }
        require(brief.script.isNotBlank()) { "سناریو خالی است." }
        require(brief.targetDurationSeconds in 5..3600) { "مدت هدف باید بین ۵ ثانیه تا یک ساعت باشد." }
        require(brief.framesPerSecond in 24..60) { "نرخ فریم باید بین ۲۴ تا ۶۰ باشد." }
        require(brief.width in 320..3840 && brief.height in 320..2160 &&
            brief.width % 2 == 0 && brief.height % 2 == 0) { "ابعاد خروجی پشتیبانی نمی‌شود." }

        val normalized = brief.script.replace("\r\n", "\n").trim()
        val explicit = headingPattern.findAll(normalized).toList()
        val chunks = if (explicit.isNotEmpty()) {
            val intro = normalized.substring(0, explicit.first().range.first).trim()
            val explicitScenes = explicit.mapIndexed { i, match ->
                val bodyStart = match.range.last + 1
                val bodyEnd = explicit.getOrNull(i + 1)?.range?.first ?: normalized.length
                val body = normalized.substring(bodyStart, bodyEnd).trim()
                val heading = match.groupValues[1].trim()
                heading to body
            }.filter { it.second.isNotBlank() }
            (if (intro.isNotBlank()) listOf("مقدمه" to intro) else emptyList()) + explicitScenes
        } else {
            normalized.split(Regex("\\n\\s*\\n+"))
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .mapIndexed { i, text -> "بخش ${i + 1}" to text }
        }

        val paragraphs = if (chunks.isEmpty()) listOf("صحنه ۱" to normalized) else chunks
        val words = paragraphs.map { it.second.split(Regex("\\s+")).size.coerceAtLeast(1) }
        val totalWords = words.sum().coerceAtLeast(1)
        val requestedMs = brief.targetDurationSeconds * 1000L
        val speechEstimateMs = (totalWords * 360L).coerceAtLeast(brief.targetDurationSeconds * 650L)
        val plannedMs = maxOf(requestedMs, speechEstimateMs)
        var cursor = 0L
        val scenes = paragraphs.mapIndexed { index, pair ->
            val weight = words[index].toDouble() / totalWords
            val duration = (plannedMs * weight).toLong().coerceAtLeast(2500L)
            val text = pair.second
            val direction = inferVisualDirection(text)
            CreativePlannedScene(index + 1, pair.first, text, direction, duration, cursor).also {
                cursor += duration
            }
        }
        val warnings = buildList {
            if (speechEstimateMs > requestedMs) add("مدت درخواستی برای خوانش طبیعی متن کافی نیست؛ زمان به ${speechEstimateMs / 1000L} ثانیه افزایش یافت.")
            if (explicit.isEmpty()) add("سناریو تیتر صحنهٔ صریح نداشت؛ پاراگراف‌ها به صحنه تبدیل شدند و قابل ویرایش‌اند.")
            add("این مرحله فقط سناریو و زمان‌بندی را به‌صورت آفلاین می‌سازد؛ تولید تصویر/ویدئوی مولد و صدای عصبی نیازمند مدل‌های محلی مستقل است.")
        }
        return CreativeScriptPlan(brief.title.trim(), brief.width, brief.height,
            brief.framesPerSecond, scenes, cursor, warnings)
    }

    private fun inferVisualDirection(text: String): String {
        val lower = text.lowercase()
        val camera = when {
            listOf("نمای نزدیک", "کلوزآپ", "چهره", "جزئیات").any(lower::contains) -> "نمای نزدیک با حرکت آرام دوربین"
            listOf("نمای هوایی", "از بالا", "شهر", "محوطه", "منظره").any(lower::contains) -> "نمای باز یا هوایی با حرکت نرم دوربین"
            listOf("حرکت", "ورود", "خروج", "راه می‌رود", "می‌دود").any(lower::contains) -> "نمای تعقیبی با حرکت سوژه"
            else -> "نمای متوسط سینمایی با حرکت تدریجی دوربین"
        }
        return "$camera؛ عناصر بصری باید با محتوای همین صحنه و پیوستگی صحنه‌های مجاور هماهنگ باشند."
    }
}
