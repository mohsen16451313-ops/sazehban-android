package ir.sazehban.app.sync

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Per-install encrypted storage for the business API access token. */
object ServerCredentialStore {
    private const val KEY_ALIAS = "sazehban_business_api_token_v1"
    private const val PREFS = "sazehban_ai_secure"
    private const val TOKEN_KEY = "iranian_business_api_token"
    private const val FOREIGN_TOKEN_KEY = "foreign_ai_compute_token"
    private const val FOREIGN_KEY_ALIAS = "sazehban_foreign_ai_token_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128

    fun saveBusinessToken(context: Context, token: String): Boolean {
        val value = token.trim()
        if (value.isEmpty() || value.length > 8192 || value.any { it.isISOControl() }) return false
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
            val packed = cipher.iv + encrypted
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(TOKEN_KEY, Base64.encodeToString(packed, Base64.NO_WRAP)).commit()
        }.getOrDefault(false)
    }

    fun readBusinessToken(context: Context): String? = runCatching {
        val encoded = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(TOKEN_KEY, null) ?: return null
        val packed = Base64.decode(encoded, Base64.NO_WRAP)
        require(packed.size > GCM_IV_BYTES + GCM_TAG_BITS / 8)
        val iv = packed.copyOfRange(0, GCM_IV_BYTES)
        val ciphertext = packed.copyOfRange(GCM_IV_BYTES, packed.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        String(cipher.doFinal(ciphertext), Charsets.UTF_8).takeIf { it.isNotBlank() }
    }.getOrNull()

    fun clearBusinessToken(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(TOKEN_KEY).commit()

    fun saveForeignAiToken(context: Context, token: String): Boolean =
        saveToken(context, token, FOREIGN_TOKEN_KEY, FOREIGN_KEY_ALIAS)

    fun readForeignAiToken(context: Context): String? =
        readToken(context, FOREIGN_TOKEN_KEY, FOREIGN_KEY_ALIAS)

    fun clearForeignAiToken(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(FOREIGN_TOKEN_KEY).commit()

    private fun saveToken(context: Context, token: String, preferenceKey: String, alias: String): Boolean {
        val value = token.trim()
        if (value.isEmpty() || value.length > 8192 || value.any { it.isISOControl() }) return false
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey(alias))
            val packed = cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(preferenceKey, Base64.encodeToString(packed, Base64.NO_WRAP)).commit()
        }.getOrDefault(false)
    }

    private fun readToken(context: Context, preferenceKey: String, alias: String): String? = runCatching {
        val encoded = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(preferenceKey, null) ?: return null
        val packed = Base64.decode(encoded, Base64.NO_WRAP)
        require(packed.size > GCM_IV_BYTES + GCM_TAG_BITS / 8)
        val iv = packed.copyOfRange(0, GCM_IV_BYTES)
        val ciphertext = packed.copyOfRange(GCM_IV_BYTES, packed.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(alias), GCMParameterSpec(GCM_TAG_BITS, iv))
        String(cipher.doFinal(ciphertext), Charsets.UTF_8).takeIf { it.isNotBlank() }
    }.getOrNull()

    private fun getOrCreateKey(alias: String = KEY_ALIAS): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }
}
