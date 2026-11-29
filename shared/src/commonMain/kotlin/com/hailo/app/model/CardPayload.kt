package com.hailo.app.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class CardPayload(
    val userId: Long,
    val fullName: String,
    val courseOrRole: String,
    val skills: List<String>,
    val bio: String,
    val socialLink: String,
    val timestamp: Long,
    val sessionToken: String
)

private val cardJson = Json { ignoreUnknownKeys = true }

fun CardPayload.toJson(): String = cardJson.encodeToString(CardPayload.serializer(), this)

fun cardFromJson(s: String): CardPayload = cardJson.decodeFromString(CardPayload.serializer(), s)
