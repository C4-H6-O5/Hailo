package com.hailo.app.exchange

import com.hailo.app.model.CardPayload
import kotlinx.coroutines.flow.StateFlow

sealed interface NfcState {
    data object Idle : NfcState
    data object Ready : NfcState
    data object Unavailable : NfcState
    data class Done(val card: CardPayload) : NfcState
    data class Failed(val reason: String) : NfcState
}

interface NfcExchanger {
    val state: StateFlow<NfcState>
    val isSupported: Boolean
    fun start(
        myId: Long,
        eventSecret: String,
        peerId: Long? = null,
        myCard: suspend () -> CardPayload,
        onCardReceived: suspend (CardPayload, Long) -> Unit,
    )
    fun stop()
}
