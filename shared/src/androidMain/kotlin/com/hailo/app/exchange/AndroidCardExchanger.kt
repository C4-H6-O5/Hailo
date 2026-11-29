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

class AndroidCardExchanger(private val context: Context) : CardExchanger {

    private val connectionsClient by lazy { Nearby.getConnectionsClient(context.applicationContext) }

    private val _state = MutableStateFlow<ExchangeState>(ExchangeState.Idle)
    override val state: StateFlow<ExchangeState> = _state

    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var localId: Long = 0L
    private var cardProvider: (suspend () -> CardPayload)? = null
    private var interestChecker: (suspend (Long) -> Boolean)? = null
    private var cardReceiver: (suspend (CardPayload, Long) -> Unit)? = null

    private val peerEndpoints = ConcurrentHashMap<Long, String>()
    private val endpointPeers = ConcurrentHashMap<String, Long>()
    private val pendingConnect = ConcurrentHashMap.newKeySet<Long>()
    private val exchangedPeers = ConcurrentHashMap.newKeySet<Long>()
    private val requestingPeers = ConcurrentHashMap.newKeySet<Long>()
    private val authTokens = ConcurrentHashMap<String, String>()
    private val initiatedAt = ConcurrentHashMap<String, Long>()
    private val sentEndpoints = ConcurrentHashMap.newKeySet<String>()
    private val receivedEndpoints = ConcurrentHashMap.newKeySet<String>()
    private val timeoutJobs = ConcurrentHashMap<String, Job>()
    private val retryJobs = ConcurrentHashMap<Long, Job>()
    private val retryCounts = ConcurrentHashMap<Long, Int>()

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
            val peerId = endpointPeers[endpointId] ?: card.userId
            val startMs = initiatedAt[endpointId] ?: now
            Log.d(TAG, "exchange took ${now - startMs} ms")
            timeoutJobs.remove(endpointId)?.cancel()
            exchangedPeers.add(peerId)
            pendingConnect.remove(peerId)
            retryJobs.remove(peerId)?.cancel()
            retryCounts.remove(peerId)
            receivedEndpoints.add(endpointId)
            scope.launch {
                runCatching { cardReceiver?.invoke(card, now) }
                    .onFailure { Log.e(TAG, "onCardReceived failed", it) }
                _state.value = ExchangeState.Done(card)
                maybeDisconnect(endpointId)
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
            peerEndpoints[peerId] = endpointId
            endpointPeers[endpointId] = peerId
            authTokens[endpointId] = info.authenticationDigits
            scope.launch {
                val interested = pendingConnect.contains(peerId) || (interestChecker?.invoke(peerId) == true)
                if (interested && !exchangedPeers.contains(peerId)) {
                    initiatedAt[endpointId] = System.currentTimeMillis()
                    _state.value = ExchangeState.Connecting(peerId)
                    startTimeout(endpointId, peerId)
                    connectionsClient.acceptConnection(endpointId, payloadCallback)
                        .addOnFailureListener { e ->
                            Log.e(TAG, "acceptConnection failed for $endpointId: ${statusCode(e)}", e)
                        }
                } else {
                    Log.d(TAG, "Rejecting $peerId ($endpointId): interested=$interested")
                    connectionsClient.rejectConnection(endpointId)
                        .addOnFailureListener { e ->
                            Log.e(TAG, "rejectConnection failed for $endpointId: ${statusCode(e)}", e)
                        }
                }
            }
        }

        override fun onConnectionResult(endpointId: String, result: ConnectionResolution) {
            val peerId = endpointPeers[endpointId]
            val code = result.status.statusCode
            if (peerId != null) requestingPeers.remove(peerId)
            Log.d(TAG, "onConnectionResult: $endpointId peer=$peerId code=$code")
            when {
                result.status.isSuccess -> {
                    if (peerId != null) {
                        retryJobs.remove(peerId)?.cancel()
                        retryCounts.remove(peerId)
                    }
                    scope.launch {
                        val card = cardProvider?.invoke() ?: return@launch
                        val stamped = card.copy(
                            timestamp = System.currentTimeMillis(),
                            sessionToken = authTokens[endpointId] ?: "",
                        )
                        val bytes = stamped.toJson().encodeToByteArray()
                        connectionsClient.sendPayload(endpointId, Payload.fromBytes(bytes))
                            .addOnSuccessListener {
                                Log.d(TAG, "Payload sent to $endpointId")
                                sentEndpoints.add(endpointId)
                                maybeDisconnect(endpointId)
                            }
                            .addOnFailureListener { e ->
                                Log.e(TAG, "sendPayload failed for $endpointId: ${statusCode(e)}", e)
                            }
                    }
                }
                code == ConnectionsStatusCodes.STATUS_CONNECTION_REJECTED -> {
                    timeoutJobs.remove(endpointId)?.cancel()
                    if (peerId != null) scheduleRetryIfInterested(peerId)
                }
                code == ConnectionsStatusCodes.STATUS_ALREADY_CONNECTED_TO_ENDPOINT -> {
                    Log.d(TAG, "Already connected to $endpointId, ignoring")
                }
                else -> {
                    timeoutJobs.remove(endpointId)?.cancel()
                    Log.e(TAG, "Connection error for $endpointId: $code")
                    if (peerId != null && !exchangedPeers.contains(peerId)) {
                        _state.value = ExchangeState.Failed("Connection failed ($code)")
                    }
                }
            }
        }

        override fun onDisconnected(endpointId: String) {
            Log.d(TAG, "onDisconnected: $endpointId")
            timeoutJobs.remove(endpointId)?.cancel()
            val peerId = endpointPeers[endpointId]
            if (peerId != null) requestingPeers.remove(peerId)
        }
    }

    private val endpointDiscoveryCallback = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
            Log.d(TAG, "onEndpointFound: $endpointId name=${info.endpointName}")
            val peerId = info.endpointName.toLongOrNull() ?: return
            peerEndpoints[peerId] = endpointId
            endpointPeers[endpointId] = peerId
            scope.launch {
                val interested = pendingConnect.contains(peerId) || (interestChecker?.invoke(peerId) == true)
                if (interested && !exchangedPeers.contains(peerId)) {
                    requestConnectionIfNeeded(peerId, endpointId)
                }
            }
        }

        override fun onEndpointLost(endpointId: String) {
            Log.d(TAG, "onEndpointLost: $endpointId")
            val peerId = endpointPeers.remove(endpointId)
            if (peerId != null) peerEndpoints.remove(peerId, endpointId)
        }
    }

    override fun start(
        myId: Long,
        myCard: suspend () -> CardPayload,
        isInterestedIn: suspend (peerId: Long) -> Boolean,
        onCardReceived: suspend (card: CardPayload, receivedAtMs: Long) -> Unit,
    ) {
        val btOn = context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true
        val wifiOn = context.applicationContext.getSystemService(WifiManager::class.java)?.isWifiEnabled == true
        if (!(btOn && wifiOn)) {
            Log.e(TAG, "Turn on Bluetooth and Wi-Fi (bt=$btOn, wifi=$wifiOn)")
            _state.value = ExchangeState.Failed("Turn on Bluetooth and Wi-Fi")
            return
        }

        clearSession()
        localId = myId
        cardProvider = myCard
        interestChecker = isInterestedIn
        cardReceiver = onCardReceived

        val advOptions = AdvertisingOptions.Builder().setStrategy(Strategy.P2P_CLUSTER).build()
        connectionsClient.startAdvertising(myId.toString(), SERVICE_ID, connectionLifecycleCallback, advOptions)
            .addOnSuccessListener { Log.d(TAG, "Nearby advertising started") }
            .addOnFailureListener { e ->
                val code = statusCode(e)
                Log.e(TAG, "Nearby advertising FAILED: $code", e)
            }

        val discOptions = DiscoveryOptions.Builder().setStrategy(Strategy.P2P_CLUSTER).build()
        connectionsClient.startDiscovery(SERVICE_ID, endpointDiscoveryCallback, discOptions)
            .addOnSuccessListener { Log.d(TAG, "Nearby discovery started") }
            .addOnFailureListener { e ->
                val code = statusCode(e)
                Log.e(TAG, "Nearby discovery FAILED: $code", e)
            }
    }

    override fun connectTo(peerId: Long) {
        if (exchangedPeers.contains(peerId)) return
        pendingConnect.add(peerId)
        retryCounts.remove(peerId)
        _state.value = ExchangeState.Waiting(peerId)
        val endpointId = peerEndpoints[peerId]
        if (endpointId != null) {
            requestConnectionIfNeeded(peerId, endpointId)
        }
    }

    override fun stop() {
        connectionsClient.stopAdvertising()
        connectionsClient.stopDiscovery()
        connectionsClient.stopAllEndpoints()
        clearSession()
        cardProvider = null
        interestChecker = null
        cardReceiver = null
        _state.value = ExchangeState.Idle
    }

    private fun requestConnectionIfNeeded(peerId: Long, endpointId: String) {
        if (exchangedPeers.contains(peerId) || !requestingPeers.add(peerId)) return
        connectionsClient.requestConnection(localId.toString(), endpointId, connectionLifecycleCallback)
            .addOnSuccessListener { Log.d(TAG, "requestConnection sent to $peerId ($endpointId)") }
            .addOnFailureListener { e ->
                requestingPeers.remove(peerId)
                val code = statusCode(e)
                Log.e(TAG, "requestConnection FAILED for $peerId ($endpointId): $code", e)
                if (code != ConnectionsStatusCodes.STATUS_ALREADY_CONNECTED_TO_ENDPOINT) {
                    scheduleRetryIfInterested(peerId)
                }
            }
    }

    private fun scheduleRetryIfInterested(peerId: Long) {
        if (exchangedPeers.contains(peerId)) return
        if (retryJobs[peerId]?.isActive == true) return
        retryJobs[peerId] = scope.launch {
            val attempt = (retryCounts[peerId] ?: 0) + 1
            if (attempt > MAX_RETRIES) {
                if (!exchangedPeers.contains(peerId)) {
                    _state.value = ExchangeState.Failed("Peer did not accept")
                }
                return@launch
            }
            retryCounts[peerId] = attempt
            if (!exchangedPeers.contains(peerId)) {
                _state.value = ExchangeState.Waiting(peerId)
            }
            Log.d(TAG, "Retrying connection to $peerId ($attempt/$MAX_RETRIES) in ${RETRY_DELAY_MS}ms")
            delay(RETRY_DELAY_MS)
            val stillInterested = pendingConnect.contains(peerId) || (interestChecker?.invoke(peerId) == true)
            if (!exchangedPeers.contains(peerId) && stillInterested) {
                val endpointId = peerEndpoints[peerId]
                if (endpointId != null) {
                    requestConnectionIfNeeded(peerId, endpointId)
                }
            }
        }
    }

    private fun startTimeout(endpointId: String, peerId: Long) {
        timeoutJobs.remove(endpointId)?.cancel()
        timeoutJobs[endpointId] = scope.launch {
            delay(TIMEOUT_MS)
            if (!(sentEndpoints.contains(endpointId) && receivedEndpoints.contains(endpointId))) {
                Log.e(TAG, "Exchange timed out for $peerId ($endpointId)")
                if (!exchangedPeers.contains(peerId)) {
                    _state.value = ExchangeState.Failed("Timed out")
                }
                connectionsClient.disconnectFromEndpoint(endpointId)
            }
        }
    }

    private fun maybeDisconnect(endpointId: String) {
        if (sentEndpoints.contains(endpointId) && receivedEndpoints.contains(endpointId)) {
            Log.d(TAG, "Disconnecting $endpointId after bidirectional exchange")
            connectionsClient.disconnectFromEndpoint(endpointId)
            sentEndpoints.remove(endpointId)
            receivedEndpoints.remove(endpointId)
            authTokens.remove(endpointId)
            initiatedAt.remove(endpointId)
        }
    }

    private fun clearSession() {
        scope.cancel()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        timeoutJobs.values.forEach { it.cancel() }
        retryJobs.values.forEach { it.cancel() }
        timeoutJobs.clear()
        retryJobs.clear()
        retryCounts.clear()
        peerEndpoints.clear()
        endpointPeers.clear()
        pendingConnect.clear()
        exchangedPeers.clear()
        requestingPeers.clear()
        authTokens.clear()
        initiatedAt.clear()
        sentEndpoints.clear()
        receivedEndpoints.clear()
    }

    private fun statusCode(e: Exception): Int? = (e as? ApiException)?.statusCode

    private companion object {
        const val TAG = "Hailo"
        const val SERVICE_ID = "com.hailo.app.exchange"
        const val RETRY_DELAY_MS = 5_000L
        const val MAX_RETRIES = 6
        const val TIMEOUT_MS = 15_000L
    }
}
