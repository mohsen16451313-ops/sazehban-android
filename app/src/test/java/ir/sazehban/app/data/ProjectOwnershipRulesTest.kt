package ir.sazehban.app.data

import org.junit.Assert.assertThrows
import org.junit.Test

class ProjectOwnershipRulesTest {
    private fun partner(id: String, share: Int, active: Boolean = true) = ProjectPartnerEntity(
        id = id,
        organizationId = "org",
        projectId = "project",
        partnerType = "PERSON",
        fullNameOrCompany = "شریک $id",
        normalizedName = "sharik-$id",
        nationalIdDigest = null,
        nationalIdLast4 = null,
        registrationNumber = null,
        phone = null,
        email = null,
        address = null,
        legalRepresentative = null,
        role = "OWNER",
        ownershipShareBps = share,
        profitShareBps = null,
        capitalCommitmentRial = null,
        capitalPaidRial = 0L,
        joinedAt = null,
        exitedAt = null,
        contractDocumentPath = null,
        notes = "",
        active = active,
        createdAt = 1L,
        updatedAt = 1L
    )

    @Test fun partnerSharesMustTotalExactlyOneHundredPercentWhenRequired() {
        ProjectOwnershipRules.validatePartnerShareTotal(listOf(partner("1", 6000), partner("2", 4000)))
        assertThrows(IllegalArgumentException::class.java) {
            ProjectOwnershipRules.validatePartnerShareTotal(listOf(partner("1", 6000), partner("2", 3000)))
        }
    }

    @Test fun partnerSharesCannotExceedOneHundredPercent() {
        assertThrows(IllegalArgumentException::class.java) {
            ProjectOwnershipRules.validatePartnerShareTotal(listOf(partner("1", 7000), partner("2", 4000)))
        }
    }

    @Test fun inactivePartnersDoNotCountTowardCurrentOwnership() {
        ProjectOwnershipRules.validatePartnerShareTotal(
            listOf(partner("1", 10000), partner("2", 5000, active = false))
        )
    }

    @Test fun unitOwnershipMustBeCompleteAndCannotDuplicatePartner() {
        val owners = listOf(
            ProjectUnitOwnershipEntity("o1", "org", "project", "unit", "p1", 7500,
                "LEGAL", null, null, null, "", 1L, 1L),
            ProjectUnitOwnershipEntity("o2", "org", "project", "unit", "p2", 2500,
                "LEGAL", null, null, null, "", 1L, 1L)
        )
        ProjectOwnershipRules.validateUnitOwnership(owners)
        assertThrows(IllegalArgumentException::class.java) {
            ProjectOwnershipRules.validateUnitOwnership(listOf(owners[0]))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProjectOwnershipRules.validateUnitOwnership(listOf(owners[0], owners[0].copy(id = "o3")))
        }
    }

    @Test fun projectProfileRejectsNegativeCountsAndInvalidDates() {
        val profile = ProjectProfileEntity(
            id = "profile", organizationId = "org", projectId = "project",
            projectType = "RESIDENTIAL", projectStatus = "IN_PROGRESS",
            country = "ایران", province = "فارس", city = "شیراز", address = "نشانی",
            postalCode = null, cadastralParcel = null, landRegistrySection = null,
            landAreaMilliSqm = 100_000, grossBuiltAreaMilliSqm = 300_000,
            netUsableAreaMilliSqm = 250_000, buildingCount = 1, floorCount = 5,
            basementFloorCount = 1, residentialUnitCount = 10, commercialUnitCount = 0,
            parkingCount = 10, storageCount = 10, permitNumber = null,
            permitIssueDate = null, permitExpiryDate = null,
            constructionStartDate = 100L, plannedCompletionDate = 90L, actualCompletionDate = null,
            architectName = null, engineerName = null, contractorName = null, supervisorName = null,
            structureType = "CONCRETE", foundationType = null, facadeMaterial = "STONE",
            primaryMaterials = "{}", utilityStatusJson = "{}", insuranceDetails = null,
            legalNotes = "", technicalNotes = "", generalNotes = "", createdAt = 1L, updatedAt = 1L
        )
        assertThrows(IllegalArgumentException::class.java) {
            ProjectOwnershipRules.validateProfile(profile)
        }
    }
}
