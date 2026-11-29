package com.hailo.app.proximity

import com.hailo.app.model.BlePacket

data class ScanHit(val packet: BlePacket, val rssi: Int, val timestampMs: Long)

interface ProximityScanner {
    fun start(myPacket: BlePacket, onHit: (ScanHit) -> Unit)
    fun stop()
}
