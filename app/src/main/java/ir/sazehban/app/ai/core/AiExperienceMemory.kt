package ir.sazehban.app.ai.core

import ir.sazehban.app.data.AiResponseFeedbackEntity
import java.security.MessageDigest
import java.util.Locale

/**
 * Retrieves human correction hints from locally stored feedback.
 *
 * A hint is never promoted to verified knowledge: it is shown with provenance
 * and must be checked against project records or an authoritative source.
 */
object AiExperienceMemory {
    data class LessonHint(
        val correction: String,
        val overlap: Int,
        val recordedAt: Long,
        val possibleConflict: Boolean
    )

    fun projectScope(projectName: String): String {
        val normalized = projectName.trim().lowercase(Locale.ROOT)
        if (normalized.isBlank()) return "general"
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(normalized.toByteArray(Charsets.UTF_8))
        return digest.take(16).joinToString("") { "%02x".format(Locale.ROOT, it) }
    }

    fun retrieve(
        request: String,
        projectScope: String,
        feedback: List<AiResponseFeedbackEntity>
    ): List<LessonHint> {
        val queryTerms = tokens(request)
        if (queryTerms.size < 2) return emptyList()

        val candidates = feedback.asSequence()
            .filter { it.projectId == projectScope }
            .filter { it.rating == "NEEDS_IMPROVEMENT" && it.correction.isNotBlank() }
            .mapNotNull { item ->
                val requestTokens = tokens(item.requestText)
                val overlap = queryTerms.intersect(requestTokens).size
                if (overlap < 2) null
                else requestTokens.sorted().joinToString("|") to LessonHint(
                    correction = item.correction.trim().take(500),
                    overlap = overlap,
                    recordedAt = item.createdAt,
                    possibleConflict = false
                )
            }
            .toList()

        return candidates.groupBy { it.first }.values
            .flatMap { sameRequest ->
                val conflictingCorrections = sameRequest.map { it.second.correction }.distinct().size > 1
                sameRequest.map { (_, hint) -> hint.copy(possibleConflict = conflictingCorrections) }
            }
            .sortedWith(compareByDescending<LessonHint> { it.overlap }.thenByDescending { it.recordedAt })
            .distinctBy { it.correction }
            .take(3)
    }

    private fun tokens(value: String): Set<String> =
        value.lowercase(Locale.ROOT)
            .replace('ي', 'ی')
            .replace('ك', 'ک')
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length > 1 }
            .toSet()
}
