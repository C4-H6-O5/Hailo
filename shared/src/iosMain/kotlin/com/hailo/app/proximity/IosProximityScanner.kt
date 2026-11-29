package com.hailo.app.proximity

import com.hailo.app.model.BlePacket

class IosProximityScanner : ProximityScanner {
    override fun start(myPacket: BlePacket, onHit: (ScanHit) -> Unit) {
        // TODO: CoreBluetooth advertising and scanning
    }

    override fun stop() {}
}
