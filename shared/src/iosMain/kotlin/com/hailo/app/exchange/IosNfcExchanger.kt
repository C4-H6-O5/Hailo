package com.hailo.app.exchange

import com.hailo.app.model.CardPayload
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class IosNfcExchanger : NfcExchanger {
    private val _state = MutableStateFlow<NfcState>(NfcState.Idle)
    override val state: StateFlow<NfcState> = _state
    override val isSupported: Boolean = false

    override fun start(
        myId: Long,
        eventSecret: String,
        peerId: Long?,
        myCard: suspend () -> CardPayload,
        onCardReceived: suspend (CardPayload, Long) -> Unit,
    ) {
        _state.value = NfcState.Unavailable
    }

    override fun stop() {
        _state.value = NfcState.Idle
    }
}
