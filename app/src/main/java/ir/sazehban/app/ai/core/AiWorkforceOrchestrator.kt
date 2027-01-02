package ir.sazehban.app.ai.core

/**
 * Deterministic workforce planner for Sazehban's central AI manager.
 *
 * The planner identifies specialist domains; it does not pretend that a domain has
 * a production model/tool adapter. Execution is possible only when a registered
 * adapter exists and passes organization, project, role and policy checks.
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
    COMMUNICATION_SPECIALIST,
    PROPERTY_MANAGER,
    FACILITY_MANAGER,
    ARCHITECTURE_DESIGNER,
    CAD_BIM_SPECIALIST,
    SOFTWARE_ENGINEER,
    LEGAL_COMPLIANCE_SPECIALIST,
    TAX_SPECIALIST,
    SALES_MARKETING_SPECIALIST,
    CUSTOMER_SUPPORT_SPECIALIST,
    ENERGY_SPECIALIST,
    LOGISTICS_SPECIALIST,
    HOSPITALITY_SPECIALIST,
    SECURITY_SPECIALIST,
    RESEARCH_SPECIALIST
}

enum class AiWorkDomain {
    GENERAL, DOCUMENTS, ACCOUNTING, FINANCE, PROCUREMENT, INVENTORY,
    PROJECT, CONTRACTS, HUMAN_RESOURCES, SAFETY_QUALITY, REPORTING, COMMUNICATION,
    PROPERTY_MANAGEMENT, FACILITY_OPERATIONS, ARCHITECTURE_DESIGN, CAD_BIM,
    SOFTWARE_ENGINEERING, LEGAL_COMPLIANCE, TAX, SALES_MARKETING, CUSTOMER_SUPPORT,
    ENERGY_UTILITIES, FLEET_LOGISTICS, HOSPITALITY, SECURITY, RESEARCH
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
        AiEmployeeProfile("communications", AiEmployeeRole.COMMUNICATION_SPECIALIST, "کارشناس مکاتبات و ارتباطات", setOf(AiWorkDomain.COMMUNICATION)),
        AiEmployeeProfile("property", AiEmployeeRole.PROPERTY_MANAGER, "کارشناس مدیریت املاک و ساختمان", setOf(AiWorkDomain.PROPERTY_MANAGEMENT)),
        AiEmployeeProfile("facilities", AiEmployeeRole.FACILITY_MANAGER, "کارشناس تأسیسات و نگهداری", setOf(AiWorkDomain.FACILITY_OPERATIONS)),
        AiEmployeeProfile("architecture", AiEmployeeRole.ARCHITECTURE_DESIGNER, "کارشناس معماری و طراحی", setOf(AiWorkDomain.ARCHITECTURE_DESIGN)),
        AiEmployeeProfile("cad-bim", AiEmployeeRole.CAD_BIM_SPECIALIST, "کارشناس CAD و BIM", setOf(AiWorkDomain.CAD_BIM)),
        AiEmployeeProfile("software", AiEmployeeRole.SOFTWARE_ENGINEER, "مهندس نرم‌افزار و توسعه سازه‌بان", setOf(AiWorkDomain.SOFTWARE_ENGINEERING)),
        AiEmployeeProfile("legal", AiEmployeeRole.LEGAL_COMPLIANCE_SPECIALIST, "کارشناس حقوقی و انطباق", setOf(AiWorkDomain.LEGAL_COMPLIANCE)),
        AiEmployeeProfile("tax", AiEmployeeRole.TAX_SPECIALIST, "کارشناس مالیات", setOf(AiWorkDomain.TAX)),
        AiEmployeeProfile("marketing", AiEmployeeRole.SALES_MARKETING_SPECIALIST, "کارشناس فروش و بازاریابی", setOf(AiWorkDomain.SALES_MARKETING)),
        AiEmployeeProfile("support", AiEmployeeRole.CUSTOMER_SUPPORT_SPECIALIST, "کارشناس پشتیبانی و مشتریان", setOf(AiWorkDomain.CUSTOMER_SUPPORT)),
        AiEmployeeProfile("energy", AiEmployeeRole.ENERGY_SPECIALIST, "کارشناس انرژی و تأسیسات مصرفی", setOf(AiWorkDomain.ENERGY_UTILITIES)),
        AiEmployeeProfile("logistics", AiEmployeeRole.LOGISTICS_SPECIALIST, "کارشناس لجستیک و ناوگان", setOf(AiWorkDomain.FLEET_LOGISTICS)),
        AiEmployeeProfile("hospitality", AiEmployeeRole.HOSPITALITY_SPECIALIST, "کارشناس خدمات و بهره‌برداری اقامتی", setOf(AiWorkDomain.HOSPITALITY)),
        AiEmployeeProfile("security", AiEmployeeRole.SECURITY_SPECIALIST, "کارشناس امنیت و کنترل دسترسی", setOf(AiWorkDomain.SECURITY)),
        AiEmployeeProfile("research", AiEmployeeRole.RESEARCH_SPECIALIST, "کارشناس تحقیق و دانش", setOf(AiWorkDomain.RESEARCH))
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
        if (hasAny("پروژه", "ساخت", "متره", "پیشرفت", "برآورد", "مصالح", "کارگاه")) selected += AiWorkDomain.PROJECT
        if (hasAny("قرارداد", "پیمان", "الحاقیه", "تعهد")) selected += AiWorkDomain.CONTRACTS
        if (hasAny("کارمند", "پرسنل", "حقوق و دستمزد", "حضور", "غیاب", "مرخصی", "شیفت")) selected += AiWorkDomain.HUMAN_RESOURCES
        if (hasAny("ایمنی", "حادثه", "کیفیت", "بازرسی", "ریسک", "نقص")) selected += AiWorkDomain.SAFETY_QUALITY
        if (hasAny("گزارش", "تحلیل", "داشبورد", "مقایسه", "وضعیت", "عملکرد")) selected += AiWorkDomain.REPORTING
        if (hasAny("نامه", "پیام", "مکاتبه", "اطلاع رسانی", "پاسخ مشتری", "صورتجلسه")) selected += AiWorkDomain.COMMUNICATION
        if (hasAny("مدیریت ساختمان", "مدیریت ملک", "شارژ", "ساکن", "مالک", "اجاره", "اجاره‌نامه", "واحد مسکونی")) selected += AiWorkDomain.PROPERTY_MANAGEMENT
        if (hasAny("تعمیرات", "نگهداری", "آسانسور", "موتورخانه", "تأسیسات", "تاسیسات", "تجهیزات ساختمان", "سرویس دوره‌ای")) selected += AiWorkDomain.FACILITY_OPERATIONS
        if (hasAny("طراحی معماری", "معماری", "دکوراسیون", "چیدمان", "نما", "رندر", "طراحی داخلی")) selected += AiWorkDomain.ARCHITECTURE_DESIGN
        if (hasAny("cad", "bim", "ifc", "dwg", "dxf", "مدل سه‌بعدی", "مدل سه بعدی", "نقشه اجرایی")) selected += AiWorkDomain.CAD_BIM
        if (hasAny("کدنویسی", "کد نویسی", "برنامه‌نویسی", "برنامه نویسی", "باگ", "رفع خطا", "توسعه نرم‌افزار", "توسعه سازه‌بان", "ارتقای سازه‌بان", "api", "کد")) selected += AiWorkDomain.SOFTWARE_ENGINEERING
        if (hasAny("حقوقی", "قانون", "انطباق", "مجوز", "دعاوی", "مقررات")) selected += AiWorkDomain.LEGAL_COMPLIANCE
        if (hasAny("مالیات", "ارزش افزوده", "اظهارنامه", "مالیات حقوق", "تکالیف مالیاتی")) selected += AiWorkDomain.TAX
        if (hasAny("بازاریابی", "فروش", "تبلیغات", "مشتری جدید", "کمپین", "برندسازی")) selected += AiWorkDomain.SALES_MARKETING
        if (hasAny("پشتیبانی", "شکایت", "درخواست مشتری", "خدمات مشتری", "تیکت")) selected += AiWorkDomain.CUSTOMER_SUPPORT
        if (hasAny("انرژی", "برق مصرفی", "آب مصرفی", "گاز مصرفی", "بهره‌وری انرژی", "قبض انرژی")) selected += AiWorkDomain.ENERGY_UTILITIES
        if (hasAny("ناوگان", "حمل و نقل", "حمل‌ونقل", "خودرو", "راننده", "مسیر ارسال", "لجستیک")) selected += AiWorkDomain.FLEET_LOGISTICS
        if (hasAny("هتل", "اقامت", "رزرو", "خانه‌داری", "پذیرش", "مهمان", "رستوران")) selected += AiWorkDomain.HOSPITALITY
        if (hasAny("امنیت", "دسترسی", "مجوز کاربر", "نقش کاربری", "رخداد امنیتی")) selected += AiWorkDomain.SECURITY
        if (hasAny("تحقیق", "پژوهش", "بررسی بازار", "منابع علمی", "مطالعه تطبیقی")) selected += AiWorkDomain.RESEARCH
        if (selected.isEmpty()) selected += AiWorkDomain.GENERAL

        val ordered = selected.sortedBy { it.ordinal }
        val assignments = ordered.mapIndexedNotNull { index, domain ->
            val employee = employees.firstOrNull { it.enabled && domain in it.domains } ?: return@mapIndexedNotNull null
            AiWorkAssignment(
                sequence = index + 1,
                employee = employee,
                domain = domain,
                objective = objectiveFor(domain),
                requiresHumanReview = domain in humanReviewDomains
            )
        }

        val sensitive = request.dataClass in setOf(AiDataClass.FINANCIAL, AiDataClass.PERSONAL, AiDataClass.CONFIDENTIAL) ||
            selected.any { it in sensitiveDomains }
        val risk = when {
            selected.any { it in highRiskDomains } -> AiWorkRisk.HIGH
            selected.any { it in mediumRiskDomains } -> AiWorkRisk.MEDIUM
            else -> AiWorkRisk.LOW
        }
        return AiWorkPlan(
            requestId = request.requestId,
            summary = "مدیر مرکزی درخواست را به ${assignments.size} حوزه تخصصی واگذار می‌کند؛ وجود متخصص در فهرست به معنی فعال بودن موتور اجرایی آن نیست.",
            assignments = assignments,
            risk = risk,
            proposedActions = setOf(AiProposedAction.READ_ONLY_ANALYSIS, AiProposedAction.CREATE_DRAFT),
            requiresHumanApproval = sensitive,
            safetyNotes = buildList {
                add("هر عامل فقط در حوزه تخصصی و محدوده سازمان/پروژه مجاز کار می‌کند.")
                add("خروجی هر مرحله باید همراه منبع، شواهد، سطح اطمینان و موارد نامشخص باشد.")
                add("نتیجه متخصص پیش از تحویل نهایی توسط مدیر مرکزی کنترل می‌شود.")
                add("تعریف متخصص در برنامه به معنی اتصال مدل یا ابزار اجرایی واقعی نیست؛ رجیستری adapter باید آن را تأیید کند.")
                if (sensitive) add("داده یا عملیات حساس بدون مجوز نقش‌محور و تأیید انسانی اجرا یا ارسال نمی‌شود.")
                add("تشخیص متن یا سند به‌تنهایی مجوز ثبت قطعی، پرداخت، سفارش یا تغییر قرارداد نیست.")
            }
        )
    }

    private val humanReviewDomains = setOf(
        AiWorkDomain.ACCOUNTING, AiWorkDomain.FINANCE, AiWorkDomain.CONTRACTS,
        AiWorkDomain.PROJECT, AiWorkDomain.SAFETY_QUALITY, AiWorkDomain.PROPERTY_MANAGEMENT,
        AiWorkDomain.FACILITY_OPERATIONS, AiWorkDomain.ARCHITECTURE_DESIGN, AiWorkDomain.CAD_BIM,
        AiWorkDomain.SOFTWARE_ENGINEERING, AiWorkDomain.LEGAL_COMPLIANCE, AiWorkDomain.TAX,
        AiWorkDomain.SECURITY, AiWorkDomain.ENERGY_UTILITIES
    )
    private val sensitiveDomains = setOf(
        AiWorkDomain.FINANCE, AiWorkDomain.ACCOUNTING, AiWorkDomain.CONTRACTS,
        AiWorkDomain.HUMAN_RESOURCES, AiWorkDomain.SAFETY_QUALITY, AiWorkDomain.PROPERTY_MANAGEMENT,
        AiWorkDomain.LEGAL_COMPLIANCE, AiWorkDomain.TAX, AiWorkDomain.SECURITY
    )
    private val highRiskDomains = setOf(
        AiWorkDomain.ACCOUNTING, AiWorkDomain.FINANCE, AiWorkDomain.CONTRACTS,
        AiWorkDomain.SAFETY_QUALITY, AiWorkDomain.ARCHITECTURE_DESIGN, AiWorkDomain.CAD_BIM,
        AiWorkDomain.SOFTWARE_ENGINEERING, AiWorkDomain.LEGAL_COMPLIANCE,
        AiWorkDomain.TAX, AiWorkDomain.SECURITY
    )
    private val mediumRiskDomains = setOf(
        AiWorkDomain.PROJECT, AiWorkDomain.HUMAN_RESOURCES, AiWorkDomain.PROCUREMENT,
        AiWorkDomain.PROPERTY_MANAGEMENT, AiWorkDomain.FACILITY_OPERATIONS,
        AiWorkDomain.SALES_MARKETING, AiWorkDomain.CUSTOMER_SUPPORT,
        AiWorkDomain.ENERGY_UTILITIES, AiWorkDomain.FLEET_LOGISTICS, AiWorkDomain.HOSPITALITY
    )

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
        AiWorkDomain.PROPERTY_MANAGEMENT -> "شارژ، مالکیت/سکونت، قرارداد اجاره، درخواست ساکنان، خدمات مشترک و سوابق واحدها را با تفکیک نقش تحلیل کن."
        AiWorkDomain.FACILITY_OPERATIONS -> "برنامه نگهداری پیشگیرانه، خرابی تجهیزات، دستورکار تعمیر، پیمانکار سرویس و سوابق دارایی را بررسی کن."
        AiWorkDomain.ARCHITECTURE_DESIGN -> "گزینه‌های معماری و طراحی را با brief، ابعاد، کاربری، اقلیم، بودجه و ضوابط اعلام‌شده تهیه کن؛ طرح را برای تأیید طراح مسئول نگه دار."
        AiWorkDomain.CAD_BIM -> "فایل و مدل CAD/BIM را فقط با مبدل‌های معتبر بخوان؛ نسخه، واحد، مقیاس، لایه و شناسه عناصر را حفظ کن."
        AiWorkDomain.SOFTWARE_ENGINEERING -> "نیازمندی را تحلیل، کد و آزمون پیشنهادی تولید، تغییرات را بازبینی و در محیط ایزوله اجرا کن؛ انتشار مستقیم ممنوع است."
        AiWorkDomain.LEGAL_COMPLIANCE -> "موضوع حقوقی و الزامات انطباق را با حوزه قضایی و منبع قانونی مشخص بررسی کن؛ جایگزین وکیل یا مرجع رسمی نیست."
        AiWorkDomain.TAX -> "محاسبات و تکالیف مالیاتی را با کشور، دوره، نوع مؤدی و مستندات بررسی کن؛ ارسال اظهارنامه نیازمند تأیید حسابدار مجاز است."
        AiWorkDomain.SALES_MARKETING -> "قیف فروش، مشتریان، کمپین، کانال و شاخص‌های عملکرد را تحلیل و پیشنهاد قابل سنجش ارائه کن."
        AiWorkDomain.CUSTOMER_SUPPORT -> "درخواست‌ها و شکایت‌ها را دسته‌بندی، پاسخ پیشنهادی و ارجاع به مسئول تهیه کن."
        AiWorkDomain.ENERGY_UTILITIES -> "مصرف آب، برق، گاز و انرژی را با کنتور، دوره، تعرفه و قبض‌های ثبت‌شده تحلیل کن."
        AiWorkDomain.FLEET_LOGISTICS -> "مسیر، مأموریت، سرویس خودرو، سوخت، تحویل و هزینه حمل را با سوابق معتبر بررسی کن."
        AiWorkDomain.HOSPITALITY -> "رزرو، پذیرش، خانه‌داری، خدمات مهمان و عملیات رستوران/هتل را با سطح دسترسی نقش‌ها هماهنگ کن."
        AiWorkDomain.SECURITY -> "نقش‌ها، دسترسی‌ها، رخدادها و ممیزی را بررسی کن؛ هیچ دسترسی ممتاز را خودکار اعطا نکن."
        AiWorkDomain.RESEARCH -> "پژوهش چندمنبعی انجام بده، تاریخ و اعتبار منابع را ثبت کن و تعارض شواهد را آشکار کن."
    }

    /** Default-deny authorization for actions that mutate records or create external effects. */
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
