package ir.sazehban.app.creative

import android.content.Context
import android.net.Uri
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * Durable, offline-first draft storage for the media studio.
 *
 * Only user-selected content references and editable text are persisted. Exported MP4 files
 * remain in the user-selected destination; transient cache paths are deliberately not stored.
 * Callers must take persistable URI permissions before saving document-provider URIs.
 */
data class CreativeProjectDraft(
    val projectId: String,
    val projectName: String,
    val scenario: String,
    val narration: String,
    val imageUris: List<String>,
    val audioUri: String?,
    val secondsPerImage: Int,
    val loopAudio: Boolean,
    val updatedAt: Long
) {
    fun validate() {
        require(projectId.isNotBlank() && projectId.length <= 256) { "شناسه پروژه نامعتبر است." }
        require(projectName.length <= 300) { "نام پروژه بیش از حد طولانی است." }
        require(scenario.length <= 100_000 && narration.length <= 100_000) { "متن پروژه بیش از حد طولانی است." }
        require(imageUris.size <= 40 && imageUris.all { raw ->
            raw.isNotBlank() && raw.length <= 2_048 &&
                runCatching { Uri.parse(raw).scheme == "content" }.getOrDefault(false)
        }) {
            "فهرست تصاویر پروژه نامعتبر است؛ نشانی هر تصویر باید یک مجوز محتوایی معتبر باشد."
        }
        require(audioUri == null || (
            audioUri.length <= 2_048 &&
                runCatching { Uri.parse(audioUri).scheme == "content" }.getOrDefault(false)
            )
        ) { "نشانی فایل صوتی نامعتبر است." }
        require(secondsPerImage in 2..15) { "مدت نمایش تصویر باید بین ۲ تا ۱۵ ثانیه باشد." }
        require(updatedAt >= 0L) { "زمان ذخیره پروژه نامعتبر است." }
    }
}

private val Context.creativeDraftDataStore by preferencesDataStore(name = "creative_project_drafts_v1")

class CreativeProjectDraftStore(private val context: Context) {
    suspend fun save(draft: CreativeProjectDraft) {
        draft.validate()
        val key = stringPreferencesKey(keyFor(draft.projectId))
        val encoded = encode(draft)
        require(encoded.toByteArray(Charsets.UTF_8).size <= MAX_DRAFT_BYTES) {
            "حجم پیش‌نویس از سقف ۵۱۲ کیلوبایت بیشتر است؛ تصاویر یا متن را کاهش دهید."
        }
        context.creativeDraftDataStore.edit { preferences ->
            preferences[key] = encoded
        }
    }

    suspend fun load(projectId: String): CreativeProjectDraft? {
        require(projectId.isNotBlank() && projectId.length <= 256) { "شناسه پروژه نامعتبر است." }
        val key = stringPreferencesKey(keyFor(projectId))
        val encoded = context.creativeDraftDataStore.data.first()[key] ?: return null
        return decode(encoded).also {
            require(it.projectId == projectId) { "شناسه پروژه ذخیره‌شده با درخواست مطابقت ندارد." }
            it.validate()
        }
    }

    suspend fun delete(projectId: String) {
        require(projectId.isNotBlank() && projectId.length <= 256) { "شناسه پروژه نامعتبر است." }
        val key = stringPreferencesKey(keyFor(projectId))
        context.creativeDraftDataStore.edit { it.remove(key) }
    }

    private fun keyFor(projectId: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(projectId.toByteArray(Charsets.UTF_8))
        val suffix = digest.joinToString("") { "%02x".format(it) }
        return "draft_$suffix"
    }

    private fun encode(draft: CreativeProjectDraft): String = JSONObject().apply {
        put("schemaVersion", SCHEMA_VERSION)
        put("projectId", draft.projectId)
        put("projectName", draft.projectName)
        put("scenario", draft.scenario)
        put("narration", draft.narration)
        put("imageUris", JSONArray(draft.imageUris))
        put("audioUri", draft.audioUri ?: JSONObject.NULL)
        put("secondsPerImage", draft.secondsPerImage)
        put("loopAudio", draft.loopAudio)
        put("updatedAt", draft.updatedAt)
    }.toString()

    private fun decode(encoded: String): CreativeProjectDraft {
        require(encoded.length <= MAX_DRAFT_BYTES) { "حجم پیش‌نویس ذخیره‌شده غیرمجاز است." }
        val json = JSONObject(encoded)
        require(json.optInt("schemaVersion", -1) == SCHEMA_VERSION) {
            "نسخه پیش‌نویس استودیو پشتیبانی نمی‌شود."
        }
        val images = json.optJSONArray("imageUris") ?: JSONArray()
        require(images.length() <= 40) { "تعداد تصاویر ذخیره‌شده بیش از حد مجاز است." }
        val audio = json.opt("audioUri").let { value ->
            if (value == null || value == JSONObject.NULL) null else value.toString()
        }
        return CreativeProjectDraft(
            projectId = json.getString("projectId"),
            projectName = json.optString("projectName"),
            scenario = json.optString("scenario"),
            narration = json.optString("narration"),
            imageUris = (0 until images.length()).map { images.getString(it) },
            audioUri = audio,
            secondsPerImage = json.optInt("secondsPerImage", 5),
            loopAudio = json.optBoolean("loopAudio", false),
            updatedAt = json.optLong("updatedAt", 0L)
        )
    }

    private companion object {
        const val SCHEMA_VERSION = 1
        const val MAX_DRAFT_BYTES = 512_000
    }
}
