package ir.sazehban.app.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * Extended project dossier. Areas are stored in thousandths of a square metre;
 * all ownership percentages are basis points (10,000 = 100.00%).
 */
@Entity(
    tableName = "project_profiles",
    indices = [Index(value = ["organizationId", "projectId"], unique = true)]
)
data class ProjectProfileEntity(
    @PrimaryKey val id: String,
    val organizationId: String,
    val projectId: String,
    val projectType: String,
    val projectStatus: String,
    val country: String,
    val province: String?,
    val city: String,
    val address: String,
    val postalCode: String?,
    val cadastralParcel: String?,
    val landRegistrySection: String?,
    val landAreaMilliSqm: Long?,
    val grossBuiltAreaMilliSqm: Long?,
    val netUsableAreaMilliSqm: Long?,
    val buildingCount: Int,
    val floorCount: Int,
    val basementFloorCount: Int,
    val residentialUnitCount: Int,
    val commercialUnitCount: Int,
    val parkingCount: Int,
    val storageCount: Int,
    val permitNumber: String?,
    val permitIssueDate: Long?,
    val permitExpiryDate: Long?,
    val constructionStartDate: Long?,
    val plannedCompletionDate: Long?,
    val actualCompletionDate: Long?,
    val architectName: String?,
    val engineerName: String?,
    val contractorName: String?,
    val supervisorName: String?,
    val structureType: String?,
    val foundationType: String?,
    val facadeMaterial: String?,
    val primaryMaterials: String,
    val utilityStatusJson: String,
    val insuranceDetails: String?,
    val legalNotes: String,
    val technicalNotes: String,
    val generalNotes: String,
    val createdAt: Long,
    val updatedAt: Long
)

/** Project partner/person/company register. Sensitive identifiers should be encrypted at rest. */
@Entity(
    tableName = "project_partners",
    indices = [
        Index(value = ["organizationId", "projectId", "normalizedName"]),
        Index(value = ["organizationId", "projectId", "partnerType"]),
        Index(value = ["organizationId", "projectId", "nationalIdDigest"])
    ]
)
data class ProjectPartnerEntity(
    @PrimaryKey val id: String,
    val organizationId: String,
    val projectId: String,
    val partnerType: String,
    val fullNameOrCompany: String,
    val normalizedName: String,
    val nationalIdDigest: String?,
    val nationalIdLast4: String?,
    val registrationNumber: String?,
    val phone: String?,
    val email: String?,
    val address: String?,
    val legalRepresentative: String?,
    val role: String,
    /** Share in 1/100 of a percent: 10000 = 100%. */
    val ownershipShareBps: Int,
    val profitShareBps: Int?,
    val capitalCommitmentRial: Long?,
    val capitalPaidRial: Long,
    val joinedAt: Long?,
    val exitedAt: Long?,
    val contractDocumentPath: String?,
    val notes: String,
    val active: Boolean,
    val createdAt: Long,
    val updatedAt: Long
)

/** Ownership of an individual unit can differ from project-level partnership. */
@Entity(
    tableName = "project_unit_ownership",
    indices = [
        Index(value = ["organizationId", "projectId", "unitId"]),
        Index(value = ["organizationId", "projectId", "partnerId"]),
        Index(value = ["organizationId", "projectId", "unitId", "partnerId"], unique = true)
    ]
)
data class ProjectUnitOwnershipEntity(
    @PrimaryKey val id: String,
    val organizationId: String,
    val projectId: String,
    val unitId: String,
    val partnerId: String,
    val ownershipShareBps: Int,
    val ownershipType: String,
    val effectiveFrom: Long?,
    val effectiveTo: Long?,
    val sourceDocumentPath: String?,
    val notes: String,
    val createdAt: Long,
    val updatedAt: Long
)

data class ProjectPartnerShareTotal(
    val totalShareBps: Int,
    val partnerCount: Int
)

@Dao
interface ProjectProfileDao {
    @Query("SELECT * FROM project_profiles WHERE organizationId = :org AND projectId = :project LIMIT 1")
    suspend fun profile(org: String, project: String): ProjectProfileEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertProfile(profile: ProjectProfileEntity)

    @Query("SELECT * FROM project_partners WHERE organizationId = :org AND projectId = :project AND active = 1 ORDER BY normalizedName")
    suspend fun activePartners(org: String, project: String): List<ProjectPartnerEntity>

    @Query("""
        SELECT * FROM project_partners
        WHERE organizationId = :org AND projectId = :project
          AND active = 1
          AND (normalizedName LIKE '%' || :query || '%' OR fullNameOrCompany LIKE '%' || :query || '%')
        ORDER BY normalizedName LIMIT :limit
    """)
    suspend fun searchPartners(org: String, project: String, query: String, limit: Int = 200): List<ProjectPartnerEntity>

    @Query("SELECT * FROM project_partners WHERE id = :partnerId AND organizationId = :org AND projectId = :project LIMIT 1")
    suspend fun partnerById(org: String, project: String, partnerId: String): ProjectPartnerEntity?

    @Query("""
        SELECT COALESCE(SUM(ownershipShareBps), 0) AS totalShareBps, COUNT(*) AS partnerCount
        FROM project_partners
        WHERE organizationId = :org AND projectId = :project AND active = 1
    """)
    suspend fun activePartnerShareTotal(org: String, project: String): ProjectPartnerShareTotal

    @Query("""
        SELECT * FROM project_unit_ownership
        WHERE organizationId = :org AND projectId = :project AND unitId = :unit
        ORDER BY partnerId
    """)
    suspend fun unitOwners(org: String, project: String, unit: String): List<ProjectUnitOwnershipEntity>

    @Query("""
        SELECT * FROM project_unit_ownership
        WHERE organizationId = :org AND projectId = :project AND partnerId = :partner
        ORDER BY unitId
    """)
    suspend fun unitsForPartner(org: String, project: String, partner: String): List<ProjectUnitOwnershipEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertPartner(partner: ProjectPartnerEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertUnitOwnership(ownership: ProjectUnitOwnershipEntity)
}

object ProjectOwnershipRules {
    const val FULL_SHARE_BPS = 10_000

    fun validateProfile(profile: ProjectProfileEntity) {
        require(profile.id.isNotBlank() && profile.organizationId.isNotBlank() && profile.projectId.isNotBlank()) {
            "شناسه پرونده، سازمان و پروژه الزامی است."
        }
        require(profile.projectType in setOf("RESIDENTIAL", "COMMERCIAL", "MIXED_USE", "INFRASTRUCTURE", "OTHER")) {
            "نوع پروژه نامعتبر است."
        }
        require(profile.projectStatus in setOf("PLANNING", "PERMITTED", "IN_PROGRESS", "PAUSED", "COMPLETED", "DELIVERED", "DISPUTED", "CANCELLED")) {
            "وضعیت پروژه نامعتبر است."
        }
        require(profile.country.isNotBlank() && profile.city.isNotBlank() && profile.address.isNotBlank()) {
            "کشور، شهر و نشانی پروژه الزامی است."
        }
        require(profile.buildingCount >= 0 && profile.floorCount >= 0 && profile.basementFloorCount >= 0 &&
            profile.residentialUnitCount >= 0 && profile.commercialUnitCount >= 0 &&
            profile.parkingCount >= 0 && profile.storageCount >= 0) { "تعدادها نمی‌توانند منفی باشند." }
        require(listOf(profile.landAreaMilliSqm, profile.grossBuiltAreaMilliSqm, profile.netUsableAreaMilliSqm)
            .all { it == null || it > 0L }) { "متراژها باید بزرگ‌تر از صفر باشند." }
        require(profile.constructionStartDate == null || profile.plannedCompletionDate == null ||
            profile.plannedCompletionDate >= profile.constructionStartDate) { "تاریخ پایان برنامه‌ای قبل از شروع پروژه است." }
    }

    fun validatePartner(partner: ProjectPartnerEntity) {
        require(partner.id.isNotBlank() && partner.organizationId.isNotBlank() && partner.projectId.isNotBlank()) {
            "شناسه شریک، سازمان و پروژه الزامی است."
        }
        require(partner.fullNameOrCompany.isNotBlank() && partner.normalizedName.isNotBlank()) {
            "نام کامل شریک یا شرکت الزامی است."
        }
        require(partner.partnerType in setOf("PERSON", "COMPANY")) { "نوع شریک نامعتبر است." }
        require(partner.ownershipShareBps in 0..FULL_SHARE_BPS) { "درصد شراکت باید بین صفر تا ۱۰۰ باشد." }
        require(partner.profitShareBps == null || partner.profitShareBps in 0..FULL_SHARE_BPS) {
            "درصد سهم سود نامعتبر است."
        }
        require((partner.capitalCommitmentRial == null || partner.capitalCommitmentRial >= 0L) &&
            partner.capitalPaidRial >= 0L) { "مبالغ سرمایه نمی‌توانند منفی باشند." }
    }

    fun validatePartnerShareTotal(partners: List<ProjectPartnerEntity>, requireFullOwnership: Boolean = true) {
        val active = partners.filter { it.active }
        val total = active.sumOf { it.ownershipShareBps.toLong() }
        require(total <= FULL_SHARE_BPS) { "مجموع سهم شرکا نمی‌تواند بیشتر از ۱۰۰ درصد باشد." }
        if (requireFullOwnership && active.isNotEmpty()) {
            require(total == FULL_SHARE_BPS.toLong()) { "مجموع سهم مالکیت شرکا باید دقیقاً ۱۰۰ درصد باشد." }
        }
        require(active.map { it.id }.distinct().size == active.size) { "شریک تکراری است." }
    }

    fun validateUnitOwnership(owners: List<ProjectUnitOwnershipEntity>, requireFullOwnership: Boolean = true) {
        val total = owners.sumOf { it.ownershipShareBps.toLong() }
        require(owners.all { it.ownershipShareBps in 1..FULL_SHARE_BPS }) { "سهم مالکیت هر شریک در واحد باید بیشتر از صفر و حداکثر ۱۰۰ درصد باشد." }
        require(total <= FULL_SHARE_BPS) { "مجموع مالکیت یک واحد نمی‌تواند بیشتر از ۱۰۰ درصد باشد." }
        if (requireFullOwnership && owners.isNotEmpty()) {
            require(total == FULL_SHARE_BPS.toLong()) { "مجموع مالکیت واحد باید دقیقاً ۱۰۰ درصد باشد." }
        }
        require(owners.map { it.partnerId }.distinct().size == owners.size) { "شریک در مالکیت یک واحد تکراری است." }
    }
}
