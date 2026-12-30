package ir.sazehban.app.sync

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Explicit opt-in client for remote AI/media jobs.
 * It sends only the selected prompt and task type to the foreign AI endpoint.
 * It never reads or serializes Room business records.
 */
class ForeignAiJobClient(
    private val context: Context,
    private val client: OkHttpClient = defaultClient
) {
    data class SubmittedJob(val jobId: String, val state: String)
    data class JobStatus(
        val jobId: String,
        val state: String,
        val outputMimeType: String? = null,
        val outputSha256: String? = null,
        val outputBytes: Long? = null
    )

    suspend fun submit(jobType: String, prompt: String): SubmittedJob? = withContext(Dispatchers.IO) {
        require(jobType in ALLOWED_JOB_TYPES) { "نوع پردازش مجاز نیست." }
        val cleanPrompt = prompt.trim()
        require(cleanPrompt.isNotEmpty() && cleanPrompt.length <= MAX_PROMPT_CHARS) {
            "متن درخواست خالی یا بیش از حد طولانی است."
        }
        val route = foreignRoute() ?: return@withContext null
        val token = ServerCredentialStore.readForeignAiToken(context) ?: return@withContext null
        val requestId = UUID.randomUUID().toString()
        val body = JSONObject()
            .put("requestId", requestId)
            .put("jobType", jobType)
            .put("prompt", cleanPrompt)
        val request = Request.Builder()
            .url(route.baseUrl + "/v1/jobs")
            .header("Authorization", "Bearer $token")
            .header("Idempotency-Key", requestId)
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@withContext null
            val json = JSONObject(response.body?.string().orEmpty())
            val jobId = json.optString("jobId").trim()
            if (jobId.isEmpty() || jobId.length > 128) return@withContext null
            SubmittedJob(jobId, json.optString("state", "QUEUED"))
        }
    }

    suspend fun status(jobId: String): JobStatus? = withContext(Dispatchers.IO) {
        require(validJobId(jobId)) { "شناسه پردازش نامعتبر است." }
        val route = foreignRoute() ?: return@withContext null
        val token = ServerCredentialStore.readForeignAiToken(context) ?: return@withContext null
        val request = Request.Builder()
            .url(route.baseUrl + "/v1/jobs/$jobId")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@withContext null
            val json = JSONObject(response.body?.string().orEmpty())
            JobStatus(
                jobId = jobId,
                state = json.optString("state", "UNKNOWN"),
                outputMimeType = json.optString("outputMimeType").takeIf { it.isNotBlank() },
                outputSha256 = json.optString("outputSha256").takeIf { it.isNotBlank() },
                outputBytes = json.optLong("outputBytes").takeIf { json.has("outputBytes") }
            )
        }
    }

    /**
     * Downloads only from the configured foreign host, checks size and SHA-256,
     * and atomically publishes the file to app-private storage.
     */
    suspend fun downloadVerified(
        jobId: String,
        expectedSha256: String,
        maxBytes: Long = DEFAULT_MAX_OUTPUT_BYTES
    ): File? = withContext(Dispatchers.IO) {
        require(validJobId(jobId)) { "شناسه پردازش نامعتبر است." }
        require(expectedSha256.matches(Regex("^[a-fA-F0-9]{64}$"))) { "هش خروجی نامعتبر است." }
        require(maxBytes in 1..MAX_ALLOWED_OUTPUT_BYTES) { "محدودیت حجم خروجی نامعتبر است." }
        val route = foreignRoute() ?: return@withContext null
        val token = ServerCredentialStore.readForeignAiToken(context) ?: return@withContext null
        val request = Request.Builder()
            .url(route.baseUrl + "/v1/jobs/$jobId/output")
            .header("Authorization", "Bearer $token")
            .get()
            .build()

        val outputDir = File(context.filesDir, "generated/remote-ai")
        if (!outputDir.exists() && !outputDir.mkdirs()) return@withContext null
        val temporary = File(outputDir, ".$jobId.part")
        val finalFile = File(outputDir, "$jobId.output")
        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val body = response.body ?: return@withContext null
                val declaredLength = body.contentLength()
                if (declaredLength > maxBytes) return@withContext null
                val digest = MessageDigest.getInstance("SHA-256")
                var total = 0L
                FileOutputStream(temporary).use { output ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(32 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count.toLong()
                            if (total > maxBytes) throw IllegalStateException("Output exceeds size limit")
                            digest.update(buffer, 0, count)
                            output.write(buffer, 0, count)
                        }
                    }
                    output.fd.sync()
                }
                val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
                if (!actualHash.equals(expectedSha256, ignoreCase = true) || total == 0L) {
                    temporary.delete()
                    return@withContext null
                }
                if (finalFile.exists() && !finalFile.delete()) return@withContext null
                if (!temporary.renameTo(finalFile)) return@withContext null
                finalFile
            }
        } catch (_: Exception) {
            temporary.delete()
            null
        }
    }

    private fun foreignRoute(): ServerEndpoint? {
        val route = DualServerRoutingPolicy.route(
            RemoteWorkload.AI_IMAGE_GENERATION,
            DualServerTopologyStore.load(context),
            networkAvailable = true
        )
        return route.endpoint.takeIf { route.destination == RouteDestination.FOREIGN_AI_SERVER }
    }

    private fun validJobId(value: String): Boolean =
        value.isNotBlank() && value.length <= 128 && value.matches(Regex("^[A-Za-z0-9_-]+$"))

    companion object {
        private const val MAX_PROMPT_CHARS = 12_000
        private const val DEFAULT_MAX_OUTPUT_BYTES = 250L * 1024L * 1024L
        private const val MAX_ALLOWED_OUTPUT_BYTES = 1024L * 1024L * 1024L
        private val ALLOWED_JOB_TYPES = setOf("TEXT", "IMAGE", "VIDEO", "AUDIO")
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val defaultClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .callTimeout(5, TimeUnit.MINUTES)
            .retryOnConnectionFailure(true)
            .build()
    }
}
