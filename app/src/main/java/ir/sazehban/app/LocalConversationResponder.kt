package ir.sazehban.app

import java.util.Locale

/**
 * Small deterministic fallback for basic conversational turns when no generative
 * language model is installed. It intentionally does not pretend to answer general
 * knowledge or project questions.
 */
internal object LocalConversationResponder {
    fun reply(input: String): String? {
        val normalized = input
            .replace('ي', 'ی')
            .replace('ك', 'ک')
            .replace('\u200c', ' ')
            .replace(Regex("[\\u064B-\\u065F\\u0670]"), "")
            .replace(Regex("[\\u200e\\u200f\\u202a-\\u202e\\u2066-\\u2069]"), "")
            .lowercase(Locale.ROOT)
            .replace(Regex("[؟?!،,.؛:]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        if (normalized.isBlank()) return null

        return when {
            normalized.matches(Regex("^(سلام|سلام علیکم|درود|صبح بخیر|عصر بخیر|شب بخیر)(\\s+.*)?$")) ||
                normalized.startsWith("سلام خوبی") ||
                normalized.startsWith("سلام حال") -> greetingReply()
            normalized.matches(Regex("^(خوبی|خوب هستی|حالت چطوره|حال شما چطوره|چه خبر)(\\s+.*)?$")) ->
                "ممنون از احوال‌پرسی. آماده‌ام درخواستت را بررسی کنم. 😊"
            normalized.matches(Regex("^(ممنون|متشکرم|مرسی|سپاس|دستت درد نکنه)(\\s+.*)?$")) ->
                "خواهش می‌کنم. اگر درخواست مشخصی داری، بنویس تا بررسی کنم."
            normalized.matches(Regex("^(خداحافظ|فعلا|بدرود|خدانگهدار)(\\s+.*)?$")) ->
                "خدانگهدار. گفت‌وگوی فعلی در تاریخچه همین دستگاه باقی می‌ماند."
            normalized.contains("چه کار") && (
                normalized.contains("میتونی") || normalized.contains("می تونی") || normalized.contains("می توانی") ||
                    normalized.contains("انجام میدی") || normalized.contains("بلدی")
                ) -> capabilitiesReply()
            else -> null
        }
    }

    private fun greetingReply() =
        "سلام! ممنون از احوال‌پرسی. آماده‌ام کمک کنم. 😊\n\n" +
            "می‌توانی درخواستت را درباره پروژه، هزینه‌ها، قراردادها، اسناد، خرید، انبار یا گزارش‌ها مطرح کنی. " +
            "اگر مدل زبانی مولد نصب نشده باشد، پاسخ‌گویی عمومی و آزاد محدود است؛ در این حالت سازه‌بان نباید پاسخ حدسی بسازد."

    private fun capabilitiesReply() =
        "در این نسخه می‌توانم فرمان‌های فارسی پشتیبانی‌شده را تشخیص بدهم، اطلاعات مجاز پروژه را از داده‌های محلی بخوانم، " +
            "سوابق و اسناد موجود را بررسی کنم و برای برخی عملیات مالی پیش‌نویس قابل بازبینی آماده کنم. " +
            "ثبت یا تغییر حساس بدون تأیید لازم انجام نمی‌شود. پاسخ‌گویی عمومی پیشرفته به مدل زبانی مولد نیاز دارد."
}
