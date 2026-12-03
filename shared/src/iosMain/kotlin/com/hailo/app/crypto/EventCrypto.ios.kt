package com.hailo.app.crypto

actual object EventCrypto {
    actual fun eventHash(eventSecret: String): Int = eventSecret.trim().hashCode()

    actual fun decryptAtRest(stored: String): String = stored
}
