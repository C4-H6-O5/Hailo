package com.hailo.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hailo.app.data.HailoDatabase
import com.hailo.app.model.Skills
import com.hailo.app.proximity.ProximityScanner

@Composable
fun App(
    db: HailoDatabase,
    scanner: ProximityScanner,
    ensurePermissions: (onGranted: () -> Unit) -> Unit
) {
    val vm = viewModel { HailoViewModel(db.dao(), scanner) }
    val screen by vm.screen.collectAsState()

    MaterialTheme {
        Column(Modifier.fillMaxSize().safeContentPadding().padding(16.dp)) {
            when (screen) {
                Screen.Onboarding -> OnboardingScreen(vm)
                Screen.EventJoin -> EventJoinScreen(vm)
                Screen.Nearby -> NearbyScreen(vm, ensurePermissions)
                Screen.Handshake -> HandshakeScreen(vm)
                Screen.Saved -> SavedScreen(vm)
            }
        }
    }
}

@Composable
fun OnboardingScreen(vm: HailoViewModel) {
    var name by remember { mutableStateOf("") }
    Text("Create your profile", style = MaterialTheme.typography.headlineSmall)
    OutlinedTextField(name, { name = it }, label = { Text("Full name") })
    Button(onClick = { vm.saveProfile(name) }, enabled = name.isNotBlank()) { Text("Continue") }
}

@Composable
fun EventJoinScreen(vm: HailoViewModel) {
    var code by remember { mutableStateOf("CICS-2026") }
    Text("Join an event", style = MaterialTheme.typography.headlineSmall)
    OutlinedTextField(code, { code = it }, label = { Text("Event code") })
    Button(onClick = { vm.joinEvent(code) }) { Text("Join") }
}

@Composable
fun NearbyScreen(vm: HailoViewModel, ensurePermissions: (() -> Unit) -> Unit) {
    val peers by vm.peers.collectAsState()
    val running by vm.running.collectAsState()
    Text("Nearby (${peers.size})", style = MaterialTheme.typography.headlineSmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { if (running) vm.stop() else ensurePermissions { vm.start() } }) {
            Text(if (running) "Stop" else "Start")
        }
        OutlinedButton(onClick = { vm.simulatePeer() }) { Text("Simulate peer") }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { vm.clearPeers() }) { Text("Clear list") }
        OutlinedButton(onClick = { vm.go(Screen.Saved) }) { Text("Saved") }
    }
    LazyColumn {
        items(peers) { p ->
            ListItem(
                headlineContent = { Text(Skills.names(p.skillMask).joinToString()) },
                supportingContent = { Text("RSSI ${p.rssi} dBm" + if (p.interested) " • interested" else "") },
                trailingContent = {
                    TextButton(onClick = { vm.markInterested(p.userShortId) }) { Text("Interested") }
                }
            )
        }
    }
}

@Composable
fun HandshakeScreen(vm: HailoViewModel) {
    Text("Handshake & card exchange", style = MaterialTheme.typography.headlineSmall)
    Text("TODO: transfer progress")
    Button(onClick = { vm.go(Screen.Nearby) }) { Text("Back") }
}

@Composable
fun SavedScreen(vm: HailoViewModel) {
    val logs by vm.logs.collectAsState()
    Text("Saved cards (${logs.size})", style = MaterialTheme.typography.headlineSmall)
    Button(onClick = {}, enabled = false) { Text("Sync now (stub)") }
    Button(onClick = { vm.go(Screen.Nearby) }) { Text("Back") }
    LazyColumn { items(logs) { ListItem(headlineContent = { Text("Peer ${it.peerShortId}") }) } }
}
