package com.hailo.app.exchange

import com.hailo.app.model.CardPayload
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class IosCardExchanger : CardExchanger {
    override val state: StateFlow<ExchangeState> = MutableStateFlow(ExchangeState.Idle)

    override fun start(
        myId: Long,
        myCard: suspend () -> CardPayload,
        isInterestedIn: suspend (peerId: Long) -> Boolean,
        onCardReceived: suspend (card: CardPayload, receivedAtMs: Long) -> Unit,
    ) {}

    override fun connectTo(peerId: Long) {}

    override fun stop() {}
}
