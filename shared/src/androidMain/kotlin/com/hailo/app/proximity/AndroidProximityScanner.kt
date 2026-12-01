package com.hailo.app.proximity

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.*
import android.content.Context
import android.util.Log
import com.hailo.app.model.BlePacket
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

@SuppressLint("MissingPermission") // permissions are requested in MainActivity
class AndroidProximityScanner(context: Context) : ProximityScanner {

    private val adapter = context.applicationContext.getSystemService(BluetoothManager::class.java)?.adapter
    private var scanCallback: ScanCallback? = null
    private var activeScanSettings: ScanSettings? = null
    private var activeAdvertiseSettings: AdvertiseSettings? = null
    private var activeAdvertiseData: AdvertiseData? = null
    private var scanPaused = false

    private val _status = MutableStateFlow(BleStatus())
    override val status: StateFlow<BleStatus> = _status

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
            Log.d(TAG, "Advertising started")
            _status.update { it.copy(advertising = "ok") }
        }
        override fun onStartFailure(errorCode: Int) {
            Log.e(TAG, "Advertising FAILED: $errorCode")
            _status.update { it.copy(advertising = "FAILED($errorCode)") }
        }
    }

    override fun start(myPacket: BlePacket, onHit: (ScanHit) -> Unit) {
        scanPaused = false
        _status.update { it.copy(packetsSeen = 0) }
        val advertiser = adapter?.bluetoothLeAdvertiser
        val scanner = adapter?.bluetoothLeScanner
        if (adapter?.isEnabled != true || advertiser == null || scanner == null) {
            Log.e(TAG, "Bluetooth off or BLE advertising unsupported " +
                "(enabled=${adapter?.isEnabled}, advertiser=${advertiser != null})")
            _status.update {
                it.copy(
                    advertising = "off",
                    scanning = "off: Bluetooth disabled or BLE unsupported"
                )
            }
            return
        }

        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .setConnectable(false)
            .build()
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .setIncludeTxPowerLevel(false)
            .addManufacturerData(COMPANY_ID, myPacket.toBytes())
            .build()
        activeAdvertiseSettings = settings
        activeAdvertiseData = data
        advertiser.startAdvertising(settings, data, advertiseCallback)

        // No hardware filter: some chips handle empty-payload filters badly.
        // We filter by manufacturer ID in the callback instead.
        val scanSettings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_BALANCED)
            .build()
        activeScanSettings = scanSettings
        scanCallback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val bytes = result.scanRecord?.getManufacturerSpecificData(COMPANY_ID) ?: return
                val packet = BlePacket.fromBytes(bytes) ?: return
                _status.update { it.copy(packetsSeen = it.packetsSeen + 1) }
                Log.d(TAG, "Hailo packet: rssi=${result.rssi} event=${packet.eventHash}")
                onHit(ScanHit(packet, result.rssi, System.currentTimeMillis()))
            }

            override fun onScanFailed(errorCode: Int) {
                Log.e(TAG, "Scan FAILED: $errorCode")
                _status.update { it.copy(scanning = "FAILED($errorCode)") }
            }
        }
        scanner.startScan(null, scanSettings, scanCallback)
        _status.update { it.copy(scanning = "ok") }
        Log.d(TAG, "Scan started")
    }

    override fun setScanPaused(paused: Boolean) {
        if (scanPaused == paused) return
        val cb = scanCallback ?: return
        val scanner = adapter?.bluetoothLeScanner ?: return
        val advertiser = adapter.bluetoothLeAdvertiser
        scanPaused = paused
        if (paused) {
            runCatching { scanner.stopScan(cb) }
            runCatching { advertiser?.stopAdvertising(advertiseCallback) }
            _status.update { it.copy(advertising = "paused", scanning = "paused (handshake)") }
            Log.d(TAG, "BLE scan+advertise paused for Nearby handshake")
        } else if (adapter.isEnabled) {
            val advSettings = activeAdvertiseSettings
            val advData = activeAdvertiseData
            if (advertiser != null && advSettings != null && advData != null) {
                runCatching { advertiser.startAdvertising(advSettings, advData, advertiseCallback) }
            }
            activeScanSettings?.let { runCatching { scanner.startScan(null, it, cb) } }
            _status.update { it.copy(scanning = "ok") }
            Log.d(TAG, "BLE scan+advertise resumed")
        }
    }

    override fun stop() {
        scanPaused = false
        activeScanSettings = null
        activeAdvertiseSettings = null
        activeAdvertiseData = null
        adapter?.bluetoothLeAdvertiser?.stopAdvertising(advertiseCallback)
        scanCallback?.let { adapter?.bluetoothLeScanner?.stopScan(it) }
        scanCallback = null
        _status.value = BleStatus()
    }

    private companion object {
        const val TAG = "Hailo"
        const val COMPANY_ID = 0xFFFF // reserved for testing
    }
}
