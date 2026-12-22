package ir.sazehban.app.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.io.IOException
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class AiEndpointConfig(val baseUrl: String, val model: String) {
    fun validatedEndpoint(): String {
        val normalized = baseUrl.trim().trimEnd('/')
        require(normalized.startsWith("https://", ignoreCase = true)) { "آدرس سرویس باید با HTTPS شروع شود." }
        require(model.isNotBlank()) { "نام مدل را وارد کنید." }
        require(normalized.length <= 500 && model.length <= 120) { "طول تنظیمات معتبر نیست." }
        require(!normalized.contains("/chat/completions")) { "فقط آدرس پایه سرویس را وارد کنید، نه مسیر chat/completions." }
        require(!normalized.contains("?") && !normalized.contains("#")) { "آدرس پایه نباید query یا fragment داشته باشد." }
        val parsed = URL(normalized)
        require(parsed.protocol.equals("https", ignoreCase = true) && parsed.host.isNotBlank() && parsed.userInfo == null) { "دامنه HTTPS معتبر نیست؛ اطلاعات ورود را داخل آدرس قرار ندهید." }
        return normalized + "/chat/completions"
    }
}

object AiSecretStore {
    private const val PREFS = "sazehban_ai_secure"
    private const val KEY_CIPHER = "api_key_ciphertext"
    private const val KEY_IV = "api_key_iv"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val ALIAS = "sazehban.ai.api-key.v1"

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = store.getKey(ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    @Synchronized
    fun save(context: Context, apiKey: String) {
        require(apiKey.isNotBlank()) { "کلید API خالی است." }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val encrypted = cipher.doFinal(apiKey.trim().toByteArray(Charsets.UTF_8))
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .putString(KEY_CIPHER, Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .apply()
    }

    @Synchronized
    fun load(context: Context): String? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val ivText = prefs.getString(KEY_IV, null) ?: return null
        val encryptedText = prefs.getString(KEY_CIPHER, null) ?: return null
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, Base64.decode(ivText, Base64.NO_WRAP)))
            String(cipher.doFinal(Base64.decode(encryptedText, Base64.NO_WRAP)), Charsets.UTF_8)
        }.getOrNull()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_IV).remove(KEY_CIPHER).apply()
    }
}

object OpenAiCompatibleClient {
    private const val MAX_RESPONSE_BYTES = 1_048_576
    private const val MAX_ERROR_BYTES = 16_384

    private fun InputStream.readBounded(maxBytes: Int): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8_192)
        var total = 0
        while (true) {
            val count = read(buffer)
            if (count < 0) break
            total += count
            require(total <= maxBytes) { "پاسخ سرویس از حد مجاز بزرگ‌تر است؛ درخواست را محدودتر کنید." }
            output.write(buffer, 0, count)
        }
        return output.toString(Charsets.UTF_8.name())
    }

    suspend fun ask(config: AiEndpointConfig, apiKey: String, prompt: String): String = withContext(Dispatchers.IO) {
        require(apiKey.isNotBlank()) { "ابتدا کلید API را در تنظیمات ذخیره کنید." }
        require(prompt.isNotBlank()) { "متن پرسش خالی است." }
        require(prompt.length <= 20_000) { "پرسش بیش از حد طولانی است." }
        val connection = (URL(config.validatedEndpoint()).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            // Never forward the bearer token to a redirect destination.
            instanceFollowRedirects = false
            connectTimeout = 15_000
            readTimeout = 60_000
            doOutput = true
            setRequestProperty("Authorization", "Bearer " + apiKey)
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
        }
        try {
            val messages = JSONArray()
                .put(JSONObject().put("role", "system").put("content",
                    "شما دستیار فنی سازه‌بان هستید. پاسخ‌ها دقیق و فارسی باشند. اگر داده کافی نیست، صریحاً اعلام کنید و عدد یا واقعیت نسازید. محاسبات مهندسی و مالی نیازمند کنترل مسئول مربوط هستند."))
                .put(JSONObject().put("role", "user").put("content", prompt))
            val body = JSONObject().put("model", config.model.trim()).put("temperature", 0.2).put("messages", messages)
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val raw = stream?.use { it.readBounded(if (status in 200..299) MAX_RESPONSE_BYTES else MAX_ERROR_BYTES) }.orEmpty()
            val json = runCatching { JSONObject(raw) }.getOrNull()
            if (status !in 200..299) {
                val detail = json?.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                throw IllegalStateException(when (status) {
                    401, 403 -> "کلید API یا مجوز دسترسی معتبر نیست. (" + status + ")"
                    429 -> "محدودیت درخواست یا اعتبار سرویس اعمال شده است. (" + status + ")"
                    in 300..399 -> "سرویس درخواست را به آدرس دیگری هدایت کرد؛ برای حفظ امنیت کلید API، تغییر مسیر خودکار مسدود شد. آدرس پایه را اصلاح کنید."
                    else -> detail ?: "سرویس هوش مصنوعی پاسخ خطا داد. کد: " + status
                })
            }
            val message = json?.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
            val content = message?.opt("content")
            val answer = when (content) {
                is String -> content.trim()
                is JSONArray -> buildString {
                    for (i in 0 until content.length()) {
                        val part = content.optJSONObject(i) ?: continue
                        append(part.optString("text", ""))
                    }
                }.trim()
                else -> ""
            }
            if (answer.isBlank()) {
                val refusal = message?.optString("refusal")?.takeIf { it.isNotBlank() }
                throw IllegalStateException(refusal ?: "پاسخ سرویس خالی یا با قالب ناشناخته بود؛ مدل و سازگاری API را بررسی کنید.")
            }
            answer
        } catch (e: SocketTimeoutException) {
            throw IllegalStateException("زمان پاسخ سرویس هوش مصنوعی تمام شد؛ اینترنت، دسترسی سرویس یا شلوغی ارائه‌دهنده را بررسی کنید.", e)
        } catch (e: UnknownHostException) {
            throw IllegalStateException("دامنه سرویس هوش مصنوعی پیدا نشد؛ اینترنت یا آدرس پایه API را بررسی کنید.", e)
        } catch (e: IOException) {
            throw IllegalStateException("ارتباط شبکه با سرویس هوش مصنوعی برقرار نشد: ${e.localizedMessage ?: "خطای شبکه"}", e)
        } finally {
            connection.disconnect()
        }
    }
}
