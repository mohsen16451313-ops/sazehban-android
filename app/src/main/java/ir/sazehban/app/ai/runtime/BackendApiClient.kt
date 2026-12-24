package ir.sazehban.app.ai.runtime

import android.content.Context
import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class BackendChatTicket(
    val jobId: String,
    val conversationId: String,
    val status: String
)

data class BackendJobStatus(
    val status: String,
    val lastError: String?
)

data class BackendMessage(
    val role: String,
    val content: String,
    val jobId: String?
)

data class BackendEngineStatus(
    val ready: Boolean,
    val message: String
)

/**
 * Server URL and organization label are non-secret preferences.
 * The bearer token is encrypted with an Android Keystore AES-GCM key.
 */
object BackendSecureStore {
    private const val PREFS = "sazehban_backend_connection"
    private const val KEY_ALIAS = "sazehban_backend_access_token_v1"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun serverUrl(context: Context): String =
        prefs(context).getString("server_url", "").orEmpty()

    fun organizationSlug(context: Context): String =
        prefs(context).getString("organization_slug", "").orEmpty()

    fun email(context: Context): String =
        prefs(context).getString("email", "").orEmpty()

    fun isRemoteEnabled(context: Context): Boolean =
        prefs(context).getBoolean("remote_enabled", false) && !accessToken(context).isNullOrBlank()

    fun setRemoteEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit()
            .putBoolean("remote_enabled", enabled && !accessToken(context).isNullOrBlank())
            .apply()
    }

    fun saveConnection(
        context: Context,
        baseUrl: String,
        orgSlug: String,
        userEmail: String,
        accessToken: String
    ) {
        val encrypted = encrypt(accessToken)
        prefs(context).edit()
            .putString("server_url", baseUrl.trim().trimEnd('/'))
            .putString("organization_slug", orgSlug.trim().lowercase())
            .putString("email", userEmail.trim().lowercase())
            .putString("token_iv", encrypted.first)
            .putString("token_ciphertext", encrypted.second)
            .putBoolean("remote_enabled", false)
            .commit()
    }

    fun accessToken(context: Context): String? {
        val p = prefs(context)
        val iv = p.getString("token_iv", null) ?: return null
        val ciphertext = p.getString("token_ciphertext", null) ?: return null
        return try {
            decrypt(iv, ciphertext)
        } catch (_: Exception) {
            p.edit().remove("token_iv").remove("token_ciphertext")
                .putBoolean("remote_enabled", false).apply()
            null
        }
    }

    fun remoteConversationId(context: Context, localSessionId: String): String? =
        prefs(context).getString("remote_conversation_$localSessionId", null)

    fun saveRemoteConversationId(context: Context, localSessionId: String, remoteId: String) {
        prefs(context).edit()
            .putString("remote_conversation_$localSessionId", remoteId).apply()
    }

    fun disconnect(context: Context) {
        val editor = prefs(context).edit()
            .remove("token_iv").remove("token_ciphertext")
            .putBoolean("remote_enabled", false)
        prefs(context).all.keys.filter { it.startsWith("remote_conversation_") }
            .forEach { editor.remove(it) }
        editor.apply()
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private fun encrypt(value: String): Pair<String, String> {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv, Base64.NO_WRAP) to
            Base64.encodeToString(encrypted, Base64.NO_WRAP)
    }

    private fun decrypt(iv: String, ciphertext: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            key(),
            GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP))
        )
        return cipher.doFinal(Base64.decode(ciphertext, Base64.NO_WRAP))
            .toString(Charsets.UTF_8)
    }
}

object BackendApiClient {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val videoClient = OkHttpClient.Builder()
        .connectTimeout(java.time.Duration.ofSeconds(20))
        .readTimeout(java.time.Duration.ofMinutes(15))
        .writeTimeout(java.time.Duration.ofMinutes(2))
        .callTimeout(java.time.Duration.ofMinutes(20))
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val client = OkHttpClient.Builder()
        .connectTimeout(java.time.Duration.ofSeconds(15))
        .readTimeout(java.time.Duration.ofSeconds(30))
        .writeTimeout(java.time.Duration.ofSeconds(20))
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private fun endpoint(baseUrl: String, path: String): HttpUrl {
        val parsed = baseUrl.trim().trimEnd('/').toHttpUrlOrNull()
            ?: throw IOException("نشانی سرور معتبر نیست.")
        if (parsed.scheme != "https" || parsed.username.isNotEmpty() ||
            parsed.password.isNotEmpty() || parsed.query != null || parsed.fragment != null
        ) {
            throw IOException("برای امنیت، نشانی سرور باید HTTPS و بدون اطلاعات ورود داخل URL باشد.")
        }
        return parsed.newBuilder().addPathSegments(path.trimStart('/')).build()
    }

    private fun execute(url: HttpUrl, method: String, body: JSONObject?, token: String? = null): JSONObject {
        val builder = Request.Builder().url(url)
            .header("Accept", "application/json")
        if (!token.isNullOrBlank()) builder.header("Authorization", "Bearer $token")
        when (method) {
            "POST" -> builder.post(
                (body ?: JSONObject()).toString().toRequestBody(jsonMediaType)
            )
            "GET" -> builder.get()
            else -> throw IOException("روش درخواست پشتیبانی نمی‌شود.")
        }
        client.newCall(builder.build()).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val detail = runCatching { JSONObject(raw).optString("detail") }.getOrNull()
                throw IOException(detail?.takeIf { it.isNotBlank() }
                    ?: "ارتباط با سرور ناموفق بود (HTTP ${response.code}).")
            }
            return try {
                JSONObject(raw)
            } catch (_: Exception) {
                throw IOException("پاسخ سرور قابل‌خواندن نیست.")
            }
        }
    }

    suspend fun login(
        baseUrl: String,
        organizationSlug: String,
        email: String,
        password: String
    ): String = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("organization_slug", organizationSlug.trim())
            .put("email", email.trim())
            .put("password", password)
        val result = execute(endpoint(baseUrl, "api/v1/auth/login"), "POST", body)
        result.optString("access_token").takeIf { it.isNotBlank() }
            ?: throw IOException("سرور توکن ورود معتبر برنگرداند.")
    }

    suspend fun engineStatus(context: Context): BackendEngineStatus = withContext(Dispatchers.IO) {
        val token = BackendSecureStore.accessToken(context)
            ?: throw IOException("ابتدا به سرور وارد شوید.")
        val result = execute(
            endpoint(BackendSecureStore.serverUrl(context), "api/v1/engines"),
            "GET", null, token
        )
        val providers = result.optJSONArray("providers") ?: JSONArray()
        val ready = result.optString("router_status") == "ready"
        val message = if (providers.length() == 0) {
            "اتصال برقرار است؛ هنوز هیچ موتور متنی فعالی در سرور تنظیم نشده است."
        } else {
            buildString {
                append("وضعیت مسیریاب: ").append(result.optString("router_status")).append('\n')
                for (i in 0 until providers.length()) {
                    val item = providers.optJSONObject(i) ?: continue
                    append(item.optString("provider_key"))
                        .append(" — ").append(item.optString("status"))
                        .append(" — ").append(item.optString("model")).append('\n')
                }
            }.trim()
        }
        BackendEngineStatus(ready, message)
    }

    suspend fun enqueueChat(
        context: Context,
        content: String,
        conversationId: String?
    ): BackendChatTicket = withContext(Dispatchers.IO) {
        val token = BackendSecureStore.accessToken(context)
            ?: throw IOException("نشست سرور منقضی شده است؛ دوباره وارد شوید.")
        val body = JSONObject()
            .put("content", content)
            .put("task_type", "text")
            .put("idempotency_key", UUID.randomUUID().toString())
        if (!conversationId.isNullOrBlank()) body.put("conversation_id", conversationId)
        val result = execute(
            endpoint(BackendSecureStore.serverUrl(context), "api/v1/ai/chat"),
            "POST", body, token
        )
        BackendChatTicket(
            result.optString("job_id"),
            result.optString("conversation_id"),
            result.optString("status", "queued")
        ).also {
            if (it.jobId.isBlank() || it.conversationId.isBlank()) {
                throw IOException("شناسه کار یا مکالمه از سرور دریافت نشد.")
            }
        }
    }

    /**
     * Renders a video on the self-hosted backend and streams the MP4 directly
     * into the user's Movies/Sazehban collection. The response is never buffered
     * in memory and incomplete MediaStore entries are deleted on failure.
     */
    suspend fun generateVideo(
        context: Context,
        prompt: String,
        durationSeconds: Int = 12
    ): Uri = withContext(Dispatchers.IO) {
        require(prompt.isNotBlank()) { "شرح فیلم خالی است." }
        require(durationSeconds in 6..30) { "مدت فیلم باید بین ۶ تا ۳۰ ثانیه باشد." }
        val token = BackendSecureStore.accessToken(context)
            ?: throw IOException("ابتدا به سرور وارد شوید.")
        val body = JSONObject()
            .put("prompt", prompt.take(4000))
            .put("duration_seconds", durationSeconds)
            .toString().toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url(endpoint(BackendSecureStore.serverUrl(context), "api/v1/media/video/render"))
            .header("Accept", "video/mp4, application/json")
            .header("Authorization", "Bearer $token")
            .post(body)
            .build()
        videoClient.newCall(request).execute().use { response ->
            val responseBody = response.body
            if (!response.isSuccessful) {
                val raw = responseBody?.string().orEmpty()
                val detail = runCatching { JSONObject(raw).optString("detail") }.getOrNull()
                throw IOException(detail?.takeIf { it.isNotBlank() }
                    ?: "تولید ویدئو ناموفق بود (HTTP ${response.code}).")
            }
            if (responseBody == null ||
                response.header("Content-Type").orEmpty().substringBefore(';').trim() != "video/mp4"
            ) throw IOException("سرور فایل MP4 معتبر برنگرداند.")

            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, "sazehban-${System.currentTimeMillis()}.mp4")
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Sazehban")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
            }
            val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri = resolver.insert(collection, values)
                ?: throw IOException("ذخیره‌سازی ویدئو در حافظه دستگاه ممکن نشد.")
            try {
                val output = resolver.openOutputStream(uri, "w")
                    ?: throw IOException("فایل خروجی برای نوشتن باز نشد.")
                responseBody.byteStream().use { input ->
                    output.use { destination -> input.copyTo(destination, 64 * 1024) }
                }
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    val completed = ContentValues().apply {
                        put(MediaStore.Video.Media.IS_PENDING, 0)
                    }
                    resolver.update(uri, completed, null, null)
                }
                uri
            } catch (error: Exception) {
                resolver.delete(uri, null, null)
                throw error
            }
        }
    }

    suspend fun jobStatus(context: Context, jobId: String): BackendJobStatus =
        withContext(Dispatchers.IO) {
            val token = BackendSecureStore.accessToken(context)
                ?: throw IOException("نشست سرور منقضی شده است.")
            val result = execute(
                endpoint(BackendSecureStore.serverUrl(context), "api/v1/jobs/$jobId"),
                "GET", null, token
            )
            BackendJobStatus(
                result.optString("status", "unknown"),
                result.optString("last_error").takeIf { it.isNotBlank() && it != "null" }
            )
        }

    suspend fun messages(context: Context, conversationId: String): List<BackendMessage> =
        withContext(Dispatchers.IO) {
            val token = BackendSecureStore.accessToken(context)
                ?: throw IOException("نشست سرور منقضی شده است.")
            val result = execute(
                endpoint(
                    BackendSecureStore.serverUrl(context),
                    "api/v1/conversations/$conversationId/messages"
                ),
                "GET", null, token
            )
            val items = result.optJSONArray("items") ?: JSONArray()
            buildList {
                for (i in 0 until items.length()) {
                    val item = items.optJSONObject(i) ?: continue
                    val metadata = item.optJSONObject("metadata")
                    add(BackendMessage(
                        item.optString("role_key"),
                        item.optString("content"),
                        metadata?.optString("job_id")?.takeIf { it.isNotBlank() && it != "null" }
                    ))
                }
            }
        }
}
