package com.hailo.app.proximity

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.*
import android.content.Context
import android.util.Log
import com.hailo.app.model.BlePacket

@SuppressLint("MissingPermission") // permissions are requested in MainActivity
class AndroidProximityScanner(context: Context) : ProximityScanner {

    private val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
    private var scanCallback: ScanCallback? = null

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
            Log.d(TAG, "Advertising started")
        }
        override fun onStartFailure(errorCode: Int) {
            Log.e(TAG, "Advertising FAILED: $errorCode")
        }
    }

    override fun start(myPacket: BlePacket, onHit: (ScanHit) -> Unit) {
        val advertiser = adapter?.bluetoothLeAdvertiser
        val scanner = adapter?.bluetoothLeScanner
        if (adapter?.isEnabled != true || advertiser == null || scanner == null) {
            Log.e(TAG, "Bluetooth off or BLE advertising unsupported " +
                "(enabled=${adapter?.isEnabled}, advertiser=${advertiser != null})")
            return
        }

        // Test-friendly settings. Switch to battery-aware modes later.
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .setConnectable(false)
            .build()
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .setIncludeTxPowerLevel(false)
            .addManufacturerData(COMPANY_ID, myPacket.toBytes())
            .build()
        advertiser.startAdvertising(settings, data, advertiseCallback)

        // No hardware filter: some chips handle empty-payload filters badly.
        // We filter by manufacturer ID in the callback instead.
        val scanSettings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        scanCallback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val bytes = result.scanRecord?.getManufacturerSpecificData(COMPANY_ID) ?: return
                val packet = BlePacket.fromBytes(bytes) ?: return
                Log.d(TAG, "Hailo packet: rssi=${result.rssi} event=${packet.eventHash}")
                onHit(ScanHit(packet, result.rssi, System.currentTimeMillis()))
            }

            override fun onScanFailed(errorCode: Int) {
                Log.e(TAG, "Scan FAILED: $errorCode")
            }
        }
        scanner.startScan(null, scanSettings, scanCallback)
        Log.d(TAG, "Scan started")
    }

    override fun stop() {
        adapter?.bluetoothLeAdvertiser?.stopAdvertising(advertiseCallback)
        scanCallback?.let { adapter?.bluetoothLeScanner?.stopScan(it) }
        scanCallback = null
    }

    private companion object {
        const val TAG = "Hailo"
        const val COMPANY_ID = 0xFFFF // reserved for testing
    }
}
