package com.hailo.app

import androidx.compose.ui.window.ComposeUIViewController
import com.hailo.app.data.buildDatabase
import com.hailo.app.data.getDatabaseBuilder
import com.hailo.app.proximity.IosProximityScanner

private val db by lazy { buildDatabase(getDatabaseBuilder()) }

fun MainViewController() = ComposeUIViewController {
    App(db, IosProximityScanner()) { onGranted -> onGranted() }
}
