package com.hailo.app.security

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Manages the 256-bit SQLCipher database passphrase wrapped by an AndroidKeyStore AES-256-GCM master key.
 * Zero external crypto wrapper dependencies (avoids deprecated androidx.security.crypto
 * EncryptedSharedPreferences).
 */
class DatabaseKeyManager(context: Context) {

    private val appContext = context.applicationContext
    private val wrappedKeyFile = File(appContext.noBackupFilesDir, WRAPPED_KEY_FILENAME)
    private val secureRandom = SecureRandom()

    /**
     * Unwraps (or creates) the 32-byte SQLCipher passphrase, passes it to [block],
     * and zeroes the plaintext passphrase buffer immediately afterward.
     */
    @Synchronized
    fun <T> withPassphrase(block: (passphrase: ByteArray) -> T): T {
        val passphrase = getOrCreatePassphrase()
        return try {
            block(passphrase)
        } finally {
            passphrase.fill(0)
        }
    }

    /** Deletes the wrapped key blob and keystore master key (use on full local data wipe / reset). */
    @Synchronized
    fun destroyKeyMaterial() {
        if (wrappedKeyFile.exists()) wrappedKeyFile.delete()
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        if (keyStore.containsAlias(KEY_ALIAS)) {
            keyStore.deleteEntry(KEY_ALIAS)
        }
    }

    private fun getOrCreatePassphrase(): ByteArray {
        val masterKey = getOrCreateMasterKey()
        if (wrappedKeyFile.exists()) {
            return unwrapPassphrase(masterKey, wrappedKeyFile.readBytes())
        }
        val freshPassphrase = ByteArray(PASSPHRASE_BYTES).also(secureRandom::nextBytes)
        val wrapped = wrapPassphrase(masterKey, freshPassphrase)
        writeAtomically(wrappedKeyFile, wrapped)
        return freshPassphrase
    }

    private fun getOrCreateMasterKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return generateMasterKey(useStrongBox = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
    }

    private fun generateMasterKey(useStrongBox: Boolean): SecretKey {
        val specBuilder = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)

        if (useStrongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            specBuilder.setIsStrongBoxBacked(true)
        }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        return try {
            generator.init(specBuilder.build())
            generator.generateKey()
        } catch (_: StrongBoxUnavailableException) {
            // Device lacks dedicated StrongBox HSM; fall back to standard TEE AndroidKeyStore
            generateMasterKey(useStrongBox = false)
        }
    }

    private fun wrapPassphrase(masterKey: SecretKey, passphrase: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, masterKey)
        val iv = cipher.iv
        require(iv.size == GCM_IV_BYTES) { "Unexpected GCM IV length: ${iv.size}" }
        val ciphertext = cipher.doFinal(passphrase)
        return ByteArray(GCM_IV_BYTES + ciphertext.size).apply {
            iv.copyInto(this, destinationOffset = 0)
            ciphertext.copyInto(this, destinationOffset = GCM_IV_BYTES)
        }
    }

    private fun unwrapPassphrase(masterKey: SecretKey, blob: ByteArray): ByteArray {
        require(blob.size > GCM_IV_BYTES) { "Corrupted wrapped DB key blob." }
        val iv = blob.copyOfRange(0, GCM_IV_BYTES)
        val ciphertext = blob.copyOfRange(GCM_IV_BYTES, blob.size)
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, masterKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(ciphertext)
    }

    private fun writeAtomically(target: File, bytes: ByteArray) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(target)) {
            target.writeBytes(bytes)
            tmp.delete()
        }
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "hailo_room_sqlcipher_master_v1"
        const val WRAPPED_KEY_FILENAME = "hailo_db_key.bin"
        const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        const val PASSPHRASE_BYTES = 32 // 256-bit key
        const val GCM_IV_BYTES = 12
        const val GCM_TAG_BITS = 128
    }
}
