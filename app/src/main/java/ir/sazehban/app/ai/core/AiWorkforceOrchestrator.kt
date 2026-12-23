package ir.sazehban.app.ai.core

/**
 * Deterministic workforce planner for Sazehban's central AI manager.
 *
 * This layer assigns work to specialist AI employees; it does not itself execute
 * financial, legal, engineering, or other domain mutations. Actual execution is
 * delegated to capability adapters and remains subject to access checks.
 */
enum class AiEmployeeRole {
    CENTRAL_MANAGER,
    DOCUMENT_SPECIALIST,
    ACCOUNTING_SPECIALIST,
    FINANCE_SPECIALIST,
    PROCUREMENT_SPECIALIST,
    INVENTORY_SPECIALIST,
    PROJECT_ENGINEER,
    CONTRACT_SPECIALIST,
    HUMAN_RESOURCES_SPECIALIST,
    SAFETY_QUALITY_SPECIALIST,
    REPORTING_SPECIALIST,
    COMMUNICATION_SPECIALIST
}

enum class AiWorkDomain {
    GENERAL, DOCUMENTS, ACCOUNTING, FINANCE, PROCUREMENT, INVENTORY,
    PROJECT, CONTRACTS, HUMAN_RESOURCES, SAFETY_QUALITY, REPORTING, COMMUNICATION
}

enum class AiWorkRisk { LOW, MEDIUM, HIGH, CRITICAL }

enum class AiProposedAction {
    READ_ONLY_ANALYSIS,
    CREATE_DRAFT,
    UPDATE_BUSINESS_RECORD,
    APPROVE_RECORD,
    ISSUE_PAYMENT,
    PLACE_ORDER,
    CHANGE_CONTRACT,
    DELETE_RECORD,
    ENGINEERING_OR_SAFETY_DECISION
}

data class AiWorkRequest(
    val requestId: String,
    val instruction: String,
    val organizationId: String,
    val projectId: String?,
    val requestedBy: String,
    val dataClass: AiDataClass = AiDataClass.PROJECT_INTERNAL
) {
    init {
        require(requestId.isNotBlank())
        require(instruction.isNotBlank())
        require(organizationId.isNotBlank())
        require(requestedBy.isNotBlank())
    }
}

data class AiEmployeeProfile(
    val id: String,
    val role: AiEmployeeRole,
    val displayName: String,
    val domains: Set<AiWorkDomain>,
    val enabled: Boolean = true,
    val minimumConfidence: Double = 0.80
) {
    init {
        require(id.isNotBlank() && displayName.isNotBlank())
        require(minimumConfidence in 0.0..1.0)
    }
}

data class AiWorkAssignment(
    val sequence: Int,
    val employee: AiEmployeeProfile,
    val domain: AiWorkDomain,
    val objective: String,
    val requiresSourceEvidence: Boolean = true,
    val requiresHumanReview: Boolean = false
)

data class AiWorkPlan(
    val requestId: String,
    val summary: String,
    val assignments: List<AiWorkAssignment>,
    val risk: AiWorkRisk,
    val proposedActions: Set<AiProposedAction>,
    val requiresHumanApproval: Boolean,
    val safetyNotes: List<String>
)

data class AiActionAuthorization(
    val allowed: Boolean,
    val requiresHumanApproval: Boolean,
    val reason: String
)

/**
 * The central manager decomposes a request into bounded specialist assignments.
 * Keywords only select a workflow; they never authorize a business action.
 */
object AiWorkforceOrchestrator {
    private val employees = listOf(
        AiEmployeeProfile("manager", AiEmployeeRole.CENTRAL_MANAGER, "مدیر مرکزی هوش مصنوعی", setOf(AiWorkDomain.GENERAL)),
        AiEmployeeProfile("documents", AiEmployeeRole.DOCUMENT_SPECIALIST, "کارشناس اسناد و OCR", setOf(AiWorkDomain.DOCUMENTS)),
        AiEmployeeProfile("accounting", AiEmployeeRole.ACCOUNTING_SPECIALIST, "کارشناس حسابداری", setOf(AiWorkDomain.ACCOUNTING)),
        AiEmployeeProfile("finance", AiEmployeeRole.FINANCE_SPECIALIST, "کارشناس مالی و خزانه", setOf(AiWorkDomain.FINANCE)),
        AiEmployeeProfile("procurement", AiEmployeeRole.PROCUREMENT_SPECIALIST, "کارشناس خرید و تدارکات", setOf(AiWorkDomain.PROCUREMENT)),
        AiEmployeeProfile("inventory", AiEmployeeRole.INVENTORY_SPECIALIST, "کارشناس انبار و موجودی", setOf(AiWorkDomain.INVENTORY)),
        AiEmployeeProfile("engineering", AiEmployeeRole.PROJECT_ENGINEER, "کارشناس فنی و اجرایی", setOf(AiWorkDomain.PROJECT)),
        AiEmployeeProfile("contracts", AiEmployeeRole.CONTRACT_SPECIALIST, "کارشناس قراردادها", setOf(AiWorkDomain.CONTRACTS)),
        AiEmployeeProfile("hr", AiEmployeeRole.HUMAN_RESOURCES_SPECIALIST, "کارشناس منابع انسانی", setOf(AiWorkDomain.HUMAN_RESOURCES)),
        AiEmployeeProfile("quality", AiEmployeeRole.SAFETY_QUALITY_SPECIALIST, "کارشناس کنترل کیفیت و ایمنی", setOf(AiWorkDomain.SAFETY_QUALITY)),
        AiEmployeeProfile("reporting", AiEmployeeRole.REPORTING_SPECIALIST, "کارشناس گزارش و تحلیل", setOf(AiWorkDomain.REPORTING)),
        AiEmployeeProfile("communications", AiEmployeeRole.COMMUNICATION_SPECIALIST, "کارشناس مکاتبات و ارتباطات", setOf(AiWorkDomain.COMMUNICATION))
    )

    fun roster(): List<AiEmployeeProfile> = employees.toList()

    fun plan(request: AiWorkRequest): AiWorkPlan {
        val text = request.instruction.lowercase()
        val selected = linkedSetOf<AiWorkDomain>()
        fun hasAny(vararg words: String) = words.any { text.contains(it) }

        if (hasAny("اسکن", "سند", "فاکتور", "فیش", "قبض", "رسید", "ocr", "pdf", "تصویر")) selected += AiWorkDomain.DOCUMENTS
        if (hasAny("حسابداری", "دفتر", "سند حسابداری", "بدهکار", "بستانکار", "ثبت مالی")) selected += AiWorkDomain.ACCOUNTING
        if (hasAny("پرداخت", "واریز", "برداشت", "تسویه", "دریافت", "هزینه", "حقوق", "قسط")) selected += AiWorkDomain.FINANCE
        if (hasAny("خرید", "سفارش", "تأمین", "تامین", "فروشنده", "پیش فاکتور")) selected += AiWorkDomain.PROCUREMENT
        if (hasAny("انبار", "موجودی", "ورود کالا", "خروج کالا", "مصرف مصالح")) selected += AiWorkDomain.INVENTORY
        if (hasAny("پروژه", "ساخت", "متره", "نقشه", "پیشرفت", "برآورد", "مصالح", "کارگاه")) selected += AiWorkDomain.PROJECT
        if (hasAny("قرارداد", "پیمان", "الحاقیه", "تعهد")) selected += AiWorkDomain.CONTRACTS
        if (hasAny("کارمند", "پرسنل", "حقوق و دستمزد", "حضور", "غیاب", "مرخصی", "شیفت")) selected += AiWorkDomain.HUMAN_RESOURCES
        if (hasAny("ایمنی", "حادثه", "کیفیت", "بازرسی", "ریسک", "نقص")) selected += AiWorkDomain.SAFETY_QUALITY
        if (hasAny("گزارش", "تحلیل", "داشبورد", "مقایسه", "وضعیت", "عملکرد")) selected += AiWorkDomain.REPORTING
        if (hasAny("نامه", "پیام", "مکاتبه", "اطلاع رسانی", "پاسخ مشتری", "صورتجلسه")) selected += AiWorkDomain.COMMUNICATION
        if (selected.isEmpty()) selected += AiWorkDomain.GENERAL

        val ordered = selected.sortedBy { it.ordinal }
        val assignments = ordered.mapIndexedNotNull { index, domain ->
            val employee = employees.firstOrNull { it.enabled && domain in it.domains } ?: return@mapIndexedNotNull null
            AiWorkAssignment(
                sequence = index + 1,
                employee = employee,
                domain = domain,
                objective = objectiveFor(domain),
                requiresHumanReview = domain in setOf(AiWorkDomain.ACCOUNTING, AiWorkDomain.FINANCE, AiWorkDomain.CONTRACTS, AiWorkDomain.PROJECT, AiWorkDomain.SAFETY_QUALITY)
            )
        }

        val sensitive = request.dataClass in setOf(AiDataClass.FINANCIAL, AiDataClass.PERSONAL, AiDataClass.CONFIDENTIAL) ||
            selected.any { it in setOf(AiWorkDomain.FINANCE, AiWorkDomain.ACCOUNTING, AiWorkDomain.CONTRACTS, AiWorkDomain.HUMAN_RESOURCES, AiWorkDomain.SAFETY_QUALITY) }
        val risk = when {
            selected.any { it in setOf(AiWorkDomain.FINANCE, AiWorkDomain.ACCOUNTING, AiWorkDomain.CONTRACTS, AiWorkDomain.SAFETY_QUALITY) } -> AiWorkRisk.HIGH
            selected.any { it in setOf(AiWorkDomain.PROJECT, AiWorkDomain.HUMAN_RESOURCES, AiWorkDomain.PROCUREMENT) } -> AiWorkRisk.MEDIUM
            else -> AiWorkRisk.LOW
        }
        return AiWorkPlan(
            requestId = request.requestId,
            summary = "مدیر مرکزی درخواست را به ${assignments.size} کارمند تخصصی واگذار می‌کند.",
            assignments = assignments,
            risk = risk,
            proposedActions = setOf(AiProposedAction.READ_ONLY_ANALYSIS, AiProposedAction.CREATE_DRAFT),
            requiresHumanApproval = sensitive,
            safetyNotes = buildList {
                add("هر کارمند فقط در حوزه تخصصی و محدوده سازمان/پروژه مجاز کار می‌کند.")
                add("خروجی هر مرحله باید همراه منبع، شواهد، سطح اطمینان و موارد نامشخص باشد.")
                add("نتیجه کارمند تخصصی پیش از تحویل نهایی توسط مدیر مرکزی کنترل می‌شود.")
                if (sensitive) add("داده یا عملیات حساس بدون مجوز نقش‌محور و تأیید انسانی اجرا یا ارسال نمی‌شود.")
                add("تشخیص متن یا سند به‌تنهایی مجوز ثبت قطعی، پرداخت، سفارش یا تغییر قرارداد نیست.")
            }
        )
    }

    private fun objectiveFor(domain: AiWorkDomain): String = when (domain) {
        AiWorkDomain.GENERAL -> "درخواست را تحلیل کن، ابهام‌ها را مشخص کن و پاسخ مستند تهیه کن."
        AiWorkDomain.DOCUMENTS -> "اسناد را بخوان، نوع و داده‌ها را استخراج کن و موارد نامطمئن را برای بازبینی علامت بزن."
        AiWorkDomain.ACCOUNTING -> "رویدادهای مالی را تحلیل و فقط پیش‌نویس قابل ردیابی پیشنهاد کن."
        AiWorkDomain.FINANCE -> "مبالغ، جریان وجوه و مغایرت‌ها را بررسی کن؛ هیچ پرداخت یا تسویه‌ای انجام نده."
        AiWorkDomain.PROCUREMENT -> "نیاز خرید، پیشنهادها و شرایط تأمین را مقایسه کن؛ سفارش را فقط به‌صورت پیشنهاد آماده کن."
        AiWorkDomain.INVENTORY -> "ورود، خروج، موجودی و مغایرت انبار را با سوابق تطبیق بده."
        AiWorkDomain.PROJECT -> "پیشرفت، نقشه، مقادیر و هزینه را با ذکر فرض و منبع تحلیل کن."
        AiWorkDomain.CONTRACTS -> "تعهدات، مهلت‌ها و مغایرت‌های قرارداد را استخراج کن؛ تغییر حقوقی پیشنهاد بده نه اجرا."
        AiWorkDomain.HUMAN_RESOURCES -> "کارکرد، حضور و وظایف را منصفانه و محرمانه تحلیل کن."
        AiWorkDomain.SAFETY_QUALITY -> "ریسک و عدم انطباق را شناسایی کن؛ تصمیم ایمنی نهایی با مسئول ذی‌صلاح است."
        AiWorkDomain.REPORTING -> "گزارش خلاصه و قابل ردیابی از داده‌های مجاز تهیه کن."
        AiWorkDomain.COMMUNICATION -> "پیش‌نویس پیام یا مکاتبه را مطابق اطلاعات تأییدشده آماده کن."
    }

    /**
     * Default-deny authorization for actions that mutate records or create external effects.
     * Human approval is necessary but does not replace role/permission checks by the caller.
     */
    fun authorizeAction(
        action: AiProposedAction,
        humanApproved: Boolean,
        actorHasPermission: Boolean
    ): AiActionAuthorization {
        if (action == AiProposedAction.READ_ONLY_ANALYSIS) {
            return AiActionAuthorization(true, false, "تحلیل فقط‌خواندنی مجاز است.")
        }
        if (!actorHasPermission) {
            return AiActionAuthorization(false, true, "کاربر یا عامل اجرا مجوز نقش‌محور لازم را ندارد.")
        }
        val highImpact = action in setOf(
            AiProposedAction.APPROVE_RECORD,
            AiProposedAction.ISSUE_PAYMENT,
            AiProposedAction.PLACE_ORDER,
            AiProposedAction.CHANGE_CONTRACT,
            AiProposedAction.DELETE_RECORD,
            AiProposedAction.ENGINEERING_OR_SAFETY_DECISION
        )
        if (highImpact && !humanApproved) {
            return AiActionAuthorization(false, true, "این عملیات به تأیید صریح انسانی نیاز دارد.")
        }
        if (action == AiProposedAction.UPDATE_BUSINESS_RECORD && !humanApproved) {
            return AiActionAuthorization(false, true, "تغییر رکورد بدون تأیید انسانی مجاز نیست.")
        }
        return AiActionAuthorization(true, highImpact || action == AiProposedAction.UPDATE_BUSINESS_RECORD, "مجوز و تأیید لازم فراهم شده است؛ اعتبارسنجی دامنه‌ای نیز الزامی است.")
    }
}
