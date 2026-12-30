package ir.sazehban.app.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit

/** Enqueues one serialized sync chain per organization. */
object BusinessSyncScheduler {
    fun enqueue(context: Context, organizationId: String): Boolean {
        val organization = organizationId.trim()
        if (organization.isEmpty()) return false
        val route = DualServerRoutingPolicy.route(
            RemoteWorkload.BUSINESS_DATA_SYNC,
            DualServerTopologyStore.load(context),
            networkAvailable = true
        )
        if (route.destination != RouteDestination.IRANIAN_BUSINESS_SERVER) return false

        val request = OneTimeWorkRequestBuilder<BusinessSyncWorker>()
            .setInputData(workDataOf(BusinessSyncWorker.KEY_ORGANIZATION_ID to organization))
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()

        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            "sazehban-business-sync-$organization",
            ExistingWorkPolicy.KEEP,
            request
        )
        return true
    }
}
