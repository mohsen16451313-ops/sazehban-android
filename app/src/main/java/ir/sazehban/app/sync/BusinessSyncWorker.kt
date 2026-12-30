package ir.sazehban.app.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import ir.sazehban.app.data.SazehbanDatabase
import ir.sazehban.app.data.SyncOutboxEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Sends durable business mutations only to the configured Iranian business API.
 * Local Room rows remain intact. Only an explicit accepted response marks SYNCED.
 * HTTP 409 is preserved as a user-review conflict.
 *
 * API: POST /v1/sync/changes with Bearer token and Idempotency-Key header.
 * A 2xx response must be JSON {"accepted":true}.
 */
class BusinessSyncWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val organizationId = inputData.getString(KEY_ORGANIZATION_ID)?.trim().orEmpty()
        if (organizationId.isBlank()) return@withContext Result.failure()

        val topology = DualServerTopologyStore.load(applicationContext)
        val route = DualServerRoutingPolicy.route(
            RemoteWorkload.BUSINESS_DATA_SYNC, topology, networkAvailable = true
        )
        val endpoint = route.endpoint ?: return@withContext Result.success()
        if (route.destination != RouteDestination.IRANIAN_BUSINESS_SERVER) {
            return@withContext Result.failure()
        }
        val token = ServerCredentialStore.readBusinessToken(applicationContext)
            ?: return@withContext Result.failure()

        val outbox = SazehbanDatabase.get(applicationContext).outbox()
        // The scheduler enforces one unique worker chain per organization.
        outbox.recoverInterruptedForOrganization(organizationId)
        val pending = outbox.pendingForOrganization(organizationId, MAX_ITEMS)
        if (pending.isEmpty()) return@withContext Result.success()

        for (item in pending) {
            if (isStopped) return@withContext Result.retry()
            if (outbox.updateStateForOrganization(
                    item.id, organizationId, SyncOutboxEntity.STATE_SENDING
                ) != 1
            ) continue

            when (val result = sendOne(endpoint, token, item)) {
                SendResult.Accepted -> outbox.updateStateForOrganization(
                    item.id, organizationId, SyncOutboxEntity.STATE_SYNCED
                )
                SendResult.Conflict -> outbox.updateStateForOrganization(
                    item.id, organizationId, SyncOutboxEntity.STATE_CONFLICT,
                    error = "Server reported a version conflict; manual review required."
                )
                is SendResult.PermanentFailure -> outbox.updateStateForOrganization(
                    item.id, organizationId, SyncOutboxEntity.STATE_FAILED,
                    attemptDelta = 1, error = "Business API rejected the request (HTTP ${result.code})."
                )
                SendResult.RetryableFailure -> {
                    outbox.updateStateForOrganization(
                        item.id, organizationId, SyncOutboxEntity.STATE_PENDING,
                        attemptDelta = 1, error = "Temporary network or server failure"
                    )
                    return@withContext Result.retry()
                }
            }
        }
        Result.success()
    }

    private sealed interface SendResult {
        data object Accepted : SendResult
        data object Conflict : SendResult
        data object RetryableFailure : SendResult
        data class PermanentFailure(val code: Int) : SendResult
    }

    private fun sendOne(
        endpoint: ServerEndpoint,
        token: String,
        item: SyncOutboxEntity
    ): SendResult {
        // A malformed local outbox payload is a data error, not a transient
        // network failure. Mark it permanent so WorkManager cannot retry it forever.
        val payloadObject = try {
            JSONObject(item.payloadJson)
        } catch (_: Exception) {
            return SendResult.PermanentFailure(400)
        }

        return try {
            val payload = JSONObject()
                .put("id", item.id)
                .put("organizationId", item.organizationId)
                .put("projectId", item.projectId ?: JSONObject.NULL)
                .put("entityType", item.entityType)
                .put("entityId", item.entityId)
                .put("operation", item.operation)
                .put("payload", payloadObject)
                .put("baseVersion", item.baseVersion ?: JSONObject.NULL)
                .put("idempotencyKey", item.idempotencyKey)
                .put("createdAt", item.createdAt)

            val request = Request.Builder()
                .url(endpoint.baseUrl + "/v1/sync/changes")
                .header("Authorization", "Bearer $token")
                .header("Idempotency-Key", item.idempotencyKey)
                .header("Accept", "application/json")
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()

            client.newCall(request).execute().use { response ->
                when {
                    response.code == 409 -> SendResult.Conflict
                    response.code == 408 || response.code == 425 || response.code == 429 ||
                        response.code >= 500 -> SendResult.RetryableFailure
                    !response.isSuccessful -> SendResult.PermanentFailure(response.code)
                    else -> {
                        val accepted = runCatching {
                            JSONObject(response.body?.string().orEmpty()).optBoolean("accepted", false)
                        }.getOrDefault(false)
                        if (accepted) SendResult.Accepted else SendResult.PermanentFailure(response.code)
                    }
                }
            }
        } catch (_: java.io.IOException) {
            SendResult.RetryableFailure
        } catch (_: Exception) {
            SendResult.PermanentFailure(400)
        }
    }

    companion object {
        const val KEY_ORGANIZATION_ID = "organization_id"
        private const val MAX_ITEMS = 50
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val client = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
}
