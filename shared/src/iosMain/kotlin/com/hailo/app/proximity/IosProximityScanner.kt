package com.hailo.app.proximity

import com.hailo.app.model.BlePacket
import kotlinx.coroutines.flow.MutableStateFlow

class IosProximityScanner : ProximityScanner {
    override val status = MutableStateFlow(BleStatus("n/a", "n/a"))

    override fun start(
        myPacket: BlePacket,
        eventKey: ByteArray?,
        myName: String,
        onHit: (ScanHit) -> Unit,
    ) {
        // TODO: CoreBluetooth advertising and scanning
    }

    override fun stop() {}
}
