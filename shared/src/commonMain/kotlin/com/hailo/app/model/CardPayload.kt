package com.hailo.app.model

import com.hailo.app.crypto.EventCrypto
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

const val CARD_BLACK: Long = 0xFF06040AL
const val CARD_WHITE: Long = 0xFFFFFFFFL
const val CARD_PURPLE: Long = 0xFFD500FFL

@Serializable
data class CardPayload(
    val userId: Long,
    val fullName: String,
    val courseOrRole: String,
    val skills: List<String>,
    val bio: String,
    val socialLink: String,
    val timestamp: Long,
    val sessionToken: String,
    val accentColor: Long = CARD_BLACK,
)

private val cardJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

fun CardPayload.toJson(): String = cardJson.encodeToString(CardPayload.serializer(), this)

fun cardFromJson(s: String): CardPayload =
    cardJson.decodeFromString(CardPayload.serializer(), EventCrypto.decryptAtRest(s))
