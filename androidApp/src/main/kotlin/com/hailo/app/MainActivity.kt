package com.hailo.app

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import com.hailo.app.data.buildDatabase
import com.hailo.app.data.getDatabaseBuilder
import com.hailo.app.proximity.AndroidProximityScanner

class MainActivity : ComponentActivity() {
    private var onGranted: (() -> Unit)? = null

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            if (result.values.all { it }) onGranted?.invoke()
        }

    private val db by lazy { buildDatabase(getDatabaseBuilder(this)) }
    private val scanner by lazy { AndroidProximityScanner(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            App(db, scanner) { granted ->
                onGranted = granted
                val perms = if (Build.VERSION.SDK_INT >= 31) arrayOf(
                    Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_ADVERTISE,
                    Manifest.permission.BLUETOOTH_CONNECT
                ) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
                permissionLauncher.launch(perms)
            }
        }
    }
}
