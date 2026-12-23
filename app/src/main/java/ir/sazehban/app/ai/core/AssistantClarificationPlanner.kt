package ir.sazehban.app.ai.core

/** A single, focused follow-up question for an incomplete structured request. */
object AssistantClarificationPlanner {
    data class Question(val field: String, val text: String)

    fun next(parsed: PersianVoiceCommandParser.ParsedCommand, activeProject: String): Question? {
        if (parsed.intent !in setOf(
                PersianVoiceCommandParser.Intent.CREATE_EXPENSE_DRAFT,
                PersianVoiceCommandParser.Intent.CREATE_PAYMENT_DRAFT,
                PersianVoiceCommandParser.Intent.REGISTER_BANK_RECEIPT_DRAFT
            )) return null

        if (parsed.amount == null || parsed.amount <= 0L) {
            return Question("amount", "مبلغ دقیق چقدر است؟ عدد را همراه واحد پول بگویید.")
        }
        if (parsed.currency == null) {
            return Question("currency", "این مبلغ به ریال است یا تومان؟ لطفاً واحد پول را مشخص کنید.")
        }
        if (parsed.intent in setOf(
                PersianVoiceCommandParser.Intent.CREATE_PAYMENT_DRAFT,
                PersianVoiceCommandParser.Intent.REGISTER_BANK_RECEIPT_DRAFT
            ) && parsed.counterpartyHint.isNullOrBlank()) {
            return Question("counterparty", "این پرداخت یا رسید مربوط به کدام شخص یا شرکت است؟ نام طرف حساب را بگویید.")
        }
        if (parsed.intent in setOf(
                PersianVoiceCommandParser.Intent.CREATE_EXPENSE_DRAFT,
                PersianVoiceCommandParser.Intent.CREATE_PAYMENT_DRAFT
            ) && activeProject.isBlank()) {
            return Question("project", "برای جلوگیری از ثبت در پرونده اشتباه، ابتدا پروژه فعال را در صفحه اصلی انتخاب کنید.")
        }
        if (!parsed.projectHint.isNullOrBlank() &&
            !parsed.projectHint.equals(activeProject, ignoreCase = true)) {
            return Question("project", "درخواست مربوط به پروژه «${parsed.projectHint}» است اما پروژه فعال «$activeProject» است. ابتدا پروژه درست را فعال کنید.")
        }
        return null
    }

    /** Merge the user's short answer into the original request without losing earlier details. */
    fun mergeAnswer(
        original: String,
        answer: String,
        question: Question,
        parsed: PersianVoiceCommandParser.ParsedCommand
    ): String {
        val clean = answer.trim()
        require(clean.isNotBlank()) { "پاسخ تکمیلی خالی است." }
        val addition = when (question.field) {
            "amount" -> "مبلغ $clean"
            "currency" -> "مبلغ ${parsed.amount ?: ""} $clean"
            "counterparty" -> "طرف حساب $clean"
            "project" -> "پروژه $clean"
            else -> clean
        }
        return listOf(original.trim(), addition).filter(String::isNotBlank).joinToString("، ")
    }
}
