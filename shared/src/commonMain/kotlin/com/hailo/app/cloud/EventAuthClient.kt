package com.hailo.app.cloud

import com.hailo.app.crypto.EventCrypto

data class VerifiedEvent(
    val code: String,
    val eventHash: Int,
    val name: String,
    val eventSecret: String,
    val verifiedOnline: Boolean,
)

interface EventAuthClient {
    suspend fun resolveEvent(rawCode: String): VerifiedEvent
    suspend fun createEvent(rawCode: String, rawName: String): VerifiedEvent {
        val base = offlineVerifiedEvent(rawCode)
        return base.copy(name = rawName.trim().ifBlank { base.name })
    }
}

fun offlineVerifiedEvent(rawCode: String): VerifiedEvent {
    val code = rawCode.trim().uppercase().ifBlank { "CICS-2026" }
    val name = if (code == "CICS-2026") "CICS Tech Summit" else code
    return VerifiedEvent(
        code = code,
        eventHash = EventCrypto.eventHash(code),
        name = name,
        eventSecret = code,
        verifiedOnline = false,
    )
}
