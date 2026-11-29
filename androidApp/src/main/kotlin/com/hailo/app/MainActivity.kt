package com.hailo.app

import android.Manifest
import android.bluetooth.BluetoothManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import com.hailo.app.data.buildDatabase
import com.hailo.app.data.getDatabaseBuilder
import com.hailo.app.exchange.AndroidCardExchanger
import com.hailo.app.proximity.AndroidProximityScanner

class MainActivity : ComponentActivity() {
    private var onGranted: (() -> Unit)? = null

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            if (result.values.all { it }) {
                if (areRadiosEnabled()) onGranted?.invoke()
                else Toast.makeText(this, "Turn on Bluetooth and Wi-Fi", Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(this, "Nearby devices permission is required", Toast.LENGTH_LONG).show()
            }
        }

    private val db by lazy { buildDatabase(getDatabaseBuilder(this)) }
    private val scanner by lazy { AndroidProximityScanner(this) }
    private val exchanger by lazy { AndroidCardExchanger(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            App(db, scanner, exchanger) { granted ->
                onGranted = granted
                permissionLauncher.launch(requiredPermissions())
            }
        }
    }

    private fun areRadiosEnabled(): Boolean {
        val btOn = getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true
        val wifiOn = applicationContext.getSystemService(WifiManager::class.java)?.isWifiEnabled == true
        return btOn && wifiOn
    }

    private fun requiredPermissions(): Array<String> = when {
        Build.VERSION.SDK_INT >= 33 -> arrayOf(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_ADVERTISE,
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.NEARBY_WIFI_DEVICES,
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
