package com.hailo.app.exchange

import android.app.Activity
import android.content.ComponentName
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.cardemulation.CardEmulation
import android.nfc.tech.IsoDep
import android.util.Log
import com.hailo.app.model.CardPayload
import com.hailo.app.model.cardFromJson
import com.hailo.app.model.toJson
import com.hailo.app.security.HandshakeTokenManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import kotlin.random.Random

class AndroidNfcExchanger(private val activity: Activity) : NfcExchanger {

    private val adapter: NfcAdapter? = NfcAdapter.getDefaultAdapter(activity)
    private val hceComponent = ComponentName(activity, HailoHceService::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val tokenManager = HandshakeTokenManager()

    private val _state = MutableStateFlow<NfcState>(NfcState.Idle)
    override val state: StateFlow<NfcState> = _state

    override val isSupported: Boolean
        get() = adapter != null

    @Volatile private var active = false
    @Volatile private var resumed = false
    @Volatile private var inTagTransfer = false
    @Volatile private var localId: Long = 0L
    @Volatile private var targetPeerId: Long? = null
    @Volatile private var handshakeKey: HandshakeTokenManager.HandshakeKey? = null
    @Volatile private var localCardBytes: ByteArray? = null
    private var roleCycleJob: Job? = null
    private var onReceived: (suspend (CardPayload, Long) -> Unit)? = null

    private val readerCallback = NfcAdapter.ReaderCallback { tag ->
        handleTag(tag)
    }

    override fun start(
        myId: Long,
        eventSecret: String,
        peerId: Long?,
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
        roleCycleJob?.cancel()
        roleCycleJob = null
        tokenManager.clearSession()
        localId = myId
        targetPeerId = peerId
        handshakeKey = HandshakeTokenManager.deriveHandshakeKey(eventSecret)
        onReceived = onCardReceived
        active = true
        scope.launch {
            val bytes = myCard().copy(sessionToken = "NFC_TAP").toJson().encodeToByteArray()
            localCardBytes = bytes
            if (active) {
                _state.value = NfcState.Ready
                if (resumed) activateNfcRole(bytes)
            }
        }
    }

    override fun stop() {
        active = false
        inTagTransfer = false
        roleCycleJob?.cancel()
        roleCycleJob = null
        localCardBytes = null
        targetPeerId = null
        handshakeKey = null
        onReceived = null
        tokenManager.clearSession()
        HailoHceService.clearSession()
        disableAllNfcModesOnUiThread()
        _state.value = NfcState.Idle
    }

    fun onActivityResume() {
        resumed = true
        val bytes = localCardBytes
        if (active && bytes != null) {
            activateNfcRole(bytes)
        }
    }

    fun onActivityPause() {
        resumed = false
        roleCycleJob?.cancel()
        roleCycleJob = null
        // Clear active HCE credentials in background to prevent pocket-skimming.
        HailoHceService.clearSession()
        disableAllNfcModesOnUiThread()
    }

    /**
     * Android disables HCE whenever enableReaderMode() is active on the same phone.
     * Assign deterministic asymmetric roles when peerId is known (lower ID = Reader, higher ID = HCE),
     * or alternate Reader/HCE with random jitter when peerId is unknown so two phones always pair.
     */
    private fun activateNfcRole(bytes: ByteArray) {
        roleCycleJob?.cancel()
        roleCycleJob = null
        val peer = targetPeerId
        if (peer != null && peer != localId) {
            if (localId < peer) {
                Log.d(TAG, "NFC role: READER (local=$localId < peer=$peer)")
                enterReaderMode()
            } else {
                Log.d(TAG, "NFC role: HCE CARD (local=$localId > peer=$peer)")
                enterHceMode(bytes)
            }
            return
        }

        // Fallback when peerId is unknown: random-jitter Reader/HCE alternation.
        roleCycleJob = scope.launch {
            var readerTurn = Random.nextBoolean()
            while (isActive && active && resumed) {
                if (inTagTransfer || (System.currentTimeMillis() - HailoHceService.lastApduMs) < HCE_BUSY_WINDOW_MS) {
                    delay(400L)
                    continue
                }
                if (readerTurn) {
                    Log.d(TAG, "NFC cycle: READER")
                    enterReaderMode()
                    delay(Random.nextLong(700L, 1_150L))
                } else {
                    Log.d(TAG, "NFC cycle: HCE CARD")
                    enterHceMode(bytes)
                    delay(Random.nextLong(1_200L, 1_800L))
                }
                readerTurn = !readerTurn
            }
        }
    }

    private fun enterReaderMode() {
        val nfc = adapter ?: return
        HailoHceService.clearSession()
        activity.runOnUiThread {
            runCatching { CardEmulation.getInstance(nfc)?.unsetPreferredService(activity) }
            runCatching {
                nfc.enableReaderMode(
                    activity,
                    readerCallback,
                    NfcAdapter.FLAG_READER_NFC_A or
                        NfcAdapter.FLAG_READER_NFC_B or
                        NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK,
                    null,
                )
            }
        }
    }

    private fun enterHceMode(bytes: ByteArray) {
        val nfc = adapter ?: return
        bindHceSession(bytes)
        activity.runOnUiThread {
            runCatching { nfc.disableReaderMode(activity) }
            runCatching { CardEmulation.getInstance(nfc)?.setPreferredService(activity, hceComponent) }
        }
    }

    private fun disableAllNfcModesOnUiThread() {
        val nfc = adapter ?: return
        activity.runOnUiThread {
            runCatching { nfc.disableReaderMode(activity) }
            runCatching { CardEmulation.getInstance(nfc)?.unsetPreferredService(activity) }
        }
    }

    private fun bindHceSession(bytes: ByteArray) {
        val key = handshakeKey ?: return
        val myId = localId
        HailoHceService.activeLocalCardBytes = bytes
        HailoHceService.verifyPeerToken = { encodedToken ->
            when (
                val res = tokenManager.verifyAndConsume(
                    key = key,
                    encodedToken = encodedToken,
                    localUserId = myId,
                    expectedChannel = HandshakeTokenManager.Channel.NFC_TAP,
                    expectedPeerId = null,
                )
            ) {
                is HandshakeTokenManager.VerificationResult.Valid -> true
                is HandshakeTokenManager.VerificationResult.Invalid -> {
                    _state.value = NfcState.Failed(failureMessage(res.reason))
                    false
                }
            }
        }
        HailoHceService.issueLocalToken = {
            tokenManager.issueToken(
                key = key,
                channel = HandshakeTokenManager.Channel.NFC_TAP,
                issuerId = myId,
                targetPeerId = HandshakeTokenManager.OPEN_NFC_TARGET,
            )
        }
        HailoHceService.onPeerCard = { card ->
            completeExchange(card)
        }
    }

    private fun handleTag(tag: Tag) {
        val myBytes = localCardBytes ?: return
        val key = handshakeKey ?: return
        val myId = localId
        val isoDep = IsoDep.get(tag) ?: return
        inTagTransfer = true
        try {
            runCatching {
                isoDep.connect()
                isoDep.timeout = 4_000

                // 1. SELECT Hailo HCE AID
                val aid = HailoHceService.AID_BYTES
                val select = byteArrayOf(0x00, 0xA4.toByte(), 0x04, 0x00, aid.size.toByte()) + aid + byteArrayOf(0x00)
                val selResp = isoDep.transceive(select)
                if (!selResp.endsWith(HailoHceService.SW_OK)) {
                    _state.value = NfcState.Failed("Peer phone is not ready for Hailo NFC tap")
                    return@runCatching
                }

                // 2. Send reader's expiring NFC_TAP token; HCE verifies before unlocking PII
                val myToken = tokenManager.issueToken(
                    key = key,
                    channel = HandshakeTokenManager.Channel.NFC_TAP,
                    issuerId = myId,
                    targetPeerId = HandshakeTokenManager.OPEN_NFC_TARGET,
                ).encodeToByteArray()
                val putTokenCmd = byteArrayOf(
                    HailoHceService.CLA_HAILO,
                    HailoHceService.INS_PUT_TOKEN,
                    0x00,
                    0x00,
                    myToken.size.toByte(),
                ) + myToken
                val putTokenResp = isoDep.transceive(putTokenCmd)
                if (putTokenResp.endsWith(HailoHceService.SW_SECURITY_ERROR)) {
                    _state.value = NfcState.Failed("Event verification failed — make sure both phones joined the same event and check device time.")
                    return@runCatching
                }
                if (!putTokenResp.endsWith(HailoHceService.SW_OK)) {
                    _state.value = NfcState.Failed("NFC verification interrupted — hold steady and retry.")
                    return@runCatching
                }

                // 3. Pull HCE's NFC_TAP token (Case 2 APDU with Le=0x00) and verify BEFORE card PII
                val getTokenCmd = byteArrayOf(
                    HailoHceService.CLA_HAILO,
                    HailoHceService.INS_GET_TOKEN,
                    0x00,
                    0x00,
                    0x00,
                )
                val getTokenResp = isoDep.transceive(getTokenCmd)
                if (getTokenResp.size < 3 || !getTokenResp.endsWith(HailoHceService.SW_OK)) {
                    _state.value = NfcState.Failed("Could not verify peer token — hold steady and retry.")
                    return@runCatching
                }
                val peerTokenStr = getTokenResp.copyOfRange(0, getTokenResp.size - 2).decodeToString()
                when (
                    val verify = tokenManager.verifyAndConsume(
                        key = key,
                        encodedToken = peerTokenStr,
                        localUserId = myId,
                        expectedChannel = HandshakeTokenManager.Channel.NFC_TAP,
                        expectedPeerId = null,
                    )
                ) {
                    is HandshakeTokenManager.VerificationResult.Invalid -> {
                        _state.value = NfcState.Failed(failureMessage(verify.reason))
                        return@runCatching
                    }
                    is HandshakeTokenManager.VerificationResult.Valid -> Unit
                }

                // 4. Both tokens verified — pull peer's card first (Case 2 APDU with Le=0x00)
                val peerOut = ByteArrayOutputStream()
                var chunkIndex = 0
                while (chunkIndex < 64) {
                    val cmd = byteArrayOf(
                        HailoHceService.CLA_HAILO,
                        HailoHceService.INS_GET_CHUNK,
                        chunkIndex.toByte(),
                        0x00,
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

                // 5. Push reader's card chunks to HCE (triggers HCE completion on last chunk)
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

                val peerCard = cardFromJson(peerOut.toByteArray().decodeToString())
                completeExchange(peerCard)
            }.onFailure { err ->
                Log.w(TAG, "NFC tag exchange failed: ${err.message}", err)
                if (active && _state.value !is NfcState.Done) {
                    _state.value = NfcState.Failed(err.message ?: "NFC tap interrupted — hold steady and retry")
                }
            }
        } finally {
            inTagTransfer = false
            runCatching { isoDep.close() }
        }
    }

    private fun completeExchange(card: CardPayload) {
        if (!active) return
        val callback = onReceived
        active = false
        roleCycleJob?.cancel()
        roleCycleJob = null
        HailoHceService.clearSession()
        disableAllNfcModesOnUiThread()
        scope.launch {
            runCatching { callback?.invoke(card, System.currentTimeMillis()) }
            _state.value = NfcState.Done(card)
        }
    }

    private fun failureMessage(reason: HandshakeTokenManager.FailureReason): String = when (reason) {
        HandshakeTokenManager.FailureReason.EXPIRED ->
            "NFC tap expired (30s limit) — tap phones again to retry."
        HandshakeTokenManager.FailureReason.CLOCK_SKEW ->
            "Device clocks appear out of sync — check automatic date & time and retry."
        HandshakeTokenManager.FailureReason.REPLAY_DETECTED ->
            "Duplicate NFC handshake blocked — try tapping again."
        HandshakeTokenManager.FailureReason.WRONG_EVENT,
        HandshakeTokenManager.FailureReason.BAD_SIGNATURE ->
            "Could not verify event — make sure both phones joined the same event code."
        HandshakeTokenManager.FailureReason.WRONG_PEER,
        HandshakeTokenManager.FailureReason.SELF_REFLECTION,
        HandshakeTokenManager.FailureReason.WRONG_CHANNEL,
        HandshakeTokenManager.FailureReason.MALFORMED ->
            "NFC verification failed — hold phones steady and try again."
    }

    private fun ByteArray.endsWith(suffix: ByteArray): Boolean =
        size >= suffix.size &&
            this[size - 2] == suffix[0] &&
            this[size - 1] == suffix[1]

    private companion object {
        const val TAG = "HailoNFC"
        const val HCE_BUSY_WINDOW_MS = 2_000L
    }
}
