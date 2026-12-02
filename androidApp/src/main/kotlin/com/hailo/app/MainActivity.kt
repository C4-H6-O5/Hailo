package com.hailo.app

import android.Manifest
import android.bluetooth.BluetoothManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import com.hailo.app.cloud.AndroidEventAuthClient
import com.hailo.app.cloud.AndroidSyncManager
import com.hailo.app.data.buildDatabase
import com.hailo.app.data.getDatabaseBuilder
import com.hailo.app.exchange.AndroidCardExchanger
import com.hailo.app.exchange.AndroidNfcExchanger
import com.hailo.app.notify.AndroidNotifier
import com.hailo.app.proximity.AndroidProximityScanner

class MainActivity : ComponentActivity() {
    private var onGranted: (() -> Unit)? = null

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            val requiredGranted = result
                .filterKeys { Build.VERSION.SDK_INT < 33 || it != Manifest.permission.POST_NOTIFICATIONS }
                .values
                .all { it }
            if (requiredGranted) {
                if (isBluetoothEnabled()) onGranted?.invoke()
                else Toast.makeText(this, "Turn on Bluetooth", Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(this, "Nearby devices permission is required", Toast.LENGTH_LONG).show()
            }
        }

    private val db by lazy { buildDatabase(getDatabaseBuilder(this)) }
    private val scanner by lazy { AndroidProximityScanner(this) }
    private val exchanger by lazy { AndroidCardExchanger(this) }
    private val notifier by lazy { AndroidNotifier(this) }
    private val nfcExchanger by lazy { AndroidNfcExchanger(this) }
    private val eventAuth by lazy { AndroidEventAuthClient() }
    private val syncManager by lazy { AndroidSyncManager(this, db.dao()) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            App(
                db = db,
                scanner = scanner,
                exchanger = exchanger,
                notifier = notifier,
                nfcExchanger = nfcExchanger,
                eventAuth = eventAuth,
                syncManager = syncManager,
            ) { granted ->
                onGranted = granted
                permissionLauncher.launch(requiredPermissions())
            }
        }
    }

    override fun onResume() {
        super.onResume()
        nfcExchanger.onActivityResume()
    }

    override fun onPause() {
        nfcExchanger.onActivityPause()
        super.onPause()
    }

    private fun isBluetoothEnabled(): Boolean =
        getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true

    private fun requiredPermissions(): Array<String> = when {
        Build.VERSION.SDK_INT >= 33 -> arrayOf(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_ADVERTISE,
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.NEARBY_WIFI_DEVICES,
            Manifest.permission.POST_NOTIFICATIONS,
        )
        Build.VERSION.SDK_INT >= 31 -> arrayOf(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_ADVERTISE,
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.ACCESS_FINE_LOCATION,
        )
        else -> arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }
}
