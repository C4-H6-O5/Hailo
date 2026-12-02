package com.hailo.app.crypto

expect object EventCrypto {
    fun deriveEventKey(code: String): ByteArray
    fun encryptBleBlock(block16: ByteArray, key16: ByteArray): ByteArray
    fun decryptBleBlock(block16: ByteArray, key16: ByteArray): ByteArray?
    fun encryptAtRest(plaintext: String): String
    fun decryptAtRest(stored: String): String
}
