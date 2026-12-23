package ir.sazehban.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import java.security.KeyStore
import java.security.MessageDigest
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Chat metadata is project-scoped. Message bodies and titles are encrypted with
 * an Android Keystore AES-GCM key before they are written to Room.
 */
@Entity(
    tableName = "ai_chat_sessions",
    indices = [Index(value = ["organizationId", "projectKey", "updatedAt"])]
)
data class AiChatSessionEntity(
    @PrimaryKey val id: String,
    val organizationId: String,
    val projectKey: String,
    val titleCiphertext: String,
    val titleIv: String,
    val createdAt: Long,
    val updatedAt: Long,
    val archived: Boolean = false
)

@Entity(
    tableName = "ai_chat_messages",
    indices = [
        Index(value = ["sessionId", "sequence"], unique = true),
        Index(value = ["organizationId", "projectKey", "createdAt"])
    ]
)
data class AiChatMessageEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    val organizationId: String,
    val projectKey: String,
    val role: String,
    val contentCiphertext: String,
    val contentIv: String,
    val sequence: Int = 0,
    val createdAt: Long
)

@Dao
interface AiChatHistoryDao {
    @Query("""
        SELECT * FROM ai_chat_sessions
        WHERE organizationId = :organizationId
          AND projectKey = :projectKey
          AND archived = 0
        ORDER BY updatedAt DESC
        LIMIT :limit
    """)
    suspend fun recentSessions(organizationId: String, projectKey: String, limit: Int = 30): List<AiChatSessionEntity>

    @Query("""
        SELECT * FROM ai_chat_sessions
        WHERE id = :sessionId
          AND organizationId = :organizationId
          AND projectKey = :projectKey
          AND archived = 0
        LIMIT 1
    """)
    suspend fun findSession(sessionId: String, organizationId: String, projectKey: String): AiChatSessionEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun createSession(session: AiChatSessionEntity)

    @Query("""
        SELECT * FROM ai_chat_messages
        WHERE sessionId = :sessionId
          AND organizationId = :organizationId
          AND projectKey = :projectKey
        ORDER BY sequence DESC
        LIMIT :limit
    """)
    suspend fun recentMessages(sessionId: String, organizationId: String, projectKey: String, limit: Int = 500): List<AiChatMessageEntity>

    @Query("SELECT COALESCE(MAX(sequence), -1) + 1 FROM ai_chat_messages WHERE sessionId = :sessionId")
    suspend fun nextSequence(sessionId: String): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertMessage(message: AiChatMessageEntity)

    @Query("""
        UPDATE ai_chat_sessions SET updatedAt = :updatedAt
        WHERE id = :sessionId
          AND organizationId = :organizationId
          AND projectKey = :projectKey
          AND archived = 0
    """)
    suspend fun touchSession(sessionId: String, organizationId: String, projectKey: String, updatedAt: Long): Int

    @Transaction
    suspend fun appendMessage(message: AiChatMessageEntity) {
        require(message.role == "USER" || message.role == "ASSISTANT") { "نقش پیام گفتگو معتبر نیست." }
        require(message.contentCiphertext.isNotBlank() && message.contentIv.isNotBlank()) { "متن رمزگذاری‌شده پیام ناقص است." }
        require(message.contentCiphertext.length <= 100_000) { "حجم پیام از حد مجاز بیشتر است." }
        require(findSession(message.sessionId, message.organizationId, message.projectKey) != null) {
            "گفتگو وجود ندارد یا به پروژه دیگری تعلق دارد."
        }
        val sequence = nextSequence(message.sessionId)
        insertMessage(message.copy(sequence = sequence))
        check(touchSession(message.sessionId, message.organizationId, message.projectKey, maxOf(message.createdAt, System.currentTimeMillis())) == 1) {
            "به‌روزرسانی زمان گفتگو ناموفق بود."
        }
    }
}

data class AiChatSession(val id: String, val title: String, val updatedAt: Long)
data class AiChatMessage(val id: String, val role: String, val content: String, val createdAt: Long, val readable: Boolean = true)

object AiChatHistoryScope {
    const val LOCAL_ORGANIZATION_ID = "local-default-organization"

    fun projectKey(projectName: String): String {
        val normalized = projectName.trim().lowercase(Locale.ROOT).ifBlank { "__general__" }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest((LOCAL_ORGANIZATION_ID + "|" + normalized).toByteArray(Charsets.UTF_8))
        return digest.take(16).joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 0xff) }
    }
}

/** Repository encrypts all human-readable chat content before persistence. */
class AiChatHistoryRepository private constructor(private val dao: AiChatHistoryDao) {
    constructor(context: Context) : this(SazehbanDatabase.get(context.applicationContext).aiChatHistory())

    internal constructor(database: SazehbanDatabase) : this(database.aiChatHistory())

    suspend fun createSession(organizationId: String, projectKey: String, title: String): String {
        require(organizationId.isNotBlank() && projectKey.isNotBlank() && title.isNotBlank()) { "اطلاعات گفتگوی جدید ناقص است." }
        val encrypted = AiChatHistoryCrypto.encrypt(title.trim().take(80))
        val now = System.currentTimeMillis()
        val id = java.util.UUID.randomUUID().toString()
        dao.createSession(
            AiChatSessionEntity(
                id = id, organizationId = organizationId, projectKey = projectKey,
                titleCiphertext = encrypted.first, titleIv = encrypted.second,
                createdAt = now, updatedAt = now
            )
        )
        return id
    }

    suspend fun appendMessage(sessionId: String, organizationId: String, projectKey: String, role: String, content: String) {
        require(content.isNotBlank()) { "متن پیام خالی است." }
        require(content.length <= 40_000) { "متن پیام از حد مجاز بیشتر است." }
        val encrypted = AiChatHistoryCrypto.encrypt(content)
        dao.appendMessage(
            AiChatMessageEntity(
                id = java.util.UUID.randomUUID().toString(),
                sessionId = sessionId, organizationId = organizationId, projectKey = projectKey,
                role = role, contentCiphertext = encrypted.first, contentIv = encrypted.second,
                createdAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun recentSessions(organizationId: String, projectKey: String, limit: Int = 30): List<AiChatSession> {
        require(limit in 1..100) { "محدوده تاریخچه نامعتبر است." }
        return dao.recentSessions(organizationId, projectKey, limit).map { entity ->
            val title = runCatching { AiChatHistoryCrypto.decrypt(entity.titleCiphertext, entity.titleIv) }
                .getOrDefault("گفتگوی رمزگذاری‌شده")
            AiChatSession(entity.id, title, entity.updatedAt)
        }
    }

    suspend fun loadMessages(sessionId: String, organizationId: String, projectKey: String, limit: Int = 500): List<AiChatMessage> {
        require(limit in 1..1000) { "محدوده پیام‌ها نامعتبر است." }
        return dao.recentMessages(sessionId, organizationId, projectKey, limit).asReversed().map { entity ->
            val decoded = runCatching { AiChatHistoryCrypto.decrypt(entity.contentCiphertext, entity.contentIv) }
            AiChatMessage(
                id = entity.id, role = entity.role,
                content = decoded.getOrElse { "این پیام با کلید رمزگذاری‌شده همین دستگاه قابل بازیابی نیست." },
                createdAt = entity.createdAt, readable = decoded.isSuccess
            )
        }
    }
}

private object AiChatHistoryCrypto {
    private const val KEY_ALIAS = "sazehban.ai.chat.history.aesgcm.v1"

    fun encrypt(plainText: String): Pair<String, String> {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(encrypted, Base64.NO_WRAP) to Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
    }

    fun decrypt(cipherText: String, iv: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
        return String(cipher.doFinal(Base64.decode(cipherText, Base64.NO_WRAP)), Charsets.UTF_8)
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }
}
