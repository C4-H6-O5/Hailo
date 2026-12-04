package com.hailo.app.proximity

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.*
import android.content.Context
import android.util.Log
import com.hailo.app.model.BlePacket
import com.hailo.app.security.BlePayloadCipher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@SuppressLint("MissingPermission") // permissions are requested in MainActivity
class AndroidProximityScanner(context: Context) : ProximityScanner {

    private val appContext = context.applicationContext
    private val adapter = appContext.getSystemService(BluetoothManager::class.java)?.adapter
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var scanCallback: ScanCallback? = null
    private var activeScanSettings: ScanSettings? = null
    private var activeAdvertiseSettings: AdvertiseSettings? = null
    private var activeAdvertiseData: AdvertiseData? = null
    private var activeEventKey: BlePayloadCipher.EventKey? = null
    private var activeMyPacket: BlePacket? = null
    private var rotationJob: Job? = null
    @Volatile private var scanPaused = false
    @Volatile private var burstingInterest = false

    private val _status = MutableStateFlow(BleStatus())
    override val status: StateFlow<BleStatus> = _status

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
            Log.d(TAG, "Advertising started (encrypted 24B)")
            _status.update { it.copy(advertising = "ok") }
        }

        override fun onStartFailure(errorCode: Int) {
            Log.e(TAG, "Advertising FAILED: $errorCode")
            _status.update { it.copy(advertising = "FAILED($errorCode)") }
        }
    }

    override fun start(
        myPacket: BlePacket,
        eventSecret: String,
        onHit: (ScanHit) -> Unit,
    ) {
        stopInternal(stopForeground = false)
        scanPaused = false
        _status.value = BleStatus()

        val advertiser = adapter?.bluetoothLeAdvertiser
        val scanner = adapter?.bluetoothLeScanner
        if (adapter?.isEnabled != true || advertiser == null || scanner == null) {
            Log.e(
                TAG,
                "Bluetooth off or BLE advertising unsupported " +
                    "(enabled=${adapter?.isEnabled}, advertiser=${advertiser != null})",
            )
            _status.update {
                it.copy(
                    advertising = "off",
                    scanning = "off: Bluetooth disabled or BLE unsupported",
                )
            }
            return
        }

        val eventKey = BlePayloadCipher.deriveEventKey(eventSecret)
        activeEventKey = eventKey
        activeMyPacket = myPacket

        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .setConnectable(false)
            .build()
        val data = buildAdvertiseData(eventKey, myPacket)
        activeAdvertiseSettings = settings
        activeAdvertiseData = data
        advertiser.startAdvertising(settings, data, advertiseCallback)

        // Rotate the 40-bit CSPRNG BLE nonce every 12 minutes (within 10-15 min spec) to prevent passive tracking.
        rotationJob = scope.launch {
            while (isActive) {
                delay(NONCE_ROTATION_INTERVAL_MS)
                if (scanPaused || adapter.isEnabled != true) continue
                val key = activeEventKey ?: break
                val pkt = activeMyPacket ?: break
                val advSettings = activeAdvertiseSettings ?: break
                val freshData = buildAdvertiseData(key, pkt)
                activeAdvertiseData = freshData
                runCatching { advertiser.stopAdvertising(advertiseCallback) }
                runCatching { advertiser.startAdvertising(advSettings, freshData, advertiseCallback) }
                Log.d(TAG, "Rotated BLE advertisement nonce")
            }
        }

        // Low-latency scan catches short encrypted interest bursts within ~200ms while discovery is active.
        val scanSettings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        activeScanSettings = scanSettings
        scanCallback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val record = result.scanRecord ?: return
                val bytes = record.getManufacturerSpecificData(COMPANY_ID) ?: return
                val packet = BlePayloadCipher.decrypt(eventKey, bytes)
                if (packet == null) {
                    _status.update { it.copy(packetsRejected = it.packetsRejected + 1) }
                    return
                }
                if (packet.userShortId == myPacket.userShortId) return
                _status.update { it.copy(packetsSeen = it.packetsSeen + 1) }
                Log.d(TAG, "Hailo packet verified: rssi=${result.rssi} peer=#${packet.userShortId.toString().takeLast(4)}")
                onHit(ScanHit(packet, result.rssi, System.currentTimeMillis()))
            }

            override fun onScanFailed(errorCode: Int) {
                Log.e(TAG, "Scan FAILED: $errorCode")
                _status.update { it.copy(scanning = "FAILED($errorCode)") }
            }
        }
        scanner.startScan(null, scanSettings, scanCallback)
        HailoForegroundService.start(appContext)
        _status.update { it.copy(scanning = "ok") }
        Log.d(TAG, "Encrypted BLE scan started")
    }

    override fun setScanPaused(paused: Boolean) {
        if (scanPaused == paused) return
        val cb = scanCallback ?: return
        val scanner = adapter?.bluetoothLeScanner ?: return
        val advertiser = adapter.bluetoothLeAdvertiser
        scanPaused = paused
        if (paused) {
            runCatching { scanner.stopScan(cb) }
            if (!burstingInterest) {
                runCatching { advertiser?.stopAdvertising(advertiseCallback) }
            }
            _status.update { it.copy(advertising = "paused", scanning = "paused (handshake)") }
            Log.d(TAG, "BLE scan+advertise paused for Nearby handshake")
        } else if (adapter.isEnabled) {
            val advSettings = activeAdvertiseSettings
            val key = activeEventKey
            val pkt = activeMyPacket
            if (advertiser != null && advSettings != null && key != null && pkt != null) {
                val freshData = buildAdvertiseData(key, pkt)
                activeAdvertiseData = freshData
                runCatching { advertiser.startAdvertising(advSettings, freshData, advertiseCallback) }
            }
            activeScanSettings?.let { runCatching { scanner.startScan(null, it, cb) } }
            _status.update { it.copy(scanning = "ok") }
            Log.d(TAG, "BLE scan+advertise resumed")
        }
    }

    override suspend fun sendInterestBurst(targetPeerId: Long, durationMs: Long) {
        val btAdapter = adapter ?: return
        val advertiser = btAdapter.bluetoothLeAdvertiser ?: return
        val key = activeEventKey ?: return
        val pkt = activeMyPacket ?: return
        if (!btAdapter.isEnabled) return

        // Pause BLE scanning first so radio focuses on broadcasting the encrypted interest tag.
        burstingInterest = true
        scanPaused = true
        scanCallback?.let { cb -> runCatching { btAdapter.bluetoothLeScanner?.stopScan(cb) } }
        runCatching { advertiser.stopAdvertising(advertiseCallback) }

        val taggedPacket = pkt.copy(
            skillMask = BlePacket.packSkillAndInterest(pkt.pureSkillMask, targetPeerId),
        )
        val burstSettings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .setConnectable(false)
            .build()
        val burstData = buildAdvertiseData(key, taggedPacket)
        try {
            runCatching { advertiser.startAdvertising(burstSettings, burstData, advertiseCallback) }
            Log.d(TAG, "Encrypted BLE interest burst -> #${targetPeerId.toString().takeLast(4)} (${durationMs}ms)")
            delay(durationMs)
        } finally {
            runCatching { advertiser.stopAdvertising(advertiseCallback) }
            burstingInterest = false
        }
    }

    override fun stop() {
        stopInternal(stopForeground = true)
        _status.value = BleStatus()
    }

    private fun stopInternal(stopForeground: Boolean) {
        rotationJob?.cancel()
        rotationJob = null
        scanPaused = false
        activeScanSettings = null
        activeAdvertiseSettings = null
        activeAdvertiseData = null
        activeEventKey = null
        activeMyPacket = null
        runCatching { adapter?.bluetoothLeAdvertiser?.stopAdvertising(advertiseCallback) }
        scanCallback?.let { cb -> runCatching { adapter?.bluetoothLeScanner?.stopScan(cb) } }
        scanCallback = null
        if (stopForeground) {
            HailoForegroundService.stop(appContext)
        }
    }

    private fun buildAdvertiseData(
        eventKey: BlePayloadCipher.EventKey,
        packet: BlePacket,
    ): AdvertiseData {
        val encrypted = BlePayloadCipher.encrypt(eventKey, packet)
        return AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .setIncludeTxPowerLevel(false)
            .addManufacturerData(COMPANY_ID, encrypted)
            .build()
    }

    private companion object {
        const val TAG = "Hailo"
        const val COMPANY_ID = 0xFFFF // reserved for testing
        const val NONCE_ROTATION_INTERVAL_MS = 12L * 60_000L // 12 min (spec: 10–15 min)
    }
}
