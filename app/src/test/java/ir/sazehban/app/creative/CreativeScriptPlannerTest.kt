package ir.sazehban.app.creative

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CreativeScriptPlannerTest {
    @Test
    fun splitsPersianParagraphsIntoTimedScenes() {
        val plan = CreativeScriptPlanner.compile(
            CreativeScriptBrief(
                title = "آزمایش",
                script = "طلوع خورشید بر شهر.\n\nقهرمان وارد میدان می‌شود.",
                targetDurationSeconds = 20
            )
        )
        assertEquals(2, plan.scenes.size)
        assertEquals(0L, plan.scenes.first().startMs)
        assertTrue(plan.scenes[1].startMs >= plan.scenes[0].durationMs)
        assertTrue(plan.totalDurationMs >= 20_000L)
    }

    @Test
    fun recognizesExplicitSceneHeadings() {
        val plan = CreativeScriptPlanner.compile(
            CreativeScriptBrief(
                title = "آزمایش",
                script = "صحنه ۱: طلوع\nنمای شهر در سپیده‌دم.\n\nصحنه ۲: ورود\nشخصیت وارد می‌شود."
            )
        )
        assertEquals(2, plan.scenes.size)
        assertEquals("طلوع", plan.scenes[0].heading)
        assertEquals("ورود", plan.scenes[1].heading)
    }

    @Test
    fun preservesIntroductionBeforeExplicitSceneHeadings() {
        val plan = CreativeScriptPlanner.compile(
            CreativeScriptBrief(
                title = "آزمایش",
                script = "مقدمه داستان و معرفی جهان.\\n\\nصحنه ۱: آغاز\\nشخصیت وارد می‌شود."
            )
        )
        assertEquals(2, plan.scenes.size)
        assertEquals("مقدمه", plan.scenes.first().heading)
        assertTrue(plan.scenes.first().narration.contains("معرفی جهان"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsEmptyScript() {
        CreativeScriptPlanner.compile(CreativeScriptBrief("آزمایش", " "))
    }
}
