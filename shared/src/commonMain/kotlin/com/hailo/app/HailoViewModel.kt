package com.hailo.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hailo.app.cloud.AuthClient
import com.hailo.app.cloud.AuthResult
import com.hailo.app.cloud.EventAuthClient
import com.hailo.app.cloud.SyncManager
import com.hailo.app.cloud.SyncState
import com.hailo.app.cloud.offlineVerifiedEvent
import com.hailo.app.data.*
import com.hailo.app.exchange.CardExchanger
import com.hailo.app.exchange.ExchangeState
import com.hailo.app.exchange.NfcExchanger
import com.hailo.app.exchange.NfcState
import com.hailo.app.model.BlePacket
import com.hailo.app.model.CARD_BLACK
import com.hailo.app.model.CardPayload
import com.hailo.app.model.Skills
import com.hailo.app.model.sanitizeHttpsLink
import com.hailo.app.model.toJson
import com.hailo.app.notify.Notifier
import com.hailo.app.proximity.BleStatus
import com.hailo.app.proximity.ProximityScanner
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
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
    private val authClient: AuthClient,
) : ViewModel() {

    private val _screen = MutableStateFlow(Screen.Onboarding)
    val screen: StateFlow<Screen> = _screen
    fun go(s: Screen) {
        if (_screen.value == Screen.Handshake && s != Screen.Handshake) {
            interestJob?.cancel()
            interestJob = null
            (exchangeState.value as? ExchangeState.Confirming)?.let { confirming ->
                viewModelScope.launch { dao.resetPeerInterest(confirming.preview.userId) }
            }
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
    private var currentEventSecret: String = DEFAULT_EVENT_SECRET
    private var lastTargetPeerId: Long? = null
    private val notifiedPeers = mutableSetOf<Long>()
    private val recentInterestPrompts = mutableMapOf<Long, Long>()
    private var interestJob: Job? = null
    private var joinJob: Job? = null

    private val _incomingInterestPeerId = MutableStateFlow<Long?>(null)
    val incomingInterestPeerId: StateFlow<Long?> = _incomingInterestPeerId

    fun dismissIncomingInterest() {
        _incomingInterestPeerId.value = null
    }

    val user: StateFlow<User?> = dao.observeUser()
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val bleStatus: StateFlow<BleStatus> = scanner.status
    val exchangeDebug: StateFlow<String> = exchanger.debugInfo
    val nfcState: StateFlow<NfcState> = nfcExchanger.state
    val nfcSupported: Boolean get() = nfcExchanger.isSupported
    val syncState: StateFlow<SyncState> = syncManager.state
    val cloudSyncEnabled: StateFlow<Boolean> = syncManager.cloudSyncEnabled
    fun setCloudSyncEnabled(enabled: Boolean) = syncManager.setCloudSyncEnabled(enabled)

    val signedInEmail: StateFlow<String?> = authClient.signedInEmail
    private val _authLoading = MutableStateFlow(false)
    val authLoading: StateFlow<Boolean> = _authLoading
    private val _authError = MutableStateFlow<String?>(null)
    val authError: StateFlow<String?> = _authError
    private val _authNotice = MutableStateFlow<String?>(null)
    val authNotice: StateFlow<String?> = _authNotice

    fun clearAuthMessages() {
        _authError.value = null
        _authNotice.value = null
    }

    fun signIn(email: String, password: String, onSuccess: (String) -> Unit) = viewModelScope.launch {
        _authLoading.value = true
        _authError.value = null
        _authNotice.value = null
        when (val res = authClient.signIn(email, password)) {
            is AuthResult.Success -> onSuccess(res.email)
            is AuthResult.Error -> _authError.value = res.message
        }
        _authLoading.value = false
    }

    fun signUp(
        email: String,
        password: String,
        onSignedIn: (String) -> Unit,
        onNeedsConfirmation: (String) -> Unit,
    ) = viewModelScope.launch {
        _authLoading.value = true
        _authError.value = null
        _authNotice.value = null
        when (val res = authClient.signUp(email, password)) {
            is AuthResult.Success -> {
                if (res.needsEmailConfirmation) {
                    _authNotice.value = "Account created! Check ${res.email} to confirm, then log in."
                    onNeedsConfirmation(res.email)
                } else {
                    onSignedIn(res.email)
                }
            }
            is AuthResult.Error -> _authError.value = res.message
        }
        _authLoading.value = false
    }

    fun signOut() {
        authClient.signOut()
        clearAuthMessages()
    }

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
            ex is ExchangeState.Confirming -> "Confirming"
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
                    val activeHandshake = state is ExchangeState.Waiting ||
                        state is ExchangeState.Connecting ||
                        state is ExchangeState.Confirming
                    scanner.setScanPaused(activeHandshake)
                }
                if (state is ExchangeState.Waiting ||
                    state is ExchangeState.Connecting ||
                    state is ExchangeState.Confirming ||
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
                    _demoExchange.value = ExchangeState.Done(state.card, "NFC_TAP")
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
        val safeLink = sanitizeHttpsLink(link).orEmpty()
        dao.clearUsers()
        dao.upsertUser(User(myId, name, role, skillMask, bio, safeLink, accentColor))
        if (_running.value) {
            scanner.stop()
            startScannerLocked()
        }
        go(Screen.EventJoin)
    }

    fun registerCreatedEvent(code: String, name: String) = viewModelScope.launch {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) return@launch
        val created = eventAuth.createEvent(code, cleanName)
        dao.upsertEvent(
            Event(
                code = created.code,
                eventHash = created.eventHash,
                name = created.name,
                canOfferMask = mySkillMask,
                lookingForMask = _lookingForMask.value,
            )
        )
    }

    fun joinEvent(
        code: String,
        lookingMask: Int = _lookingForMask.value,
        customName: String? = null,
    ) {
        val cleanCustomName = customName?.trim()?.takeIf { it.isNotEmpty() }
        val base = offlineVerifiedEvent(code)
        val switchedLocal = eventHash.value != 0 && eventHash.value != base.eventHash
        if (switchedLocal) {
            stop()
        }
        val initialEvent = Event(
            code = base.code,
            eventHash = base.eventHash,
            name = cleanCustomName ?: base.name,
            canOfferMask = mySkillMask,
            lookingForMask = lookingMask,
        )
        currentEventSecret = base.eventSecret
        _currentEvent.value = initialEvent
        _lookingForMask.value = lookingMask
        eventHash.value = base.eventHash
        notifiedPeers.clear()

        // Navigate synchronously so EventJoin's auto-join LaunchedEffect does not race against async resolution.
        go(Screen.Nearby)

        joinJob?.cancel()
        joinJob = viewModelScope.launch {
            if (cleanCustomName == null) {
                val cachedName = dao.getEventByHash(base.eventHash)?.name
                    ?.takeIf { it.isNotBlank() && !it.equals(base.code, ignoreCase = true) }
                if (cachedName != null) {
                    _currentEvent.value = initialEvent.copy(name = cachedName)
                }
            }
            val verified = if (cleanCustomName != null) {
                eventAuth.createEvent(code, cleanCustomName)
            } else {
                val resolved = eventAuth.resolveEvent(code)
                if (!resolved.verifiedOnline && resolved.name.equals(resolved.code, ignoreCase = true)) {
                    val cachedName = dao.getEventByHash(resolved.eventHash)?.name
                        ?.takeIf { it.isNotBlank() && !it.equals(resolved.code, ignoreCase = true) }
                    if (cachedName != null) resolved.copy(name = cachedName) else resolved
                } else {
                    resolved
                }
            }
            val event = Event(
                code = verified.code,
                eventHash = verified.eventHash,
                name = verified.name,
                canOfferMask = mySkillMask,
                lookingForMask = lookingMask,
            )
            dao.upsertEvent(event)
            val hashOrSecretChanged = eventHash.value != verified.eventHash ||
                currentEventSecret != verified.eventSecret
            currentEventSecret = verified.eventSecret
            _currentEvent.value = event
            _lookingForMask.value = lookingMask
            eventHash.value = verified.eventHash
            if (hashOrSecretChanged && _running.value) {
                scanner.stop()
                startScannerLocked()
            }
        }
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

    private fun activeEventSecret(): String =
        currentEventSecret.ifBlank { _currentEvent.value?.code ?: DEFAULT_EVENT_SECRET }

    private fun startScannerLocked() {
        val secret = activeEventSecret()
        val packet = BlePacket(eventHash.value, myId, mySkillMask and BlePacket.SKILL_BITS_MASK, Random.nextInt())
        scanner.start(packet, secret) { hit ->
            val minRssi = _rssiMin.value
            val valid = hit.rssi >= minRssi && hit.packet.eventHash == eventHash.value
            if (valid) {
                val peerId = hit.packet.userShortId
                if (peerId in connectedPeerIds.value) return@start
                val peerSkills = hit.packet.pureSkillMask
                val peerInterestedInMe = hit.packet.isInterestedIn(myId)
                viewModelScope.launch {
                    savePeer(peerId, peerSkills, hit.rssi, hit.timestampMs)
                    val overlap = peerSkills and _lookingForMask.value
                    if (overlap != 0 && notifiedPeers.add(peerId)) {
                        notifier.notifyMatch(peerId, Skills.names(overlap))
                    }
                    if (peerInterestedInMe &&
                        _screen.value != Screen.Handshake &&
                        exchangeState.value == ExchangeState.Idle
                    ) {
                        val lastPrompt = recentInterestPrompts[peerId] ?: 0L
                        if (hit.timestampMs - lastPrompt >= INCOMING_INTEREST_COOLDOWN_MS) {
                            recentInterestPrompts[peerId] = hit.timestampMs
                            _incomingInterestPeerId.value = peerId
                            notifier.notifyIncomingInterest(peerId)
                        }
                    }
                }
            } else {
                rejectedCount++
                val mismatch = hit.packet.eventHash != eventHash.value
                _rejected.value = "$rejectedCount (last: rssi=${hit.rssi} event mismatch=$mismatch)"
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
        if (dao.countLogsForPeer(card.userId, currentHash) == 0) {
            dao.insertLog(
                ConnectionLog(
                    peerShortId = card.userId,
                    eventHash = currentHash,
                    method = method,
                    cardJson = card.toJson(),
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
            eventSecret = activeEventSecret(),
            myCard = { buildMyCard() },
            isInterestedIn = { id -> dao.isPeerInterested(id) == true },
            onCardReceived = { card, at -> recordConnection(card, "BLE+NEARBY", at) },
        )
    }

    fun startNfcFallback() {
        exchanger.cancelActive()
        if (_running.value) scanner.setScanPaused(true)
        nfcExchanger.start(
            myId = myId,
            eventSecret = activeEventSecret(),
            peerId = lastTargetPeerId,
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
        interestJob?.cancel()
        interestJob = null
        _incomingInterestPeerId.value = null
        recentInterestPrompts.clear()
        scanner.stop()
        exchanger.stop()
        nfcExchanger.stop()
        lastTargetPeerId = null
        _demoExchange.value = null
        _running.value = false
    }

    fun markInterested(id: Long, broadcastBurst: Boolean = true) {
        interestJob?.cancel()
        _incomingInterestPeerId.value = null
        nfcExchanger.stop()
        lastTargetPeerId = id
        _screen.value = Screen.Handshake
        interestJob = viewModelScope.launch {
            dao.markInterested(id)
            if (!_running.value) {
                wireExchanger()
            }
            if (broadcastBurst && _running.value) {
                // Show Waiting state immediately while sending a 2s encrypted BLE interest beacon to alert the peer.
                _demoExchange.value = ExchangeState.Waiting(id)
                scanner.sendInterestBurst(id, INTEREST_BURST_MS)
                _demoExchange.value = null
            } else if (_running.value) {
                _demoExchange.value = null
                scanner.setScanPaused(true)
            } else {
                _demoExchange.value = null
            }
            exchanger.connectTo(id)
        }
    }

    fun acceptMatch() {
        exchanger.respondToMatch(accept = true)
    }

    fun declineMatch(peerId: Long) = viewModelScope.launch {
        dao.resetPeerInterest(peerId)
        exchanger.respondToMatch(accept = false)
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

    fun wipeLocalDataFallback() = viewModelScope.launch {
        stop()
        syncManager.setCloudSyncEnabled(false)
        dao.clearLogs()
        dao.clearPeers(eventHash.value)
        dao.clearUsers()
        _currentEvent.value = null
        eventHash.value = 0
        _screen.value = Screen.Onboarding
    }

    // Demo mode: fake a nearby peer in case RF interference breaks live BLE during the defense
    fun simulatePeer() = viewModelScope.launch {
        val fakeId = Random.nextLong()
        val fakeSkills = Skills.UI_UX or Skills.FRONTEND
        savePeer(fakeId, fakeSkills, -60, 0L)
        val overlap = fakeSkills and _lookingForMask.value
        if (overlap != 0) notifier.notifyMatch(fakeId, Skills.names(overlap))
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
                cardJson = card.toJson(),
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
        const val DEFAULT_EVENT_SECRET = "CICS-2026"
        const val INTEREST_BURST_MS = 2_000L
        const val INCOMING_INTEREST_COOLDOWN_MS = 20_000L
    }
}
