package com.hailo.app.proximity

import com.hailo.app.model.BlePacket
import kotlinx.coroutines.flow.StateFlow

data class ScanHit(val packet: BlePacket, val rssi: Int, val timestampMs: Long)

data class BleStatus(
    val advertising: String = "idle",  // "idle" | "ok" | "FAILED(n)"
    val scanning: String = "idle",     // "idle" | "ok" | "FAILED(n)" | "off: <reason>"
    val packetsSeen: Int = 0
)

interface ProximityScanner {
    val status: StateFlow<BleStatus>
    fun start(myPacket: BlePacket, onHit: (ScanHit) -> Unit)
    fun setScanPaused(paused: Boolean) {}
    fun stop()
}
