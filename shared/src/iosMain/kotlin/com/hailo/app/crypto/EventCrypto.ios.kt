package com.hailo.app.crypto

actual object EventCrypto {
    actual fun deriveEventKey(code: String): ByteArray {
        val src = "hailo-event-v1:${code.trim().uppercase()}".encodeToByteArray()
        val out = ByteArray(16)
        for (i in src.indices) out[i % 16] = (out[i % 16].toInt() xor src[i].toInt()).toByte()
        return out
    }

    actual fun encryptBleBlock(block16: ByteArray, key16: ByteArray): ByteArray = block16.copyOf()

    actual fun decryptBleBlock(block16: ByteArray, key16: ByteArray): ByteArray? = block16.copyOf()

    actual fun encryptAtRest(plaintext: String): String = plaintext

    actual fun decryptAtRest(stored: String): String = stored
}
