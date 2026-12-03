package com.hailo.app.exchange

import com.hailo.app.model.CardPayload
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class IosCardExchanger : CardExchanger {
    override val state: StateFlow<ExchangeState> = MutableStateFlow(ExchangeState.Idle)
    override val debugInfo: StateFlow<String> = MutableStateFlow("n/a")

    override fun start(
        myId: Long,
        eventSecret: String,
        myCard: suspend () -> CardPayload,
        isInterestedIn: suspend (peerId: Long) -> Boolean,
        onCardReceived: suspend (card: CardPayload, receivedAtMs: Long) -> Unit,
    ) {}

    override fun connectTo(peerId: Long) {}

    override fun respondToMatch(accept: Boolean) {}

    override fun cancelActive() {}

    override fun stop() {}
}
