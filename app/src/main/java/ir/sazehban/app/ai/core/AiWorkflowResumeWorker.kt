package ir.sazehban.app.ai.core

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import ir.sazehban.app.data.AiWorkflowRepository
import ir.sazehban.app.data.SazehbanDatabase
import java.util.concurrent.TimeUnit

/**
 * Resumes the current read-only local analysis if Android kills the UI process.
 * It only accepts workflow identifiers and scope captured by the app when the
 * workflow was created; it never exposes business write operations.
 */
class AiWorkflowResumeWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val organizationId = inputData.getString(KEY_ORGANIZATION_ID)
            ?.takeIf { it.isNotBlank() } ?: return Result.failure()
        val workflowId = inputData.getString(KEY_WORKFLOW_ID)
            ?.takeIf { it.isNotBlank() } ?: return Result.failure()
        val projectId = inputData.getString(KEY_PROJECT_ID)?.takeIf { it.isNotBlank() }
        val projectName = inputData.getString(KEY_PROJECT_NAME).orEmpty().take(200)
        val includeProjectData = inputData.getBoolean(KEY_INCLUDE_PROJECT_DATA, false)

        return try {
            val repository = AiWorkflowRepository(SazehbanDatabase.get(applicationContext))
            val recovered = repository.recoverInterrupted(organizationId, projectId, workflowId)
                ?: return Result.success()
            if (recovered.cancelRequested ||
                recovered.tasks.all { it.status in TERMINAL_STATUSES }) return Result.success()

            val adapter = SazehbanLocalAnalysisAgentAdapter(
                applicationContext, projectName, includeProjectData
            )
            val dispatcher = AiWorkflowDispatcher(
                store = repository,
                registry = AiAgentRegistry(listOf(adapter)),
                policy = AiAgentExecutionPolicy { org, project, agentId, capabilities ->
                    org == organizationId &&
                        project == projectId &&
                        agentId == adapter.id &&
                        capabilities.isNotEmpty() &&
                        capabilities.all { it in READ_ONLY_CAPABILITIES }
                },
                timeoutMs = 120_000L
            )
            val results = dispatcher.dispatchReady(organizationId, projectId, workflowId)
            val latest = repository.load(organizationId, projectId, workflowId)
                ?: return Result.success()
            when {
                latest.tasks.all { it.status in TERMINAL_STATUSES } -> Result.success()
                results.any { it is AiWorkflowDispatchResult.RetryScheduled } -> Result.retry()
                results.any { it is AiWorkflowDispatchResult.PermissionDenied ||
                    it is AiWorkflowDispatchResult.AgentUnavailable } -> Result.failure()
                else -> Result.retry()
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Result.retry()
        }
    }

    companion object {
        const val KEY_ORGANIZATION_ID = "organization_id"
        const val KEY_PROJECT_ID = "project_id"
        const val KEY_PROJECT_NAME = "project_name"
        const val KEY_WORKFLOW_ID = "workflow_id"
        const val KEY_INCLUDE_PROJECT_DATA = "include_project_data"

        private val TERMINAL_STATUSES = setOf(
            AiWorkflowTaskStatus.SUCCEEDED,
            AiWorkflowTaskStatus.FAILED,
            AiWorkflowTaskStatus.BLOCKED,
            AiWorkflowTaskStatus.CANCELLED
        )
        private val READ_ONLY_CAPABILITIES = setOf(
            AiAgentCapability.PROJECT_READ,
            AiAgentCapability.DOCUMENT_READ,
            AiAgentCapability.FINANCE_READ,
            AiAgentCapability.PROCUREMENT_READ,
            AiAgentCapability.INVENTORY_READ,
            AiAgentCapability.HUMAN_RESOURCES_READ,
            AiAgentCapability.REPORT_READ
        )

        fun enqueue(
            context: Context,
            organizationId: String,
            projectId: String?,
            projectName: String,
            workflowId: String,
            includeProjectData: Boolean
        ) {
            require(organizationId.isNotBlank() && workflowId.isNotBlank())
            val data = Data.Builder()
                .putString(KEY_ORGANIZATION_ID, organizationId)
                .putString(KEY_PROJECT_ID, projectId.orEmpty())
                .putString(KEY_PROJECT_NAME, projectName.take(200))
                .putString(KEY_WORKFLOW_ID, workflowId)
                .putBoolean(KEY_INCLUDE_PROJECT_DATA, includeProjectData)
                .build()
            val request = OneTimeWorkRequestBuilder<AiWorkflowResumeWorker>()
                .setInputData(data)
                .setInitialDelay(3, TimeUnit.MINUTES)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                uniqueName(workflowId), ExistingWorkPolicy.KEEP, request
            )
        }

        fun cancel(context: Context, workflowId: String) {
            if (workflowId.isNotBlank()) {
                WorkManager.getInstance(context.applicationContext)
                    .cancelUniqueWork(uniqueName(workflowId))
            }
        }

        private fun uniqueName(workflowId: String) = "sazehban-ai-resume-$workflowId"
    }
}
