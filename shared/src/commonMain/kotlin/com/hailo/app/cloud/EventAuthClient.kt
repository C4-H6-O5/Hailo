package com.hailo.app.cloud

import com.hailo.app.crypto.EventCrypto

data class VerifiedEvent(
    val code: String,
    val eventHash: Int,
    val name: String,
    val key16: ByteArray,
    val verifiedOnline: Boolean,
)

interface EventAuthClient {
    suspend fun resolveEvent(rawCode: String): VerifiedEvent
}

fun offlineVerifiedEvent(rawCode: String): VerifiedEvent {
    val code = rawCode.trim().uppercase().ifBlank { "CICS-2026" }
    val name = if (code == "CICS-2026") "CICS Tech Summit" else code
    return VerifiedEvent(
        code = code,
        eventHash = code.hashCode(),
        name = name,
        key16 = EventCrypto.deriveEventKey(code),
        verifiedOnline = false,
    )
}
