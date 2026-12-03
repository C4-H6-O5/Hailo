package com.hailo.app

import androidx.compose.ui.window.ComposeUIViewController
import com.hailo.app.cloud.IosAuthClient
import com.hailo.app.cloud.IosEventAuthClient
import com.hailo.app.cloud.IosSyncManager
import com.hailo.app.data.buildDatabase
import com.hailo.app.data.getDatabaseBuilder
import com.hailo.app.exchange.IosCardExchanger
import com.hailo.app.exchange.IosNfcExchanger
import com.hailo.app.notify.IosNotifier
import com.hailo.app.proximity.IosProximityScanner

private val db by lazy { buildDatabase(getDatabaseBuilder()) }

fun MainViewController() = ComposeUIViewController {
    App(
        db = db,
        scanner = IosProximityScanner(),
        exchanger = IosCardExchanger(),
        notifier = IosNotifier(),
        nfcExchanger = IosNfcExchanger(),
        eventAuth = IosEventAuthClient(),
        syncManager = IosSyncManager(),
        authClient = IosAuthClient(),
    ) { onGranted -> onGranted() }
}
