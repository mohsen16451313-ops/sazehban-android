package ir.sazehban.app

import android.content.Context

enum class SazehbanLanguage(val code: String, val nativeName: String, val isRtl: Boolean) {
    PERSIAN("fa", "فارسی", true),
    ARABIC("ar", "العربية", true),
    ENGLISH("en", "English", false);

    fun next(): SazehbanLanguage = when (this) {
        PERSIAN -> ARABIC
        ARABIC -> ENGLISH
        ENGLISH -> PERSIAN
    }

    fun text(persian: String, arabic: String, english: String): String = when (this) {
        PERSIAN -> persian
        ARABIC -> arabic
        ENGLISH -> english
    }

    companion object {
        fun fromCode(code: String?): SazehbanLanguage =
            entries.firstOrNull { it.code == code } ?: PERSIAN

        fun load(context: Context): SazehbanLanguage =
            fromCode(context.getSharedPreferences("sazehban_data", Context.MODE_PRIVATE)
                .getString("app_language", "fa"))

        fun save(context: Context, language: SazehbanLanguage) {
            context.getSharedPreferences("sazehban_data", Context.MODE_PRIVATE)
                .edit().putString("app_language", language.code).apply()
        }
    }
}
