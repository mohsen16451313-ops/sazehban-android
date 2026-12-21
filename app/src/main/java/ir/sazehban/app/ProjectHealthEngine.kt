package ir.sazehban.app

enum class ProjectRiskLevel { INFO, LOW, MEDIUM, HIGH, CRITICAL }
enum class ProjectFindingDomain { FINANCE, PROCUREMENT, SCHEDULE, DOCUMENTS, SECURITY, DATA_SYNC, GOVERNANCE }
enum class ProjectProposalType { REVIEW_RECORD, REQUEST_MISSING_DOCUMENT, RECONCILE_PAYMENT, RESOLVE_SYNC_CONFLICT, REVIEW_BUDGET, REVIEW_ACCESS, NONE }

/** Snapshot is supplied by repositories. This engine is read-only and never mutates business data. */
data class ProjectMonitorSnapshot(
    val projectId: String, val projectName: String, val capturedAt: Long,
    val approvedBudgetRial: Long? = null, val committedCostRial: Long = 0L, val paidCostRial: Long = 0L,
    val pendingExpenseCount: Int = 0, val overduePaymentCount: Int = 0,
    val invoicesMissingAttachmentCount: Int = 0, val duplicateInvoiceReferenceCount: Int = 0,
    val unresolvedSyncConflictCount: Int = 0, val daysSinceLastVerifiedBackup: Int? = null,
    val activeUnknownDeviceCount: Int = 0, val failedAuthenticationCount24h: Int = 0,
    val privilegedRoleChanges24h: Int = 0, val contractsMissingSignedCopyCount: Int = 0
)
data class ProjectFinding(
    val code: String, val domain: ProjectFindingDomain, val severity: ProjectRiskLevel,
    val title: String, val evidence: String, val recommendation: String,
    val proposalType: ProjectProposalType, val requiresHumanApproval: Boolean = true
)
data class ProjectHealthReport(
    val projectId: String, val projectName: String, val generatedAt: Long,
    val score: Int, val findings: List<ProjectFinding>, val criticalCount: Int, val highCount: Int
)

object ProjectHealthEngine {
    fun analyze(s: ProjectMonitorSnapshot): ProjectHealthReport {
        require(s.projectId.isNotBlank() && s.projectName.isNotBlank() && s.capturedAt > 0L)
        require(s.committedCostRial >= 0L && s.paidCostRial >= 0L)
        val f = mutableListOf<ProjectFinding>()
        fun add(code: String, domain: ProjectFindingDomain, level: ProjectRiskLevel,
                title: String, evidence: String, advice: String, proposal: ProjectProposalType) {
            f += ProjectFinding(code, domain, level, title, evidence, advice, proposal)
        }
        val budget = s.approvedBudgetRial
        if (budget != null && budget > 0L && s.committedCostRial > budget)
            add("BUDGET_COMMITMENT_OVER", ProjectFindingDomain.FINANCE, ProjectRiskLevel.CRITICAL,
                "تعهدات از بودجه مصوب عبور کرده‌اند",
                "تعهد " + s.committedCostRial + " ریال؛ بودجه " + budget + " ریال",
                "ریز تعهدات، قراردادها و تغییرات مصوب بررسی و مغایرت مستند شود.", ProjectProposalType.REVIEW_BUDGET)
        else if (budget != null && budget > 0L && s.committedCostRial >= budget * 9L / 10L)
            add("BUDGET_NEAR_LIMIT", ProjectFindingDomain.FINANCE, ProjectRiskLevel.HIGH,
                "مصرف تعهدی بودجه به ۹۰ درصد رسیده است",
                "تعهد " + s.committedCostRial + " ریال از بودجه " + budget + " ریال",
                "هزینه تکمیل و تعهدات آتی پیش از سفارش جدید بررسی شود.", ProjectProposalType.REVIEW_BUDGET)
        if (s.pendingExpenseCount > 0) add("EXPENSES_PENDING_APPROVAL", ProjectFindingDomain.GOVERNANCE, ProjectRiskLevel.MEDIUM,
            "هزینه‌های منتظر تأیید وجود دارد", "تعداد " + s.pendingExpenseCount + " هزینه در صف بررسی است.",
            "اسناد توسط حسابدار و مدیر مستقل بررسی شوند؛ تأیید خودکار ممنوع است.", ProjectProposalType.REVIEW_RECORD)
        if (s.overduePaymentCount > 0) add("PAYMENTS_OVERDUE", ProjectFindingDomain.FINANCE, ProjectRiskLevel.HIGH,
            "پرداخت سررسیدگذشته وجود دارد", "تعداد " + s.overduePaymentCount + " پرداخت سررسیدگذشته",
            "قرارداد، وضعیت پرداخت و مدرک تسویه تطبیق داده شود.", ProjectProposalType.RECONCILE_PAYMENT)
        if (s.invoicesMissingAttachmentCount > 0) add("INVOICE_EVIDENCE_MISSING", ProjectFindingDomain.PROCUREMENT, ProjectRiskLevel.MEDIUM,
            "فاکتور بدون مدرک پیوست وجود دارد", "تعداد " + s.invoicesMissingAttachmentCount + " فاکتور",
            "نسخه معتبر فاکتور یا توضیح مستند استثنا ثبت شود.", ProjectProposalType.REQUEST_MISSING_DOCUMENT)
        if (s.duplicateInvoiceReferenceCount > 0) add("POSSIBLE_DUPLICATE_INVOICE", ProjectFindingDomain.PROCUREMENT, ProjectRiskLevel.HIGH,
            "شماره فاکتور تکراری یا مشکوک شناسایی شد", "تعداد " + s.duplicateInvoiceReferenceCount + " مورد",
            "فروشنده، شماره، تاریخ و مبلغ تطبیق داده شود؛ حذف خودکار ممنوع است.", ProjectProposalType.REVIEW_RECORD)
        if (s.unresolvedSyncConflictCount > 0) add("SYNC_CONFLICT_UNRESOLVED", ProjectFindingDomain.DATA_SYNC, ProjectRiskLevel.HIGH,
            "تعارض داده بین دستگاه‌ها حل‌نشده است", "تعداد " + s.unresolvedSyncConflictCount + " تعارض",
            "نسخه‌های هر دستگاه حفظ و تعارض با تصمیم کاربر مجاز حل شود.", ProjectProposalType.RESOLVE_SYNC_CONFLICT)
        s.daysSinceLastVerifiedBackup?.let { age ->
            if (age >= 7) add("BACKUP_STALE", ProjectFindingDomain.SECURITY,
                if (age >= 14) ProjectRiskLevel.CRITICAL else ProjectRiskLevel.HIGH,
                "پشتیبان تأییدشده قدیمی است", age.toString() + " روز از آخرین پشتیبان تأییدشده گذشته است.",
                "پشتیبان رمزگذاری‌شده تهیه و بازیابی آزمایشی در محیط جداگانه بررسی شود.", ProjectProposalType.REVIEW_ACCESS)
        }
        if (s.activeUnknownDeviceCount > 0) add("UNKNOWN_DEVICE_ACTIVE", ProjectFindingDomain.SECURITY, ProjectRiskLevel.CRITICAL,
            "دستگاه ناشناس به سازمان متصل است", "تعداد " + s.activeUnknownDeviceCount + " دستگاه ناشناس فعال",
            "همگام‌سازی متوقف و هویت دستگاه بررسی شود؛ لغو دسترسی با تأیید مالک انجام شود.", ProjectProposalType.REVIEW_ACCESS)
        if (s.failedAuthenticationCount24h >= 10) add("AUTH_FAILURE_SPIKE", ProjectFindingDomain.SECURITY, ProjectRiskLevel.HIGH,
            "افزایش غیرعادی تلاش‌های ناموفق ورود", "تعداد " + s.failedAuthenticationCount24h + " تلاش ناموفق در ۲۴ ساعت",
            "رخدادها بررسی و محدودسازی و احراز هویت چندمرحله‌ای اعمال شود.", ProjectProposalType.REVIEW_ACCESS)
        if (s.privilegedRoleChanges24h > 0) add("PRIVILEGED_ROLE_CHANGE", ProjectFindingDomain.SECURITY, ProjectRiskLevel.CRITICAL,
            "تغییر سطح دسترسی حساس ثبت شده است", "تعداد " + s.privilegedRoleChanges24h + " تغییر نقش",
            "عامل، تأییدکنندگان، دستگاه و دامنه تغییر ممیزی شود.", ProjectProposalType.REVIEW_ACCESS)
        if (s.contractsMissingSignedCopyCount > 0) add("CONTRACT_SIGNATURE_MISSING", ProjectFindingDomain.DOCUMENTS, ProjectRiskLevel.HIGH,
            "قرارداد فاقد نسخه امضاشده است", "تعداد " + s.contractsMissingSignedCopyCount + " قرارداد",
            "نسخه امضاشده یا وضعیت حقوقی قرارداد توسط مسئول مجاز بررسی شود.", ProjectProposalType.REQUEST_MISSING_DOCUMENT)

        val weight = mapOf(ProjectRiskLevel.INFO to 0, ProjectRiskLevel.LOW to 2,
            ProjectRiskLevel.MEDIUM to 5, ProjectRiskLevel.HIGH to 12, ProjectRiskLevel.CRITICAL to 25)
        val sorted = f.sortedWith(compareByDescending<ProjectFinding> { weight[it.severity] ?: 0 }.thenBy { it.code })
        val score = (100 - sorted.sumOf { weight[it.severity] ?: 0 }).coerceAtLeast(0)
        return ProjectHealthReport(s.projectId, s.projectName, s.capturedAt, score, sorted,
            sorted.count { it.severity == ProjectRiskLevel.CRITICAL },
            sorted.count { it.severity == ProjectRiskLevel.HIGH })
    }
}
