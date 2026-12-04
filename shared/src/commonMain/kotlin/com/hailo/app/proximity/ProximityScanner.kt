package com.hailo.app.proximity

import com.hailo.app.model.BlePacket
import kotlinx.coroutines.flow.StateFlow

data class ScanHit(
    val packet: BlePacket,
    val rssi: Int,
    val timestampMs: Long,
)

data class BleStatus(
    val advertising: String = "idle",  // "idle" | "ok" | "paused" | "FAILED(n)"
    val scanning: String = "idle",     // "idle" | "ok" | "paused (handshake)" | "FAILED(n)" | "off: <reason>"
    val packetsSeen: Int = 0,
    val packetsRejected: Int = 0,
)

interface ProximityScanner {
    val status: StateFlow<BleStatus>
    fun start(
        myPacket: BlePacket,
        eventSecret: String,
        onHit: (ScanHit) -> Unit,
    )
    fun setScanPaused(paused: Boolean) {}
    suspend fun sendInterestBurst(targetPeerId: Long, durationMs: Long = 2_000L) {}
    fun stop()
}
