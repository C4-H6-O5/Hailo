package com.hailo.app.crypto

import android.annotation.SuppressLint
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

actual object EventCrypto {
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val STORAGE_KEY_ALIAS = "hailo_storage_aes_v1"
    private const val ENC_PREFIX = "ENC1:"
    private const val GCM_IV_LEN = 12
    private const val GCM_TAG_BITS = 128

    actual fun deriveEventKey(code: String): ByteArray {
        val normalized = "hailo-event-v1:${code.trim().uppercase()}"
        val digest = MessageDigest.getInstance("SHA-256").digest(normalized.encodeToByteArray())
        return digest.copyOf(16)
    }

    // Intentional single 16-byte AES block with a 32-bit random nonce inside to stay within
    // the 20-byte legacy BLE manufacturer payload limit (4B clear eventHash + 16B ciphertext).
    @SuppressLint("GetInstance")
    actual fun encryptBleBlock(block16: ByteArray, key16: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key16, "AES"))
        return cipher.doFinal(block16)
    }

    @SuppressLint("GetInstance")
    actual fun decryptBleBlock(block16: ByteArray, key16: ByteArray): ByteArray? = runCatching {
        val cipher = Cipher.getInstance("AES/ECB/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key16, "AES"))
        cipher.doFinal(block16)
    }.getOrNull()

    actual fun encryptAtRest(plaintext: String): String = runCatching {
        val key = getOrCreateStorageKey()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext.encodeToByteArray())
        val combined = ByteArray(iv.size + ciphertext.size)
        iv.copyInto(combined, 0)
        ciphertext.copyInto(combined, iv.size)
        ENC_PREFIX + Base64.encodeToString(combined, Base64.NO_WRAP)
    }.getOrDefault(plaintext)

    actual fun decryptAtRest(stored: String): String {
        if (!stored.startsWith(ENC_PREFIX)) return stored
        return runCatching {
            val combined = Base64.decode(stored.removePrefix(ENC_PREFIX), Base64.NO_WRAP)
            if (combined.size <= GCM_IV_LEN) return stored
            val iv = combined.copyOfRange(0, GCM_IV_LEN)
            val ciphertext = combined.copyOfRange(GCM_IV_LEN, combined.size)
            val key = getOrCreateStorageKey()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.doFinal(ciphertext).decodeToString()
        }.getOrDefault(stored)
    }

    private fun getOrCreateStorageKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        (ks.getKey(STORAGE_KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            STORAGE_KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGen.init(spec)
        return keyGen.generateKey()
    }
}
