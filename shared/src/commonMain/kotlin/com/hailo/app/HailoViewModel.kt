package com.hailo.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hailo.app.data.*
import com.hailo.app.exchange.CardExchanger
import com.hailo.app.exchange.ExchangeState
import com.hailo.app.model.BlePacket
import com.hailo.app.model.CardPayload
import com.hailo.app.model.Skills
import com.hailo.app.model.toJson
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
) : ViewModel() {

    private val _screen = MutableStateFlow(Screen.Onboarding)
    val screen: StateFlow<Screen> = _screen
    fun go(s: Screen) {
        if (_screen.value == Screen.Handshake && s != Screen.Handshake) {
            _demoExchange.value = null
            exchanger.cancelActive()
            if (_running.value) scanner.setScanPaused(false)
        }
        _screen.value = s
    }

    private var myId: Long = Random.nextLong()
    val myIdTail: String get() = myId.toString().takeLast(4)
    private var mySkillMask = Skills.KOTLIN
    private val eventHash = MutableStateFlow(0)

    val user: StateFlow<User?> = dao.observeUser()
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val bleStatus: StateFlow<BleStatus> = scanner.status
    val exchangeDebug: StateFlow<String> = exchanger.debugInfo

    private val _demoExchange = MutableStateFlow<ExchangeState?>(null)
    val exchangeState: StateFlow<ExchangeState> = combine(_demoExchange, exchanger.state) { demo, real ->
        demo ?: real
    }.stateIn(viewModelScope, SharingStarted.Eagerly, ExchangeState.Idle)

    private var rejectedCount = 0
    private val _rejected = MutableStateFlow("0")
    val rejected: StateFlow<String> = _rejected

    val peers: StateFlow<List<DiscoveredPeer>> = eventHash
        .flatMapLatest { dao.observePeers(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val logs: StateFlow<List<ConnectionLog>> = dao.observeLogs()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running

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
    }

    fun editProfile() = go(Screen.Onboarding)

    fun saveProfile(name: String, role: String, link: String, bio: String, skillMask: Int) =
        viewModelScope.launch {
            mySkillMask = skillMask
            dao.clearUsers()
            dao.upsertUser(User(myId, name, role, skillMask, bio, link, 0xFF6750A4))
            go(Screen.EventJoin)
        }

    fun joinEvent(code: String) = viewModelScope.launch {
        val hash = code.hashCode()
        dao.upsertEvent(Event(code, hash, code))
        eventHash.value = hash
        go(Screen.Nearby)
    }

    fun start() {
        _demoExchange.value = null
        rejectedCount = 0
        _rejected.value = "0"
        val packet = BlePacket(eventHash.value, myId, mySkillMask, Random.nextInt())
        scanner.start(packet) { hit ->
            val valid = hit.rssi >= RSSI_MIN && hit.packet.eventHash == eventHash.value
            if (valid) {
                viewModelScope.launch {
                    savePeer(hit.packet.userShortId, hit.packet.skillMask, hit.rssi, hit.timestampMs)
                }
            } else {
                rejectedCount++
                val mismatch = hit.packet.eventHash != eventHash.value
                _rejected.value = "$rejectedCount (last: rssi=${hit.rssi} event mismatch=$mismatch)"
                println("Hailo rejected: rssi=${hit.rssi} event=${hit.packet.eventHash} mine=${eventHash.value}")
            }
        }
        wireExchanger()
        _running.value = true
    }

    private fun wireExchanger() {
        exchanger.start(
            myId = myId,
            myCard = {
                val user = dao.getUser()
                val mask = user?.skillMask ?: mySkillMask
                CardPayload(
                    userId = myId,
                    fullName = user?.fullName ?: "Attendee",
                    courseOrRole = user?.courseOrRole ?: "CS Student",
                    skills = Skills.names(mask),
                    bio = user?.bio ?: "",
                    socialLink = user?.socialLink ?: "",
                    timestamp = 0L,
                    sessionToken = "",
                )
            },
            isInterestedIn = { id -> dao.isPeerInterested(id) == true },
            onCardReceived = { card, at ->
                val currentEvent = eventHash.value
                if (dao.countLogsForPeer(card.userId, currentEvent) == 0) {
                    dao.insertLog(
                        ConnectionLog(
                            peerShortId = card.userId,
                            eventHash = currentEvent,
                            method = "BLE+NEARBY",
                            cardJson = card.toJson(),
                            timestamp = at,
                        )
                    )
                }
            },
        )
    }

    fun stop() {
        scanner.stop()
        exchanger.stop()
        _demoExchange.value = null
        _running.value = false
    }

    fun markInterested(id: Long) = viewModelScope.launch {
        _demoExchange.value = null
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

    // Demo mode: fake a nearby peer in case RF interference breaks live BLE during the defense
    fun simulatePeer() = viewModelScope.launch {
        savePeer(Random.nextLong(), Skills.UI_UX or Skills.FRONTEND, -60, 0L)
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
        _demoExchange.value = ExchangeState.Done(card)
    }

    private suspend fun savePeer(id: Long, skillMask: Int, rssi: Int, time: Long) {
        dao.insertPeerIfNew(DiscoveredPeer(id, eventHash.value, skillMask, rssi, time))
        dao.updatePeerSeen(id, rssi, time)
    }

    override fun onCleared() {
        scanner.stop()
        exchanger.stop()
    }

    private companion object {
        const val RSSI_MIN = -80 // placeholder for the ~15 m threshold; calibrate in field tests
    }
}
