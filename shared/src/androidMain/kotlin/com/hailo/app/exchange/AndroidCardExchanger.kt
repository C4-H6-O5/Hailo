package com.hailo.app.exchange

import android.bluetooth.BluetoothManager
import android.content.Context
import android.util.Log
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.ConnectionsStatusCodes
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy
import com.hailo.app.model.CardPayload
import com.hailo.app.model.cardFromJson
import com.hailo.app.model.toJson
import com.hailo.app.security.HandshakeTokenManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class AndroidCardExchanger(private val context: Context) : CardExchanger {

    private val connectionsClient by lazy { Nearby.getConnectionsClient(context.applicationContext) }
    private val tokenManager = HandshakeTokenManager()

    private val _state = MutableStateFlow<ExchangeState>(ExchangeState.Idle)
    override val state: StateFlow<ExchangeState> = _state

    private val _debugInfo = MutableStateFlow("idle")
    override val debugInfo: StateFlow<String> = _debugInfo

    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var localId: Long = 0L
    @Volatile private var handshakeKey: HandshakeTokenManager.HandshakeKey? = null
    private var cardProvider: (suspend () -> CardPayload)? = null
    private var interestChecker: (suspend (Long) -> Boolean)? = null
    private var cardReceiver: (suspend (CardPayload, Long) -> Unit)? = null

    @Volatile private var targetPeerId: Long? = null
    @Volatile private var connectedPeerId: Long? = null
    @Volatile private var activeEndpointId: String? = null
    @Volatile private var exchangeCompleted = false
    @Volatile private var peerTokenVerified = false
    @Volatile private var verifiedIssuedAtMs: Long = 0L
    @Volatile private var pendingPreview: PeerPreview? = null
    @Volatile private var localAccepted = false
    @Volatile private var peerAccepted = false
    @Volatile private var cardSendStarted = false
    @Volatile private var sentCard = false
    @Volatile private var receivedCard = false
    @Volatile private var requestingConnection = false

    private var initiatedAtMs: Long = 0L
    private var waitJob: Job? = null
    private var timeoutJob: Job? = null
    private var retryJob: Job? = null
    private var connectAttempts = 0

    private val payloadCallback = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            Log.d(TAG, "onPayloadReceived: $endpointId type=${payload.type}")
            if (payload.type != Payload.Type.BYTES) return
            val bytes = payload.asBytes() ?: return
            val text = bytes.decodeToString()

            when {
                text.startsWith(TOKEN_PREFIX) -> handlePeerToken(endpointId, text.removePrefix(TOKEN_PREFIX))
                text.startsWith(PREVIEW_PREFIX) -> handlePeerPreview(endpointId, text.removePrefix(PREVIEW_PREFIX))
                text.startsWith(DECISION_PREFIX) -> handlePeerDecision(endpointId, text.removePrefix(DECISION_PREFIX))
                text.startsWith(CARD_PREFIX) -> handlePeerCard(endpointId, text.removePrefix(CARD_PREFIX))
                else -> {
                    Log.w(TAG, "Rejected unrecognized handshake frame from $endpointId")
                    failExchange("Handshake verification failed — please try again.", endpointId)
                }
            }
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) {
            Log.d(TAG, "onPayloadTransferUpdate: $endpointId status=${update.status}")
        }
    }

    private fun handlePeerToken(endpointId: String, encodedToken: String) {
        val key = handshakeKey ?: run {
            failExchange("Handshake session not active.", endpointId)
            return
        }
        val expectedPeer = connectedPeerId ?: targetPeerId
        when (
            val result = tokenManager.verifyAndConsume(
                key = key,
                encodedToken = encodedToken,
                localUserId = localId,
                expectedChannel = HandshakeTokenManager.Channel.MUTUAL_SWIPE,
                expectedPeerId = expectedPeer,
            )
        ) {
            is HandshakeTokenManager.VerificationResult.Invalid -> {
                Log.w(TAG, "Mutual swipe token rejected from $endpointId: ${result.reason}")
                failExchange(failureMessage(result.reason), endpointId)
            }
            is HandshakeTokenManager.VerificationResult.Valid -> {
                peerTokenVerified = true
                verifiedIssuedAtMs = result.handshake.issuedAtMs
                _debugInfo.value = "token verified, sending preview"
                // Step 2: send Name + Role + Skills preview only (no bio or socialLink yet).
                scope.launch {
                    val card = cardProvider?.invoke() ?: return@launch
                    val preview = PeerPreview(
                        userId = card.userId,
                        fullName = card.fullName,
                        courseOrRole = card.courseOrRole,
                        skills = card.skills,
                        accentColor = card.accentColor,
                    )
                    val frame = (PREVIEW_PREFIX + preview.toJson()).encodeToByteArray()
                    connectionsClient.sendPayload(endpointId, Payload.fromBytes(frame))
                        .addOnSuccessListener {
                            Log.d(TAG, "Preview sent to $endpointId")
                        }
                        .addOnFailureListener { e ->
                            Log.e(TAG, "sendPayload(preview) failed for $endpointId: ${statusCode(e)}", e)
                            if (!exchangeCompleted) {
                                failExchange("Preview send failed (${statusCode(e)})", endpointId)
                            }
                        }
                }
            }
        }
    }

    private fun handlePeerPreview(endpointId: String, previewJson: String) {
        if (!peerTokenVerified) {
            Log.w(TAG, "Blocked unverified preview from $endpointId")
            failExchange("Handshake verification required before previewing.", endpointId)
            return
        }
        val preview = runCatching { peerPreviewFromJson(previewJson) }.getOrElse { e ->
            Log.e(TAG, "Failed to decode PeerPreview from $endpointId", e)
            failExchange("Could not read peer preview — please try again.", endpointId)
            return
        }
        val expectedPeer = connectedPeerId ?: targetPeerId
        if (expectedPeer != null && preview.userId != expectedPeer) {
            Log.w(TAG, "Peer preview userId mismatch from $endpointId")
            failExchange("Peer identity could not be verified — please try again.", endpointId)
            return
        }
        pendingPreview = preview
        _debugInfo.value = "preview from ${preview.fullName}, awaiting confirmation"
        startTransferTimeout(endpointId, CONFIRM_TIMEOUT_MS, "Confirmation timed out (30s) — no card was shared.")
        _state.value = ExchangeState.Confirming(preview, localAccepted = localAccepted)
    }

    private fun handlePeerDecision(endpointId: String, decision: String) {
        if (!peerTokenVerified) {
            failExchange("Handshake verification failed.", endpointId)
            return
        }
        when (decision) {
            DECISION_ACCEPT -> {
                peerAccepted = true
                _debugInfo.value = if (localAccepted) "both accepted, sending card" else "peer accepted, waiting for you"
                maybeSendFullCard(endpointId)
            }
            DECISION_DECLINE -> {
                val peerLabel = pendingPreview?.fullName?.takeIf { it.isNotBlank() } ?: "Peer"
                failExchange("$peerLabel declined the connection.", endpointId)
            }
            else -> failExchange("Unexpected handshake response.", endpointId)
        }
    }

    private fun maybeSendFullCard(endpointId: String) {
        if (!peerTokenVerified || !localAccepted || !peerAccepted || exchangeCompleted) return
        synchronized(this) {
            if (cardSendStarted) return
            cardSendStarted = true
        }
        _debugInfo.value = "mutual accept verified, sending full card"
        startTransferTimeout(endpointId, TRANSFER_TIMEOUT_MS, "Connection timed out — please try again.")
        scope.launch {
            val card = cardProvider?.invoke() ?: return@launch
            val stamped = card.copy(
                timestamp = verifiedIssuedAtMs,
                sessionToken = CHANNEL_MUTUAL_SWIPE,
            )
            val frame = (CARD_PREFIX + stamped.toJson()).encodeToByteArray()
            connectionsClient.sendPayload(endpointId, Payload.fromBytes(frame))
                .addOnSuccessListener {
                    Log.d(TAG, "Verified full card sent to $endpointId")
                    sentCard = true
                    maybeFinishConnection(endpointId)
                }
                .addOnFailureListener { e ->
                    Log.e(TAG, "sendPayload(card) failed for $endpointId: ${statusCode(e)}", e)
                    if (!exchangeCompleted) {
                        failExchange("Card send failed (${statusCode(e)})", endpointId)
                    }
                }
        }
    }

    private fun handlePeerCard(endpointId: String, cardJson: String) {
        if (!peerTokenVerified || !localAccepted || !peerAccepted) {
            Log.w(TAG, "Blocked premature peer card from $endpointId (token=$peerTokenVerified local=$localAccepted peer=$peerAccepted)")
            failExchange("Mutual acceptance is required before exchanging full cards.", endpointId)
            return
        }
        val card = runCatching { cardFromJson(cardJson) }.getOrElse { e ->
            Log.e(TAG, "Failed to decode CardPayload from $endpointId", e)
            failExchange("Could not read peer card — please try again.", endpointId)
            return
        }
        val expectedPeer = connectedPeerId ?: targetPeerId
        if (expectedPeer != null && card.userId != expectedPeer) {
            Log.w(TAG, "Peer card userId mismatch from $endpointId")
            failExchange("Peer identity could not be verified — please try again.", endpointId)
            return
        }
        val now = System.currentTimeMillis()
        Log.d(TAG, "Verified mutual exchange took ${now - initiatedAtMs} ms")
        waitJob?.cancel()
        timeoutJob?.cancel()
        retryJob?.cancel()
        receivedCard = true
        exchangeCompleted = true
        _debugInfo.value = "verified card from #${card.userId.toString().takeLast(4)}"
        scope.launch {
            runCatching { cardReceiver?.invoke(card, now) }
                .onFailure { Log.e(TAG, "onCardReceived failed", it) }
            _state.value = ExchangeState.Done(card, CHANNEL_MUTUAL_SWIPE)
            maybeFinishConnection(endpointId)
        }
    }

    override fun respondToMatch(accept: Boolean) {
        val ep = activeEndpointId ?: return
        val preview = pendingPreview ?: return
        if (exchangeCompleted) return

        if (accept) {
            if (localAccepted) return
            localAccepted = true
            _state.value = ExchangeState.Confirming(preview, localAccepted = true)
            _debugInfo.value = if (peerAccepted) "both accepted, sending card" else "accepted, waiting for peer"
            val frame = (DECISION_PREFIX + DECISION_ACCEPT).encodeToByteArray()
            connectionsClient.sendPayload(ep, Payload.fromBytes(frame))
                .addOnSuccessListener { maybeSendFullCard(ep) }
                .addOnFailureListener { e ->
                    Log.e(TAG, "sendPayload(accept) failed for $ep: ${statusCode(e)}", e)
                    if (!exchangeCompleted) failExchange("Could not send acceptance — please retry.", ep)
                }
        } else {
            val frame = (DECISION_PREFIX + DECISION_DECLINE).encodeToByteArray()
            connectionsClient.sendPayload(ep, Payload.fromBytes(frame))
            scope.launch {
                // Brief flush window so peer receives explicit decline before socket closes.
                delay(120L)
                if (!exchangeCompleted) {
                    failExchange("Connection declined.", ep)
                }
            }
        }
    }

    private val connectionLifecycleCallback = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
            Log.d(TAG, "onConnectionInitiated: $endpointId name=${info.endpointName}")
            val peerId = info.endpointName.toLongOrNull()
            if (peerId == null) {
                Log.e(TAG, "Invalid endpointName=${info.endpointName}, rejecting $endpointId")
                connectionsClient.rejectConnection(endpointId)
                return
            }
            scope.launch {
                val interested = (peerId == targetPeerId) || (interestChecker?.invoke(peerId) == true)
                if (interested && !exchangeCompleted) {
                    activeEndpointId = endpointId
                    connectedPeerId = peerId
                    waitJob?.cancel()
                    retryJob?.cancel()
                    initiatedAtMs = System.currentTimeMillis()
                    _state.value = ExchangeState.Connecting(peerId)
                    _debugInfo.value = "connecting to #${peerId.toString().takeLast(4)}"
                    startTransferTimeout(endpointId, TRANSFER_TIMEOUT_MS, "Connection timed out — please try again.")
                    connectionsClient.acceptConnection(endpointId, payloadCallback)
                        .addOnFailureListener { e ->
                            Log.e(TAG, "acceptConnection failed for $endpointId: ${statusCode(e)}", e)
                            failExchange("Accept failed (${statusCode(e)})", endpointId)
                        }
                } else {
                    Log.d(TAG, "Rejecting $peerId ($endpointId): interested=$interested")
                    connectionsClient.rejectConnection(endpointId)
                }
            }
        }

        override fun onConnectionResult(endpointId: String, result: ConnectionResolution) {
            val code = result.status.statusCode
            Log.d(TAG, "onConnectionResult: $endpointId code=$code")
            when {
                result.status.isSuccess -> {
                    connectionsClient.stopAdvertising()
                    connectionsClient.stopDiscovery()
                    val key = handshakeKey
                    val peerId = connectedPeerId ?: targetPeerId
                    if (key == null || peerId == null || peerId == localId) {
                        failExchange("Handshake session not ready — please retry.", endpointId)
                        return
                    }
                    // Step 1: send expiring HMAC token only; never transmit preview or full PII before peer verifies.
                    val token = tokenManager.issueToken(
                        key = key,
                        channel = HandshakeTokenManager.Channel.MUTUAL_SWIPE,
                        issuerId = localId,
                        targetPeerId = peerId,
                    )
                    _debugInfo.value = "connected, verifying token"
                    val frame = (TOKEN_PREFIX + token).encodeToByteArray()
                    connectionsClient.sendPayload(endpointId, Payload.fromBytes(frame))
                        .addOnSuccessListener {
                            Log.d(TAG, "Handshake token sent to $endpointId")
                        }
                        .addOnFailureListener { e ->
                            Log.e(TAG, "sendPayload(token) failed for $endpointId: ${statusCode(e)}", e)
                            if (!exchangeCompleted) {
                                failExchange("Token send failed (${statusCode(e)})", endpointId)
                            }
                        }
                }
                code == ConnectionsStatusCodes.STATUS_CONNECTION_REJECTED -> {
                    requestingConnection = false
                    timeoutJob?.cancel()
                    val peer = targetPeerId
                    if (peer != null && !exchangeCompleted) {
                        scheduleReconnect(peer, endpointId, "peer not ready yet")
                    }
                }
                code == ConnectionsStatusCodes.STATUS_ALREADY_CONNECTED_TO_ENDPOINT -> {
                    Log.d(TAG, "Already connected to $endpointId")
                }
                else -> {
                    requestingConnection = false
                    timeoutJob?.cancel()
                    Log.e(TAG, "Connection error for $endpointId: $code")
                    if (!exchangeCompleted) {
                        val peer = targetPeerId
                        if (peer != null && connectAttempts < MAX_CONNECT_RETRIES) {
                            scheduleReconnect(peer, endpointId, "error $code")
                        } else {
                            failExchange("Connection failed ($code)", endpointId)
                        }
                    }
                }
            }
        }

        override fun onDisconnected(endpointId: String) {
            Log.d(TAG, "onDisconnected: $endpointId")
            timeoutJob?.cancel()
            requestingConnection = false
            if (!exchangeCompleted && _state.value is ExchangeState.Confirming) {
                failExchange("Peer disconnected before confirming.")
            }
        }
    }

    private val endpointDiscoveryCallback = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
            Log.d(TAG, "onEndpointFound: $endpointId name=${info.endpointName}")
            val peerId = info.endpointName.toLongOrNull() ?: return
            if (peerId != targetPeerId || exchangeCompleted) return
            activeEndpointId = endpointId
            _debugInfo.value = "found #${peerId.toString().takeLast(4)}, requesting"
            requestConnectionIfNeeded(peerId, endpointId)
        }

        override fun onEndpointLost(endpointId: String) {
            Log.d(TAG, "onEndpointLost: $endpointId")
            if (activeEndpointId == endpointId) activeEndpointId = null
        }
    }

    // Stores session callbacks and event handshake key; Nearby radios start on demand in connectTo()
    // so passive BLE browsing never collides with Nearby Connections.
    override fun start(
        myId: Long,
        eventSecret: String,
        myCard: suspend () -> CardPayload,
        isInterestedIn: suspend (peerId: Long) -> Boolean,
        onCardReceived: suspend (card: CardPayload, receivedAtMs: Long) -> Unit,
    ) {
        stopNearbyRadios()
        resetExchangeState()
        tokenManager.clearSession()
        localId = myId
        handshakeKey = HandshakeTokenManager.deriveHandshakeKey(eventSecret)
        cardProvider = myCard
        interestChecker = isInterestedIn
        cardReceiver = onCardReceived
        _state.value = ExchangeState.Idle
        _debugInfo.value = "ready (on-demand)"
    }

    override fun connectTo(peerId: Long) {
        val btOn = context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true
        if (!btOn) {
            Log.e(TAG, "Turn on Bluetooth (bt=$btOn)")
            _debugInfo.value = "bluetooth off"
            _state.value = ExchangeState.Failed("Turn on Bluetooth")
            return
        }

        stopNearbyRadios()
        resetExchangeState()
        targetPeerId = peerId
        _state.value = ExchangeState.Waiting(peerId)

        val isInitiator = localId < peerId
        val role = if (isInitiator) "initiator (discover)" else "responder (advertise)"
        _debugInfo.value = "$role -> #${peerId.toString().takeLast(4)}"
        Log.d(TAG, "Starting Nearby handshake as $role (local=$localId peer=$peerId)")

        startWaitWatchdog(peerId)
        scope.launch {
            // Give Android Bluetooth stack time to release BLE slots before opening Nearby.
            delay(RADIO_SETTLE_MS)
            if (targetPeerId != peerId || exchangeCompleted) return@launch
            if (isInitiator) {
                startDiscoveryWithRetry(peerId, attempt = 1)
            } else {
                startAdvertisingWithRetry(peerId, attempt = 1)
            }
        }
    }

    override fun cancelActive() {
        val ep = activeEndpointId
        if (ep != null && !exchangeCompleted && _state.value is ExchangeState.Confirming) {
            runCatching {
                connectionsClient.sendPayload(ep, Payload.fromBytes((DECISION_PREFIX + DECISION_DECLINE).encodeToByteArray()))
            }
        }
        stopNearbyRadios()
        resetExchangeState()
        _state.value = ExchangeState.Idle
        _debugInfo.value = "idle"
    }

    override fun stop() {
        stopNearbyRadios()
        resetExchangeState()
        tokenManager.clearSession()
        handshakeKey = null
        cardProvider = null
        interestChecker = null
        cardReceiver = null
        _state.value = ExchangeState.Idle
        _debugInfo.value = "stopped"
    }

    private fun startDiscoveryWithRetry(peerId: Long, attempt: Int) {
        if (targetPeerId != peerId || exchangeCompleted) return
        val strategy = if (attempt == MAX_RADIO_RETRIES) Strategy.P2P_CLUSTER else Strategy.P2P_POINT_TO_POINT
        val stratTag = if (strategy == Strategy.P2P_CLUSTER) "cluster" else "p2p"
        val options = DiscoveryOptions.Builder().setStrategy(strategy).build()
        connectionsClient.startDiscovery(SERVICE_ID, endpointDiscoveryCallback, options)
            .addOnSuccessListener {
                Log.d(TAG, "Nearby discovery started ($stratTag attempt $attempt)")
                _debugInfo.value = "initiator: discovering ($stratTag #$attempt)"
            }
            .addOnFailureListener { e ->
                val code = statusCode(e)
                Log.e(TAG, "Nearby discovery FAILED ($stratTag attempt $attempt): $code", e)
                if (code == ConnectionsStatusCodes.STATUS_ALREADY_DISCOVERING) {
                    _debugInfo.value = "initiator: discovering"
                    return@addOnFailureListener
                }
                if (attempt < MAX_RADIO_RETRIES && targetPeerId == peerId && !exchangeCompleted) {
                    _debugInfo.value = "discovery err $code, retrying ($attempt/$MAX_RADIO_RETRIES)"
                    scope.launch {
                        connectionsClient.stopDiscovery()
                        delay(RADIO_RETRY_DELAY_MS)
                        startDiscoveryWithRetry(peerId, attempt + 1)
                    }
                } else {
                    failExchange("Nearby discovery failed ($code)")
                }
            }
    }

    private fun startAdvertisingWithRetry(peerId: Long, attempt: Int) {
        if (targetPeerId != peerId || exchangeCompleted) return
        val strategy = if (attempt == MAX_RADIO_RETRIES) Strategy.P2P_CLUSTER else Strategy.P2P_POINT_TO_POINT
        val stratTag = if (strategy == Strategy.P2P_CLUSTER) "cluster" else "p2p"
        val options = AdvertisingOptions.Builder().setStrategy(strategy).build()
        connectionsClient.startAdvertising(localId.toString(), SERVICE_ID, connectionLifecycleCallback, options)
            .addOnSuccessListener {
                Log.d(TAG, "Nearby advertising started ($stratTag attempt $attempt)")
                _debugInfo.value = "responder: advertising ($stratTag #$attempt)"
            }
            .addOnFailureListener { e ->
                val code = statusCode(e)
                Log.e(TAG, "Nearby advertising FAILED ($stratTag attempt $attempt): $code", e)
                if (code == ConnectionsStatusCodes.STATUS_ALREADY_ADVERTISING) {
                    _debugInfo.value = "responder: advertising"
                    return@addOnFailureListener
                }
                if (attempt < MAX_RADIO_RETRIES && targetPeerId == peerId && !exchangeCompleted) {
                    _debugInfo.value = "advertising err $code, retrying ($attempt/$MAX_RADIO_RETRIES)"
                    scope.launch {
                        connectionsClient.stopAdvertising()
                        delay(RADIO_RETRY_DELAY_MS)
                        startAdvertisingWithRetry(peerId, attempt + 1)
                    }
                } else {
                    failExchange("Nearby advertising failed ($code)")
                }
            }
    }

    private fun requestConnectionIfNeeded(peerId: Long, endpointId: String) {
        if (exchangeCompleted || requestingConnection) return
        requestingConnection = true
        connectAttempts++
        connectionsClient.requestConnection(localId.toString(), endpointId, connectionLifecycleCallback)
            .addOnSuccessListener {
                Log.d(TAG, "requestConnection sent to $peerId ($endpointId)")
                _debugInfo.value = "requested #${peerId.toString().takeLast(4)}"
            }
            .addOnFailureListener { e ->
                requestingConnection = false
                val code = statusCode(e)
                Log.e(TAG, "requestConnection FAILED for $peerId ($endpointId): $code", e)
                if (code != ConnectionsStatusCodes.STATUS_ALREADY_CONNECTED_TO_ENDPOINT && !exchangeCompleted) {
                    scheduleReconnect(peerId, endpointId, "req err $code")
                }
            }
    }

    private fun scheduleReconnect(peerId: Long, endpointId: String, why: String) {
        if (retryJob?.isActive == true || exchangeCompleted) return
        retryJob = scope.launch {
            _state.value = ExchangeState.Waiting(peerId)
            _debugInfo.value = "waiting ($why), retrying..."
            delay(CONNECT_RETRY_DELAY_MS)
            if (targetPeerId != peerId || exchangeCompleted) return@launch
            val ep = activeEndpointId ?: endpointId
            requestConnectionIfNeeded(peerId, ep)
        }
    }

    private fun startWaitWatchdog(peerId: Long) {
        waitJob?.cancel()
        waitJob = scope.launch {
            delay(DISCOVERY_REFRESH_MS)
            if (targetPeerId == peerId && !exchangeCompleted && activeEndpointId == null && localId < peerId) {
                Log.d(TAG, "Refreshing Nearby discovery for $peerId")
                connectionsClient.stopDiscovery()
                delay(400L)
                startDiscoveryWithRetry(peerId, attempt = 1)
            }
            delay(WAIT_TIMEOUT_MS - DISCOVERY_REFRESH_MS)
            if (targetPeerId == peerId && !exchangeCompleted && _state.value is ExchangeState.Waiting) {
                failExchange("Handshake timed out (30s) — tap Interested again to retry.")
            }
        }
    }

    private fun startTransferTimeout(endpointId: String, timeoutMs: Long, message: String) {
        timeoutJob?.cancel()
        timeoutJob = scope.launch {
            delay(timeoutMs)
            if (!exchangeCompleted) {
                Log.e(TAG, "Exchange timed out on $endpointId ($message)")
                failExchange(message, endpointId)
            }
        }
    }

    private fun maybeFinishConnection(endpointId: String) {
        if (sentCard && receivedCard) {
            Log.d(TAG, "Disconnecting $endpointId after verified bidirectional exchange")
            connectionsClient.disconnectFromEndpoint(endpointId)
            connectionsClient.stopAdvertising()
            connectionsClient.stopDiscovery()
        }
    }

    private fun failExchange(reason: String, endpointId: String? = null) {
        endpointId?.let { connectionsClient.disconnectFromEndpoint(it) }
        stopNearbyRadios()
        waitJob?.cancel()
        timeoutJob?.cancel()
        retryJob?.cancel()
        requestingConnection = false
        _debugInfo.value = "failed: $reason"
        _state.value = ExchangeState.Failed(reason)
    }

    private fun stopNearbyRadios() {
        runCatching { connectionsClient.stopAdvertising() }
        runCatching { connectionsClient.stopDiscovery() }
        runCatching { connectionsClient.stopAllEndpoints() }
    }

    private fun resetExchangeState() {
        scope.cancel()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        waitJob = null
        timeoutJob = null
        retryJob = null
        targetPeerId = null
        connectedPeerId = null
        activeEndpointId = null
        exchangeCompleted = false
        peerTokenVerified = false
        verifiedIssuedAtMs = 0L
        pendingPreview = null
        localAccepted = false
        peerAccepted = false
        cardSendStarted = false
        sentCard = false
        receivedCard = false
        requestingConnection = false
        connectAttempts = 0
    }

    private fun statusCode(e: Exception): Int? = (e as? ApiException)?.statusCode

    private fun failureMessage(reason: HandshakeTokenManager.FailureReason): String = when (reason) {
        HandshakeTokenManager.FailureReason.EXPIRED ->
            "Handshake expired (30s limit) — tap Interested again to retry."
        HandshakeTokenManager.FailureReason.CLOCK_SKEW ->
            "Device clocks appear out of sync — check automatic date & time and retry."
        HandshakeTokenManager.FailureReason.REPLAY_DETECTED ->
            "Duplicate handshake blocked — start a new request."
        HandshakeTokenManager.FailureReason.WRONG_EVENT,
        HandshakeTokenManager.FailureReason.BAD_SIGNATURE ->
            "Could not verify event — make sure both phones joined the same event code."
        HandshakeTokenManager.FailureReason.WRONG_PEER,
        HandshakeTokenManager.FailureReason.SELF_REFLECTION ->
            "Peer verification failed — select this attendee again to retry."
        HandshakeTokenManager.FailureReason.WRONG_CHANNEL,
        HandshakeTokenManager.FailureReason.MALFORMED ->
            "Handshake verification failed — please try again."
    }

    private companion object {
        const val TAG = "Hailo"
        const val SERVICE_ID = "com.hailo.app.exchange"
        const val TOKEN_PREFIX = "T:"
        const val PREVIEW_PREFIX = "P:"
        const val DECISION_PREFIX = "A:"
        const val DECISION_ACCEPT = "1"
        const val DECISION_DECLINE = "0"
        const val CARD_PREFIX = "C:"
        const val CHANNEL_MUTUAL_SWIPE = "MUTUAL_SWIPE"
        const val RADIO_SETTLE_MS = 400L
        const val RADIO_RETRY_DELAY_MS = 800L
        const val MAX_RADIO_RETRIES = 3
        const val CONNECT_RETRY_DELAY_MS = 2_500L
        const val MAX_CONNECT_RETRIES = 4
        const val DISCOVERY_REFRESH_MS = 10_000L
        const val WAIT_TIMEOUT_MS = HandshakeTokenManager.TOKEN_TTL_MS
        const val CONFIRM_TIMEOUT_MS = 30_000L
        const val TRANSFER_TIMEOUT_MS = 15_000L
    }
}
