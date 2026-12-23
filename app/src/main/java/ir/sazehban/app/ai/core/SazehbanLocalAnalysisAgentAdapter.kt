package ir.sazehban.app.ai.core

import android.content.Context

/**
 * Production adapter for the existing deterministic, on-device domain engine.
 * It is deliberately read-only and does not fabricate document-level evidence IDs.
 */
class SazehbanLocalAnalysisAgentAdapter(
    context: Context,
    private val projectName: String,
    private val includeProjectData: Boolean
) : AiAgentAdapter {
    private val engine = SazehbanLocalAiEngine(context.applicationContext)

    override val id: String = "sazehban-local-domain-engine"
    override val capabilities: Set<AiAgentCapability> = setOf(
        AiAgentCapability.PROJECT_READ,
        AiAgentCapability.DOCUMENT_READ,
        AiAgentCapability.FINANCE_READ,
        AiAgentCapability.PROCUREMENT_READ,
        AiAgentCapability.INVENTORY_READ,
        AiAgentCapability.HUMAN_RESOURCES_READ,
        AiAgentCapability.REPORT_READ
    )

    @Volatile
    var lastResult: SazehbanLocalAiEngine.Result? = null
        private set

    override suspend fun execute(request: AiAgentExecutionRequest): AiWorkflowTaskResult {
        require(request.objective.isNotBlank()) { "هدف تحلیل خالی است." }
        val result = engine.execute(
            instruction = request.objective,
            projectName = projectName,
            includeProjectData = includeProjectData
        )
        lastResult = result
        // Aggregate local context has no immutable source-record IDs yet; do not invent citations.
        val confidence = when {
            result.evidenceCount >= 5 -> 0.75
            result.evidenceCount > 0 -> 0.60
            else -> 0.35
        }
        return AiWorkflowTaskResult(
            summary = result.answer.take(4_000),
            evidenceRefs = emptyList(),
            confidence = confidence
        )
    }
}