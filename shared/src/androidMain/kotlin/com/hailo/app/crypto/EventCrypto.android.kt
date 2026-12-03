package com.hailo.app.crypto

import android.util.Base64
import com.hailo.app.security.BlePayloadCipher
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

actual object EventCrypto {
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val STORAGE_KEY_ALIAS = "hailo_storage_aes_v1"
    private const val ENC_PREFIX = "ENC1:"
    private const val GCM_IV_LEN = 12
    private const val GCM_TAG_BITS = 128

    actual fun eventHash(eventSecret: String): Int =
        BlePayloadCipher.deriveEventKey(eventSecret).eventHash

    // Room is now encrypted at rest with SQLCipher; kept only to read any legacy ENC1: values.
    actual fun decryptAtRest(stored: String): String {
        if (!stored.startsWith(ENC_PREFIX)) return stored
        return runCatching {
            val combined = Base64.decode(stored.removePrefix(ENC_PREFIX), Base64.NO_WRAP)
            if (combined.size <= GCM_IV_LEN) return stored
            val iv = combined.copyOfRange(0, GCM_IV_LEN)
            val ciphertext = combined.copyOfRange(GCM_IV_LEN, combined.size)
            val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
            val key = ks.getKey(STORAGE_KEY_ALIAS, null) as? SecretKey ?: return stored
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.doFinal(ciphertext).decodeToString()
        }.getOrDefault(stored)
    }
}
