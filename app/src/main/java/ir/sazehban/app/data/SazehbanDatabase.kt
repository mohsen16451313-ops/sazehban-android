package ir.sazehban.app.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Room
import androidx.room.RoomDatabase
import ir.sazehban.app.sync.BusinessSyncScheduler

/**
 * Durable local data foundation for the offline-first client.
 * Sensitive business operations must still be authorized and validated by the server.
 */
@Entity(tableName = "local_projects", indices = [Index(value = ["organizationId", "name"], unique = true)])
data class LocalProjectEntity(
    @PrimaryKey val id: String,
    val organizationId: String,
    val name: String,
    val createdAt: Long,
    val updatedAt: Long,
    val archived: Boolean = false
)

@Entity(
    tableName = "project_profiles",
    indices = [Index(value = ["organizationId", "projectId"], unique = true)]
)
data class ProjectProfileEntity(
    @PrimaryKey val projectId: String,
    val organizationId: String,
    val address: String = "",
    val deedNumber: String = "",
    val permitNumber: String = "",
    val projectType: String = "MIXED",
    val landAreaSqm: Double = 0.0,
    val grossFloorAreaSqm: Double = 0.0,
    val netAreaSqm: Double = 0.0,
    val buildingCount: Int = 1,
    val floorsAbove: Int = 0,
    val floorsBelow: Int = 0,
    val residentialUnitCount: Int = 0,
    val commercialUnitCount: Int = 0,
    val officeUnitCount: Int = 0,
    val parkingCount: Int = 0,
    val storageCount: Int = 0,
    val notes: String = "",
    val updatedAt: Long
)

@Entity(
    tableName = "project_owners",
    indices = [Index(value = ["organizationId", "projectId"]), Index(value = ["organizationId", "projectId", "normalizedName"])]
)
data class ProjectOwnerEntity(
    @PrimaryKey val id: String,
    val organizationId: String,
    val projectId: String,
    val name: String,
    val normalizedName: String,
    val shareBasisPoints: Int,
    val contributionAmountRial: Long = 0L,
    val notes: String = "",
    val createdAt: Long,
    val updatedAt: Long,
    val archived: Boolean = false
)

@Entity(
    tableName = "project_units",
    indices = [
        Index(value = ["organizationId", "projectId"]),
        Index(value = ["organizationId", "projectId", "buildingNumber", "unitNumber"], unique = true)
    ]
)
data class ProjectUnitEntity(
    @PrimaryKey val id: String,
    val organizationId: String,
    val projectId: String,
    val buildingNumber: Int = 1,
    val unitNumber: String,
    val floorNumber: Int,
    val useType: String,
    val areaSqm: Double = 0.0,
    val parkingNumber: String? = null,
    val storageNumber: String? = null,
    val ownerId: String? = null,
    val saleStatus: String = "UNASSIGNED",
    val salePriceRial: Long = 0L,
    val notes: String = "",
    val createdAt: Long,
    val updatedAt: Long,
    val archived: Boolean = false
)

@Entity(
    tableName = "project_unit_owners",
    indices = [
        Index(value = ["organizationId", "projectId", "unitId"]),
        Index(value = ["organizationId", "projectId", "ownerId"]),
        Index(value = ["organizationId", "projectId", "unitId", "ownerId"], unique = true)
    ]
)
data class ProjectUnitOwnerEntity(
    @PrimaryKey val id: String,
    val organizationId: String,
    val projectId: String,
    val unitId: String,
    val ownerId: String,
    val shareBasisPoints: Int,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(
    tableName = "sync_outbox",
    indices = [
        Index(value = ["state", "createdAt"]),
        Index(value = ["organizationId", "projectId"]),
        Index(value = ["idempotencyKey"], unique = true)
    ]
)
data class SyncOutboxEntity(
    @PrimaryKey val id: String,
    val organizationId: String,
    val projectId: String?,
    val entityType: String,
    val entityId: String,
    val operation: String,
    val payloadJson: String,
    val baseVersion: Long?,
    val idempotencyKey: String,
    val createdAt: Long,
    val attempts: Int = 0,
    val state: String = STATE_PENDING,
    val lastError: String? = null
) {
    companion object {
        const val STATE_PENDING = "PENDING"
        const val STATE_SENDING = "SENDING"
        const val STATE_SYNCED = "SYNCED"
        const val STATE_CONFLICT = "CONFLICT"
        const val STATE_FAILED = "FAILED"
    }
}

@Dao
interface LocalProjectDao {
    @Query("SELECT * FROM local_projects WHERE organizationId = :organizationId AND archived = 0 ORDER BY updatedAt DESC")
    suspend fun activeProjects(organizationId: String): List<LocalProjectEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(project: LocalProjectEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(project: LocalProjectEntity): Long

    @Query("SELECT * FROM local_projects WHERE organizationId = :organizationId AND name = :name COLLATE NOCASE LIMIT 1")
    suspend fun findByNameForOrganization(organizationId: String, name: String): LocalProjectEntity?

    @Query("UPDATE local_projects SET archived = 0, updatedAt = :updatedAt WHERE organizationId = :organizationId AND name = :name COLLATE NOCASE")
    suspend fun restoreByNameForOrganization(organizationId: String, name: String, updatedAt: Long): Int

    @Query("UPDATE local_projects SET archived = 1, updatedAt = :updatedAt WHERE organizationId = :organizationId AND name = :name COLLATE NOCASE AND archived = 0")
    suspend fun archiveByNameForOrganization(organizationId: String, name: String, updatedAt: Long): Int

    @Query("SELECT * FROM local_projects WHERE id = :projectId AND organizationId = :organizationId LIMIT 1")
    suspend fun findByIdForOrganization(projectId: String, organizationId: String): LocalProjectEntity?

    @Query("UPDATE local_projects SET name = :name, updatedAt = :updatedAt WHERE id = :projectId AND organizationId = :organizationId AND archived = 0")
    suspend fun renameForOrganization(projectId: String, organizationId: String, name: String, updatedAt: Long): Int
}

@Dao
interface ProjectProfileDao {
    @Query("SELECT * FROM project_profiles WHERE organizationId = :organizationId AND projectId = :projectId LIMIT 1")
    suspend fun profile(organizationId: String, projectId: String): ProjectProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveProfile(profile: ProjectProfileEntity)

    @Query("SELECT * FROM project_owners WHERE organizationId = :organizationId AND projectId = :projectId AND archived = 0 ORDER BY normalizedName")
    suspend fun owners(organizationId: String, projectId: String): List<ProjectOwnerEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertOwners(owners: List<ProjectOwnerEntity>)

    @Query("SELECT * FROM project_owners WHERE id = :ownerId AND organizationId = :organizationId AND projectId = :projectId LIMIT 1")
    suspend fun ownerForProject(organizationId: String, projectId: String, ownerId: String): ProjectOwnerEntity?

    @Query("SELECT * FROM project_owners WHERE id = :ownerId AND organizationId = :organizationId AND projectId = :projectId AND archived = 0 LIMIT 1")
    suspend fun activeOwner(organizationId: String, projectId: String, ownerId: String): ProjectOwnerEntity?

    @Query("UPDATE project_owners SET archived = 1, updatedAt = :updatedAt WHERE organizationId = :organizationId AND projectId = :projectId")
    suspend fun archiveOwners(organizationId: String, projectId: String, updatedAt: Long): Int

    @Query("SELECT * FROM project_units WHERE organizationId = :organizationId AND projectId = :projectId AND archived = 0 ORDER BY buildingNumber, floorNumber, unitNumber")
    suspend fun units(organizationId: String, projectId: String): List<ProjectUnitEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertUnits(units: List<ProjectUnitEntity>)

    @Query("""
        UPDATE project_units
        SET buildingNumber = :buildingNumber,
            unitNumber = :unitNumber,
            floorNumber = :floorNumber,
            useType = :useType,
            areaSqm = :areaSqm,
            parkingNumber = :parkingNumber,
            storageNumber = :storageNumber,
            ownerId = :ownerId,
            saleStatus = :saleStatus,
            salePriceRial = :salePriceRial,
            notes = :notes,
            updatedAt = :updatedAt
        WHERE id = :unitId AND organizationId = :organizationId
          AND projectId = :projectId AND archived = 0
    """)
    suspend fun updateUnit(
        organizationId: String,
        projectId: String,
        unitId: String,
        buildingNumber: Int,
        unitNumber: String,
        floorNumber: Int,
        useType: String,
        areaSqm: Double,
        parkingNumber: String?,
        storageNumber: String?,
        ownerId: String?,
        saleStatus: String,
        salePriceRial: Long,
        notes: String,
        updatedAt: Long
    ): Int

    @Query("UPDATE project_units SET archived = 1, updatedAt = :updatedAt WHERE organizationId = :organizationId AND projectId = :projectId")
    suspend fun archiveUnits(organizationId: String, projectId: String, updatedAt: Long): Int

    @Query("SELECT * FROM project_unit_owners WHERE organizationId = :organizationId AND projectId = :projectId AND unitId = :unitId ORDER BY ownerId")
    suspend fun unitOwners(organizationId: String, projectId: String, unitId: String): List<ProjectUnitOwnerEntity>

    @Query("SELECT COUNT(*) FROM project_units WHERE id = :unitId AND organizationId = :organizationId AND projectId = :projectId AND archived = 0")
    suspend fun activeUnitCount(organizationId: String, projectId: String, unitId: String): Int

    @Query("DELETE FROM project_unit_owners WHERE organizationId = :organizationId AND projectId = :projectId AND unitId = :unitId")
    suspend fun deleteUnitOwners(organizationId: String, projectId: String, unitId: String): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertUnitOwners(owners: List<ProjectUnitOwnerEntity>)

    @Transaction
    suspend fun replaceUnitOwners(
        organizationId: String,
        projectId: String,
        unitId: String,
        owners: List<ProjectUnitOwnerEntity>
    ) {
        require(activeUnitCount(organizationId, projectId, unitId) == 1) { "واحد فعال در این پروژه پیدا نشد." }
        require(owners.all { it.organizationId == organizationId && it.projectId == projectId && it.unitId == unitId }) {
            "مالکیت واحد به پروژه یا سازمان دیگری تعلق دارد."
        }
        validateUnitOwnershipShares(owners.map { UnitOwnerShare(it.ownerId, it.shareBasisPoints) })
        owners.forEach { owner ->
            require(activeOwner(organizationId, projectId, owner.ownerId) != null) {
                "یکی از مالکان انتخاب‌شده در این پروژه وجود ندارد یا بایگانی شده است."
            }
        }
        deleteUnitOwners(organizationId, projectId, unitId)
        if (owners.isNotEmpty()) insertUnitOwners(owners)
    }

    @Transaction
    suspend fun updateUnitWithOwners(
        organizationId: String,
        projectId: String,
        unitId: String,
        buildingNumber: Int,
        unitNumber: String,
        floorNumber: Int,
        useType: String,
        areaSqm: Double,
        parkingNumber: String?,
        storageNumber: String?,
        saleStatus: String,
        salePriceRial: Long,
        notes: String,
        updatedAt: Long,
        owners: List<ProjectUnitOwnerEntity>
    ): Int {
        require(buildingNumber > 0) { "شماره ساختمان باید عددی مثبت باشد." }
        require(unitNumber.isNotBlank()) { "شماره واحد الزامی است." }
        require(areaSqm >= 0.0 && areaSqm.isFinite()) { "متراژ واحد نامعتبر است." }
        require(salePriceRial >= 0L) { "قیمت فروش نمی‌تواند منفی باشد." }
        validateUnitOwnershipShares(owners.map { UnitOwnerShare(it.ownerId, it.shareBasisPoints) })
        require(owners.all { it.organizationId == organizationId && it.projectId == projectId && it.unitId == unitId }) {
            "مالکیت واحد به پروژه یا سازمان دیگری تعلق دارد."
        }
        val existingOwnerIds = unitOwners(organizationId, projectId, unitId).map { it.ownerId }.toSet()
        owners.forEach { owner ->
            val active = activeOwner(organizationId, projectId, owner.ownerId) != null
            val archivedButAlreadyLinked = owner.ownerId in existingOwnerIds &&
                ownerForProject(organizationId, projectId, owner.ownerId)?.archived == true
            require(active || archivedButAlreadyLinked) {
                "مالک جدید باید فعال باشد؛ مالک بایگانی‌شده فقط در صورت حفظ ارتباط قبلی مجاز است."
            }
        }
        val legacyOwnerId = owners.singleOrNull()?.takeIf { it.shareBasisPoints == 10_000 }?.ownerId
        val changed = updateUnit(
            organizationId, projectId, unitId, buildingNumber, unitNumber, floorNumber, useType,
            areaSqm, parkingNumber, storageNumber, legacyOwnerId, saleStatus, salePriceRial, notes, updatedAt
        )
        check(changed == 1) { "واحد پیدا نشد یا بایگانی شده است." }
        deleteUnitOwners(organizationId, projectId, unitId)
        if (owners.isNotEmpty()) insertUnitOwners(owners)
        return changed
    }
}

@Dao
interface SyncOutboxDao {
    @Query("SELECT * FROM sync_outbox WHERE organizationId = :organizationId AND state = 'PENDING' ORDER BY createdAt ASC LIMIT :limit")
    suspend fun pendingForOrganization(organizationId: String, limit: Int = 100): List<SyncOutboxEntity>

    /**
     * Recover work left in SENDING after process death. The scheduler must keep
     * one unique sync chain per organization so this cannot reset a live peer.
     */
    @Query("UPDATE sync_outbox SET state = 'PENDING', lastError = 'Recovered after interrupted sync' WHERE organizationId = :organizationId AND state = 'SENDING'")
    suspend fun recoverInterruptedForOrganization(organizationId: String): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun enqueue(item: SyncOutboxEntity): Long

    @Query("SELECT * FROM sync_outbox WHERE idempotencyKey = :key LIMIT 1")
    suspend fun findByIdempotencyKey(key: String): SyncOutboxEntity?

    @Query("""
        UPDATE sync_outbox
        SET state = :state, attempts = attempts + :attemptDelta, lastError = :error
        WHERE id = :id AND organizationId = :organizationId AND (
            (state = 'PENDING' AND :state IN ('SENDING', 'FAILED', 'CONFLICT')) OR
            (state = 'SENDING' AND :state IN ('PENDING', 'SYNCED', 'FAILED', 'CONFLICT')) OR
            (state = 'FAILED' AND :state = 'PENDING') OR
            (state = 'CONFLICT' AND :state = 'PENDING')
        )
    """)
    suspend fun updateStateForOrganization(id: String, organizationId: String, state: String, attemptDelta: Int = 0, error: String? = null): Int

    @Query("SELECT COUNT(*) FROM sync_outbox WHERE organizationId = :organizationId AND state IN ('PENDING', 'SENDING', 'FAILED', 'CONFLICT')")
    suspend fun outstandingCount(organizationId: String): Int
}


@Entity(tableName = "ai_research_sources", indices = [Index(value = ["enabled", "nextFetchAt"])])
data class AiResearchSourceEntity(
    @PrimaryKey val id: String, val url: String, val label: String, val domain: String,
    val enabled: Boolean = true, val trustLevel: String = "UNVERIFIED",
    val lastFetchedAt: Long = 0L, val nextFetchAt: Long = 0L,
    val etag: String? = null, val lastModified: String? = null, val lastError: String? = null,
    val createdAt: Long, val updatedAt: Long
)
@Entity(tableName = "ai_knowledge_documents", indices = [
    Index(value = ["sourceId", "contentHash"], unique = true),
    Index(value = ["domain", "publishedAt"]),
    Index(value = ["verificationState", "fetchedAt"])
])
data class AiKnowledgeDocumentEntity(
    @PrimaryKey val id: String, val sourceId: String, val url: String, val title: String,
    val domain: String, val language: String, val publishedAt: Long?, val fetchedAt: Long,
    val contentHash: String, val plainText: String, val verificationState: String = "UNVERIFIED",
    val sourceLabel: String, val etag: String? = null
)
@Entity(tableName = "ai_response_feedback", indices = [Index(value = ["createdAt"]), Index(value = ["projectId", "createdAt"])])
data class AiResponseFeedbackEntity(
    @PrimaryKey val id: String,
    val projectId: String,
    val requestText: String,
    val responseDigest: String,
    val rating: String,
    val correction: String,
    val createdAt: Long
)

@Dao
interface AiResponseFeedbackDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(item: AiResponseFeedbackEntity)

    @Query("SELECT * FROM ai_response_feedback ORDER BY createdAt DESC LIMIT :limit")
    suspend fun recent(limit: Int = 100): List<AiResponseFeedbackEntity>

    @Query("SELECT * FROM ai_response_feedback WHERE projectId = :projectId ORDER BY createdAt DESC LIMIT :limit")
    suspend fun recentForProject(projectId: String, limit: Int = 100): List<AiResponseFeedbackEntity>

    @Query("SELECT COUNT(*) FROM ai_response_feedback WHERE rating = :rating")
    suspend fun countByRating(rating: String): Int

    @Query("SELECT COUNT(*) FROM ai_response_feedback")
    suspend fun countAll(): Int
}

@Dao
interface AiKnowledgeDao {
    @Query("SELECT * FROM ai_research_sources WHERE enabled = 1 AND nextFetchAt <= :now ORDER BY nextFetchAt LIMIT :limit")
    suspend fun dueSources(now: Long, limit: Int = 10): List<AiResearchSourceEntity>
    @Query("SELECT * FROM ai_research_sources WHERE enabled = 1 ORDER BY label")
    suspend fun enabledSources(): List<AiResearchSourceEntity>
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun addSource(source: AiResearchSourceEntity)
    @Query("UPDATE ai_research_sources SET enabled = 0, updatedAt = :now WHERE id = :sourceId")
    suspend fun disableSource(sourceId: String, now: Long): Int
    @Query("UPDATE ai_research_sources SET lastFetchedAt = :fetchedAt, nextFetchAt = :nextFetchAt, etag = :etag, lastModified = :lastModified, lastError = :error, updatedAt = :fetchedAt WHERE id = :sourceId")
    suspend fun updateSourceFetch(sourceId: String, fetchedAt: Long, nextFetchAt: Long, etag: String?, lastModified: String?, error: String?)
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertKnowledge(document: AiKnowledgeDocumentEntity): Long
    @Query("SELECT * FROM ai_knowledge_documents WHERE domain = :domain AND verificationState = 'VERIFIED' ORDER BY COALESCE(publishedAt, fetchedAt) DESC LIMIT :limit")
    suspend fun verifiedKnowledge(domain: String, limit: Int = 50): List<AiKnowledgeDocumentEntity>
    @Query("SELECT * FROM ai_knowledge_documents WHERE verificationState = 'VERIFIED' ORDER BY COALESCE(publishedAt, fetchedAt) DESC LIMIT :limit")
    suspend fun allVerifiedKnowledge(limit: Int = 100): List<AiKnowledgeDocumentEntity>
    @Query("SELECT * FROM ai_knowledge_documents WHERE verificationState = 'UNVERIFIED' ORDER BY fetchedAt DESC LIMIT :limit")
    suspend fun pendingVerification(limit: Int = 100): List<AiKnowledgeDocumentEntity>
    @Query("UPDATE ai_knowledge_documents SET verificationState = :state WHERE id = :documentId AND verificationState = 'UNVERIFIED'")
    suspend fun verifyKnowledge(documentId: String, state: String): Int
    @Query("SELECT COUNT(*) FROM ai_knowledge_documents")
    suspend fun knowledgeCount(): Int
}

@Database(
    entities = [LocalProjectEntity::class, ProjectProfileEntity::class, ProjectOwnerEntity::class, ProjectUnitEntity::class, ProjectUnitOwnerEntity::class, SyncOutboxEntity::class, FinanceContractorEntity::class, FinanceContractorBankAccountEntity::class, FinanceContractorReceiptEntity::class, FinanceContractEntity::class, FinanceContractDocumentEntity::class, FinancePaymentEntity::class, FinanceExpenseEntity::class, FinanceApprovalEntity::class, AuditLogEntity::class, ProjectSectionEntity::class, PurchaseVendorEntity::class, PurchaseInvoiceEntity::class, PurchaseInvoiceLineEntity::class, PurchasePaymentScheduleEntity::class, PurchasePaymentEntity::class, UnitSaleEntity::class, UnitSaleInstallmentEntity::class, UnitSalePaymentEntity::class, ProjectChequeEntity::class, ScannedDocumentDraftEntity::class, AiResearchSourceEntity::class, AiKnowledgeDocumentEntity::class, AiResponseFeedbackEntity::class, AiChatSessionEntity::class, AiChatMessageEntity::class, AiWorkflowRunEntity::class, AiWorkflowTaskEntity::class, CreativeTaskCheckpointEntity::class, CreativeEngineHealthEntity::class, CreativeMediaExportEntity::class],
    version = 20,
    exportSchema = true
)
abstract class SazehbanDatabase : RoomDatabase() {
    abstract fun projects(): LocalProjectDao
    abstract fun projectProfiles(): ProjectProfileDao
    abstract fun outbox(): SyncOutboxDao
    abstract fun finance(): FinanceDao
    abstract fun projectAccounting(): ProjectAccountingDao
    abstract fun projectSales(): ProjectSalesDao
    abstract fun projectCheques(): ProjectChequeDao
    abstract fun scannedDocumentDrafts(): ScannedDocumentDraftDao
    abstract fun globalSearch(): ProjectGlobalSearchDao
    abstract fun aiKnowledge(): AiKnowledgeDao
    abstract fun aiResponseFeedback(): AiResponseFeedbackDao
    abstract fun aiChatHistory(): AiChatHistoryDao
    abstract fun aiWorkflows(): AiWorkflowDao
    abstract fun creativeTaskCheckpoints(): CreativeTaskCheckpointDao
    abstract fun creativeEngineHealth(): CreativeEngineHealthDao
    abstract fun creativeMediaExports(): CreativeMediaExportDao

    companion object {
        val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS finance_contractors (id TEXT NOT NULL, organizationId TEXT NOT NULL, projectId TEXT NOT NULL, name TEXT NOT NULL, normalizedName TEXT NOT NULL, trade TEXT NOT NULL, phone TEXT, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, archived INTEGER NOT NULL, PRIMARY KEY(id))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_finance_contractors_organizationId_projectId ON finance_contractors(organizationId, projectId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_finance_contractors_organizationId_projectId_normalizedName ON finance_contractors(organizationId, projectId, normalizedName)")
                db.execSQL("CREATE TABLE IF NOT EXISTS finance_contracts (id TEXT NOT NULL, organizationId TEXT NOT NULL, projectId TEXT NOT NULL, contractorId TEXT NOT NULL, title TEXT NOT NULL, totalAmount INTEGER NOT NULL, currency TEXT NOT NULL, status TEXT NOT NULL, startDate INTEGER, endDate INTEGER, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, PRIMARY KEY(id))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_finance_contracts_organizationId_projectId ON finance_contracts(organizationId, projectId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_finance_contracts_organizationId_contractorId ON finance_contracts(organizationId, contractorId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_finance_contracts_organizationId_projectId_status ON finance_contracts(organizationId, projectId, status)")
                db.execSQL("CREATE TABLE IF NOT EXISTS finance_payments (id TEXT NOT NULL, organizationId TEXT NOT NULL, projectId TEXT NOT NULL, contractId TEXT NOT NULL, contractorId TEXT NOT NULL, amount INTEGER NOT NULL, currency TEXT NOT NULL, note TEXT NOT NULL, receiptUri TEXT, approvalState TEXT NOT NULL, createdBy TEXT NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, PRIMARY KEY(id))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_finance_payments_organizationId_projectId ON finance_payments(organizationId, projectId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_finance_payments_organizationId_contractId ON finance_payments(organizationId, contractId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_finance_payments_organizationId_contractorId ON finance_payments(organizationId, contractorId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_finance_payments_organizationId_projectId_createdAt ON finance_payments(organizationId, projectId, createdAt)")
                db.execSQL("CREATE TABLE IF NOT EXISTS finance_expenses (id TEXT NOT NULL, organizationId TEXT NOT NULL, projectId TEXT NOT NULL, title TEXT NOT NULL, amount INTEGER NOT NULL, currency TEXT NOT NULL, employeeName TEXT NOT NULL, vendorName TEXT, note TEXT NOT NULL, receiptUri TEXT, approvalState TEXT NOT NULL, createdBy TEXT NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, PRIMARY KEY(id))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_finance_expenses_organizationId_projectId ON finance_expenses(organizationId, projectId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_finance_expenses_organizationId_projectId_approvalState ON finance_expenses(organizationId, projectId, approvalState)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_finance_expenses_organizationId_createdBy_createdAt ON finance_expenses(organizationId, createdBy, createdAt)")
                db.execSQL("CREATE TABLE IF NOT EXISTS finance_approvals (id TEXT NOT NULL, organizationId TEXT NOT NULL, projectId TEXT NOT NULL, recordType TEXT NOT NULL, recordId TEXT NOT NULL, stage TEXT NOT NULL, decision TEXT NOT NULL, actorId TEXT NOT NULL, actorRole TEXT NOT NULL, comment TEXT NOT NULL, createdAt INTEGER NOT NULL, PRIMARY KEY(id))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_finance_approvals_organizationId_projectId_recordType_recordId ON finance_approvals(organizationId, projectId, recordType, recordId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_finance_approvals_organizationId_actorId_createdAt ON finance_approvals(organizationId, actorId, createdAt)")
                db.execSQL("CREATE TABLE IF NOT EXISTS audit_log (id TEXT NOT NULL, organizationId TEXT NOT NULL, projectId TEXT, actorId TEXT NOT NULL, actorRole TEXT NOT NULL, action TEXT NOT NULL, entityType TEXT NOT NULL, entityId TEXT NOT NULL, beforeJson TEXT, afterJson TEXT, reason TEXT NOT NULL, createdAt INTEGER NOT NULL, PRIMARY KEY(id))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_audit_log_organizationId_projectId_createdAt ON audit_log(organizationId, projectId, createdAt)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_audit_log_organizationId_actorId_createdAt ON audit_log(organizationId, actorId, createdAt)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_audit_log_organizationId_entityType_entityId ON audit_log(organizationId, entityType, entityId)")
            }
        }


        val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS project_sections (id TEXT NOT NULL, organizationId TEXT NOT NULL, projectId TEXT NOT NULL, name TEXT NOT NULL, code TEXT NOT NULL, sortOrder INTEGER NOT NULL, archived INTEGER NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, PRIMARY KEY(id))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_project_sections_organizationId_projectId ON project_sections(organizationId, projectId)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_project_sections_organizationId_projectId_code ON project_sections(organizationId, projectId, code)")
                db.execSQL("CREATE TABLE IF NOT EXISTS purchase_vendors (id TEXT NOT NULL, organizationId TEXT NOT NULL, projectId TEXT NOT NULL, name TEXT NOT NULL, normalizedName TEXT NOT NULL, phone TEXT, taxId TEXT, address TEXT, notes TEXT NOT NULL, archived INTEGER NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, PRIMARY KEY(id))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_purchase_vendors_organizationId_projectId ON purchase_vendors(organizationId, projectId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_purchase_vendors_organizationId_projectId_normalizedName ON purchase_vendors(organizationId, projectId, normalizedName)")
                db.execSQL("CREATE TABLE IF NOT EXISTS purchase_invoices (id TEXT NOT NULL, organizationId TEXT NOT NULL, projectId TEXT NOT NULL, sectionId TEXT, vendorId TEXT, vendorNameSnapshot TEXT NOT NULL, invoiceNumber TEXT NOT NULL, issueDate INTEGER NOT NULL, dueDate INTEGER, subtotalMinor INTEGER NOT NULL, discountMinor INTEGER NOT NULL, taxMinor INTEGER NOT NULL, totalMinor INTEGER NOT NULL, currency TEXT NOT NULL, paymentTerms TEXT NOT NULL, notes TEXT NOT NULL, sourceType TEXT NOT NULL, attachmentPath TEXT, status TEXT NOT NULL, createdBy TEXT NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, PRIMARY KEY(id))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_purchase_invoices_organizationId_projectId_issueDate ON purchase_invoices(organizationId, projectId, issueDate)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_purchase_invoices_organizationId_projectId_sectionId ON purchase_invoices(organizationId, projectId, sectionId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_purchase_invoices_organizationId_projectId_vendorId ON purchase_invoices(organizationId, projectId, vendorId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_purchase_invoices_organizationId_projectId_invoiceNumber ON purchase_invoices(organizationId, projectId, invoiceNumber)")
                db.execSQL("CREATE TABLE IF NOT EXISTS purchase_invoice_lines (id TEXT NOT NULL, organizationId TEXT NOT NULL, projectId TEXT NOT NULL, invoiceId TEXT NOT NULL, description TEXT NOT NULL, itemCode TEXT, quantityMilli INTEGER NOT NULL, unit TEXT NOT NULL, unitPriceMinor INTEGER NOT NULL, lineTotalMinor INTEGER NOT NULL, createdAt INTEGER NOT NULL, PRIMARY KEY(id))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_purchase_invoice_lines_organizationId_projectId_invoiceId ON purchase_invoice_lines(organizationId, projectId, invoiceId)")
                db.execSQL("CREATE TABLE IF NOT EXISTS purchase_payment_schedules (id TEXT NOT NULL, organizationId TEXT NOT NULL, projectId TEXT NOT NULL, invoiceId TEXT NOT NULL, amountMinor INTEGER NOT NULL, paidMinor INTEGER NOT NULL, currency TEXT NOT NULL, paymentMethod TEXT NOT NULL, paymentCondition TEXT NOT NULL, dueDate INTEGER, paidAt INTEGER, referenceNumber TEXT, receiptPath TEXT, status TEXT NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, PRIMARY KEY(id))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_purchase_payment_schedules_organizationId_projectId_invoiceId ON purchase_payment_schedules(organizationId, projectId, invoiceId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_purchase_payment_schedules_organizationId_projectId_dueDate ON purchase_payment_schedules(organizationId, projectId, dueDate)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_purchase_payment_schedules_organizationId_projectId_paidAt ON purchase_payment_schedules(organizationId, projectId, paidAt)")
            }
        }


        val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS purchase_payments (id TEXT NOT NULL, organizationId TEXT NOT NULL, projectId TEXT NOT NULL, invoiceId TEXT NOT NULL, scheduleId TEXT NOT NULL, amountMinor INTEGER NOT NULL, currency TEXT NOT NULL, paymentMethod TEXT NOT NULL, paidAt INTEGER NOT NULL, referenceNumber TEXT, receiptPath TEXT, notes TEXT NOT NULL, createdAt INTEGER NOT NULL, PRIMARY KEY(id))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_purchase_payments_organizationId_projectId_invoiceId ON purchase_payments(organizationId, projectId, invoiceId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_purchase_payments_organizationId_projectId_scheduleId ON purchase_payments(organizationId, projectId, scheduleId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_purchase_payments_organizationId_projectId_paidAt ON purchase_payments(organizationId, projectId, paidAt)")
            }
        }

        val MIGRATION_4_5 = object : androidx.room.migration.Migration(4, 5) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS finance_contractor_bank_accounts (id TEXT NOT NULL, organizationId TEXT NOT NULL, projectId TEXT NOT NULL, contractorId TEXT NOT NULL, identifierType TEXT NOT NULL, identifierDigest TEXT NOT NULL, last4 TEXT NOT NULL, bankName TEXT, accountHolder TEXT, verifiedByUser INTEGER NOT NULL, createdAt INTEGER NOT NULL, PRIMARY KEY(id))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_finance_contractor_bank_accounts_organizationId_projectId_contractorId ON finance_contractor_bank_accounts(organizationId, projectId, contractorId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_finance_contractor_bank_accounts_organizationId_projectId_identifierType_identifierDigest ON finance_contractor_bank_accounts(organizationId, projectId, identifierType, identifierDigest)")
                db.execSQL("CREATE TABLE IF NOT EXISTS finance_contractor_receipts (id TEXT NOT NULL, organizationId TEXT NOT NULL, projectId TEXT NOT NULL, contractorId TEXT NOT NULL, contractId TEXT, paymentId TEXT, category TEXT NOT NULL, amountRial INTEGER NOT NULL, receiptDate INTEGER NOT NULL, description TEXT NOT NULL, attachmentPath TEXT NOT NULL, attachmentName TEXT NOT NULL, reviewState TEXT NOT NULL, createdAt INTEGER NOT NULL, PRIMARY KEY(id))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_finance_contractor_receipts_organizationId_projectId_contractorId_createdAt ON finance_contractor_receipts(organizationId, projectId, contractorId, createdAt)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_finance_contractor_receipts_organizationId_projectId_contractId ON finance_contractor_receipts(organizationId, projectId, contractId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_finance_contractor_receipts_organizationId_projectId_reviewState ON finance_contractor_receipts(organizationId, projectId, reviewState)")
            }
        }

        val MIGRATION_5_6 = object : androidx.room.migration.Migration(5, 6) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE finance_payments ADD COLUMN paymentMethod TEXT NOT NULL DEFAULT 'UNSPECIFIED'")
                db.execSQL("ALTER TABLE finance_payments ADD COLUMN referenceNumber TEXT")
                db.execSQL("ALTER TABLE finance_payments ADD COLUMN chequeDueDate INTEGER")
                db.execSQL("CREATE TABLE IF NOT EXISTS finance_contract_documents (id TEXT NOT NULL, organizationId TEXT NOT NULL, projectId TEXT NOT NULL, contractId TEXT NOT NULL, version INTEGER NOT NULL, documentPath TEXT NOT NULL, documentName TEXT NOT NULL, description TEXT NOT NULL, createdAt INTEGER NOT NULL, PRIMARY KEY(id))")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_finance_contract_documents_organizationId_projectId_contractId_version ON finance_contract_documents(organizationId, projectId, contractId, version)")
            }
        }

        val MIGRATION_6_7 = object : androidx.room.migration.Migration(6, 7) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE finance_contractors ADD COLUMN personnelType TEXT NOT NULL DEFAULT 'CRAFTSMAN'")
            }
        }

        val MIGRATION_7_8 = object : androidx.room.migration.Migration(7, 8) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE finance_payments ADD COLUMN chequeNumber TEXT")
                db.execSQL("ALTER TABLE finance_payments ADD COLUMN chequeIssueDate INTEGER")
                db.execSQL("ALTER TABLE finance_payments ADD COLUMN paymentDate INTEGER")
                db.execSQL("ALTER TABLE finance_payments ADD COLUMN bankName TEXT")
                db.execSQL("ALTER TABLE finance_payments ADD COLUMN accountHolder TEXT")
                db.execSQL("ALTER TABLE finance_payments ADD COLUMN sourceIdentifierType TEXT")
                db.execSQL("ALTER TABLE finance_payments ADD COLUMN sourceIdentifierDigest TEXT")
                db.execSQL("ALTER TABLE finance_payments ADD COLUMN sourceIdentifierLast4 TEXT")
                db.execSQL("ALTER TABLE finance_payments ADD COLUMN destinationIdentifierType TEXT")
                db.execSQL("ALTER TABLE finance_payments ADD COLUMN destinationIdentifierDigest TEXT")
                db.execSQL("ALTER TABLE finance_payments ADD COLUMN destinationIdentifierLast4 TEXT")
            }
        }

        val MIGRATION_8_9 = object : androidx.room.migration.Migration(8, 9) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE finance_expenses ADD COLUMN paymentMethod TEXT NOT NULL DEFAULT 'UNSPECIFIED'")
                db.execSQL("ALTER TABLE finance_expenses ADD COLUMN paymentTerms TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE finance_expenses ADD COLUMN dueDate INTEGER")
                db.execSQL("ALTER TABLE finance_expenses ADD COLUMN chequeNumber TEXT")
                db.execSQL("ALTER TABLE finance_expenses ADD COLUMN chequeDueDate INTEGER")
                db.execSQL("ALTER TABLE finance_expenses ADD COLUMN paidAmount INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE finance_expenses ADD COLUMN paymentStatus TEXT NOT NULL DEFAULT 'UNPAID'")
            }
        }

        val MIGRATION_9_10 = object : androidx.room.migration.Migration(9, 10) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS project_profiles (projectId TEXT NOT NULL, organizationId TEXT NOT NULL, address TEXT NOT NULL, deedNumber TEXT NOT NULL, permitNumber TEXT NOT NULL, projectType TEXT NOT NULL, landAreaSqm REAL NOT NULL, grossFloorAreaSqm REAL NOT NULL, netAreaSqm REAL NOT NULL, buildingCount INTEGER NOT NULL, floorsAbove INTEGER NOT NULL, floorsBelow INTEGER NOT NULL, residentialUnitCount INTEGER NOT NULL, commercialUnitCount INTEGER NOT NULL, officeUnitCount INTEGER NOT NULL, parkingCount INTEGER NOT NULL, storageCount INTEGER NOT NULL, notes TEXT NOT NULL, updatedAt INTEGER NOT NULL, PRIMARY KEY(projectId))")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_project_profiles_organizationId_projectId ON project_profiles(organizationId, projectId)")
                db.execSQL("CREATE TABLE IF NOT EXISTS project_owners (id TEXT NOT NULL, organizationId TEXT NOT NULL, projectId TEXT NOT NULL, name TEXT NOT NULL, normalizedName TEXT NOT NULL, shareBasisPoints INTEGER NOT NULL, contributionAmountRial INTEGER NOT NULL, notes TEXT NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, archived INTEGER NOT NULL, PRIMARY KEY(id))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_project_owners_organizationId_projectId ON project_owners(organizationId, projectId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_project_owners_organizationId_projectId_normalizedName ON project_owners(organizationId, projectId, normalizedName)")
                db.execSQL("CREATE TABLE IF NOT EXISTS project_units (id TEXT NOT NULL, organizationId TEXT NOT NULL, projectId TEXT NOT NULL, buildingNumber INTEGER NOT NULL, unitNumber TEXT NOT NULL, floorNumber INTEGER NOT NULL, useType TEXT NOT NULL, areaSqm REAL NOT NULL, parkingNumber TEXT, storageNumber TEXT, ownerId TEXT, saleStatus TEXT NOT NULL, salePriceRial INTEGER NOT NULL, notes TEXT NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, archived INTEGER NOT NULL, PRIMARY KEY(id))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_project_units_organizationId_projectId ON project_units(organizationId, projectId)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_project_units_organizationId_projectId_unitNumber ON project_units(organizationId, projectId, unitNumber)")
            }
        }

        val MIGRATION_10_11 = object : androidx.room.migration.Migration(10, 11) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("DROP INDEX IF EXISTS index_project_units_organizationId_projectId_unitNumber")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_project_units_organizationId_projectId_buildingNumber_unitNumber ON project_units(organizationId, projectId, buildingNumber, unitNumber)")
                db.execSQL("CREATE TABLE IF NOT EXISTS project_unit_owners (id TEXT NOT NULL, organizationId TEXT NOT NULL, projectId TEXT NOT NULL, unitId TEXT NOT NULL, ownerId TEXT NOT NULL, shareBasisPoints INTEGER NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, PRIMARY KEY(id))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_project_unit_owners_organizationId_projectId_unitId ON project_unit_owners(organizationId, projectId, unitId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_project_unit_owners_organizationId_projectId_ownerId ON project_unit_owners(organizationId, projectId, ownerId)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_project_unit_owners_organizationId_projectId_unitId_ownerId ON project_unit_owners(organizationId, projectId, unitId, ownerId)")
                db.execSQL("INSERT INTO project_unit_owners (id, organizationId, projectId, unitId, ownerId, shareBasisPoints, createdAt, updatedAt) SELECT lower(hex(randomblob(16))), u.organizationId, u.projectId, u.id, u.ownerId, 10000, u.createdAt, u.updatedAt FROM project_units u INNER JOIN project_owners o ON o.id = u.ownerId AND o.organizationId = u.organizationId AND o.projectId = u.projectId WHERE u.ownerId IS NOT NULL AND trim(u.ownerId) != ''")
            }
        }


        val MIGRATION_11_12 = object : androidx.room.migration.Migration(11, 12) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS unit_sales (id TEXT NOT NULL, organizationId TEXT NOT NULL, projectId TEXT NOT NULL, unitId TEXT NOT NULL, buyerName TEXT NOT NULL, buyerNormalized TEXT NOT NULL, buyerPhone TEXT, contractNumber TEXT NOT NULL, contractDate INTEGER NOT NULL, saleType TEXT NOT NULL, currency TEXT NOT NULL, totalAmountMinor INTEGER NOT NULL, downPaymentMinor INTEGER NOT NULL, status TEXT NOT NULL, notes TEXT NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, PRIMARY KEY(id))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_unit_sales_organizationId_projectId_unitId ON unit_sales(organizationId, projectId, unitId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_unit_sales_organizationId_projectId_contractNumber ON unit_sales(organizationId, projectId, contractNumber)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_unit_sales_organizationId_projectId_buyerNormalized ON unit_sales(organizationId, projectId, buyerNormalized)")
                db.execSQL("CREATE TABLE IF NOT EXISTS unit_sale_installments (id TEXT NOT NULL, organizationId TEXT NOT NULL, projectId TEXT NOT NULL, saleId TEXT NOT NULL, amountMinor INTEGER NOT NULL, paidMinor INTEGER NOT NULL, currency TEXT NOT NULL, dueDate INTEGER, status TEXT NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, PRIMARY KEY(id))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_unit_sale_installments_organizationId_projectId_saleId_dueDate ON unit_sale_installments(organizationId, projectId, saleId, dueDate)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_unit_sale_installments_organizationId_projectId_status_dueDate ON unit_sale_installments(organizationId, projectId, status, dueDate)")
                db.execSQL("CREATE TABLE IF NOT EXISTS unit_sale_payments (id TEXT NOT NULL, organizationId TEXT NOT NULL, projectId TEXT NOT NULL, saleId TEXT NOT NULL, amountMinor INTEGER NOT NULL, currency TEXT NOT NULL, paidAt INTEGER NOT NULL, paymentMethod TEXT NOT NULL, referenceNumber TEXT, note TEXT NOT NULL, createdBy TEXT NOT NULL, createdAt INTEGER NOT NULL, PRIMARY KEY(id))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_unit_sale_payments_organizationId_projectId_saleId_paidAt ON unit_sale_payments(organizationId, projectId, saleId, paidAt)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_unit_sale_payments_organizationId_projectId_referenceNumber ON unit_sale_payments(organizationId, projectId, referenceNumber)")
                db.execSQL("CREATE TABLE IF NOT EXISTS project_cheques (id TEXT NOT NULL, organizationId TEXT NOT NULL, projectId TEXT NOT NULL, direction TEXT NOT NULL, chequeNumber TEXT NOT NULL, bankName TEXT NOT NULL, branchName TEXT, drawerOrPayee TEXT NOT NULL, amountMinor INTEGER NOT NULL, currency TEXT NOT NULL, issueDate INTEGER, dueDate INTEGER NOT NULL, status TEXT NOT NULL, relatedEntityType TEXT, relatedEntityId TEXT, notes TEXT NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, PRIMARY KEY(id))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_project_cheques_organizationId_projectId_direction_chequeNumber ON project_cheques(organizationId, projectId, direction, chequeNumber)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_project_cheques_organizationId_projectId_status_dueDate ON project_cheques(organizationId, projectId, status, dueDate)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_project_cheques_organizationId_projectId_relatedEntityType_relatedEntityId ON project_cheques(organizationId, projectId, relatedEntityType, relatedEntityId)")
            }
        }



        val MIGRATION_12_13 = object : androidx.room.migration.Migration(12, 13) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS scanned_document_drafts (id TEXT NOT NULL, organizationId TEXT NOT NULL, projectId TEXT NOT NULL, documentId TEXT NOT NULL, documentName TEXT NOT NULL, documentType TEXT NOT NULL, fileSha256 TEXT NOT NULL, mimeType TEXT NOT NULL, attachmentPath TEXT NOT NULL, ocrText TEXT NOT NULL, extractionJson TEXT NOT NULL, status TEXT NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, PRIMARY KEY(id))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_scanned_document_drafts_organizationId_projectId_createdAt ON scanned_document_drafts(organizationId, projectId, createdAt)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_scanned_document_drafts_organizationId_projectId_fileSha256 ON scanned_document_drafts(organizationId, projectId, fileSha256)")
            }
        }



        val MIGRATION_13_14 = object : androidx.room.migration.Migration(13, 14) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS ai_research_sources (id TEXT NOT NULL, url TEXT NOT NULL, label TEXT NOT NULL, domain TEXT NOT NULL, enabled INTEGER NOT NULL, trustLevel TEXT NOT NULL, lastFetchedAt INTEGER NOT NULL, nextFetchAt INTEGER NOT NULL, etag TEXT, lastModified TEXT, lastError TEXT, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, PRIMARY KEY(id))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_ai_research_sources_enabled_nextFetchAt ON ai_research_sources(enabled, nextFetchAt)")
                db.execSQL("CREATE TABLE IF NOT EXISTS ai_knowledge_documents (id TEXT NOT NULL, sourceId TEXT NOT NULL, url TEXT NOT NULL, title TEXT NOT NULL, domain TEXT NOT NULL, language TEXT NOT NULL, publishedAt INTEGER, fetchedAt INTEGER NOT NULL, contentHash TEXT NOT NULL, plainText TEXT NOT NULL, verificationState TEXT NOT NULL, sourceLabel TEXT NOT NULL, etag TEXT, PRIMARY KEY(id))")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_ai_knowledge_documents_sourceId_contentHash ON ai_knowledge_documents(sourceId, contentHash)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_ai_knowledge_documents_domain_publishedAt ON ai_knowledge_documents(domain, publishedAt)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_ai_knowledge_documents_verificationState_fetchedAt ON ai_knowledge_documents(verificationState, fetchedAt)")
            }
        }

        val MIGRATION_14_15 = object : androidx.room.migration.Migration(14, 15) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS ai_response_feedback (id TEXT NOT NULL, projectId TEXT NOT NULL, requestText TEXT NOT NULL, responseDigest TEXT NOT NULL, rating TEXT NOT NULL, correction TEXT NOT NULL, createdAt INTEGER NOT NULL, PRIMARY KEY(id))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_ai_response_feedback_createdAt ON ai_response_feedback(createdAt)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_ai_response_feedback_projectId_createdAt ON ai_response_feedback(projectId, createdAt)")
            }
        }


        val MIGRATION_15_16 = object : androidx.room.migration.Migration(15, 16) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS ai_chat_sessions (id TEXT NOT NULL, organizationId TEXT NOT NULL, projectKey TEXT NOT NULL, titleCiphertext TEXT NOT NULL, titleIv TEXT NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, archived INTEGER NOT NULL, PRIMARY KEY(id))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_ai_chat_sessions_organizationId_projectKey_updatedAt ON ai_chat_sessions(organizationId, projectKey, updatedAt)")
                db.execSQL("CREATE TABLE IF NOT EXISTS ai_chat_messages (id TEXT NOT NULL, sessionId TEXT NOT NULL, organizationId TEXT NOT NULL, projectKey TEXT NOT NULL, role TEXT NOT NULL, contentCiphertext TEXT NOT NULL, contentIv TEXT NOT NULL, sequence INTEGER NOT NULL, createdAt INTEGER NOT NULL, PRIMARY KEY(id))")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_ai_chat_messages_sessionId_sequence ON ai_chat_messages(sessionId, sequence)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_ai_chat_messages_organizationId_projectKey_createdAt ON ai_chat_messages(organizationId, projectKey, createdAt)")
            }
        }

        val MIGRATION_16_17 = object : androidx.room.migration.Migration(16, 17) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS ai_workflow_runs (id TEXT NOT NULL, organizationId TEXT NOT NULL, projectId TEXT, status TEXT NOT NULL, maxParallelism INTEGER NOT NULL, revision INTEGER NOT NULL, cancelRequested INTEGER NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, PRIMARY KEY(id))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_ai_workflow_runs_organizationId_projectId_updatedAt ON ai_workflow_runs(organizationId, projectId, updatedAt)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_ai_workflow_runs_status_updatedAt ON ai_workflow_runs(status, updatedAt)")
                db.execSQL("CREATE TABLE IF NOT EXISTS ai_workflow_tasks (workflowId TEXT NOT NULL, taskId TEXT NOT NULL, organizationId TEXT NOT NULL, projectId TEXT, agentId TEXT NOT NULL, objective TEXT NOT NULL, dependenciesJson TEXT NOT NULL, attemptLimit INTEGER NOT NULL, requiresEvidence INTEGER NOT NULL, status TEXT NOT NULL, attempts INTEGER NOT NULL, resultSummary TEXT, evidenceRefsJson TEXT NOT NULL, confidence REAL, lastError TEXT, updatedAt INTEGER NOT NULL, PRIMARY KEY(workflowId, taskId))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_ai_workflow_tasks_organizationId_projectId_workflowId ON ai_workflow_tasks(organizationId, projectId, workflowId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_ai_workflow_tasks_workflowId_status ON ai_workflow_tasks(workflowId, status)")
            }
        }

        val MIGRATION_17_18 = object : androidx.room.migration.Migration(17, 18) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS creative_task_checkpoints (organizationId TEXT NOT NULL, projectId TEXT NOT NULL, taskId TEXT NOT NULL, idempotencyKey TEXT NOT NULL, status TEXT NOT NULL, outputReference TEXT, qualityScore INTEGER, metadataJson TEXT NOT NULL, failureReason TEXT, retryable INTEGER NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, PRIMARY KEY(organizationId, projectId, taskId, idempotencyKey))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_creative_task_checkpoints_organizationId_projectId_taskId_status ON creative_task_checkpoints(organizationId, projectId, taskId, status)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_creative_task_checkpoints_updatedAt ON creative_task_checkpoints(updatedAt)")
            }
        }

        val MIGRATION_18_19 = object : androidx.room.migration.Migration(18, 19) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS creative_engine_health (engineId TEXT NOT NULL, attempts INTEGER NOT NULL, successes INTEGER NOT NULL, failures INTEGER NOT NULL, averageLatencyMs REAL NOT NULL, averageQuality REAL NOT NULL, successRate REAL NOT NULL, recommendationScore REAL NOT NULL, updatedAt INTEGER NOT NULL, PRIMARY KEY(engineId))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_creative_engine_health_updatedAt ON creative_engine_health(updatedAt)")
            }
        }

        val MIGRATION_19_20 = object : androidx.room.migration.Migration(19, 20) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS creative_media_exports (requestId TEXT NOT NULL, organizationId TEXT NOT NULL, projectId TEXT NOT NULL, status TEXT NOT NULL, outputReference TEXT, mimeType TEXT, durationMs INTEGER, byteCount INTEGER, sha256 TEXT, failureReason TEXT, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, completedAt INTEGER, lastAccessedAt INTEGER, PRIMARY KEY(requestId))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_creative_media_exports_organizationId_projectId_createdAt ON creative_media_exports(organizationId, projectId, createdAt)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_creative_media_exports_status_updatedAt ON creative_media_exports(status, updatedAt)")
            }
        }

        @Volatile private var INSTANCE: SazehbanDatabase? = null

        fun get(context: Context): SazehbanDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    SazehbanDatabase::class.java,
                    "sazehban-local.db"
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18, MIGRATION_18_19, MIGRATION_19_20).build().also { INSTANCE = it }
            }
    }
}


/** A retry is idempotent only when the key is bound to the exact same logical request. */
internal fun isSameIdempotentRequest(existing: SyncOutboxEntity, incoming: SyncOutboxEntity): Boolean =
    existing.organizationId == incoming.organizationId &&
        existing.projectId == incoming.projectId &&
        existing.entityType == incoming.entityType &&
        existing.entityId == incoming.entityId &&
        existing.operation == incoming.operation &&
        existing.payloadJson == incoming.payloadJson &&
        existing.baseVersion == incoming.baseVersion

/** Organization-scoped local persistence boundary; server authorization remains mandatory. */
class SazehbanLocalRepository(private val database: SazehbanDatabase) {
    suspend fun activeProjects(organizationId: String): List<LocalProjectEntity> {
        require(organizationId.isNotBlank()) { "شناسه سازمان الزامی است." }
        return database.projects().activeProjects(organizationId)
    }

    suspend fun createProject(organizationId: String, projectId: String, name: String) {
        require(organizationId.isNotBlank() && projectId.isNotBlank() && name.isNotBlank()) {
            "شناسه سازمان، شناسه پروژه و نام پروژه الزامی است."
        }
        val now = System.currentTimeMillis()
        database.projects().insert(LocalProjectEntity(projectId, organizationId, name.trim(), now, now))
    }

    suspend fun renameProject(organizationId: String, projectId: String, newName: String): Boolean {
        require(organizationId.isNotBlank() && projectId.isNotBlank() && newName.isNotBlank()) {
            "شناسه سازمان، پروژه و نام جدید الزامی است."
        }
        return database.projects().renameForOrganization(
            projectId, organizationId, newName.trim(), System.currentTimeMillis()
        ) == 1
    }

    suspend fun enqueueChange(
        organizationId: String,
        projectId: String?,
        entityType: String,
        entityId: String,
        operation: String,
        payloadJson: String,
        baseVersion: Long? = null,
        idempotencyKey: String = java.util.UUID.randomUUID().toString()
    ): Boolean {
        require(organizationId.isNotBlank() && (projectId == null || projectId.isNotBlank())) {
            "شناسه سازمان یا پروژه نامعتبر است."
        }
        if (projectId != null) {
            val ownedProject = database.projects().findByIdForOrganization(projectId, organizationId)
            require(ownedProject != null && !ownedProject.archived) {
                "پروژه وجود ندارد، بایگانی شده یا متعلق به این سازمان نیست."
            }
        }
        require(entityType.isNotBlank() && entityId.isNotBlank() && payloadJson.isNotBlank()) {
            "اطلاعات تغییر ناقص است."
        }
        require(operation in setOf("CREATE", "UPDATE", "DELETE")) { "عملیات نامعتبر است." }
        require(idempotencyKey.isNotBlank()) { "کلید جلوگیری از ثبت تکراری الزامی است." }
        val item = SyncOutboxEntity(
            id = java.util.UUID.randomUUID().toString(),
            organizationId = organizationId,
            projectId = projectId,
            entityType = entityType,
            entityId = entityId,
            operation = operation,
            payloadJson = payloadJson,
            baseVersion = baseVersion,
            idempotencyKey = idempotencyKey,
            createdAt = System.currentTimeMillis()
        )
        val insertedRowId = database.outbox().enqueue(item)
        if (insertedRowId != -1L) return true

        // IGNORE means the unique key already exists. Accept only an exact retry;
        // never silently treat a reused key with different data as successful.
        val existing = database.outbox().findByIdempotencyKey(idempotencyKey)
        return existing != null && isSameIdempotentRequest(existing, item)
    }

    /**
     * Persists locally first, then requests background delivery. If no Iranian
     * endpoint is configured, the durable outbox item remains pending offline.
     */
    suspend fun enqueueChangeAndSchedule(
        context: Context,
        organizationId: String,
        projectId: String?,
        entityType: String,
        entityId: String,
        operation: String,
        payloadJson: String,
        baseVersion: Long? = null,
        idempotencyKey: String = java.util.UUID.randomUUID().toString()
    ): Boolean {
        val stored = enqueueChange(
            organizationId, projectId, entityType, entityId, operation,
            payloadJson, baseVersion, idempotencyKey
        )
        if (stored) BusinessSyncScheduler.enqueue(context, organizationId)
        return stored
    }

    suspend fun pendingChanges(organizationId: String, limit: Int = 100): List<SyncOutboxEntity> {
        require(organizationId.isNotBlank()) { "شناسه سازمان الزامی است." }
        require(limit in 1..500) { "محدوده تعداد نامعتبر است." }
        return database.outbox().pendingForOrganization(organizationId, limit)
    }

    suspend fun markChange(
        organizationId: String,
        changeId: String,
        state: String,
        attemptDelta: Int = 0,
        error: String? = null
    ): Boolean {
        require(organizationId.isNotBlank() && changeId.isNotBlank()) { "شناسه‌ها الزامی است." }
        require(state in setOf(
            SyncOutboxEntity.STATE_PENDING, SyncOutboxEntity.STATE_SENDING,
            SyncOutboxEntity.STATE_SYNCED, SyncOutboxEntity.STATE_CONFLICT,
            SyncOutboxEntity.STATE_FAILED
        )) { "وضعیت همگام‌سازی نامعتبر است." }
        require(attemptDelta >= 0) { "تعداد تلاش نامعتبر است." }
        return database.outbox().updateStateForOrganization(
            changeId, organizationId, state, attemptDelta, error
        ) == 1
    }

    suspend fun outstandingChanges(organizationId: String): Int {
        require(organizationId.isNotBlank()) { "شناسه سازمان الزامی است." }
        return database.outbox().outstandingCount(organizationId)
    }
}
