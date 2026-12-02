package com.hailo.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hailo.app.cloud.EventAuthClient
import com.hailo.app.cloud.SyncManager
import com.hailo.app.cloud.SyncState
import com.hailo.app.crypto.EventCrypto
import com.hailo.app.data.*
import com.hailo.app.exchange.CardExchanger
import com.hailo.app.exchange.ExchangeState
import com.hailo.app.exchange.NfcExchanger
import com.hailo.app.exchange.NfcState
import com.hailo.app.model.BlePacket
import com.hailo.app.model.CARD_BLACK
import com.hailo.app.model.CardPayload
import com.hailo.app.model.Skills
import com.hailo.app.model.toJson
import com.hailo.app.notify.Notifier
import com.hailo.app.proximity.BleStatus
import com.hailo.app.proximity.ProximityScanner
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlin.random.Random

enum class Screen { Onboarding, EventJoin, Nearby, Handshake, Saved }

@OptIn(ExperimentalCoroutinesApi::class)
class HailoViewModel(
    private val dao: HailoDao,
    private val scanner: ProximityScanner,
    private val exchanger: CardExchanger,
    private val notifier: Notifier,
    private val nfcExchanger: NfcExchanger,
    private val eventAuth: EventAuthClient,
    private val syncManager: SyncManager,
) : ViewModel() {

    private val _screen = MutableStateFlow(Screen.Onboarding)
    val screen: StateFlow<Screen> = _screen
    fun go(s: Screen) {
        if (_screen.value == Screen.Handshake && s != Screen.Handshake) {
            _demoExchange.value = null
            exchanger.cancelActive()
            nfcExchanger.stop()
            if (_running.value) scanner.setScanPaused(false)
        }
        _screen.value = s
    }

    private var myId: Long = Random.nextLong()
    val myIdTail: String get() = myId.toString().takeLast(4)
    private var mySkillMask = Skills.KOTLIN
    private val eventHash = MutableStateFlow(0)
    private var currentEventKey: ByteArray? = null
    private val notifiedPeers = mutableSetOf<Long>()

    val user: StateFlow<User?> = dao.observeUser()
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val bleStatus: StateFlow<BleStatus> = scanner.status
    val exchangeDebug: StateFlow<String> = exchanger.debugInfo
    val nfcState: StateFlow<NfcState> = nfcExchanger.state
    val nfcSupported: Boolean get() = nfcExchanger.isSupported
    val syncState: StateFlow<SyncState> = syncManager.state

    private val _currentEvent = MutableStateFlow<Event?>(null)
    val currentEvent: StateFlow<Event?> = _currentEvent

    val eventNames: StateFlow<Map<Int, String>> = dao.observeEvents()
        .map { list -> list.associate { it.eventHash to it.name } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    private val _lookingForMask = MutableStateFlow(0)
    val lookingForMask: StateFlow<Int> = _lookingForMask

    private val _rssiMin = MutableStateFlow(DEFAULT_RSSI_MIN)
    val rssiMin: StateFlow<Int> = _rssiMin
    fun setRssiMin(value: Int) {
        _rssiMin.value = value.coerceIn(-100, -40)
    }

    private val _demoExchange = MutableStateFlow<ExchangeState?>(null)
    val exchangeState: StateFlow<ExchangeState> = combine(_demoExchange, exchanger.state) { demo, real ->
        demo ?: real
    }.stateIn(viewModelScope, SharingStarted.Eagerly, ExchangeState.Idle)

    private var rejectedCount = 0
    private val _rejected = MutableStateFlow("0")
    val rejected: StateFlow<String> = _rejected

    private val _peerNames = MutableStateFlow<Map<Long, String>>(emptyMap())
    val peerNames: StateFlow<Map<Long, String>> = _peerNames

    private val connectedPeerIds: StateFlow<Set<Long>> = eventHash
        .flatMapLatest { dao.observeConnectedPeerIds(it) }
        .map { it.toSet() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    val peers: StateFlow<List<DiscoveredPeer>> = eventHash
        .flatMapLatest { hash ->
            combine(dao.observePeers(hash), dao.observeConnectedPeerIds(hash)) { list, connected ->
                val connectedSet = connected.toSet()
                list.filterNot { it.userShortId in connectedSet }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val logs: StateFlow<List<ConnectionLog>> = dao.observeLogs()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val pendingCount: StateFlow<Int> = dao.observePendingCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running

    val sessionState: StateFlow<String> = combine(_running, exchangeState, nfcState) { run, ex, nfc ->
        when {
            nfc is NfcState.Ready -> "NFC Ready"
            ex is ExchangeState.Connecting -> "Connecting"
            ex is ExchangeState.Waiting -> "Waiting"
            ex is ExchangeState.Done -> "Connected"
            run -> "Scanning"
            else -> "Idle"
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, "Idle")

    init {
        viewModelScope.launch {
            val existing = dao.getUser()
            if (existing != null) {
                myId = existing.userShortId
                mySkillMask = existing.skillMask
                if (_screen.value == Screen.Onboarding) go(Screen.EventJoin)
            }
        }
        viewModelScope.launch {
            exchangeState.collect { state ->
                if (_running.value) {
                    val activeHandshake = state is ExchangeState.Waiting || state is ExchangeState.Connecting
                    scanner.setScanPaused(activeHandshake)
                }
                if (state is ExchangeState.Waiting ||
                    state is ExchangeState.Connecting ||
                    state is ExchangeState.Done ||
                    state is ExchangeState.Failed
                ) {
                    _screen.value = Screen.Handshake
                }
            }
        }
        viewModelScope.launch {
            nfcExchanger.state.collect { state ->
                if (state is NfcState.Done) {
                    _demoExchange.value = ExchangeState.Done(state.card)
                    _screen.value = Screen.Handshake
                }
            }
        }
    }

    fun editProfile() = go(Screen.Onboarding)

    fun saveProfile(
        name: String,
        role: String,
        link: String,
        bio: String,
        skillMask: Int,
        accentColor: Long = CARD_BLACK,
    ) = viewModelScope.launch {
        mySkillMask = skillMask
        dao.clearUsers()
        dao.upsertUser(User(myId, name, role, skillMask, bio, link, accentColor))
        if (_running.value) {
            scanner.stop()
            startScannerLocked(name)
        }
        go(Screen.EventJoin)
    }

    fun joinEvent(code: String, lookingMask: Int = _lookingForMask.value) = viewModelScope.launch {
        val verified = eventAuth.resolveEvent(code)
        val event = Event(
            code = verified.code,
            eventHash = verified.eventHash,
            name = verified.name,
            canOfferMask = mySkillMask,
            lookingForMask = lookingMask,
        )
        dao.upsertEvent(event)
        currentEventKey = verified.key16
        _currentEvent.value = event
        _lookingForMask.value = lookingMask
        eventHash.value = verified.eventHash
        notifiedPeers.clear()
        if (_running.value) {
            scanner.stop()
            startScannerLocked()
        }
        go(Screen.Nearby)
    }

    fun start() {
        _demoExchange.value = null
        rejectedCount = 0
        _rejected.value = "0"
        notifiedPeers.clear()
        startScannerLocked()
        wireExchanger()
        _running.value = true
    }

    private fun startScannerLocked(myNameOverride: String? = null) {
        val key = currentEventKey ?: _currentEvent.value?.code?.let { EventCrypto.deriveEventKey(it) }
        val myName = myNameOverride ?: user.value?.fullName.orEmpty()
        val packet = BlePacket(eventHash.value, myId, mySkillMask, Random.nextInt())
        scanner.start(packet, key, myName) { hit ->
            val minRssi = _rssiMin.value
            val valid = hit.rssi >= minRssi && hit.packet.eventHash == eventHash.value
            if (valid) {
                val peerId = hit.packet.userShortId
                hit.peerName?.let { name ->
                    _peerNames.update { current ->
                        if (current[peerId] == name) current else current + (peerId to name)
                    }
                }
                if (peerId in connectedPeerIds.value) return@start
                viewModelScope.launch {
                    savePeer(peerId, hit.packet.skillMask, hit.rssi, hit.timestampMs)
                    val overlap = hit.packet.skillMask and _lookingForMask.value
                    if (overlap != 0 && notifiedPeers.add(peerId)) {
                        notifier.notifyMatch(peerId, _peerNames.value[peerId] ?: hit.peerName, Skills.names(overlap))
                    }
                }
            } else {
                rejectedCount++
                val mismatch = hit.packet.eventHash != eventHash.value
                _rejected.value = "$rejectedCount (last: rssi=${hit.rssi} event mismatch=$mismatch)"
                println("Hailo rejected: rssi=${hit.rssi} event=${hit.packet.eventHash} mine=${eventHash.value}")
            }
        }
    }

    private suspend fun buildMyCard(): CardPayload {
        val u = dao.getUser()
        val mask = u?.skillMask ?: mySkillMask
        return CardPayload(
            userId = myId,
            fullName = u?.fullName ?: "Attendee",
            courseOrRole = u?.courseOrRole ?: "CS Student",
            skills = Skills.names(mask),
            bio = u?.bio ?: "",
            socialLink = u?.socialLink ?: "",
            timestamp = 0L,
            sessionToken = "",
            accentColor = u?.accentColor ?: CARD_BLACK,
        )
    }

    private suspend fun recordConnection(card: CardPayload, method: String, at: Long) {
        val currentHash = eventHash.value
        if (card.fullName.isNotBlank()) {
            _peerNames.update { it + (card.userId to card.fullName) }
        }
        if (dao.countLogsForPeer(card.userId, currentHash) == 0) {
            dao.insertLog(
                ConnectionLog(
                    peerShortId = card.userId,
                    eventHash = currentHash,
                    method = method,
                    cardJson = EventCrypto.encryptAtRest(card.toJson()),
                    timestamp = at,
                )
            )
            notifier.notifyConnected(card.userId, card.fullName)
            syncManager.scheduleBackgroundSync()
        }
    }

    private fun wireExchanger() {
        exchanger.start(
            myId = myId,
            myCard = { buildMyCard() },
            isInterestedIn = { id -> dao.isPeerInterested(id) == true },
            onCardReceived = { card, at -> recordConnection(card, "BLE+NEARBY", at) },
        )
    }

    fun startNfcFallback() {
        exchanger.cancelActive()
        if (_running.value) scanner.setScanPaused(true)
        nfcExchanger.start(
            myCard = { buildMyCard() },
            onCardReceived = { card, at -> recordConnection(card, "NFC", at) },
        )
    }

    fun stopNfcFallback() {
        nfcExchanger.stop()
    }

    fun syncNow() = viewModelScope.launch {
        syncManager.syncNow()
    }

    fun stop() {
        scanner.stop()
        exchanger.stop()
        nfcExchanger.stop()
        _demoExchange.value = null
        _running.value = false
    }

    fun markInterested(id: Long) = viewModelScope.launch {
        _demoExchange.value = null
        nfcExchanger.stop()
        dao.markInterested(id)
        if (_running.value) {
            scanner.setScanPaused(true)
        } else {
            wireExchanger()
        }
        exchanger.connectTo(id)
        _screen.value = Screen.Handshake
    }

    fun clearPeers() = viewModelScope.launch { dao.clearPeers(eventHash.value) }

    fun deleteConnection(logId: Long, peerShortId: Long) = viewModelScope.launch {
        dao.deleteLog(logId)
        dao.resetPeerInterest(peerShortId)
    }

    fun clearConnections() = viewModelScope.launch {
        dao.clearLogs()
        dao.resetAllPeerInterest()
    }

    // Demo mode: fake a nearby peer in case RF interference breaks live BLE during the defense
    fun simulatePeer() = viewModelScope.launch {
        val fakeId = Random.nextLong()
        val fakeSkills = Skills.UI_UX or Skills.FRONTEND
        val fakeName = DEMO_PEER_NAMES[(fakeId.hashCode() and 0x7FFFFFFF) % DEMO_PEER_NAMES.size]
        _peerNames.update { it + (fakeId to fakeName) }
        savePeer(fakeId, fakeSkills, -60, 0L)
        val overlap = fakeSkills and _lookingForMask.value
        if (overlap != 0) notifier.notifyMatch(fakeId, fakeName, Skills.names(overlap))
    }

    // Demo mode: fake a completed card exchange without Nearby Connections
    fun simulateExchange() = viewModelScope.launch {
        val fakeId = Random.nextLong()
        val card = CardPayload(
            userId = fakeId,
            fullName = "Alex Rivera",
            courseOrRole = "CS • UI/UX Lead",
            skills = Skills.names(Skills.UI_UX or Skills.FRONTEND),
            bio = "Designing offline-first mobile apps.",
            socialLink = "https://github.com/alexrivera",
            timestamp = 0L,
            sessionToken = "DEMO",
        )
        dao.insertLog(
            ConnectionLog(
                peerShortId = fakeId,
                eventHash = eventHash.value,
                method = "BLE+NEARBY",
                cardJson = EventCrypto.encryptAtRest(card.toJson()),
                timestamp = 0L,
            )
        )
        syncManager.scheduleBackgroundSync()
        _demoExchange.value = ExchangeState.Done(card)
    }

    private suspend fun savePeer(id: Long, skillMask: Int, rssi: Int, time: Long) {
        dao.insertPeerIfNew(DiscoveredPeer(id, eventHash.value, skillMask, rssi, time))
        dao.updatePeerSeen(id, rssi, time)
    }

    override fun onCleared() {
        scanner.stop()
        exchanger.stop()
        nfcExchanger.stop()
    }

    private companion object {
        const val DEFAULT_RSSI_MIN = -80
        val DEMO_PEER_NAMES = listOf("Jamie Santos", "Mika Reyes", "Sam Cruz", "Alex Rivera")
    }
}
