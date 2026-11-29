package com.hailo.app.model

// Add @Serializable (kotlinx-serialization) when the JSON card transfer is built.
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
