package ir.sazehban.app.creative

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import ir.sazehban.app.data.CreativeProjectDraftEntity
import ir.sazehban.app.data.SazehbanDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URI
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
    val updatedAt: Long,
    val storyBible: CreativeStoryBible? = null,
    val sceneContinuity: List<CreativeSceneContinuity> = emptyList()
) {
    fun validate(localAudioDirectory: File? = null) {
        require(projectId.isNotBlank() && projectId.length <= 256) { "شناسه پروژه نامعتبر است." }
        require(projectName.length <= 300) { "نام پروژه بیش از حد طولانی است." }
        require(scenario.length <= 100_000 && narration.length <= 100_000) { "متن پروژه بیش از حد طولانی است." }
        require(imageUris.size <= 40 && imageUris.all { raw ->
            raw.isNotBlank() && raw.length <= 2_048 &&
                runCatching { URI(raw).scheme.equals("content", ignoreCase = true) }.getOrDefault(false)
        }) {
            "فهرست تصاویر پروژه نامعتبر است؛ نشانی هر تصویر باید یک مجوز محتوایی معتبر باشد."
        }
        require(audioUri == null || (
            audioUri.length <= 2_048 && runCatching {
                val parsed = URI(audioUri)
                when {
                    parsed.scheme.equals("content", ignoreCase = true) -> true
                    parsed.scheme.equals("file", ignoreCase = true) -> {
                        val allowedRoot = localAudioDirectory?.canonicalFile
                        val candidate = File(parsed.path ?: "").canonicalFile
                        allowedRoot != null &&
                            candidate.path.startsWith(allowedRoot.path + File.separator)
                    }
                    else -> false
                }
            }.getOrDefault(false)
            )
        ) { "نشانی فایل صوتی نامعتبر است؛ فقط فایل محتوایی یا فایل داخلی همین برنامه پذیرفته می‌شود." }
        require(secondsPerImage in 2..15) { "مدت نمایش تصویر باید بین ۲ تا ۱۵ ثانیه باشد." }
        require(updatedAt >= 0L) { "زمان ذخیره پروژه نامعتبر است." }
        require(sceneContinuity.size <= 300) { "تعداد صحنه‌های دارای پیوستگی بیش از حد مجاز است." }
        require(sceneContinuity.map { it.sceneId }.distinct().size == sceneContinuity.size) {
            "شناسه صحنه در داده‌های پیوستگی تکراری است."
        }
        storyBible?.let { bible ->
            bible.validate()
            sceneContinuity.forEach { scene ->
                val blockingIssues = CreativeContinuityEngine.validateScene(bible, scene)
                    .filter { it.severity == CreativeContinuitySeverity.BLOCKING }
                require(blockingIssues.isEmpty()) {
                    "پیوستگی صحنه ${scene.sceneId} دارای ارجاع نامعتبر است: ${blockingIssues.joinToString { it.code }}"
                }
            }
        } ?: require(sceneContinuity.isEmpty()) { "برای ثبت پیوستگی صحنه ابتدا دفتر داستان را تعریف کنید." }
        storyBible?.let { bible ->
            require(bible.storyId == projectId) { "دفتر داستان باید به همین پروژه تعلق داشته باشد." }
            require(bible.title.length <= 300 && bible.worldRules.size <= 100) {
                "عنوان یا تعداد قوانین دفتر داستان بیش از حد مجاز است."
            }
            require(bible.worldRules.all { it.length <= 2_000 }) { "یکی از قوانین دفتر داستان بیش از حد طولانی است." }
            require(bible.characters.size <= 100 && bible.locations.size <= 100 && bible.props.size <= 200) {
                "تعداد شخصیت‌ها، مکان‌ها یا اشیای دفتر داستان بیش از حد مجاز است."
            }
            require(bible.characters.all { it.displayName.length <= 200 && it.canonicalAppearance.length <= 2_000 }) {
                "مشخصات یکی از شخصیت‌های دفتر داستان بیش از حد طولانی است."
            }
            require(bible.locations.all { it.displayName.length <= 200 && it.canonicalDescription.length <= 2_000 }) {
                "مشخصات یکی از مکان‌های دفتر داستان بیش از حد طولانی است."
            }
            require(bible.props.all { it.displayName.length <= 200 && it.canonicalDescription.length <= 2_000 }) {
                "مشخصات یکی از اشیای دفتر داستان بیش از حد طولانی است."
            }
        }
    }
}

private val Context.creativeDraftDataStore by preferencesDataStore(name = "creative_project_drafts_v1")

class CreativeProjectDraftStore(
    private val context: Context,
    private val organizationId: String = DEFAULT_ORGANIZATION_ID
) {
    private val database by lazy { SazehbanDatabase.get(context.applicationContext) }

    private suspend fun persistRoom(draft: CreativeProjectDraft, encoded: String) {
        val stableId = keyFor(organizationId + ":" + draft.projectId)
        database.creativeProjectDrafts().saveForProject(
            CreativeProjectDraftEntity(
                id = stableId,
                organizationId = organizationId,
                projectId = draft.projectId,
                projectName = draft.projectName,
                payloadJson = encoded,
                schemaVersion = SCHEMA_VERSION,
                updatedAt = draft.updatedAt
            )
        )
    }

    suspend fun save(draft: CreativeProjectDraft) {
        draft.validate(File(context.filesDir, "media_exports"))
        val encoded = encode(draft)
        require(encoded.toByteArray(Charsets.UTF_8).size <= MAX_DRAFT_BYTES) {
            "حجم پیش‌نویس از سقف ۵۱۲ کیلوبایت بیشتر است؛ تصاویر یا متن را کاهش دهید."
        }
        persistRoom(draft, encoded)
    }

    suspend fun load(projectId: String): CreativeProjectDraft? {
        require(projectId.isNotBlank() && projectId.length <= 256) { "شناسه پروژه نامعتبر است." }
        require(database.creativeProjectDrafts().activeProjectCount(organizationId, projectId) == 1) {
            "پروژه فعال در سازمان جاری پیدا نشد؛ دسترسی به پیش‌نویس متوقف شد."
        }
        val stored = database.creativeProjectDrafts().findForProject(organizationId, projectId)
        if (stored != null) {
            require(stored.organizationId == organizationId && stored.projectId == projectId) {
                "مالکیت پیش‌نویس با سازمان و پروژه جاری مطابقت ندارد."
            }
            require(stored.schemaVersion in 1..SCHEMA_VERSION) {
                "نسخه ثبت‌شده پیش‌نویس رسانه‌ای پشتیبانی نمی‌شود."
            }
            return decode(stored.payloadJson).also {
                require(it.projectId == projectId) { "شناسه پروژه ذخیره‌شده با درخواست مطابقت ندارد." }
                it.validate(File(context.filesDir, "media_exports"))
            }
        }

        // One-time compatibility bridge: retain the legacy DataStore record until Room commit succeeds.
        val key = stringPreferencesKey(keyFor(projectId))
        val legacyEncoded = context.creativeDraftDataStore.data.first()[key] ?: return null
        val legacyDraft = decode(legacyEncoded).also {
            require(it.projectId == projectId) { "شناسه پروژه ذخیره‌شده با درخواست مطابقت ندارد." }
            it.validate(File(context.filesDir, "media_exports"))
        }
        try {
            persistRoom(legacyDraft, legacyEncoded)
            context.creativeDraftDataStore.edit { it.remove(key) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Keep the legacy record intact; a later load can retry the migration.
        }
        return legacyDraft
    }

    suspend fun delete(projectId: String) {
        require(projectId.isNotBlank() && projectId.length <= 256) { "شناسه پروژه نامعتبر است." }
        database.creativeProjectDrafts().deleteForProject(organizationId, projectId)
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
        draft.storyBible?.let { bible ->
            put("storyBible", encodeStoryBible(bible))
        }
        put("sceneContinuity", JSONArray().apply {
            draft.sceneContinuity.forEach { scene ->
                put(JSONObject().apply {
                    put("sceneId", scene.sceneId)
                    put("characterIds", JSONArray(scene.characterIds))
                    put("locationId", scene.locationId ?: JSONObject.NULL)
                    put("propIds", JSONArray(scene.propIds))
                    put("wardrobeByCharacterId", JSONObject().apply {
                        scene.wardrobeByCharacterId.forEach { (characterId, wardrobe) -> put(characterId, wardrobe) }
                    })
                })
            }
        })
    }.toString()

    private fun decode(encoded: String): CreativeProjectDraft {
        require(encoded.toByteArray(Charsets.UTF_8).size <= MAX_DRAFT_BYTES) { "حجم پیش‌نویس ذخیره‌شده غیرمجاز است." }
        val json = JSONObject(encoded)
        val storedSchema = json.optInt("schemaVersion", -1)
        require(storedSchema in 1..SCHEMA_VERSION) {
            "نسخه پیش‌نویس استودیو پشتیبانی نمی‌شود."
        }
        val images = json.optJSONArray("imageUris") ?: JSONArray()
        require(images.length() <= 40) { "تعداد تصاویر ذخیره‌شده بیش از حد مجاز است." }
        val audio = json.opt("audioUri").let { value ->
            if (value == null || value == JSONObject.NULL) null else value.toString()
        }
        fun stringList(array: JSONArray?): List<String> =
            (0 until (array?.length() ?: 0)).map { array!!.getString(it) }
        fun nullableString(value: Any?): String? =
            if (value == null || value == JSONObject.NULL) null else value.toString()
        return CreativeProjectDraft(
            projectId = json.getString("projectId"),
            projectName = json.optString("projectName"),
            scenario = json.optString("scenario"),
            narration = json.optString("narration"),
            imageUris = (0 until images.length()).map { images.getString(it) },
            audioUri = audio,
            secondsPerImage = json.optInt("secondsPerImage", 5),
            loopAudio = json.optBoolean("loopAudio", false),
            updatedAt = json.optLong("updatedAt", 0L),
            storyBible = if (storedSchema >= 2 && json.has("storyBible") && !json.isNull("storyBible")) {
                decodeStoryBible(json.getJSONObject("storyBible"))
            } else null,
            sceneContinuity = if (storedSchema >= 3) {
                val scenes = json.optJSONArray("sceneContinuity") ?: JSONArray()
                require(scenes.length() <= 300) { "تعداد صحنه‌های ذخیره‌شده بیش از حد مجاز است." }
                (0 until scenes.length()).map { index ->
                    val item = scenes.getJSONObject(index)
                    val wardrobes = item.optJSONObject("wardrobeByCharacterId") ?: JSONObject()
                    val wardrobeMap = buildMap {
                        val keys = wardrobes.keys()
                        while (keys.hasNext()) {
                            val key = keys.next()
                            put(key, wardrobes.getString(key))
                        }
                    }
                    CreativeSceneContinuity(
                        sceneId = item.getString("sceneId"),
                        characterIds = stringList(item.optJSONArray("characterIds")),
                        locationId = nullableString(item.opt("locationId")),
                        propIds = stringList(item.optJSONArray("propIds")),
                        wardrobeByCharacterId = wardrobeMap
                    )
                }
            } else emptyList()
        )
    }

    private fun encodeStoryBible(bible: CreativeStoryBible): JSONObject = JSONObject().apply {
        put("storyId", bible.storyId)
        put("version", bible.version)
        put("title", bible.title)
        put("worldRules", JSONArray(bible.worldRules))
        put("characters", JSONArray().apply {
            bible.characters.forEach { character ->
                put(JSONObject().apply {
                    put("id", character.id)
                    put("displayName", character.displayName)
                    put("canonicalAppearance", character.canonicalAppearance)
                    put("voiceProfileId", character.voiceProfileId ?: JSONObject.NULL)
                    put("defaultWardrobe", character.defaultWardrobe ?: JSONObject.NULL)
                    put("referenceAssetIds", JSONArray(character.referenceAssetIds))
                    put("lockedTraits", JSONArray(character.lockedTraits.toList()))
                })
            }
        })
        put("locations", JSONArray().apply {
            bible.locations.forEach { location ->
                put(JSONObject().apply {
                    put("id", location.id)
                    put("displayName", location.displayName)
                    put("canonicalDescription", location.canonicalDescription)
                    put("lightingContinuity", location.lightingContinuity ?: JSONObject.NULL)
                    put("referenceAssetIds", JSONArray(location.referenceAssetIds))
                })
            }
        })
        put("props", JSONArray().apply {
            bible.props.forEach { prop ->
                put(JSONObject().apply {
                    put("id", prop.id)
                    put("displayName", prop.displayName)
                    put("canonicalDescription", prop.canonicalDescription)
                    put("referenceAssetIds", JSONArray(prop.referenceAssetIds))
                })
            }
        })
    }

    private fun decodeStoryBible(json: JSONObject): CreativeStoryBible {
        fun stringList(array: JSONArray?): List<String> =
            (0 until (array?.length() ?: 0)).map { array!!.getString(it) }
        fun nullableString(value: Any?): String? =
            if (value == null || value == JSONObject.NULL) null else value.toString()
        val characters = json.optJSONArray("characters") ?: JSONArray()
        val locations = json.optJSONArray("locations") ?: JSONArray()
        val props = json.optJSONArray("props") ?: JSONArray()
        require(characters.length() <= 100 && locations.length() <= 100 && props.length() <= 200) {
            "دفتر داستان ذخیره‌شده از سقف تعداد موجودیت‌ها عبور کرده است."
        }
        return CreativeStoryBible(
            storyId = json.getString("storyId"),
            version = json.optInt("version", 1),
            title = json.optString("title"),
            worldRules = stringList(json.optJSONArray("worldRules")),
            characters = (0 until characters.length()).map { index ->
                val item = characters.getJSONObject(index)
                CreativeCharacterProfile(
                    id = item.getString("id"),
                    displayName = item.getString("displayName"),
                    canonicalAppearance = item.getString("canonicalAppearance"),
                    voiceProfileId = nullableString(item.opt("voiceProfileId")),
                    defaultWardrobe = nullableString(item.opt("defaultWardrobe")),
                    referenceAssetIds = stringList(item.optJSONArray("referenceAssetIds")),
                    lockedTraits = stringList(item.optJSONArray("lockedTraits")).toSet()
                )
            },
            locations = (0 until locations.length()).map { index ->
                val item = locations.getJSONObject(index)
                CreativeLocationProfile(
                    id = item.getString("id"),
                    displayName = item.getString("displayName"),
                    canonicalDescription = item.getString("canonicalDescription"),
                    lightingContinuity = nullableString(item.opt("lightingContinuity")),
                    referenceAssetIds = stringList(item.optJSONArray("referenceAssetIds"))
                )
            },
            props = (0 until props.length()).map { index ->
                val item = props.getJSONObject(index)
                CreativePropProfile(
                    id = item.getString("id"),
                    displayName = item.getString("displayName"),
                    canonicalDescription = item.getString("canonicalDescription"),
                    referenceAssetIds = stringList(item.optJSONArray("referenceAssetIds"))
                )
            }
        )
    }

    private companion object {
        const val SCHEMA_VERSION = 3
        const val MAX_DRAFT_BYTES = 512_000
        const val DEFAULT_ORGANIZATION_ID = "local-default-organization"
    }
}
