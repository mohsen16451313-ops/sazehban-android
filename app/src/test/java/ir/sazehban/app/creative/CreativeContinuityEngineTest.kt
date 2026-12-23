package ir.sazehban.app.creative

import org.junit.Assert.*
import org.junit.Test

class CreativeContinuityEngineTest {
    private val bible = CreativeStoryBible(
        storyId = "series-1", version = 1, title = "سفر",
        worldRules = listOf("لباس شخصیت در یک بازه تاریخی ثابت بماند"),
        characters = listOf(CreativeCharacterProfile(
            id = "hero", displayName = "قهرمان", canonicalAppearance = "لباس آبی",
            defaultWardrobe = "لباس آبی", lockedTraits = setOf("wardrobe")
        )),
        locations = listOf(CreativeLocationProfile(
            id = "palace", displayName = "کاخ", canonicalDescription = "تالار سنگی"
        )),
        props = listOf(CreativePropProfile(
            id = "seal", displayName = "مهر", canonicalDescription = "مهر سلطنتی"
        ))
    )

    @Test fun fingerprintIsStableAcrossCollectionOrdering() {
        val reordered = bible.copy(
            characters = bible.characters.reversed(),
            locations = bible.locations.reversed(),
            props = bible.props.reversed(),
            worldRules = bible.worldRules.reversed()
        )
        assertEquals(bible.fingerprint(), reordered.fingerprint())
    }

    @Test fun validSceneHasNoContinuityIssues() {
        val issues = CreativeContinuityEngine.validateScene(
            bible, CreativeSceneContinuity("scene-1", listOf("hero"), "palace", listOf("seal"),
                wardrobeByCharacterId = mapOf("hero" to "لباس آبی"))
        )
        assertTrue(issues.isEmpty())
    }

    @Test fun missingReferencesAreBlocking() {
        val issues = CreativeContinuityEngine.validateScene(
            bible, CreativeSceneContinuity("scene-2", listOf("unknown"), "nowhere", listOf("missing"))
        )
        assertEquals(3, issues.count { it.severity == CreativeContinuitySeverity.BLOCKING })
    }

    @Test fun changingLockedWardrobeRequiresDirectorReview() {
        val issues = CreativeContinuityEngine.validateScene(
            bible, CreativeSceneContinuity("scene-3", listOf("hero"), "palace", emptyList(),
                wardrobeByCharacterId = mapOf("hero" to "لباس قرمز"))
        )
        assertEquals("LOCKED_WARDROBE_CHANGED", issues.single().code)
        assertEquals(CreativeContinuitySeverity.WARNING, issues.single().severity)
    }

    @Test fun wardrobeForAbsentCharacterBlocksScene() {
        val issues = CreativeContinuityEngine.validateScene(
            bible, CreativeSceneContinuity("scene-4", emptyList(), "palace", emptyList(),
                wardrobeByCharacterId = mapOf("hero" to "لباس آبی"))
        )
        assertEquals("WARDROBE_CHARACTER_NOT_IN_SCENE", issues.single().code)
        assertEquals(CreativeContinuitySeverity.BLOCKING, issues.single().severity)
    }

    @Test(expected = IllegalArgumentException::class)
    fun duplicateCharacterIdsAreRejected() {
        bible.copy(characters = bible.characters + bible.characters.first()).validate()
    }
}
