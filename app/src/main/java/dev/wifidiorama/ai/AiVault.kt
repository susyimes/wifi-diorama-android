package dev.wifidiorama.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.UnrecoverableKeyException
import javax.crypto.BadPaddingException
import javax.crypto.Cipher
import javax.crypto.IllegalBlockSizeException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Optional local API credential stored with Android Keystore AES-256-GCM. Call on I/O dispatcher. */
class AiVault internal constructor(context: Context, private val alias: String) {
    constructor(context: Context) : this(context, DEFAULT_ALIAS)

    private val app = context.applicationContext
    private val prefs by lazy { app.getSharedPreferences(alias, Context.MODE_PRIVATE) }

    companion object {
        const val DEFAULT_ALIAS = "dev.wifidiorama.openai.v1"
        private val lock = Any()
        private const val STORE = "AndroidKeyStore"
        private const val CIPHER = "AES/GCM/NoPadding"
        private const val FIELD = "sealed"
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128
    }

    private fun keys() = KeyStore.getInstance(STORE).apply { load(null) }

    private fun generate(): SecretKey {
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).apply {
            init(spec)
        }.generateKey()
    }

    fun read(): String? = synchronized(lock) {
        try {
            val saved = prefs.getString(FIELD, null) ?: return@synchronized null
            val blob = Base64.decode(saved, Base64.NO_WRAP)
            require(blob.size > IV_BYTES + TAG_BITS / 8)
            val key = keys().getKey(alias, null) as? SecretKey ?: return@synchronized discard()
            val cipher = Cipher.getInstance(CIPHER)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, blob, 0, IV_BYTES))
            cipher.updateAAD(alias.toByteArray(Charsets.UTF_8))
            val cleartext = cipher.doFinal(blob, IV_BYTES, blob.size - IV_BYTES)
            try {
                cleartext.toString(Charsets.UTF_8)
            } finally {
                cleartext.fill(0)
            }
        } catch (e: Exception) {
            when (e) {
                is KeyPermanentlyInvalidatedException,
                is UnrecoverableKeyException,
                is BadPaddingException,
                is IllegalBlockSizeException,
                is IllegalArgumentException,
                is ClassCastException -> discard()
                else -> null
            }
        }
    }

    private fun discard(): String? {
        runCatching { clear() }
        return null
    }

    fun write(value: String) = synchronized(lock) {
        require(value.isNotBlank()) { "请输入 API Key。" }
        try {
            val cipher = Cipher.getInstance(CIPHER)
            try {
                cipher.init(Cipher.ENCRYPT_MODE, keys().getKey(alias, null) as? SecretKey ?: generate())
            } catch (e: Exception) {
                if (e !is KeyPermanentlyInvalidatedException && e !is UnrecoverableKeyException) throw e
                clear()
                cipher.init(Cipher.ENCRYPT_MODE, generate())
            }
            val iv = cipher.iv
            check(iv.size == IV_BYTES)
            cipher.updateAAD(alias.toByteArray(Charsets.UTF_8))
            val bytes = value.toByteArray(Charsets.UTF_8)
            val encrypted = try {
                cipher.doFinal(bytes)
            } finally {
                bytes.fill(0)
            }
            val blob = Base64.encodeToString(iv + encrypted, Base64.NO_WRAP)
            check(prefs.edit().putString(FIELD, blob).commit())
        } catch (_: Exception) {
            throw IllegalStateException("无法加密保存 API Key，请检查设备存储或使用临时密钥。")
        }
    }

    fun clear() = synchronized(lock) {
        try {
            try {
                check(prefs.edit().remove(FIELD).commit())
            } finally {
                val store = keys()
                if (store.containsAlias(alias)) store.deleteEntry(alias)
            }
        } catch (_: Exception) {
            throw IllegalStateException("未能完全移除本机密钥，请重试。")
        }
    }
}
