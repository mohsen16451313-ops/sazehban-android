package ir.sazehban.app

/**
 * Sazehban governance policy core.
 *
 * Security boundary: this evaluator is deterministic and deny-by-default.
 * A production server must call it (or an equivalent server-side policy service)
 * for every request. UI visibility is never an authorization check.
 *
 * Approval signatures must be verified by a trusted server implementation of
 * ApprovalVerifier. The default verifier deliberately rejects every approval.
 */
enum class GovernanceRole {
    OWNER, EXECUTIVE, PROJECT_MANAGER, ACCOUNTANT, HR, ENGINEER,
    SECURITY_ADMIN, DEVELOPER, EMPLOYEE, AUDITOR
}

enum class GovernancePermission {
    PROJECT_READ, PROJECT_ANALYZE, PROJECT_PROPOSE,
    EXPENSE_DRAFT_CREATE, EXPENSE_SUBMIT,
    CONTRACT_DRAFT_CREATE, CONTRACT_READ,
    PAYMENT_REQUEST, PAYMENT_EXECUTE,
    EXPENSE_APPROVE_ACCOUNTING, EXPENSE_APPROVE_MANAGEMENT,
    CONTRACT_SIGN, CONTRACT_AMEND, CONTRACT_TERMINATE,
    FINANCIAL_RECORD_DELETE, USER_ROLE_CHANGE, POLICY_CHANGE,
    APP_CORE_CHANGE, RELEASE_PUBLISH, PERSONAL_DATA_READ,
    PERSONAL_DATA_EXPORT, PERSONAL_DATA_DELETE, EXTERNAL_SHARE
}

enum class GovernanceAction {
    READ_PROJECT, ANALYZE_PROJECT, PROPOSE_CHANGE, GENERATE_REPORT,
    CREATE_EXPENSE_DRAFT, SUBMIT_EXPENSE_FOR_REVIEW,
    CREATE_CONTRACT_DRAFT, READ_CONTRACT,
    REQUEST_PAYMENT, EXECUTE_PAYMENT,
    APPROVE_EXPENSE_ACCOUNTING, APPROVE_EXPENSE_MANAGEMENT,
    SIGN_CONTRACT, AMEND_CONTRACT, TERMINATE_CONTRACT,
    DELETE_FINANCIAL_RECORD, CHANGE_USER_ROLE, CHANGE_SECURITY_POLICY,
    MODIFY_APPLICATION_CORE, PUBLISH_RELEASE,
    READ_PERSONAL_DATA, EXPORT_PERSONAL_DATA, DELETE_PERSONAL_DATA,
    SHARE_DATA_EXTERNALLY
}

enum class GovernanceDecisionCode {
    ALLOW, UNAUTHENTICATED, ACCOUNT_INACTIVE, ORGANIZATION_SCOPE_MISMATCH,
    PROJECT_SCOPE_MISMATCH, PERMISSION_MISSING, MFA_REQUIRED,
    AI_EXECUTION_FORBIDDEN, APPROVALS_REQUIRED, APPROVAL_INVALID,
    APPROVAL_EXPIRED, APPROVER_NOT_INDEPENDENT, APPROVER_ROLE_MISSING
}

data class GovernancePrincipal(
    val userId: String,
    val organizationId: String,
    val projectIds: Set<String>,
    val roles: Set<GovernanceRole>,
    val permissions: Set<GovernancePermission>,
    val authenticated: Boolean,
    val active: Boolean,
    val mfaVerified: Boolean,
    val isAiAgent: Boolean = false
)

data class GovernanceRequest(
    val action: GovernanceAction,
    val organizationId: String,
    val projectId: String?,
    val resourceId: String,
    /** Stable server-generated digest of action + tenant + project + resource + payload. */
    val requestDigest: String,
    val nowEpochMillis: Long
)

data class ApprovalEvidence(
    val approvalId: String,
    val approverUserId: String,
    val approverRoles: Set<GovernanceRole>,
    val requestDigest: String,
    val approvedAtEpochMillis: Long,
    val expiresAtEpochMillis: Long,
    /** Opaque signature/token. Never trust a client-provided boolean as proof. */
    val signedProof: String
)

fun interface ApprovalVerifier {
    /** Must verify signature, issuer, audience, tenant, request digest and revocation server-side. */
    fun verify(evidence: ApprovalEvidence, request: GovernanceRequest): Boolean
}

/** Safe default until a real server-side cryptographic verifier is installed. */
object DenyAllApprovalVerifier : ApprovalVerifier {
    override fun verify(evidence: ApprovalEvidence, request: GovernanceRequest): Boolean = false
}

data class GovernanceDecision(
    val allowed: Boolean,
    val code: GovernanceDecisionCode,
    val explanation: String,
    val requiredApproverRoles: Set<GovernanceRole> = emptySet()
)

object GovernancePolicy {
    private val aiSafeActions = setOf(
        GovernanceAction.READ_PROJECT,
        GovernanceAction.ANALYZE_PROJECT,
        GovernanceAction.PROPOSE_CHANGE,
        GovernanceAction.GENERATE_REPORT,
        GovernanceAction.CREATE_EXPENSE_DRAFT,
        GovernanceAction.CREATE_CONTRACT_DRAFT,
        GovernanceAction.READ_CONTRACT
    )

    private val permissionByAction = mapOf(
        GovernanceAction.READ_PROJECT to GovernancePermission.PROJECT_READ,
        GovernanceAction.ANALYZE_PROJECT to GovernancePermission.PROJECT_ANALYZE,
        GovernanceAction.PROPOSE_CHANGE to GovernancePermission.PROJECT_PROPOSE,
        GovernanceAction.GENERATE_REPORT to GovernancePermission.PROJECT_READ,
        GovernanceAction.CREATE_EXPENSE_DRAFT to GovernancePermission.EXPENSE_DRAFT_CREATE,
        GovernanceAction.SUBMIT_EXPENSE_FOR_REVIEW to GovernancePermission.EXPENSE_SUBMIT,
        GovernanceAction.CREATE_CONTRACT_DRAFT to GovernancePermission.CONTRACT_DRAFT_CREATE,
        GovernanceAction.READ_CONTRACT to GovernancePermission.CONTRACT_READ,
        GovernanceAction.REQUEST_PAYMENT to GovernancePermission.PAYMENT_REQUEST,
        GovernanceAction.EXECUTE_PAYMENT to GovernancePermission.PAYMENT_EXECUTE,
        GovernanceAction.APPROVE_EXPENSE_ACCOUNTING to GovernancePermission.EXPENSE_APPROVE_ACCOUNTING,
        GovernanceAction.APPROVE_EXPENSE_MANAGEMENT to GovernancePermission.EXPENSE_APPROVE_MANAGEMENT,
        GovernanceAction.SIGN_CONTRACT to GovernancePermission.CONTRACT_SIGN,
        GovernanceAction.AMEND_CONTRACT to GovernancePermission.CONTRACT_AMEND,
        GovernanceAction.TERMINATE_CONTRACT to GovernancePermission.CONTRACT_TERMINATE,
        GovernanceAction.DELETE_FINANCIAL_RECORD to GovernancePermission.FINANCIAL_RECORD_DELETE,
        GovernanceAction.CHANGE_USER_ROLE to GovernancePermission.USER_ROLE_CHANGE,
        GovernanceAction.CHANGE_SECURITY_POLICY to GovernancePermission.POLICY_CHANGE,
        GovernanceAction.MODIFY_APPLICATION_CORE to GovernancePermission.APP_CORE_CHANGE,
        GovernanceAction.PUBLISH_RELEASE to GovernancePermission.RELEASE_PUBLISH,
        GovernanceAction.READ_PERSONAL_DATA to GovernancePermission.PERSONAL_DATA_READ,
        GovernanceAction.EXPORT_PERSONAL_DATA to GovernancePermission.PERSONAL_DATA_EXPORT,
        GovernanceAction.DELETE_PERSONAL_DATA to GovernancePermission.PERSONAL_DATA_DELETE,
        GovernanceAction.SHARE_DATA_EXTERNALLY to GovernancePermission.EXTERNAL_SHARE
    )

    private val mfaActions = setOf(
        GovernanceAction.EXECUTE_PAYMENT, GovernanceAction.SIGN_CONTRACT,
        GovernanceAction.AMEND_CONTRACT, GovernanceAction.TERMINATE_CONTRACT,
        GovernanceAction.DELETE_FINANCIAL_RECORD, GovernanceAction.CHANGE_USER_ROLE,
        GovernanceAction.CHANGE_SECURITY_POLICY, GovernanceAction.MODIFY_APPLICATION_CORE,
        GovernanceAction.PUBLISH_RELEASE, GovernanceAction.EXPORT_PERSONAL_DATA,
        GovernanceAction.DELETE_PERSONAL_DATA, GovernanceAction.SHARE_DATA_EXTERNALLY
    )

    private val dualControl: Map<GovernanceAction, Set<GovernanceRole>> = mapOf(
        GovernanceAction.EXECUTE_PAYMENT to setOf(GovernanceRole.ACCOUNTANT, GovernanceRole.OWNER),
        GovernanceAction.SIGN_CONTRACT to setOf(GovernanceRole.PROJECT_MANAGER, GovernanceRole.OWNER),
        GovernanceAction.AMEND_CONTRACT to setOf(GovernanceRole.PROJECT_MANAGER, GovernanceRole.OWNER),
        GovernanceAction.TERMINATE_CONTRACT to setOf(GovernanceRole.PROJECT_MANAGER, GovernanceRole.OWNER),
        GovernanceAction.DELETE_FINANCIAL_RECORD to setOf(GovernanceRole.ACCOUNTANT, GovernanceRole.OWNER),
        GovernanceAction.CHANGE_USER_ROLE to setOf(GovernanceRole.SECURITY_ADMIN, GovernanceRole.OWNER),
        GovernanceAction.CHANGE_SECURITY_POLICY to setOf(GovernanceRole.SECURITY_ADMIN, GovernanceRole.OWNER),
        GovernanceAction.MODIFY_APPLICATION_CORE to setOf(GovernanceRole.DEVELOPER, GovernanceRole.OWNER),
        GovernanceAction.PUBLISH_RELEASE to setOf(GovernanceRole.DEVELOPER, GovernanceRole.OWNER),
        GovernanceAction.EXPORT_PERSONAL_DATA to setOf(GovernanceRole.SECURITY_ADMIN, GovernanceRole.OWNER),
        GovernanceAction.DELETE_PERSONAL_DATA to setOf(GovernanceRole.SECURITY_ADMIN, GovernanceRole.OWNER),
        GovernanceAction.SHARE_DATA_EXTERNALLY to setOf(GovernanceRole.SECURITY_ADMIN, GovernanceRole.OWNER)
    )

    fun evaluate(
        principal: GovernancePrincipal,
        request: GovernanceRequest,
        approvals: List<ApprovalEvidence> = emptyList(),
        approvalVerifier: ApprovalVerifier = DenyAllApprovalVerifier
    ): GovernanceDecision {
        fun deny(code: GovernanceDecisionCode, message: String, roles: Set<GovernanceRole> = emptySet()) =
            GovernanceDecision(false, code, message, roles)

        if (!principal.authenticated || principal.userId.isBlank()) {
            return deny(GovernanceDecisionCode.UNAUTHENTICATED, "هویت کاربر احراز نشده است.")
        }
        if (!principal.active) {
            return deny(GovernanceDecisionCode.ACCOUNT_INACTIVE, "حساب کاربری فعال نیست.")
        }
        if (principal.organizationId != request.organizationId || request.organizationId.isBlank()) {
            return deny(GovernanceDecisionCode.ORGANIZATION_SCOPE_MISMATCH, "درخواست خارج از محدوده سازمان کاربر است.")
        }
        if (request.projectId != null && request.projectId !in principal.projectIds) {
            return deny(GovernanceDecisionCode.PROJECT_SCOPE_MISMATCH, "کاربر به این پروژه دسترسی ندارد.")
        }
        if (principal.isAiAgent && request.action !in aiSafeActions) {
            return deny(GovernanceDecisionCode.AI_EXECUTION_FORBIDDEN, "هوش مصنوعی فقط مجاز به خواندن، تحلیل، پیشنهاد و تهیه پیش‌نویس است؛ اجرای این عملیات ممنوع است.")
        }
        val permission = permissionByAction[request.action]
            ?: return deny(GovernanceDecisionCode.PERMISSION_MISSING, "برای این عملیات مجوز تعریف نشده است.")
        if (permission !in principal.permissions) {
            return deny(GovernanceDecisionCode.PERMISSION_MISSING, "مجوز لازم برای این عملیات وجود ندارد.")
        }
        if (request.action in mfaActions && !principal.mfaVerified) {
            return deny(GovernanceDecisionCode.MFA_REQUIRED, "برای این عملیات احراز هویت چندمرحله‌ای الزامی است.")
        }

        val requiredRoles = dualControl[request.action].orEmpty()
        if (requiredRoles.isNotEmpty()) {
            if (approvals.size < requiredRoles.size) {
                return deny(GovernanceDecisionCode.APPROVALS_REQUIRED, "تأیید مستقل دو مسئول مجاز لازم است.", requiredRoles)
            }
            val valid = approvals.filter { evidence ->
                evidence.approverUserId.isNotBlank() &&
                    evidence.approverUserId != principal.userId &&
                    evidence.requestDigest == request.requestDigest &&
                    evidence.approvedAtEpochMillis <= request.nowEpochMillis &&
                    evidence.expiresAtEpochMillis > request.nowEpochMillis &&
                    approvalVerifier.verify(evidence, request)
            }
            if (valid.size < requiredRoles.size) {
                val hasExpired = approvals.any { it.expiresAtEpochMillis <= request.nowEpochMillis }
                return deny(
                    if (hasExpired) GovernanceDecisionCode.APPROVAL_EXPIRED else GovernanceDecisionCode.APPROVAL_INVALID,
                    "مدرک تأیید معتبر و امضاشده توسط سرور موجود نیست.",
                    requiredRoles
                )
            }
            if (valid.map { it.approverUserId }.distinct().size < requiredRoles.size) {
                return deny(GovernanceDecisionCode.APPROVER_NOT_INDEPENDENT, "تأییدها باید از افراد مستقل و متفاوت باشند.", requiredRoles)
            }
            val rolesCovered = requiredRoles.all { required ->
                valid.any { it.approverRoles.contains(required) }
            }
            if (!rolesCovered) {
                return deny(GovernanceDecisionCode.APPROVER_ROLE_MISSING, "تأییدکنندگان نقش‌های لازم را ندارند.", requiredRoles)
            }
        }
        return GovernanceDecision(true, GovernanceDecisionCode.ALLOW, "مجوز عملیات تأیید شد.")
    }
}
