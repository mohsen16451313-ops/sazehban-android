package ir.sazehban.app.ai.core

import ir.sazehban.app.data.AiResponseFeedbackEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AiExperienceMemoryTest {
    private fun feedback(
        id: String,
        project: String = "project-a",
        request: String,
        rating: String = "NEEDS_IMPROVEMENT",
        correction: String,
        createdAt: Long = 1L
    ) = AiResponseFeedbackEntity(
        id = id,
        projectId = project,
        requestText = request,
        responseDigest = "digest",
        rating = rating,
        correction = correction,
        createdAt = createdAt
    )

    @Test
    fun retrievesOnlyMatchingProjectAndExplicitCorrection() {
        val records = listOf(
            feedback("1", request = "گزارش هزینه پروژه", correction = "مبنای محاسبه را از فاکتور تأییدشده بگیر."),
            feedback("2", project = "project-b", request = "گزارش هزینه پروژه", correction = "درس متعلق به پروژه دیگر است."),
            feedback("3", request = "گزارش هزینه پروژه", rating = "USEFUL", correction = "بازخورد مثبت، نه اصلاح.")
        )

        val result = AiExperienceMemory.retrieve("تحلیل گزارش هزینه پروژه", "project-a", records)

        assertEquals(1, result.size)
        assertEquals("مبنای محاسبه را از فاکتور تأییدشده بگیر.", result.single().correction)
    }

    @Test
    fun ignoresCorrectionsWithInsufficientTopicOverlap() {
        val records = listOf(
            feedback("1", request = "گزارش هزینه", correction = "این اصلاح نباید برای موضوع نامرتبط بازیابی شود.")
        )

        assertTrue(AiExperienceMemory.retrieve("آب و هوا", "project-a", records).isEmpty())
    }

    @Test
    fun deduplicatesAndCapsHints() {
        val records = (1..5).map { index ->
            feedback(
                id = index.toString(),
                request = "گزارش هزینه پروژه",
                correction = if (index >= 4) "یک اصلاح تکراری" else "اصلاح شماره $index",
                createdAt = index.toLong()
            )
        }

        val result = AiExperienceMemory.retrieve("گزارش هزینه پروژه", "project-a", records)

        assertEquals(3, result.size)
        assertEquals(5L, result.first().recordedAt)
        assertEquals(1, result.count { it.correction == "یک اصلاح تکراری" })
    }

    @Test
    fun conflictingCorrectionsForSameRequestAreFlaggedAsUnverified() {
        val records = listOf(
            feedback(
                "1",
                request = "محاسبه هزینه خرید پروژه",
                correction = "مبنای محاسبه را فاکتور ثبت‌شده قرار بده.",
                createdAt = 1L
            ),
            feedback(
                "2",
                request = "محاسبه هزینه خرید پروژه",
                correction = "مبنای محاسبه را صورت‌وضعیت تأییدشده قرار بده.",
                createdAt = 2L
            )
        )

        val result = AiExperienceMemory.retrieve(
            "بررسی محاسبه هزینه خرید پروژه",
            "project-a",
            records
        )

        assertEquals(2, result.size)
        assertTrue(result.all { it.possibleConflict })
    }

    @Test
    fun projectScopeIsStableAndSeparatesProjects() {
        assertEquals(AiExperienceMemory.projectScope("پروژه الف"), AiExperienceMemory.projectScope("پروژه الف"))
        assertTrue(AiExperienceMemory.projectScope("پروژه الف") != AiExperienceMemory.projectScope("پروژه ب"))
        assertEquals("general", AiExperienceMemory.projectScope("  "))
    }
}
