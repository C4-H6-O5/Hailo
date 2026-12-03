package com.hailo.app.crypto

expect object EventCrypto {
    fun eventHash(eventSecret: String): Int
    fun decryptAtRest(stored: String): String
}
