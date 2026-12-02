package com.hailo.app.exchange

import android.app.Activity
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.IsoDep
import com.hailo.app.model.CardPayload
import com.hailo.app.model.cardFromJson
import com.hailo.app.model.toJson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream

class AndroidNfcExchanger(private val activity: Activity) : NfcExchanger {

    private val adapter: NfcAdapter? = NfcAdapter.getDefaultAdapter(activity)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow<NfcState>(NfcState.Idle)
    override val state: StateFlow<NfcState> = _state

    override val isSupported: Boolean
        get() = adapter != null

    private var active = false
    private var resumed = false
    private var localCardBytes: ByteArray? = null
    private var onReceived: (suspend (CardPayload, Long) -> Unit)? = null

    private val readerCallback = NfcAdapter.ReaderCallback { tag ->
        handleTag(tag)
    }

    override fun start(
        myCard: suspend () -> CardPayload,
        onCardReceived: suspend (CardPayload, Long) -> Unit,
    ) {
        val nfc = adapter
        if (nfc == null) {
            _state.value = NfcState.Unavailable
            return
        }
        if (!nfc.isEnabled) {
            _state.value = NfcState.Failed("Turn on NFC in system settings")
            return
        }
        onReceived = onCardReceived
        active = true
        scope.launch {
            val bytes = myCard().toJson().encodeToByteArray()
            localCardBytes = bytes
            HailoHceService.activeLocalCardBytes = bytes
            HailoHceService.onPeerCard = { card ->
                completeExchange(card)
            }
            _state.value = NfcState.Ready
            if (resumed) enableReaderOnUiThread()
        }
    }

    override fun stop() {
        active = false
        localCardBytes = null
        onReceived = null
        HailoHceService.activeLocalCardBytes = null
        HailoHceService.onPeerCard = null
        disableReaderOnUiThread()
        _state.value = NfcState.Idle
    }

    fun onActivityResume() {
        resumed = true
        if (active) enableReaderOnUiThread()
    }

    fun onActivityPause() {
        resumed = false
        disableReaderOnUiThread()
    }

    private fun enableReaderOnUiThread() {
        val nfc = adapter ?: return
        activity.runOnUiThread {
            runCatching {
                nfc.enableReaderMode(
                    activity,
                    readerCallback,
                    NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK,
                    null,
                )
            }
        }
    }

    private fun disableReaderOnUiThread() {
        val nfc = adapter ?: return
        activity.runOnUiThread {
            runCatching { nfc.disableReaderMode(activity) }
        }
    }

    private fun handleTag(tag: Tag) {
        val myBytes = localCardBytes ?: return
        val isoDep = IsoDep.get(tag) ?: return
        runCatching {
            isoDep.connect()
            isoDep.timeout = 3_000

            // 1. SELECT Hailo HCE AID
            val aid = HailoHceService.AID_BYTES
            val select = byteArrayOf(0x00, 0xA4.toByte(), 0x04, 0x00, aid.size.toByte()) + aid + byteArrayOf(0x00)
            val selResp = isoDep.transceive(select)
            if (!selResp.endsWith(HailoHceService.SW_OK)) {
                _state.value = NfcState.Failed("Peer phone is not ready for Hailo NFC tap")
                return@runCatching
            }

            // 2. Push our card JSON in chunks
            var offset = 0
            while (offset < myBytes.size) {
                val end = minOf(offset + HailoHceService.CHUNK_SIZE, myBytes.size)
                val chunk = myBytes.copyOfRange(offset, end)
                val isLast: Byte = if (end >= myBytes.size) 1 else 0
                val cmd = byteArrayOf(
                    HailoHceService.CLA_HAILO,
                    HailoHceService.INS_PUT_CHUNK,
                    isLast,
                    0x00,
                    chunk.size.toByte(),
                ) + chunk
                val resp = isoDep.transceive(cmd)
                if (!resp.endsWith(HailoHceService.SW_OK)) {
                    _state.value = NfcState.Failed("NFC send interrupted")
                    return@runCatching
                }
                offset = end
            }

            // 3. Pull peer's card JSON in chunks
            val peerOut = ByteArrayOutputStream()
            var chunkIndex = 0
            while (chunkIndex < 64) {
                val cmd = byteArrayOf(
                    HailoHceService.CLA_HAILO,
                    HailoHceService.INS_GET_CHUNK,
                    chunkIndex.toByte(),
                    0x00,
                )
                val resp = isoDep.transceive(cmd)
                if (resp.size < 2) {
                    _state.value = NfcState.Failed("NFC read interrupted")
                    return@runCatching
                }
                val dataLen = resp.size - 2
                if (dataLen > 0) peerOut.write(resp, 0, dataLen)
                if (resp.endsWith(HailoHceService.SW_OK)) break
                if (!resp.endsWith(HailoHceService.SW_MORE)) {
                    _state.value = NfcState.Failed("NFC read error")
                    return@runCatching
                }
                chunkIndex++
            }

            val peerCard = cardFromJson(peerOut.toByteArray().decodeToString())
            completeExchange(peerCard)
        }.onFailure { err ->
            if (active && _state.value !is NfcState.Done) {
                _state.value = NfcState.Failed(err.message ?: "NFC tap interrupted — hold steady and retry")
            }
        }
        runCatching { isoDep.close() }
    }

    private fun completeExchange(card: CardPayload) {
        if (!active) return
        val callback = onReceived
        active = false
        HailoHceService.activeLocalCardBytes = null
        HailoHceService.onPeerCard = null
        disableReaderOnUiThread()
        scope.launch {
            runCatching { callback?.invoke(card, System.currentTimeMillis()) }
            _state.value = NfcState.Done(card)
        }
    }

    private fun ByteArray.endsWith(suffix: ByteArray): Boolean =
        size >= suffix.size &&
            this[size - 2] == suffix[0] &&
            this[size - 1] == suffix[1]
}
