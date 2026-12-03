package com.hailo.app.exchange

import com.hailo.app.model.CardPayload
import kotlinx.coroutines.flow.StateFlow

sealed interface ExchangeState {
    data object Idle : ExchangeState
    data class Waiting(val peerId: Long) : ExchangeState      // I'm interested, peer hasn't accepted yet
    data class Connecting(val peerId: Long) : ExchangeState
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
    fun cancelActive()            // called when leaving Handshake without stopping BLE session
    fun stop()
}
