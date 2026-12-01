package com.hailo.app.exchange

import android.bluetooth.BluetoothManager
import android.content.Context
import android.net.wifi.WifiManager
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.random.Random

class AndroidCardExchanger(private val context: Context) : CardExchanger {

    private val connectionsClient by lazy { Nearby.getConnectionsClient(context.applicationContext) }

    private val _state = MutableStateFlow<ExchangeState>(ExchangeState.Idle)
    override val state: StateFlow<ExchangeState> = _state

    private val _debugInfo = MutableStateFlow("idle")
    override val debugInfo: StateFlow<String> = _debugInfo

    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var localId: Long = 0L
    private var cardProvider: (suspend () -> CardPayload)? = null
    private var interestChecker: (suspend (Long) -> Boolean)? = null
    private var cardReceiver: (suspend (CardPayload, Long) -> Unit)? = null

    @Volatile private var targetPeerId: Long? = null
    @Volatile private var activeEndpointId: String? = null
    @Volatile private var exchangeCompleted = false
    @Volatile private var sentPayload = false
    @Volatile private var receivedPayload = false
    @Volatile private var requestingConnection = false

    private val authTokens = ConcurrentHashMap<String, String>()
    private val seenTokens = ConcurrentHashMap.newKeySet<String>()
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
            val card = runCatching { cardFromJson(bytes.decodeToString()) }.getOrElse { e ->
                Log.e(TAG, "Failed to decode CardPayload from $endpointId", e)
                return
            }
            val now = System.currentTimeMillis()
            if (card.timestamp > 0L) {
                val delta = abs(now - card.timestamp)
                Log.d(TAG, "card timestamp delta=${delta}ms")
                if (delta > TOKEN_TTL_MS) {
                    Log.w(TAG, "Rejected expired handshake payload from $endpointId (delta=${delta}ms)")
                    failExchange("Expired handshake token", endpointId)
                    return
                }
            }
            if (card.sessionToken.isNotBlank() && !seenTokens.add("${card.userId}:${card.sessionToken}")) {
                Log.w(TAG, "Rejected replayed handshake token from $endpointId")
                failExchange("Replayed handshake token", endpointId)
                return
            }
            Log.d(TAG, "exchange took ${now - initiatedAtMs} ms")
            waitJob?.cancel()
            timeoutJob?.cancel()
            retryJob?.cancel()
            receivedPayload = true
            exchangeCompleted = true
            _debugInfo.value = "received card from #${card.userId.toString().takeLast(4)}"
            scope.launch {
                runCatching { cardReceiver?.invoke(card, now) }
                    .onFailure { Log.e(TAG, "onCardReceived failed", it) }
                _state.value = ExchangeState.Done(card)
                maybeFinishConnection(endpointId)
            }
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) {
            Log.d(TAG, "onPayloadTransferUpdate: $endpointId status=${update.status}")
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
            authTokens[endpointId] = info.authenticationDigits
            scope.launch {
                val interested = (peerId == targetPeerId) || (interestChecker?.invoke(peerId) == true)
                if (interested && !exchangeCompleted) {
                    activeEndpointId = endpointId
                    waitJob?.cancel()
                    retryJob?.cancel()
                    initiatedAtMs = System.currentTimeMillis()
                    _state.value = ExchangeState.Connecting(peerId)
                    _debugInfo.value = "connecting to #${peerId.toString().takeLast(4)}"
                    startTransferTimeout(endpointId)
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
                    _debugInfo.value = "connected, sending card"
                    scope.launch {
                        val card = cardProvider?.invoke() ?: return@launch
                        val stamped = card.copy(
                            timestamp = System.currentTimeMillis(),
                            sessionToken = "${authTokens[endpointId] ?: "NC"}-${Random.nextInt(100_000, 999_999)}",
                        )
                        val bytes = stamped.toJson().encodeToByteArray()
                        connectionsClient.sendPayload(endpointId, Payload.fromBytes(bytes))
                            .addOnSuccessListener {
                                Log.d(TAG, "Payload sent to $endpointId")
                                sentPayload = true
                                maybeFinishConnection(endpointId)
                            }
                            .addOnFailureListener { e ->
                                Log.e(TAG, "sendPayload failed for $endpointId: ${statusCode(e)}", e)
                                if (!exchangeCompleted) {
                                    failExchange("Send failed (${statusCode(e)})", endpointId)
                                }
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

    // Stores session callbacks only; Nearby radios start on demand in connectTo()
    // so passive BLE browsing never collides with Nearby Connections.
    override fun start(
        myId: Long,
        myCard: suspend () -> CardPayload,
        isInterestedIn: suspend (peerId: Long) -> Boolean,
        onCardReceived: suspend (card: CardPayload, receivedAtMs: Long) -> Unit,
    ) {
        stopNearbyRadios()
        resetExchangeState()
        localId = myId
        cardProvider = myCard
        interestChecker = isInterestedIn
        cardReceiver = onCardReceived
        _state.value = ExchangeState.Idle
        _debugInfo.value = "ready (on-demand)"
    }

    override fun connectTo(peerId: Long) {
        val btOn = context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true
        val wifiOn = context.applicationContext.getSystemService(WifiManager::class.java)?.isWifiEnabled == true
        if (!(btOn && wifiOn)) {
            Log.e(TAG, "Turn on Bluetooth and Wi-Fi (bt=$btOn, wifi=$wifiOn)")
            _debugInfo.value = "radios off (bt=$btOn wifi=$wifiOn)"
            _state.value = ExchangeState.Failed("Turn on Bluetooth and Wi-Fi")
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
        stopNearbyRadios()
        resetExchangeState()
        _state.value = ExchangeState.Idle
        _debugInfo.value = "idle"
    }

    override fun stop() {
        stopNearbyRadios()
        resetExchangeState()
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
                failExchange("Peer didn't respond — try again")
            }
        }
    }

    private fun startTransferTimeout(endpointId: String) {
        timeoutJob?.cancel()
        timeoutJob = scope.launch {
            delay(TRANSFER_TIMEOUT_MS)
            if (!exchangeCompleted) {
                Log.e(TAG, "Exchange timed out on $endpointId")
                failExchange("Connection timed out", endpointId)
            }
        }
    }

    private fun maybeFinishConnection(endpointId: String) {
        if (sentPayload && receivedPayload) {
            Log.d(TAG, "Disconnecting $endpointId after bidirectional exchange")
            connectionsClient.disconnectFromEndpoint(endpointId)
            connectionsClient.stopAdvertising()
            connectionsClient.stopDiscovery()
            authTokens.remove(endpointId)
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
        activeEndpointId = null
        exchangeCompleted = false
        sentPayload = false
        receivedPayload = false
        requestingConnection = false
        connectAttempts = 0
        authTokens.clear()
    }

    private fun statusCode(e: Exception): Int? = (e as? ApiException)?.statusCode

    private companion object {
        const val TAG = "Hailo"
        const val SERVICE_ID = "com.hailo.app.exchange"
        const val RADIO_SETTLE_MS = 400L
        const val RADIO_RETRY_DELAY_MS = 800L
        const val MAX_RADIO_RETRIES = 3
        const val CONNECT_RETRY_DELAY_MS = 2_500L
        const val MAX_CONNECT_RETRIES = 4
        const val DISCOVERY_REFRESH_MS = 10_000L
        const val WAIT_TIMEOUT_MS = 30_000L
        const val TRANSFER_TIMEOUT_MS = 15_000L
        const val TOKEN_TTL_MS = 300_000L
    }
}
