package ir.sazehban.app

import java.util.Locale

/**
 * Deterministic fallback for a few local conversational and onboarding turns.
 * It must return null for unsupported factual/general questions; it is not an LLM.
 */
internal object LocalConversationResponder {
    fun reply(input: String, history: List<Pair<String, String>> = emptyList()): String? {
        val normalized = normalize(input)
        if (normalized.isBlank()) return null
        val normalizedHistory = history.map { it.first.uppercase(Locale.ROOT) to normalize(it.second) }
        val lastAssistant = normalizedHistory.lastOrNull { it.first == "ASSISTANT" }?.second.orEmpty()
        val onboardingStarted = normalizedHistory.any { (role, text) ->
            role == "ASSISTANT" && text.contains("در سازه بان بیشتر چه نقشی داری")
        }
        if (onboardingStarted && lastAssistant.contains("در سازه بان بیشتر چه نقشی داری")) {
            return "ممنون، نقش کاری‌ات را در همین گفتگو لحاظ می‌کنم. حالا بگو معمولاً روی چه نوع پروژه‌هایی کار می‌کنی؟ " +
                "مثلاً مسکونی، تجاری، عمرانی یا چند نوع مختلف."
        }
        if (onboardingStarted && lastAssistant.contains("چه نوع پروژه هایی کار می کنی")) {
            return "متوجه شدم. حالا مهم‌ترین کارهایی را که از سازه‌بان انتظار داری مشخص کن؛ " +
                "مثلاً برنامه‌ریزی، برآورد، قرارداد، خرید، کنترل اجرا یا گزارش‌گیری. می‌توانی چند مورد را نام ببری."
        }
        if (onboardingStarted && lastAssistant.contains("مهم ترین کارهایی را که از سازه بان انتظار داری")) {
            return "ممنون؛ خلاصه آشنایی اولیه در تاریخچه همین گفتگو ثبت شد. در این نسخه هنوز پروفایل دائمی از این پاسخ‌ها ساخته نمی‌شود. " +
                "هر زمان بخواهی می‌توانیم بر اساس همین اطلاعات در ادامه این گفتگو کار کنیم."
        }

        return when {
            normalized.matches(Regex("^(سلام|سلام علیکم|درود|صبح بخیر|عصر بخیر|شب بخیر)(\\s+.*)?$")) ||
                normalized.startsWith("سلام خوبی") || normalized.startsWith("سلام حال") -> greetingReply()
            normalized.matches(Regex("^(خوبی|خوب هستی|حالت چطوره|حال شما چطوره|چه خبر|چه خبرا|چه خبرها)(\\s+.*)?$")) ->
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
                "فعلاً فقط چیزهایی را می‌دانم که در همین گفتگو یا اطلاعات ذخیره‌شده و در دسترس برنامه ثبت شده باشد. نمی‌خواهم درباره شما حدس بزنم. " +
                    "اگر مایل هستید، می‌توانیم از نقش کاری و موضوعات موردعلاقه‌تان شروع کنیم."
            else -> null
        }
    }

    private fun normalize(value: String): String = value
        .replace('ي', 'ی').replace('ك', 'ک').replace('‌', ' ')
        .replace(Regex("[\\u064B-\\u065F\\u0670]"), "")
        .replace(Regex("[\\u200e\\u200f\\u202a-\\u202e\\u2066-\\u2069]"), "")
        .lowercase(Locale.ROOT)
        .replace(Regex("[؟?!،,.؛:]+"), " ")
        .replace(Regex("\\s+"), " ").trim()

    private fun isGettingToKnowRequest(text: String): Boolean {
        val asksToKnow = text.contains("منو بشناس") || text.contains("من را بشناس") ||
            text.contains("من رو بشناس") || text.contains("من رو بشناسی") ||
            text.contains("منو بشناسی") || text.contains("من را بشناسی") ||
            text.contains("با من آشنا") || text.contains("اول منو") ||
            text.contains("اول من را") || text.contains("اول من رو") ||
            text.contains("من رو ابتدا بشناس")
        return asksToKnow && (text.contains("ابتدا") || text.contains("اول") ||
            text.contains("میخوام") || text.contains("می خوام") || text.contains("می خواهم") || text.contains("باید"))
    }

    private fun greetingReply() =
        "سلام! ممنون از احوال‌پرسی. آماده‌ام کمک کنم. 😊\n\n" +
            "می‌توانی درخواستت را درباره پروژه، هزینه‌ها، قراردادها، اسناد، خرید، انبار یا گزارش‌ها مطرح کنی. " +
            "برای پاسخ‌گویی عمومی و آزاد، مدل زبانی مولد باید نصب و اجرا شده باشد."

    private fun gettingToKnowReply() =
        "حتماً؛ از اطلاعاتی شروع کنیم که برای کمک بهتر لازم است، نه اطلاعات خصوصی. 😊\n\n" +
            "۱) در سازه‌بان بیشتر چه نقشی داری؟ مثلاً مدیر پروژه، سازنده، پیمانکار یا کارشناس.\n" +
            "۲) معمولاً روی چه نوع پروژه‌هایی کار می‌کنی؟\n" +
            "۳) دوست داری بیشتر در چه کارهایی کمکت کنم؟ مثل برنامه‌ریزی، برآورد، قرارداد، خرید، گزارش یا تحلیل اسناد.\n\n" +
            "می‌توانی هر مورد را جداگانه پاسخ بدهی. این اطلاعات فعلاً فقط در تاریخچه همین گفتگو می‌ماند."

    private fun profilePromptReply() =
        "برای شروع، فقط نقش کاری، نوع پروژه‌ها و سه کاری را که بیشتر از سازه‌بان انتظار داری بنویس. اطلاعات حساس یا محرمانه لازم نیست."

    private fun capabilitiesReply() =
        "در این نسخه می‌توانم فرمان‌های فارسی پشتیبانی‌شده را تشخیص بدهم، اطلاعات مجاز پروژه را از داده‌های محلی بخوانم، " +
            "سوابق و اسناد موجود را بررسی کنم و برای برخی عملیات مالی پیش‌نویس قابل بازبینی آماده کنم. " +
            "ثبت یا تغییر حساس بدون تأیید لازم انجام نمی‌شود. پاسخ‌گویی عمومی پیشرفته به مدل زبانی مولد نیاز دارد."
}
