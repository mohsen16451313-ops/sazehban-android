package ir.sazehban.app.creative

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

fun interface CreativeAccessTokenProvider {
    suspend fun accessToken(): String
}

/**
 * Authenticated, provider-neutral client for the optional Sazehban render server.
 * It has no embedded URL or credential. A deployment URL and short-lived token
 * must be supplied by the app's secure configuration/session layer.
 */
class CreativeRenderApiClient(
    baseUrl: String,
    private val tokenProvider: CreativeAccessTokenProvider,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .build()
) {
    private val base: HttpUrl

    init {
        val parsed = baseUrl.trimEnd('/').toHttpUrl()
        require(parsed.isHttps) { "اتصال سرور رندر فقط از مسیر HTTPS مجاز است." }
        require(parsed.username.isEmpty() && parsed.password.isEmpty()) { "اطلاعات ورود نباید داخل URL قرار گیرد." }
        require(parsed.encodedQuery == null && parsed.encodedFragment == null) { "URL سرور نباید query یا fragment داشته باشد." }
        base = parsed
    }

    suspend fun capabilities(): JSONObject =
        execute(get("v1/capabilities"))

    suspend fun createJob(request: CreativeJobRequest): JSONObject {
        request.validateForSubmission()
        val body = JSONObject()
            .put("schemaVersion", request.schemaVersion)
            .put("projectId", request.projectId)
            .put("workflow", request.workflow.name)
            .put("qualityTier", request.qualityTier.name)
            .put("privacyMode", request.privacyMode.name)
            .put("locale", request.locale)
            .put("prompt", request.prompt)
            .put("storyBibleVersion", request.storyBibleVersion)
            .put("continuityAssetIds", JSONArray(request.continuityAssetIds))
            .put("userApprovedServerProcessing", request.userApprovedServerProcessing)
            .put("callbackPreference", "SSE_OR_POLL")
        request.target?.let { target ->
            body.put("target", JSONObject()
                .put("width", target.width)
                .put("height", target.height)
                .put("fps", target.framesPerSecond)
                .put("durationSeconds", target.durationSeconds)
                .put("aspectRatio", target.aspectRatio))
        }
        val assets = JSONArray()
        request.inputs.forEach { asset ->
            assets.put(JSONObject()
                .put("assetId", asset.assetId)
                .put("role", asset.role.name)
                .put("mimeType", asset.mimeType)
                .put("sizeBytes", asset.sizeBytes)
                .put("sha256", asset.sha256)
                .put("durationMs", asset.durationMs ?: JSONObject.NULL)
                .put("width", asset.width ?: JSONObject.NULL)
                .put("height", asset.height ?: JSONObject.NULL))
        }
        body.put("inputs", assets)
        val httpRequest = authorizedBuilder("v1/jobs")
            .header("Idempotency-Key", request.idempotencyKey)
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return execute(httpRequest)
    }

    suspend fun getJob(jobId: String): JSONObject {
        require(jobId.matches(Regex("[A-Za-z0-9_-]{1,128}"))) { "شناسه job معتبر نیست." }
        return execute(get("v1/jobs/$jobId"))
    }

    suspend fun cancelJob(jobId: String): JSONObject {
        require(jobId.matches(Regex("[A-Za-z0-9_-]{1,128}"))) { "شناسه job معتبر نیست." }
        val request = authorizedBuilder("v1/jobs/$jobId/cancel")
            .post(ByteArray(0).toRequestBody(null))
            .build()
        return execute(request)
    }

    private suspend fun get(path: String): Request =
        authorizedBuilder(path).get().build()

    private suspend fun authorizedBuilder(path: String): Request.Builder {
        val token = tokenProvider.accessToken()
        require(token.isNotBlank()) { "نشست احراز هویت معتبر نیست." }
        return Request.Builder()
            .url(base.newBuilder().addPathSegments(path).build())
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
    }

    private suspend fun execute(request: Request): JSONObject =
        suspendCancellableCoroutine { continuation ->
            val call: Call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, error: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(error)
                }

                override fun onResponse(call: Call, response: okhttp3.Response) {
                    response.use {
                        val responseText = it.body?.string().orEmpty()
                        if (!it.isSuccessful) {
                            val safeDetail = responseText.take(2048)
                            if (continuation.isActive) {
                                continuation.resumeWithException(
                                    IOException("Render API HTTP " + it.code + ": " + safeDetail)
                                )
                            }
                            return
                        }
                        val parsed = try {
                            if (responseText.isBlank()) JSONObject() else JSONObject(responseText)
                        } catch (error: Exception) {
                            if (continuation.isActive) {
                                continuation.resumeWithException(IOException("پاسخ سرور JSON معتبر نیست.", error))
                            }
                            return
                        }
                        if (continuation.isActive) continuation.resume(parsed)
                    }
                }
            })
        }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
