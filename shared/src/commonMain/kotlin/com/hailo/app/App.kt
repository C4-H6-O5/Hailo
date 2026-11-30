package com.hailo.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import com.hailo.app.data.DiscoveredPeer
import kotlin.math.cos
import kotlin.math.sin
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
    val bleStatus by vm.bleStatus.collectAsState()
    val rejected by vm.rejected.collectAsState()
    val exchangeState by vm.exchangeState.collectAsState()

    var demoSheetOpen by rememberSaveable { mutableStateOf(false) }
    var previewExchange by remember { mutableStateOf<ExchangeState?>(null) }

    LaunchedEffect(exchangeState) {
        if (exchangeState is ExchangeState.Connecting || exchangeState is ExchangeState.Done) {
            previewExchange = null
        }
    }

    HailoTheme {
        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
            Column(Modifier.safeContentPadding().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                HailoTopBar(onOpenDemoTools = { demoSheetOpen = true })

                val activePreview = previewExchange
                if (activePreview != null) {
                    HandshakeScreen(
                        vm = vm,
                        previewState = activePreview,
                        onDismissPreview = { previewExchange = null },
                    )
                } else {
                    when (screen) {
                        Screen.Onboarding -> OnboardingScreen(vm)
                        Screen.EventJoin -> EventJoinScreen(vm)
                        Screen.Nearby -> NearbyScreen(vm, ensurePermissions)
                        Screen.Handshake -> HandshakeScreen(vm)
                        Screen.Saved -> SavedScreen(vm)
                    }
                }
            }

            if (demoSheetOpen) {
                DemoToolsSheet(
                    myIdTail = vm.myIdTail,
                    bleStatus = bleStatus,
                    rejected = rejected,
                    activePreview = previewExchange,
                    onSimulatePeer = {
                        vm.simulatePeer()
                        demoSheetOpen = false
                    },
                    onSimulateExchange = {
                        previewExchange = null
                        demoSheetOpen = false
                        vm.simulateExchange()
                    },
                    onClearPeers = {
                        vm.clearPeers()
                        demoSheetOpen = false
                    },
                    onPreviewHandshake = { state ->
                        previewExchange = state
                        demoSheetOpen = false
                    },
                    onClearPreview = {
                        previewExchange = null
                        demoSheetOpen = false
                    },
                    onDismiss = { demoSheetOpen = false },
                )
            }
        }
    }
}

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
        Text("Make your card.", style = MaterialTheme.typography.headlineMedium)
        Text("Built to make your network grow.")
        var style by rememberSaveable { mutableStateOf(CardStyle.Black.name) }
        Badge(name.ifBlank { "Your name" }, role, Skills.names(skillMask), CardStyle.valueOf(style))
        Text("Preview color", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CardStyle.entries.forEach { choice ->
                FilterChip(selected = style == choice.name, onClick = { style = choice.name }, label = { Text(choice.name) })
            }
        }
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
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Badge("Event invitation", "Use the same code as the people you want to meet.", emptyList())
    Text("Join your event.", style = MaterialTheme.typography.headlineSmall)
    OutlinedTextField(code, { code = it }, label = { Text("Event code") })
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(enabled = code.isNotBlank(), onClick = { vm.joinEvent(code.trim()) }) { Text("Join") }
        OutlinedButton(onClick = { vm.editProfile() }) { Text("Edit profile") }
    }
    }
}

@Composable
fun NearbyScreen(vm: HailoViewModel, ensurePermissions: (() -> Unit) -> Unit) {
    val peers by vm.peers.collectAsState()
    val running by vm.running.collectAsState()

    var radar by rememberSaveable { mutableStateOf(true) }
    val exchange by vm.exchangeState.collectAsState()
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
        item {
            Text("Nearby", style = MaterialTheme.typography.headlineMedium)
            Text("${peers.size} peers · " + if (running) "Discovery active" else "Discovery paused")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(onClick = { if (running) vm.stop() else ensurePermissions { vm.start() } }) {
                    Text(if (running) "Stop discovery" else "Start discovery")
                }
                OutlinedButton(onClick = { vm.go(Screen.Saved) }) { Text("Connections") }
                TextButton(onClick = vm::editProfile) { Text("My profile") }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(radar, { radar = true }, { Text("Radar") })
                FilterChip(!radar, { radar = false }, { Text("List") })
            }
            if (radar) SignalRadar(peers)
            Text("Choose Interested to share your card if the other person agrees too.")
            when (val state = exchange) {
                is ExchangeState.Waiting -> Text("Waiting for #${state.peerId.toString().takeLast(4)}")
                is ExchangeState.Failed -> Text("Exchange interrupted · ${state.reason}")
                else -> Unit
            }
            if (peers.isEmpty()) Text(if (running) "Nobody nearby yet" else "Start discovery to find event peers.")
        }
        items(peers, key = { it.userShortId }) { peer ->
            val connect = { vm.markInterested(peer.userShortId); Unit }
            Card(Modifier.fillMaxWidth().pointerInput(peer.userShortId, peer.interested) {
                var distance = 0f
                detectHorizontalDragGestures(
                    onDragStart = { distance = 0f },
                    onDragEnd = { if (distance > 72.dp.toPx() && !peer.interested) connect() }
                ) { _, dx -> distance += dx }
            }) {
                Column(Modifier.padding(14.dp)) {
                    Text("#${peer.userShortId.toString().takeLast(4)} · ${signalLabel(peer)}", style = MaterialTheme.typography.titleMedium)
                    Text(Skills.names(peer.skillMask).joinToString(" · ").ifEmpty { "No skills listed" })
                    TextButton(onClick = connect, enabled = !peer.interested) {
                        Text(if (peer.interested) "Interest sent" else "Interested")
                    }
                }
            }
        }
    }
}

private fun signalLabel(peer: DiscoveredPeer) = when {
    peer.lastSeen == 0L -> "Demo peer"
    peer.rssi >= -55 -> "Very close"
    peer.rssi >= -69 -> "Near"
    else -> "Far"
}

@Composable
private fun SignalRadar(peers: List<DiscoveredPeer>) {
    val rings = MaterialTheme.colorScheme.outline
    val signal = MaterialTheme.colorScheme.secondary
    val me = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxWidth().height(168.dp)) {
        val radius = size.minDimension * .44f
        for (i in 1..3) drawCircle(rings, radius * i / 3, style = Stroke(1.dp.toPx()))
        drawCircle(me, 5.dp.toPx())
        for (peer in peers) {
            val angle = (peer.userShortId % 360) * kotlin.math.PI / 180
            val range = when (signalLabel(peer)) { "Very close" -> .26f; "Near" -> .58f; else -> .92f }
            drawCircle(signal, 4.dp.toPx(), center + Offset(cos(angle).toFloat(), sin(angle).toFloat()) * (radius * range))
        }
    }
}

@Composable
fun HandshakeScreen(
    vm: HailoViewModel,
    previewState: ExchangeState? = null,
    onDismissPreview: (() -> Unit)? = null,
) {
    val state by vm.exchangeState.collectAsState()
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (previewState != null) {
            Text(
                text = "UI preview (local state only)",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.secondary,
            )
        }
        when (val current = previewState ?: state) {
            ExchangeState.Idle -> Text("Ready for an introduction")
            is ExchangeState.Waiting -> {
                Text("Waiting for #${current.peerId.toString().takeLast(4)}")
                LinearProgressIndicator()
            }
            is ExchangeState.Connecting -> {
                Text("Connecting to #${current.peerId.toString().takeLast(4)}…")
                LinearProgressIndicator()
            }
            is ExchangeState.Failed -> {
                Text("Exchange interrupted")
                Text(current.reason)
                Text("NFC fallback · planned", style = MaterialTheme.typography.labelMedium)
            }
            is ExchangeState.Done -> {
                Text("Connected!", style = MaterialTheme.typography.headlineMedium)
                ReceivedProfile(current.card)
                Text("Connection saved on this phone.")
                Button(onClick = { vm.go(Screen.Saved) }) { Text("View connections") }
            }
        }
        OutlinedButton(onClick = { onDismissPreview?.invoke() ?: vm.go(Screen.Nearby) }) {
            Text("Back to nearby")
        }
    }
}

@Composable
fun SavedScreen(vm: HailoViewModel) {
    val logs by vm.logs.collectAsState()
    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
        item {
            Text("Connections", style = MaterialTheme.typography.headlineMedium)
            Text("Saved on this phone · ${logs.size}")
            Button(onClick = {}, enabled = false) { Text("Sync now") }
            OutlinedButton(onClick = { vm.go(Screen.Nearby) }) { Text("Back to nearby") }
            if (logs.isEmpty()) Text("Your first introduction will appear here after you both share cards.")
        }
        items(logs, key = { it.id }) { log ->
            val card = remember(log.cardJson) { log.cardJson?.let { runCatching { cardFromJson(it) }.getOrNull() } }
            if (card == null) Text("Peer #${log.peerShortId.toString().takeLast(4)}")
            else ReceivedProfile(card)
        }
    }
}
