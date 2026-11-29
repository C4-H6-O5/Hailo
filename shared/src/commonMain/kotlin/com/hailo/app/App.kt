package com.hailo.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hailo.app.data.HailoDatabase
import com.hailo.app.exchange.CardExchanger
import com.hailo.app.exchange.ExchangeState
import com.hailo.app.model.Skills
import com.hailo.app.model.cardFromJson
import com.hailo.app.proximity.ProximityScanner

@Composable
fun App(
    db: HailoDatabase,
    scanner: ProximityScanner,
    exchanger: CardExchanger,
    ensurePermissions: (onGranted: () -> Unit) -> Unit
) {
    val vm = viewModel { HailoViewModel(db.dao(), scanner, exchanger) }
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OnboardingScreen(vm: HailoViewModel) {
    val user by vm.user.collectAsState()
    var name by remember(user) { mutableStateOf(user?.fullName ?: "") }
    var role by remember(user) { mutableStateOf(user?.courseOrRole ?: "") }
    var link by remember(user) { mutableStateOf(user?.socialLink ?: "") }
    var bio by remember(user) { mutableStateOf(user?.bio ?: "") }
    var skillMask by remember(user) { mutableStateOf(user?.skillMask ?: Skills.KOTLIN) }

    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("Create your profile", style = MaterialTheme.typography.headlineSmall)
        OutlinedTextField(name, { name = it }, label = { Text("Full name") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(role, { role = it }, label = { Text("Course or role") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(link, { link = it }, label = { Text("LinkedIn / GitHub") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(bio, { bio = it }, label = { Text("Short bio") }, modifier = Modifier.fillMaxWidth())
        Text("Skills", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Skills.all.forEach { (label, bit) ->
                val selected = (skillMask and bit) != 0
                FilterChip(
                    selected = selected,
                    onClick = { skillMask = skillMask xor bit },
                    label = { Text(label) }
                )
            }
        }
        Button(
            onClick = { vm.saveProfile(name, role.ifBlank { "CS Student" }, link, bio, skillMask) },
            enabled = name.isNotBlank()
        ) { Text(if (user != null) "Save" else "Continue") }
    }
}

@Composable
fun EventJoinScreen(vm: HailoViewModel) {
    var code by remember { mutableStateOf("CICS-2026") }
    Text("Join an event", style = MaterialTheme.typography.headlineSmall)
    OutlinedTextField(code, { code = it }, label = { Text("Event code") })
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { vm.joinEvent(code) }) { Text("Join") }
        OutlinedButton(onClick = { vm.editProfile() }) { Text("Edit profile") }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NearbyScreen(vm: HailoViewModel, ensurePermissions: (() -> Unit) -> Unit) {
    val peers by vm.peers.collectAsState()
    val running by vm.running.collectAsState()
    val bleStatus by vm.bleStatus.collectAsState()
    val rejected by vm.rejected.collectAsState()
    Text("Nearby (${peers.size})", style = MaterialTheme.typography.headlineSmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { if (running) vm.stop() else ensurePermissions { vm.start() } }) {
            Text(if (running) "Stop" else "Start")
        }
        OutlinedButton(onClick = { vm.simulatePeer() }) { Text("Simulate peer") }
        OutlinedButton(onClick = { vm.simulateExchange() }) { Text("Simulate exchange") }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { vm.clearPeers() }) { Text("Clear list") }
        OutlinedButton(onClick = { vm.go(Screen.Saved) }) { Text("Saved") }
        OutlinedButton(onClick = { vm.editProfile() }) { Text("Edit profile") }
    }
    Text("Me: #${vm.myIdTail}", style = MaterialTheme.typography.bodySmall)
    Text(
        "BLE: advertising=${bleStatus.advertising} | scan=${bleStatus.scanning} | packets=${bleStatus.packetsSeen}",
        style = MaterialTheme.typography.bodySmall
    )
    Text("Rejected: $rejected", style = MaterialTheme.typography.bodySmall)
    LazyColumn {
        items(peers) { p ->
            ListItem(
                headlineContent = {
                    Text("${Skills.names(p.skillMask).joinToString()} • #${p.userShortId.toString().takeLast(4)}")
                },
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
    val state by vm.exchangeState.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Handshake & card exchange", style = MaterialTheme.typography.headlineSmall)
        when (val s = state) {
            ExchangeState.Idle -> Text("Idle")
            is ExchangeState.Waiting -> Text("Waiting for #${s.peerId.toString().takeLast(4)} to tap Interested")
            is ExchangeState.Connecting -> Text("Connecting...")
            is ExchangeState.Failed -> Text("Failed: ${s.reason}")
            is ExchangeState.Done -> {
                Text(s.card.fullName, style = MaterialTheme.typography.titleMedium)
                if (s.card.courseOrRole.isNotBlank()) Text(s.card.courseOrRole)
                if (s.card.skills.isNotEmpty()) Text("Skills: ${s.card.skills.joinToString()}")
                if (s.card.socialLink.isNotBlank()) Text("Link: ${s.card.socialLink}")
                if (s.card.bio.isNotBlank()) Text("Bio: ${s.card.bio}")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.go(Screen.Nearby) }) { Text("Back to nearby") }
                    OutlinedButton(onClick = { vm.go(Screen.Saved) }) { Text("View saved") }
                }
            }
        }
        if (state !is ExchangeState.Done) {
            Button(onClick = { vm.go(Screen.Nearby) }) { Text("Back") }
        }
    }
}

@Composable
fun SavedScreen(vm: HailoViewModel) {
    val logs by vm.logs.collectAsState()
    Text("Saved cards (${logs.size})", style = MaterialTheme.typography.headlineSmall)
    Button(onClick = {}, enabled = false) { Text("Sync now (stub)") }
    Button(onClick = { vm.go(Screen.Nearby) }) { Text("Back") }
    LazyColumn {
        items(logs) { log ->
            val card = remember(log.cardJson) {
                log.cardJson?.let { runCatching { cardFromJson(it) }.getOrNull() }
            }
            if (card != null) {
                ListItem(
                    headlineContent = { Text(card.fullName) },
                    supportingContent = {
                        Text(listOf(card.courseOrRole, card.skills.joinToString()).filter { it.isNotBlank() }.joinToString(" • "))
                    }
                )
            } else {
                ListItem(headlineContent = { Text("Peer ${log.peerShortId}") })
            }
        }
    }
}
