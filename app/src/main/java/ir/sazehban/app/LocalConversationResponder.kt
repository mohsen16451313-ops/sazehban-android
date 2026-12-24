package ir.sazehban.app

import java.util.Locale

/**
 * Deterministic conversation fallback used only when no generative model is installed.
 * It handles a small set of social/onboarding turns and never impersonates a general LLM.
 */
internal object LocalConversationResponder {
    fun reply(input: String): String? {
        val normalized = input
            .replace('ي', 'ی')
            .replace('ك', 'ک')
            .replace('‌', ' ')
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
            isGettingToKnowRequest(normalized) -> gettingToKnowReply()
            normalized.contains("چه چیز") && (normalized.contains("بگم") || normalized.contains("بدونم")) ||
                normalized.contains("از کجا شروع") || normalized == "چی بگم" -> profilePromptReply()
            normalized.contains("چه کار") && (
                normalized.contains("میتونی") || normalized.contains("می تونی") || normalized.contains("می توانی") ||
                    normalized.contains("انجام میدی") || normalized.contains("بلدی")
                ) -> capabilitiesReply()
            normalized.contains("منو میشناسی") || normalized.contains("من را میشناسی") ||
                normalized.contains("منو می شناسی") || normalized.contains("من را می شناسی") ->
                "فعلاً فقط چیزهایی را می‌دانم که در همین گفتگو یا اطلاعات ذخیره‌شده و در دسترس برنامه ثبت شده باشد. نمی‌خواهم درباره شما حدس بزنم. اگر مایل هستید، می‌توانیم از نقش کاری و موضوعات موردعلاقه‌تان شروع کنیم."
            else -> null
        }
    }

    private fun isGettingToKnowRequest(text: String): Boolean {
        val asksToKnow = text.contains("منو بشناس") || text.contains("من را بشناس") ||
            text.contains("منو بشناسی") || text.contains("من را بشناسی") ||
            text.contains("با من آشنا") || text.contains("اول منو") || text.contains("اول من را")
        return asksToKnow && (text.contains("ابتدا") || text.contains("اول") ||
            text.contains("میخوام") || text.contains("می خواهم") || text.contains("باید"))
    }

    private fun greetingReply() =
        "سلام! ممنون از احوال‌پرسی. آماده‌ام کمک کنم. 😊\n\n" +
            "می‌توانی درخواستت را درباره پروژه، هزینه‌ها، قراردادها، اسناد، خرید، انبار یا گزارش‌ها مطرح کنی. " +
            "اگر مدل زبانی مولد نصب نشده باشد، پاسخ‌گویی عمومی و آزاد محدود است؛ در این حالت سازه‌بان نباید پاسخ حدسی بسازد."

    private fun gettingToKnowReply() =
        "حتماً؛ از اطلاعاتی شروع کنیم که برای کمک بهتر لازم است، نه اطلاعات خصوصی. 😊\n\n" +
            "۱) در سازه‌بان بیشتر چه نقشی داری؟ مثلاً مدیر پروژه، سازنده، پیمانکار یا کارشناس.\n" +
            "۲) معمولاً در چه نوع پروژه‌هایی کار می‌کنی؟\n" +
            "۳) دوست داری بیشتر در چه کارهایی کمکت کنم؟ مثل برنامه‌ریزی، برآورد، قرارداد، خرید، گزارش یا تحلیل اسناد.\n\n" +
            "می‌توانی هر مورد را جداگانه یا یک‌جا پاسخ بدهی. این پاسخ در همین گفت‌وگو ثبت می‌شود؛ ذخیره دائمی پروفایل فقط وقتی انجام می‌شود که قابلیت مربوطه در برنامه فعال و تأیید شده باشد."

    private fun profilePromptReply() =
        "برای شروع، فقط نقش کاری، نوع پروژه‌ها و سه کاری را که بیشتر از سازه‌بان انتظار داری بنویس. " +
            "اطلاعات حساس یا محرمانه لازم نیست."

    private fun capabilitiesReply() =
        "در این نسخه می‌توانم فرمان‌های فارسی پشتیبانی‌شده را تشخیص بدهم، اطلاعات مجاز پروژه را از داده‌های محلی بخوانم، " +
            "سوابق و اسناد موجود را بررسی کنم و برای برخی عملیات مالی پیش‌نویس قابل بازبینی آماده کنم. " +
            "ثبت یا تغییر حساس بدون تأیید لازم انجام نمی‌شود. پاسخ‌گویی عمومی پیشرفته به مدل زبانی مولد نیاز دارد."
}
