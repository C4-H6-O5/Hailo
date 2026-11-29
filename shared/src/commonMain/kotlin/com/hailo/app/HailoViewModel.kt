package com.hailo.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hailo.app.data.*
import com.hailo.app.model.BlePacket
import com.hailo.app.model.Skills
import com.hailo.app.proximity.ProximityScanner
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlin.random.Random

enum class Screen { Onboarding, EventJoin, Nearby, Handshake, Saved }

@OptIn(ExperimentalCoroutinesApi::class)
class HailoViewModel(
    private val dao: HailoDao,
    private val scanner: ProximityScanner
) : ViewModel() {

    private val _screen = MutableStateFlow(Screen.Onboarding)
    val screen: StateFlow<Screen> = _screen
    fun go(s: Screen) { _screen.value = s }

    private val myId = Random.nextLong()
    private var mySkillMask = Skills.KOTLIN
    private val eventHash = MutableStateFlow(0)

    val peers: StateFlow<List<DiscoveredPeer>> = eventHash
        .flatMapLatest { dao.observePeers(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val logs: StateFlow<List<ConnectionLog>> = dao.observeLogs()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running

    fun saveProfile(name: String) = viewModelScope.launch {
        dao.upsertUser(User(myId, name, "CS Student", mySkillMask, "", "", 0xFF6750A4))
        go(Screen.EventJoin)
    }

    fun joinEvent(code: String) = viewModelScope.launch {
        val hash = code.hashCode()
        dao.upsertEvent(Event(code, hash, code))
        eventHash.value = hash
        go(Screen.Nearby)
    }

    fun start() {
        val packet = BlePacket(eventHash.value, myId, mySkillMask, Random.nextInt())
        scanner.start(packet) { hit ->
            val valid = hit.rssi >= RSSI_MIN && hit.packet.eventHash == eventHash.value
            if (valid) {
                viewModelScope.launch {
                    savePeer(hit.packet.userShortId, hit.packet.skillMask, hit.rssi, hit.timestampMs)
                }
            } else {
                println("Hailo rejected: rssi=${hit.rssi} event=${hit.packet.eventHash} mine=${eventHash.value}")
            }
        }
        _running.value = true
    }

    fun stop() {
        scanner.stop()
        _running.value = false
    }

    fun markInterested(id: Long) = viewModelScope.launch { dao.markInterested(id) }

    fun clearPeers() = viewModelScope.launch { dao.clearPeers(eventHash.value) }

    // Demo mode: fake a nearby peer in case RF interference breaks live BLE during the defense
    fun simulatePeer() = viewModelScope.launch {
        savePeer(Random.nextLong(), Skills.UI_UX or Skills.FRONTEND, -60, 0L)
    }

    private suspend fun savePeer(id: Long, skillMask: Int, rssi: Int, time: Long) {
        dao.insertPeerIfNew(DiscoveredPeer(id, eventHash.value, skillMask, rssi, time))
        dao.updatePeerSeen(id, rssi, time)
    }

    override fun onCleared() = scanner.stop()

    private companion object {
        const val RSSI_MIN = -80 // placeholder for the ~15 m threshold; calibrate in field tests
    }
}
