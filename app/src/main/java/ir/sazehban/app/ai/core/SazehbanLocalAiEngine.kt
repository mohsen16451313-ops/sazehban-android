package ir.sazehban.app.ai.core

import android.content.Context
import ir.sazehban.app.data.SazehbanDatabase
import java.text.Normalizer
import java.util.Locale

/**
 * Fully on-device Sazehban domain engine.
 *
 * It performs Persian command parsing, domain routing, bounded local retrieval,
 * deterministic checks and evidence-based reporting. It has no network client,
 * API key, account, model download, AICore or remote-provider dependency.
 *
 * It is intentionally not presented as a generative LLM: unsupported open-ended
 * questions are answered with an explicit limitation instead of fabricated text.
 */
class SazehbanLocalAiEngine(private val appContext: Context) {
    data class Result(
        val answer: String,
        val specialistReports: String,
        val plan: AiWorkPlan,
        val usedProjectData: Boolean,
        val evidenceCount: Int
    )

    suspend fun execute(
        instruction: String,
        projectName: String,
        includeProjectData: Boolean
    ): Result {
        require(instruction.isNotBlank()) { "درخواست خالی است." }
        val normalized = normalize(instruction)
        val command = PersianVoiceCommandParser.parse(normalized)
        val request = AiWorkRequest(
            requestId = "local-" + System.currentTimeMillis(),
            instruction = normalized,
            organizationId = "local-default-organization",
            projectId = projectName.takeIf { it.isNotBlank() },
            requestedBy = "local-user",
            dataClass = if (includeProjectData) AiDataClass.FINANCIAL else AiDataClass.PROJECT_INTERNAL
        )
        val plan = AiWorkforceOrchestrator.plan(request)
        val contextText = if (includeProjectData) {
            require(projectName.isNotBlank()) { "برای خواندن سوابق، ابتدا پروژه فعال را انتخاب کنید." }
            AiLocalDataTools.readOnlyProjectContext(appContext, projectName)
        } else ""

        val projectEvidence = if (contextText.isNotBlank()) retrieve(normalized, contextText) else emptyList()
        val verifiedKnowledge = runCatching {
            SazehbanDatabase.get(appContext).aiKnowledge().allVerifiedKnowledge(100)
        }.getOrDefault(emptyList())
        // Human corrections are retrieved as unverified hints, never as factual evidence.
        val experienceHints = runCatching {
            val database = SazehbanDatabase.get(appContext)
            AiExperienceMemory.retrieve(
                normalized,
                AiExperienceMemory.projectScope(projectName),
                database.aiResponseFeedback().recentForProject(
                    AiExperienceMemory.projectScope(projectName),
                    500
                )
            )
        }.getOrDefault(emptyList())
        val queryTerms = tokens(normalized).filter { it.length > 1 }.toSet()
        val knowledgeCandidates = verifiedKnowledge.mapNotNull { document ->
            val searchable = tokens(document.title + " " + document.plainText).toSet()
            val matchedTerms = queryTerms.intersect(searchable)
            if (matchedTerms.isEmpty()) null else {
                val corroboratingDomains = verifiedKnowledge.asSequence()
                    .filter { it.id != document.id && it.sourceId != document.sourceId && it.domain != document.domain }
                    .filter { other ->
                        matchedTerms.intersect(tokens(other.title + " " + other.plainText).toSet()).size >= 2
                    }
                    .map { it.domain }
                    .distinct()
                    .count()
                val referenceTime = document.publishedAt ?: document.fetchedAt
                val ageDays = ((System.currentTimeMillis() - referenceTime).coerceAtLeast(0L) / 86_400_000L)
                val freshness = when {
                    ageDays <= 30 -> "تازه (تا ۳۰ روز)"
                    ageDays <= 180 -> "نسبتاً تازه (تا ۶ ماه)"
                    ageDays <= 365 -> "قدیمی‌تر از ۶ ماه"
                    else -> "قدیمی؛ نیازمند بازبینی"
                }
                val score = matchedTerms.size * 10 + corroboratingDomains.coerceAtMost(3) * 2 -
                    (ageDays / 90).toInt().coerceAtMost(8)
                Triple(score, document, "هم‌پوشانی موضوعی: " + matchedTerms.size +
                    " واژه؛ دامنه‌های دیگرِ هم‌موضوع: " + corroboratingDomains +
                    "؛ تازگی: " + freshness)
            }
        }.sortedByDescending { it.first }
        val knowledgeEvidence = knowledgeCandidates.take(8).map { (_, document, quality) ->
            "دانش تأییدشده (بازبینی انسانی): ${document.title} | ناشر: ${document.sourceLabel} | " +
                quality + " | تاریخ انتشار/دریافت: " + java.text.DateFormat.getDateInstance().format(
                    java.util.Date(document.publishedAt ?: document.fetchedAt)
                ) + " | نشانی: ${document.url} | " + document.plainText.take(420)
        }
        val evidence = (projectEvidence + knowledgeEvidence).distinct().take(18)
        val reports = plan.assignments.map { assignment ->
            val relevant = if (contextText.isBlank()) emptyList() else retrieveForDomain(assignment.domain, contextText)
            buildString {
                appendLine("کارشناس: " + assignment.employee.displayName)
                appendLine("حوزه: " + assignment.domain)
                appendLine("وظیفه: " + assignment.objective)
                when (assignment.domain) {
                    AiWorkDomain.FINANCE, AiWorkDomain.ACCOUNTING -> {
                        appendLine("روش: تحلیل محلی سوابق مالی و کنترل وضعیت تأیید.")
                        if (relevant.isEmpty()) appendLine("داده مالی پروژه برای این تحلیل بارگذاری نشده یا سابقه مرتبطی یافت نشد.")
                        else relevant.forEach { appendLine("شاهد محلی: " + it) }
                    }
                    AiWorkDomain.DOCUMENTS -> {
                        appendLine("روش: تحلیل محلی نوع درخواست و وضعیت اسناد OCR.")
                        appendCommand(command)
                        if (relevant.isNotEmpty()) relevant.forEach { appendLine("شاهد محلی: " + it) }
                    }
                    AiWorkDomain.PROCUREMENT, AiWorkDomain.INVENTORY -> {
                        appendLine("روش: جست‌وجوی محلی فروشندگان، فاکتورها و سوابق خرید.")
                        if (relevant.isEmpty()) appendLine("برای این درخواست داده مرتبطی در زمینه بارگذاری‌شده پیدا نشد.")
                        else relevant.forEach { appendLine("شاهد محلی: " + it) }
                    }
                    AiWorkDomain.PROJECT, AiWorkDomain.CONTRACTS, AiWorkDomain.HUMAN_RESOURCES,
                    AiWorkDomain.SAFETY_QUALITY, AiWorkDomain.REPORTING, AiWorkDomain.COMMUNICATION,
                    AiWorkDomain.GENERAL -> {
                        appendLine("روش: دسته‌بندی دامنه‌ای، بازیابی شواهد محلی و کنترل ابهام.")
                        if (relevant.isEmpty()) appendLine("برای تحلیل مبتنی بر سوابق، زمینه پروژه را فعال کنید یا داده لازم را در برنامه ثبت کنید.")
                        else relevant.forEach { appendLine("شاهد محلی: " + it) }
                    }
                    else -> {
                        appendLine("روش: تحلیل دامنه‌ای عمومی و بازیابی شواهد محلی؛ این حوزه هنوز adapter اجرایی تخصصی ندارد.")
                        if (relevant.isEmpty()) appendLine("برای این حوزه داده یا ابزار تخصصی متصل‌شده‌ای در این build موجود نیست.")
                        else relevant.forEach { appendLine("شاهد محلی: " + it) }
                    }
                }
                if (assignment.requiresHumanReview) appendLine("کنترل: خروجی صرفاً پیشنهاد تحلیلی است و به تأیید مسئول مربوط نیاز دارد.")
            }
        }

        val commandReport = buildString {
            appendLine("### تشخیص محلی فرمان")
            appendCommand(command)
        }
        val evidenceReport = if (contextText.isNotBlank()) {
            buildString {
                appendLine("### شواهد محلی پروژه و دانش تأییدشده")
                if (evidence.isEmpty()) appendLine("رکورد یا دانش تأییدشده با ارتباط متنی کافی پیدا نشد؛ نتیجه‌گیری عددی انجام نمی‌شود.")
                else evidence.forEach { appendLine("- " + it) }
            }
        } else "داده‌های پروژه در این درخواست بارگذاری نشدند."

        val experienceReport = if (experienceHints.isEmpty()) {
            "### حافظه تجربه اصلاحی\nبرای این درخواست اصلاح انسانی مرتبطی در محدوده همین پروژه پیدا نشد."
        } else {
            buildString {
                appendLine("### حافظه تجربه اصلاحی (بازخورد انسانیِ تأییدنشده)")
                appendLine("این موارد از اصلاحات قبلی کاربر بازیابی شده‌اند؛ حقیقت قطعی یا دانش تأییدشده نیستند و باید با اسناد پروژه یا منبع معتبر تطبیق داده شوند.")
                if (experienceHints.any { it.possibleConflict }) {
                    appendLine("هشدار تعارض: برای یک درخواست هم‌موضوع اصلاحات متفاوت ثبت شده است؛ هیچ‌یک بدون بررسی شواهد معتبر انتخاب نمی‌شود.")
                }
                experienceHints.forEachIndexed { index, hint ->
                    val conflictLabel = if (hint.possibleConflict) "؛ تعارض احتمالی" else ""
                    appendLine("${index + 1}. ${hint.correction} (هم‌پوشانی موضوعی: ${hint.overlap} واژه${conflictLabel})")
                }
            }
        }

        val answer = buildString {
            appendLine("گزارش مدیر مرکزی هوش مصنوعی سازه‌بان")
            appendLine("حالت اجرا: کاملاً داخلی و آفلاین؛ هیچ درخواست شبکه‌ای یا ارسال داده انجام نشد.")
            appendLine("پروژه: " + projectName.ifBlank { "درخواست عمومی؛ پروژه‌ای انتخاب نشده" })
            appendLine("کارمندان تخصصی فعال در این گردش کار: " + plan.assignments.size)
            appendLine("سطح ریسک: " + plan.risk + " | تأیید انسانی برای عملیات حساس: لازم")
            appendLine()
            append(commandReport)
            appendLine()
            append(evidenceReport)
            appendLine()
            append(experienceReport)
            appendLine()
            appendLine("### نتیجه و اقدام بعدی")
            appendLine(buildConclusion(normalized, command, plan, evidence, includeProjectData))
            appendLine()
            appendLine("### محدودیت صداقت موتور")
            appendLine("این نسخه از موتور استنتاج دامنه‌ای، قواعد فارسی و بازیابی محلی استفاده می‌کند؛ مدل زبانی مولد بزرگ در این build تعبیه نشده است. برای پرسش آزاد خارج از قواعد و داده‌های موجود، پاسخ ساختگی تولید نمی‌کند.")
            appendLine("هیچ رکوردی تغییر نکرده، هیچ پرداختی انجام نشده و هیچ سندی تأیید نشده است.")
        }
        return Result(
            answer = answer,
            specialistReports = reports.joinToString("\n\n"),
            plan = plan,
            usedProjectData = contextText.isNotBlank(),
            evidenceCount = evidence.size
        )
    }

    private fun StringBuilder.appendCommand(command: PersianVoiceCommandParser.ParsedCommand) {
        appendLine("نوع فرمان: " + when (command.intent) {
            PersianVoiceCommandParser.Intent.CREATE_EXPENSE_DRAFT -> "پیش‌نویس هزینه"
            PersianVoiceCommandParser.Intent.CREATE_PAYMENT_DRAFT -> "پیش‌نویس پرداخت"
            PersianVoiceCommandParser.Intent.REGISTER_BANK_RECEIPT_DRAFT -> "فیش بانکی"
            PersianVoiceCommandParser.Intent.REGISTER_PURCHASE_INVOICE_DRAFT -> "فاکتور خرید"
            PersianVoiceCommandParser.Intent.FIND_RECORDS -> "جست‌وجوی سوابق"
            PersianVoiceCommandParser.Intent.CREATE_REPORT -> "گزارش"
            PersianVoiceCommandParser.Intent.UNKNOWN -> "درخواست عمومی"
        })
        command.amount?.let { appendLine("مبلغ صریح تشخیص‌داده‌شده: " + it) }
        command.currency?.let { appendLine("واحد پول: " + it.name) }
        command.projectHint?.let { appendLine("پروژه ذکرشده: " + it) }
        command.counterpartyHint?.let { appendLine("طرف حساب: " + it) }
        command.descriptionHint?.let { appendLine("شرح: " + it) }
        if (command.missingRequired.isNotEmpty()) appendLine("اطلاعات لازم ناقص است: " + command.missingRequired.joinToString("، "))
        command.warnings.forEach { appendLine("هشدار: " + it) }
    }

    private fun buildConclusion(
        input: String,
        command: PersianVoiceCommandParser.ParsedCommand,
        plan: AiWorkPlan,
        evidence: List<String>,
        included: Boolean
    ): String = when {
        command.intent in setOf(
            PersianVoiceCommandParser.Intent.CREATE_EXPENSE_DRAFT,
            PersianVoiceCommandParser.Intent.CREATE_PAYMENT_DRAFT,
            PersianVoiceCommandParser.Intent.REGISTER_BANK_RECEIPT_DRAFT,
            PersianVoiceCommandParser.Intent.REGISTER_PURCHASE_INVOICE_DRAFT
        ) -> {
            if (command.missingRequired.isNotEmpty()) {
                "فرمان شناسایی شد اما اطلاعات ضروری کامل نیست: " + command.missingRequired.joinToString("، ") +
                    ". پس از تکمیل اطلاعات، فرم بازبینی مربوط را باز کنید؛ ثبت خودکار انجام نشده است."
            } else {
                "فرمان ساختاریافته شناسایی شد. داده‌های تشخیص‌داده‌شده را در پیش‌نمایش کنترل کنید و فقط از فرم مربوط به همان پروژه برای ثبت پیش‌نویس استفاده کنید."
            }
        }
        evidence.isNotEmpty() -> "بر اساس " + evidence.size + " شاهد متنی مرتبط از داده‌های محلی، موارد بالا قابل بررسی است. رکوردهای پیش‌نویس و تأییدنشده از سوابق قطعی تفکیک شده‌اند."
        included -> "اطلاعات پروژه خوانده شد اما شاهد متنی کافی برای این پرسش پیدا نشد. برای جلوگیری از نتیجه‌گیری بی‌پایه، پاسخ عددی یا قطعی ارائه نمی‌شود."
        plan.assignments.any { it.domain == AiWorkDomain.GENERAL } ->
            "این پرسش در حالت کاملاً آفلاین دریافت شد. برای پاسخ مستند، موضوع را به‌صورت یک کار مشخص در حوزه‌های اسناد، مالی، خرید، انبار، قرارداد یا گزارش مطرح کنید یا زمینه پروژه را فعال کنید."
        else -> "درخواست به " + plan.assignments.size + " حوزه تخصصی تقسیم شد. برای تحلیل مبتنی بر سوابق، زمینه پروژه را فعال کنید."
    }

    private fun retrieveForDomain(domain: AiWorkDomain, text: String): List<String> {
        val keywords = when (domain) {
            AiWorkDomain.FINANCE, AiWorkDomain.ACCOUNTING -> listOf("پرداخت", "هزینه", "قرارداد", "مبلغ", "وضعیت تأیید", "ریال")
            AiWorkDomain.DOCUMENTS -> listOf("اسناد", "ocr", "فاکتور", "فیش", "بازبینی")
            AiWorkDomain.PROCUREMENT, AiWorkDomain.INVENTORY -> listOf("خرید", "فاکتور", "فروشنده", "موجودی", "کالا")
            AiWorkDomain.PROJECT -> listOf("مشخصات پروژه", "واحد", "زیربنا", "زمین", "ساختمان")
            AiWorkDomain.CONTRACTS -> listOf("قرارداد", "طرف‌حساب", "تعهد")
            AiWorkDomain.REPORTING -> listOf("تعداد", "مبلغ", "وضعیت", "پرداخت", "هزینه", "فاکتور")
            AiWorkDomain.HUMAN_RESOURCES -> listOf("کارمند", "پرسنل", "حضور", "غیاب")
            AiWorkDomain.SAFETY_QUALITY -> listOf("ایمنی", "کیفیت", "بازرسی", "ریسک")
            else -> emptyList()
        }
        if (keywords.isEmpty()) return retrieve("", text)
        return text.lineSequence().filter { line -> keywords.any { normalize(line).contains(normalize(it)) } }
            .filter { it.length in 12..500 }.take(8).toList()
    }

    private fun retrieve(query: String, corpus: String): List<String> {
        val queryTerms = tokens(query).filter { it.length > 1 }.toSet()
        if (queryTerms.isEmpty()) return emptyList()
        return corpus.lineSequence()
            .map { it.trim() }
            .filter { it.length in 12..500 && !it.startsWith("###") }
            .map { line -> line to tokens(line).count { it in queryTerms } }
            .filter { it.second > 0 }
            .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first.length })
            .distinctBy { it.first }
            .take(10)
            .map { it.first }
            .toList()
    }

    private fun tokens(value: String): List<String> = normalize(value)
        .split(Regex("[^\\p{L}\\p{N}]+"))
        .filter { it.length > 1 }

    private fun normalize(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFKC)
        .replace('ي', 'ی')
        .replace('ك', 'ک')
        .replace(Regex("[\\u200e\\u200f\\u202a-\\u202e\\u2066-\\u2069]"), "")
        .lowercase(Locale.ROOT)
        .trim()
}
