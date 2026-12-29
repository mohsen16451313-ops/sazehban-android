package ir.sazehban.app

/**
 * Conservative Persian request classifier for the single-prompt assistant.
 * It routes only creation requests; explanatory questions about media stay in chat.
 */
internal object AssistantRequestIntent {
    enum class Type { CHAT, IMAGE, VIDEO, GIF }

    fun detect(raw: String): Type {
        val text = normalize(raw)
        if (text.isBlank()) return Type.CHAT

        val asksToCreate = CREATE_ACTION.containsMatchIn(text)
        if (!asksToCreate) return Type.CHAT

        val mentionsGif = GIF_MEDIA.containsMatchIn(text)
        val mentionsVideo = VIDEO_MEDIA.containsMatchIn(text)
        val mentionsImage = IMAGE_MEDIA.containsMatchIn(text)

        return when {
            mentionsGif -> Type.GIF
            mentionsVideo -> Type.VIDEO
            mentionsImage -> Type.IMAGE
            else -> Type.CHAT
        }
    }

    private fun normalize(value: String): String = value
        .lowercase()
        .replace('ي', 'ی')
        .replace('ك', 'ک')
        .replace(Regex("[\\u064B-\\u065F\\u0670]"), "")
        .replace(Regex("\\s+"), " ")
        .trim()

    private val CREATE_ACTION = Regex(
        "(بساز|بسازید|تولید\\s*کن|درست\\s*کن|ایجاد\\s*کن|طراحی\\s*کن|رندر\\s*(?:بگیر|بساز|کن)|\\bcreate\\b|\\bgenerate\\b|\\bmake\\b|\\bdesign\\b|\\brender\\b)"
    )
    private val GIF_MEDIA = Regex("(گیف|gif)")
    private val VIDEO_MEDIA = Regex("(فیلم|ویدئو|ویدیو|انیمیشن|کلیپ|موشن)")
    private val IMAGE_MEDIA = Regex("(تصویر|عکس|پوستر|طرح\\s*گرافیکی|رندر(?:\\s*تصویری)?|نمای\\s*(?:ساختمان|معماری)|طراحی\\s*نما|طرح\\s*سه\\s*بعدی|مدل\\s*سه\\s*بعدی|illustration|image|photo|poster)")
}
