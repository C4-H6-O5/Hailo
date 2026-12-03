package com.hailo.app.exchange

import com.hailo.app.model.CARD_BLACK
import com.hailo.app.model.CardPayload
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class PeerPreview(
    val userId: Long,
    val fullName: String,
    val courseOrRole: String,
    val skills: List<String>,
    val accentColor: Long = CARD_BLACK,
)

private val previewJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

fun PeerPreview.toJson(): String = previewJson.encodeToString(PeerPreview.serializer(), this)

fun peerPreviewFromJson(s: String): PeerPreview =
    previewJson.decodeFromString(PeerPreview.serializer(), s)

sealed interface ExchangeState {
    data object Idle : ExchangeState
    data class Waiting(val peerId: Long) : ExchangeState      // I'm interested, peer hasn't accepted yet
    data class Connecting(val peerId: Long) : ExchangeState
    data class Confirming(
        val preview: PeerPreview,
        val localAccepted: Boolean = false,
    ) : ExchangeState
    data class Done(val card: CardPayload, val channel: String = "MUTUAL_SWIPE") : ExchangeState
    data class Failed(val reason: String) : ExchangeState
}

interface CardExchanger {
    val state: StateFlow<ExchangeState>
    val debugInfo: StateFlow<String>
    fun start(
        myId: Long,
        eventSecret: String,
        myCard: suspend () -> CardPayload,
        isInterestedIn: suspend (peerId: Long) -> Boolean,
        onCardReceived: suspend (card: CardPayload, receivedAtMs: Long) -> Unit,
    )
    fun connectTo(peerId: Long)   // called when the user taps Interested
    fun respondToMatch(accept: Boolean) {}
    fun cancelActive()            // called when leaving Handshake without stopping BLE session
    fun stop()
}
