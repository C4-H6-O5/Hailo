package com.hailo.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hailo.app.cloud.AuthClient
import com.hailo.app.cloud.EventAuthClient
import com.hailo.app.cloud.SyncManager
import com.hailo.app.cloud.SyncState
import com.hailo.app.data.DiscoveredPeer
import com.hailo.app.data.HailoDatabase
import com.hailo.app.exchange.CardExchanger
import com.hailo.app.exchange.ExchangeState
import com.hailo.app.exchange.NfcExchanger
import com.hailo.app.exchange.NfcState
import com.hailo.app.model.Skills
import com.hailo.app.model.cardFromJson
import com.hailo.app.model.sanitizeHttpsLink
import com.hailo.app.notify.Notifier
import com.hailo.app.proximity.ProximityScanner
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

private enum class AuthStep { Welcome, Login, SignUp, CardForm }
private enum class EventFlowMode { Choice, Join, Create, Created }

private fun displayNameFromEmail(email: String): String {
    val local = email.trim().substringBefore('@')
        .replace('.', ' ')
        .replace('_', ' ')
        .replace('-', ' ')
        .trim()
    if (local.isBlank()) return "Attendee"
    return local.split(Regex("\\s+"))
        .filter { it.isNotBlank() }
        .joinToString(" ") { part -> part.replaceFirstChar { it.uppercase() } }
}

private const val DEFAULT_EVENT_CODE = "CICS-2026"
private const val EVENT_CODE_LENGTH = 6
private const val MAX_EVENT_DESCRIPTION_CHARS = 120
// Full 36-char uppercase alphanumeric set (36^6 = 2,176,782,336 combinations); rendered with eventCodeTextStyle.
private const val EVENT_CODE_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"

// HailoViewModel.joinEvent hashes code directly (case- and space-sensitive); normalize at UI entry points.
private fun normalizeEventCode(raw: String): String =
    raw.trim().uppercase().replace(" ", "")

private fun validateJoinCode(code: String): String? = when {
    code.any { it !in EVENT_CODE_ALPHABET } -> "Use $EVENT_CODE_LENGTH letters or numbers only."
    code.length < EVENT_CODE_LENGTH -> "Enter all $EVENT_CODE_LENGTH characters."
    code.length > EVENT_CODE_LENGTH -> "Event codes are $EVENT_CODE_LENGTH characters."
    else -> null
}

private fun generateUniqueEventCode(
    avoidCodes: Set<String> = emptySet(),
    avoidHashes: Set<Int> = emptySet(),
): String {
    repeat(64) {
        val candidate = buildString(EVENT_CODE_LENGTH) {
            repeat(EVENT_CODE_LENGTH) {
                append(EVENT_CODE_ALPHABET[Random.nextInt(EVENT_CODE_ALPHABET.length)])
            }
        }
        if (candidate !in avoidCodes && candidate.hashCode() !in avoidHashes) {
            return candidate
        }
    }
    return buildString(EVENT_CODE_LENGTH) {
        repeat(EVENT_CODE_LENGTH) {
            append(EVENT_CODE_ALPHABET[Random.nextInt(EVENT_CODE_ALPHABET.length)])
        }
    }
}

private fun eventDisplayName(code: String): String {
    val clean = normalizeEventCode(code).ifBlank { DEFAULT_EVENT_CODE }
    return if (clean.equals(DEFAULT_EVENT_CODE, ignoreCase = true)) "CICS Tech Summit" else clean
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App(
    db: HailoDatabase,
    scanner: ProximityScanner,
    exchanger: CardExchanger,
    notifier: Notifier,
    nfcExchanger: NfcExchanger,
    eventAuth: EventAuthClient,
    syncManager: SyncManager,
    authClient: AuthClient,
    onWipeLocalData: (() -> Unit)? = null,
    ensurePermissions: (onGranted: () -> Unit) -> Unit,
) {
    val vm = viewModel {
        HailoViewModel(db.dao(), scanner, exchanger, notifier, nfcExchanger, eventAuth, syncManager, authClient)
    }
    val screen by vm.screen.collectAsState()
    val user by vm.user.collectAsState()
    val peers by vm.peers.collectAsState()
    val logs by vm.logs.collectAsState()
    val running by vm.running.collectAsState()
    val currentEvent by vm.currentEvent.collectAsState()
    val bleStatus by vm.bleStatus.collectAsState()
    val rejected by vm.rejected.collectAsState()
    val exchangeState by vm.exchangeState.collectAsState()
    val lookingForMask by vm.lookingForMask.collectAsState()
    val rssiMin by vm.rssiMin.collectAsState()
    val sessionState by vm.sessionState.collectAsState()
    val liveIncomingInterestPeerId by vm.incomingInterestPeerId.collectAsState()

    var demoSheetOpen by rememberSaveable { mutableStateOf(false) }
    var eventSheetOpen by rememberSaveable { mutableStateOf(false) }
    var demoIncomingInterestPeerId by rememberSaveable { mutableStateOf<Long?>(null) }
    var previewExchange by remember { mutableStateOf<ExchangeState?>(null) }
    var previewLogin by rememberSaveable { mutableStateOf(false) }
    var myCardStyleName by rememberSaveable { mutableStateOf(CardStyle.Black.name) }
    LaunchedEffect(user?.accentColor) {
        user?.accentColor?.let { myCardStyleName = cardStyleFromAccent(it).name }
    }
    val myCardStyle = CardStyle.entries.firstOrNull { it.name == myCardStyleName } ?: CardStyle.Black
    val scope = rememberCoroutineScope()

    var currentEventCode by rememberSaveable { mutableStateOf(DEFAULT_EVENT_CODE) }
    var knownCodesCsv by rememberSaveable { mutableStateOf(DEFAULT_EVENT_CODE) }
    var customEventName by rememberSaveable { mutableStateOf("") }
    var customEventDate by rememberSaveable { mutableStateOf("") }
    var customEventDescription by rememberSaveable { mutableStateOf("") }
    var createdEventByMe by rememberSaveable { mutableStateOf(false) }
    var eventFlowStartModeName by rememberSaveable { mutableStateOf(EventFlowMode.Choice.name) }
    var hasJoinedEvent by rememberSaveable { mutableStateOf(false) }
    var manualEventJoin by rememberSaveable { mutableStateOf(false) }
    var pendingSimulatePeer by remember { mutableStateOf(false) }

    val knownEventCodes = remember(knownCodesCsv, currentEventCode) {
        buildSet {
            knownCodesCsv.split(',').filter { it.isNotBlank() }.forEach { add(it) }
            if (currentEventCode.isNotBlank()) add(currentEventCode)
        }
    }
    val knownEventHashes = remember(knownEventCodes, logs) {
        buildSet {
            knownEventCodes.forEach { add(it.hashCode()) }
            logs.forEach { add(it.eventHash) }
        }
    }
    val rememberKnownCode: (String) -> Unit = { code ->
        val clean = normalizeEventCode(code)
        if (clean.isNotEmpty() && clean !in knownEventCodes) {
            knownCodesCsv = if (knownCodesCsv.isBlank()) clean else "$knownCodesCsv,$clean"
        }
    }

    val activeEventName = customEventName.ifBlank {
        currentEvent?.name ?: eventDisplayName(currentEventCode)
    }
    val activeEventDate = customEventDate.ifBlank {
        if (currentEventCode.equals(DEFAULT_EVENT_CODE, ignoreCase = true)) {
            "Nov 25, 2026"
        } else {
            "Active session"
        }
    }

    fun joinEvent(rawCode: String, lookingMask: Int = lookingForMask) {
        val clean = normalizeEventCode(rawCode).ifBlank { DEFAULT_EVENT_CODE }
        currentEventCode = clean
        rememberKnownCode(clean)
        hasJoinedEvent = true
        manualEventJoin = false
        vm.joinEvent(clean, lookingMask)
    }

    val joinExistingEvent: (String, Int) -> Unit = { rawCode, lookingMask ->
        customEventName = ""
        customEventDate = ""
        customEventDescription = ""
        createdEventByMe = false
        joinEvent(rawCode, lookingMask)
    }

    val completeCreatedEvent: (String, String, String, String, Boolean) -> Unit =
        { rawCode, name, date, description, startDiscovery ->
            customEventName = name.trim()
            customEventDate = date.trim()
            customEventDescription = description.trim().take(MAX_EVENT_DESCRIPTION_CHARS)
            createdEventByMe = true
            joinEvent(rawCode)
            if (startDiscovery) {
                ensurePermissions { vm.start() }
            }
        }

    val openEventFlow: (EventFlowMode) -> Unit = { mode ->
        eventFlowStartModeName = mode.name
        manualEventJoin = true
        vm.go(Screen.EventJoin)
    }

    LaunchedEffect(exchangeState) {
        if (exchangeState is ExchangeState.Waiting ||
            exchangeState is ExchangeState.Connecting ||
            exchangeState is ExchangeState.Confirming ||
            exchangeState is ExchangeState.Done ||
            exchangeState is ExchangeState.Failed
        ) {
            previewExchange = null
        }
    }

    LaunchedEffect(screen, manualEventJoin) {
        if (screen == Screen.EventJoin && !manualEventJoin) {
            previewLogin = false
            if (hasJoinedEvent) {
                joinEvent(currentEventCode, lookingForMask)
            } else {
                vm.go(Screen.Nearby)
            }
        }
    }

    LaunchedEffect(pendingSimulatePeer) {
        if (pendingSimulatePeer) {
            if (!hasJoinedEvent) {
                joinEvent(currentEventCode, lookingForMask)
                delay(150)
            } else {
                vm.go(Screen.Nearby)
            }
            vm.simulatePeer()
            pendingSimulatePeer = false
        }
    }

    var isDarkTheme by rememberSaveable { mutableStateOf(true) }
    val focusManager = LocalFocusManager.current

    val activePreview = previewExchange
    val showBottomNav = !previewLogin && (
        screen == Screen.Nearby ||
            screen == Screen.Saved ||
            screen == Screen.Handshake ||
            activePreview != null ||
            (screen == Screen.Onboarding && user != null)
        )
    val topStatusLabel = if (screen == Screen.Saved && activePreview == null && !previewLogin) "On this phone" else "Offline"

    HailoTheme(darkTheme = isDarkTheme) {
        Scaffold(
            containerColor = HailoColors.Background,
            topBar = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(HailoColors.Background)
                        .statusBarsPadding()
                        .padding(horizontal = HailoSpacing.Lg),
                ) {
                    HailoTopBar(
                        statusLabel = topStatusLabel,
                        onOpenDemoTools = {
                            focusManager.clearFocus(force = true)
                            demoSheetOpen = true
                        },
                    )
                }
            },
            bottomBar = {
                if (showBottomNav) {
                    HailoBottomNav(
                        currentScreen = screen,
                        onSelectNearby = { vm.go(Screen.Nearby) },
                        onSelectConnections = { vm.go(Screen.Saved) },
                        onSelectProfile = { vm.editProfile() },
                    )
                }
            },
        ) { innerPadding ->
            val showHandshakeSheet = activePreview != null || screen == Screen.Handshake
            val renderNearby: @Composable () -> Unit = {
                NearbyScreen(
                    vm = vm,
                    hasJoinedEvent = hasJoinedEvent,
                    eventCode = currentEventCode,
                    eventName = activeEventName,
                    onOpenJoinEvent = { openEventFlow(EventFlowMode.Join) },
                    onOpenCreateEvent = { openEventFlow(EventFlowMode.Create) },
                    onViewEvent = { eventSheetOpen = true },
                    ensurePermissions = ensurePermissions,
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(horizontal = HailoSpacing.Lg),
                verticalArrangement = Arrangement.spacedBy(HailoSpacing.Sm),
            ) {
                if (previewLogin) {
                    OnboardingScreen(
                        vm = vm,
                        cardStyle = myCardStyle,
                        onCardStyleChange = { myCardStyleName = it.name },
                        isDarkTheme = isDarkTheme,
                        onDarkThemeChange = { isDarkTheme = it },
                        forceAuthPreview = true,
                        onBackToNearby = {
                            previewLogin = false
                            vm.go(Screen.Nearby)
                        },
                    )
                } else if (showHandshakeSheet) {
                    // Render Nearby underneath while Handshake displays in a modal bottom sheet.
                    renderNearby()
                } else {
                    when (screen) {
                        Screen.Onboarding -> OnboardingScreen(
                            vm = vm,
                            cardStyle = myCardStyle,
                            onCardStyleChange = { myCardStyleName = it.name },
                            isDarkTheme = isDarkTheme,
                            onDarkThemeChange = { isDarkTheme = it },
                            onWipeLocalData = onWipeLocalData,
                            onBackToNearby = { vm.go(Screen.Nearby) },
                        )
                        Screen.EventJoin -> {
                            if (manualEventJoin) {
                                val startMode = EventFlowMode.entries
                                    .firstOrNull { it.name == eventFlowStartModeName }
                                    ?: EventFlowMode.Choice
                                EventJoinScreen(
                                    initialMode = startMode,
                                    initialLookingMask = lookingForMask,
                                    knownCodes = knownEventCodes,
                                    knownHashes = knownEventHashes,
                                    onCodeGenerated = rememberKnownCode,
                                    cardStyle = myCardStyle,
                                    onCardStyleChange = { myCardStyleName = it.name },
                                    onJoinEvent = joinExistingEvent,
                                    onCreateEventComplete = completeCreatedEvent,
                                    onBackToNearby = {
                                        manualEventJoin = false
                                        vm.go(Screen.Nearby)
                                    },
                                )
                            } else {
                                Box(Modifier.fillMaxSize())
                            }
                        }
                        Screen.Nearby -> renderNearby()
                        Screen.Handshake -> renderNearby()
                        Screen.Saved -> SavedScreen(vm)
                    }
                }
            }

            if (showHandshakeSheet && !previewLogin) {
                val dismissHandshake: () -> Unit = {
                    if (activePreview != null) {
                        previewExchange = null
                    } else {
                        vm.go(Screen.Nearby)
                    }
                }
                val handshakeSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
                ModalBottomSheet(
                    onDismissRequest = dismissHandshake,
                    sheetState = handshakeSheetState,
                    containerColor = HailoColors.Surface,
                    contentColor = HailoColors.PrimaryText,
                ) {
                    HandshakeScreen(
                        vm = vm,
                        myCardStyle = myCardStyle,
                        previewState = activePreview,
                        onDismissPreview = dismissHandshake,
                        onViewConnections = {
                            previewExchange = null
                            vm.go(Screen.Saved)
                        },
                        inBottomSheet = true,
                        onExpandSheet = { scope.launch { handshakeSheetState.expand() } },
                    )
                }
            }

            if (eventSheetOpen) {
                EventDetailsSheet(
                    eventName = activeEventName,
                    eventDate = activeEventDate,
                    eventDescription = customEventDescription.ifBlank { null },
                    running = running,
                    peerCount = peers.size,
                    organizerShareCode = if (createdEventByMe) currentEventCode else null,
                    onChangeEvent = {
                        eventSheetOpen = false
                        openEventFlow(EventFlowMode.Choice)
                    },
                    onLeaveEvent = {
                        // Temporary UI-only leave: stops BLE/exchanger, clears peers, returns to event entry.
                        eventSheetOpen = false
                        vm.stop()
                        vm.clearPeers()
                        customEventName = ""
                        customEventDate = ""
                        customEventDescription = ""
                        createdEventByMe = false
                        currentEventCode = DEFAULT_EVENT_CODE
                        hasJoinedEvent = false
                        openEventFlow(EventFlowMode.Choice)
                    },
                    onDismiss = { eventSheetOpen = false },
                )
            }

            val promptPeerId = liveIncomingInterestPeerId ?: demoIncomingInterestPeerId
            val isDemoPrompt = liveIncomingInterestPeerId == null && demoIncomingInterestPeerId != null
            promptPeerId?.let { peerId ->
                IncomingInterestDialog(
                    peerId = peerId,
                    isDemoPreview = isDemoPrompt,
                    onInterestedToo = {
                        if (isDemoPrompt) {
                            demoIncomingInterestPeerId = null
                            vm.markInterested(peerId)
                        } else {
                            vm.markInterested(peerId, broadcastBurst = false)
                        }
                    },
                    onDismiss = {
                        if (isDemoPrompt) {
                            demoIncomingInterestPeerId = null
                        } else {
                            vm.dismissIncomingInterest()
                        }
                    },
                )
            }

            if (demoSheetOpen) {
                DemoToolsSheet(
                    myIdTail = vm.myIdTail,
                    bleStatus = bleStatus,
                    rejected = rejected,
                    sessionState = sessionState,
                    rssiMin = rssiMin,
                    onRssiMinChange = vm::setRssiMin,
                    activePreview = previewExchange,
                    isDarkTheme = isDarkTheme,
                    onDarkThemeChange = { isDarkTheme = it },
                    onPreviewLogin = {
                        previewExchange = null
                        previewLogin = true
                        demoSheetOpen = false
                    },
                    onSimulatePeer = {
                        previewLogin = false
                        previewExchange = null
                        manualEventJoin = false
                        demoSheetOpen = false
                        pendingSimulatePeer = true
                    },
                    onSimulateExchange = {
                        previewLogin = false
                        previewExchange = null
                        manualEventJoin = false
                        demoSheetOpen = false
                        vm.simulateExchange()
                    },
                    onSimulateIncomingInterest = {
                        previewLogin = false
                        previewExchange = null
                        manualEventJoin = false
                        demoSheetOpen = false
                        if (!hasJoinedEvent) {
                            joinEvent(currentEventCode)
                        } else {
                            vm.go(Screen.Nearby)
                        }
                        demoIncomingInterestPeerId = peers.firstOrNull()?.userShortId ?: 1234L
                    },
                    onClearPeers = {
                        vm.clearPeers()
                        demoSheetOpen = false
                    },
                    onPreviewHandshake = { state ->
                        previewLogin = false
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OnboardingScreen(
    vm: HailoViewModel,
    cardStyle: CardStyle = CardStyle.Black,
    onCardStyleChange: (CardStyle) -> Unit = {},
    isDarkTheme: Boolean = true,
    onDarkThemeChange: (Boolean) -> Unit = {},
    forceAuthPreview: Boolean = false,
    onWipeLocalData: (() -> Unit)? = null,
    onBackToNearby: () -> Unit = {},
) {
    val user by vm.user.collectAsState()
    val signedInEmail by vm.signedInEmail.collectAsState()
    val authLoading by vm.authLoading.collectAsState()
    val authError by vm.authError.collectAsState()
    val authNotice by vm.authNotice.collectAsState()
    var stepName by rememberSaveable(user != null, forceAuthPreview) {
        mutableStateOf(
            if (forceAuthPreview || user == null) AuthStep.Welcome.name else AuthStep.CardForm.name
        )
    }
    val step = AuthStep.entries.firstOrNull { it.name == stepName } ?: AuthStep.Welcome

    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var confirmPassword by rememberSaveable { mutableStateOf("") }

    var name by remember(user) { mutableStateOf(user?.fullName ?: "") }
    var role by remember(user) { mutableStateOf(user?.courseOrRole ?: "") }
    var link by remember(user) { mutableStateOf(user?.socialLink ?: "") }
    var bio by remember(user) { mutableStateOf(user?.bio ?: "") }
    var skillMask by remember(user) { mutableStateOf((user?.skillMask ?: 0) and Skills.KOTLIN.inv()) }
    var skillsExpanded by rememberSaveable { mutableStateOf(false) }

    val fieldShape = RoundedCornerShape(HailoRadii.Field)
    val fieldColors = hailoTextFieldColors()

    when (step) {
        AuthStep.Welcome -> {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = HailoSpacing.Xl),
                verticalArrangement = Arrangement.spacedBy(HailoSpacing.Lg),
            ) {
                ScreenEyebrow(label = "ACCOUNT ACCESS")
                AccountAccessHero()

                Column(verticalArrangement = Arrangement.spacedBy(HailoSpacing.Xs)) {
                    Text(
                        text = "Welcome to Hailo.",
                        style = MaterialTheme.typography.headlineLarge,
                    )
                    Text(
                        text = "Built to make your network grow.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }

                Spacer(Modifier.height(HailoSpacing.Sm))

                Column(verticalArrangement = Arrangement.spacedBy(HailoSpacing.Md)) {
                    HailoPrimaryButton(
                        onClick = {
                            vm.clearAuthMessages()
                            stepName = AuthStep.Login.name
                        },
                    ) {
                        ArrowRightIcon(color = LocalContentColor.current, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(HailoSpacing.Sm))
                        Text("Log in", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    }
                    HailoSecondaryButton(
                        onClick = {
                            vm.clearAuthMessages()
                            stepName = AuthStep.SignUp.name
                        },
                    ) {
                        Text("Sign up", style = MaterialTheme.typography.labelLarge)
                    }
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        TextButton(
                            onClick = {
                                vm.clearAuthMessages()
                                stepName = AuthStep.CardForm.name
                            },
                        ) {
                            Text(
                                text = "Continue offline without account",
                                color = HailoColors.SupportingText,
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }

                if (forceAuthPreview) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        TextButton(onClick = onBackToNearby) {
                            Text("Exit preview", color = HailoColors.PrimaryAction, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
            return
        }

        AuthStep.Login -> {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .imePadding()
                    .padding(bottom = HailoSpacing.Xl),
                verticalArrangement = Arrangement.spacedBy(HailoSpacing.Md),
            ) {
                ScreenEyebrow(label = "ACCOUNT ACCESS")

                Column(verticalArrangement = Arrangement.spacedBy(HailoSpacing.Xs)) {
                    Text(
                        text = "Welcome back.",
                        style = MaterialTheme.typography.headlineLarge,
                    )
                    Text(
                        text = "Sign in with your email and password.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }

                authNotice?.let { notice ->
                    HailoStatusPill(
                        text = notice,
                        containerColor = HailoColors.VerifiedContainer,
                        contentColor = HailoColors.ActiveConnection,
                        borderColor = HailoColors.ActiveConnection.copy(alpha = 0.45f),
                    )
                }

                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it; vm.clearAuthMessages() },
                    label = { Text("Email") },
                    placeholder = { Text("xxxxx@example.com", color = HailoColors.Outline) },
                    singleLine = true,
                    enabled = !authLoading,
                    shape = fieldShape,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it; vm.clearAuthMessages() },
                    label = { Text("Password") },
                    singleLine = true,
                    enabled = !authLoading,
                    visualTransformation = PasswordVisualTransformation(),
                    shape = fieldShape,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )

                authError?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                if (authLoading) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }

                Spacer(Modifier.height(HailoSpacing.Xs))

                HailoPrimaryButton(
                    enabled = !authLoading && email.isNotBlank() && password.isNotBlank(),
                    onClick = {
                        vm.signIn(email, password) { authedEmail ->
                            if (user != null) {
                                onBackToNearby()
                            } else {
                                if (name.isBlank()) name = displayNameFromEmail(authedEmail)
                                stepName = AuthStep.CardForm.name
                            }
                        }
                    },
                ) {
                    ArrowRightIcon(color = LocalContentColor.current, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(HailoSpacing.Sm))
                    Text(
                        text = if (authLoading) "Signing in…" else "Log in",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    TextButton(
                        enabled = !authLoading,
                        onClick = {
                            vm.clearAuthMessages()
                            stepName = AuthStep.SignUp.name
                        },
                    ) {
                        Text(
                            text = "Create account",
                            color = HailoColors.PrimaryAction,
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    TextButton(
                        enabled = !authLoading,
                        onClick = {
                            vm.clearAuthMessages()
                            stepName = AuthStep.CardForm.name
                        },
                    ) {
                        Text(
                            text = "Continue offline",
                            color = HailoColors.SupportingText,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
            return
        }

        AuthStep.SignUp -> {
            val passwordTooShort = password.isNotEmpty() && password.length < 6
            val passwordMismatch = confirmPassword.isNotEmpty() && password != confirmPassword
            val canSignUp = !authLoading && email.isNotBlank() && password.length >= 6 && password == confirmPassword
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .imePadding()
                    .padding(bottom = HailoSpacing.Xl),
                verticalArrangement = Arrangement.spacedBy(HailoSpacing.Md),
            ) {
                ScreenEyebrow(label = "ACCOUNT ACCESS")

                Column(verticalArrangement = Arrangement.spacedBy(HailoSpacing.Xs)) {
                    Text(
                        text = "Create an account.",
                        style = MaterialTheme.typography.headlineLarge,
                    )
                    Text(
                        text = "Sign up with your email, then make your card.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }

                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it; vm.clearAuthMessages() },
                    label = { Text("Email") },
                    placeholder = { Text("xxxxx@example.com", color = HailoColors.Outline) },
                    singleLine = true,
                    enabled = !authLoading,
                    shape = fieldShape,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it; vm.clearAuthMessages() },
                    label = { Text("Password") },
                    isError = passwordTooShort,
                    supportingText = if (passwordTooShort) {
                        { Text("Use at least 6 characters.", style = MaterialTheme.typography.bodySmall) }
                    } else null,
                    singleLine = true,
                    enabled = !authLoading,
                    visualTransformation = PasswordVisualTransformation(),
                    shape = fieldShape,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = confirmPassword,
                    onValueChange = { confirmPassword = it; vm.clearAuthMessages() },
                    label = { Text("Confirm password") },
                    isError = passwordMismatch,
                    supportingText = if (passwordMismatch) {
                        { Text("Passwords don’t match. Re-enter the same password.", style = MaterialTheme.typography.bodySmall) }
                    } else null,
                    singleLine = true,
                    enabled = !authLoading,
                    visualTransformation = PasswordVisualTransformation(),
                    shape = fieldShape,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )

                authError?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                if (authLoading) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }

                Spacer(Modifier.height(HailoSpacing.Xs))

                HailoPrimaryButton(
                    enabled = canSignUp,
                    onClick = {
                        vm.signUp(
                            email = email,
                            password = password,
                            onSignedIn = { authedEmail ->
                                if (name.isBlank()) name = displayNameFromEmail(authedEmail)
                                stepName = AuthStep.CardForm.name
                            },
                            onNeedsConfirmation = {
                                password = ""
                                confirmPassword = ""
                                stepName = AuthStep.Login.name
                            },
                        )
                    },
                ) {
                    ArrowRightIcon(color = LocalContentColor.current, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(HailoSpacing.Sm))
                    Text(
                        text = if (authLoading) "Creating account…" else "Sign up",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    TextButton(
                        enabled = !authLoading,
                        onClick = {
                            vm.clearAuthMessages()
                            stepName = AuthStep.Login.name
                        },
                    ) {
                        Text(
                            text = "Log in",
                            color = HailoColors.PrimaryAction,
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
            return
        }

        AuthStep.CardForm -> Unit
    }

    val selectableSkills = remember { Skills.all.filter { it.second != Skills.KOTLIN } }
    val selectableMask = skillMask and Skills.KOTLIN.inv()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(bottom = HailoSpacing.Xl),
        verticalArrangement = Arrangement.spacedBy(HailoSpacing.Md),
    ) {
        if (user != null && !forceAuthPreview) {
            Text(
                text = "MY PROFILE",
                style = MaterialTheme.typography.headlineLarge,
            )
        } else {
            ScreenEyebrow(label = "CARD SETUP")
            Text(
                text = "Make your card",
                style = MaterialTheme.typography.headlineLarge,
            )
        }

        Badge(
            name = name.trim().ifBlank { "xxxxx" },
            role = role.trim().ifBlank { "Course or Affiliation" },
            skills = Skills.names(selectableMask),
            style = cardStyle,
            showBrandHeader = true,
            showInitials = false,
            aspectRatio = CARD_FULL_RATIO,
        )

        // Tiered-visibility preview: shows exactly what nearby phones receive over BLE before a mutual handshake.
        Surface(
            shape = RoundedCornerShape(HailoRadii.Card),
            color = HailoColors.Surface,
            border = BorderStroke(1.dp, HailoColors.Outline),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(HailoSpacing.Md),
                verticalArrangement = Arrangement.spacedBy(HailoSpacing.Sm),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "NEARBY PREVIEW · SKILL-ONLY",
                        style = MaterialTheme.typography.labelSmall,
                        color = HailoColors.ActiveConnection,
                    )
                    Text(
                        text = "#${vm.myIdTail}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = HailoColors.PrimaryText,
                    )
                }
                val previewSkills = Skills.names(skillMask)
                if (previewSkills.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        previewSkills.forEach { skill ->
                            HailoStatusPill(
                                text = skill,
                                containerColor = HailoColors.SelectedContainer,
                                contentColor = HailoColors.OnSelectedContainer,
                                borderColor = HailoColors.PrimaryAction.copy(alpha = 0.35f),
                            )
                        }
                    }
                }
                Text(
                    text = "Only your encrypted skill tags and anonymous ID (#${vm.myIdTail}) are broadcast nearby. Your name, bio, and link stay private on this phone until a mutual handshake.",
                    style = MaterialTheme.typography.bodySmall,
                    color = HailoColors.SupportingText,
                )
            }
        }

        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text("Name") },
            placeholder = { Text("xxxxx", color = HailoColors.Outline) },
            leadingIcon = {
                PersonIcon(
                    color = HailoColors.SupportingText,
                    modifier = Modifier.size(18.dp),
                )
            },
            singleLine = true,
            shape = fieldShape,
            colors = fieldColors,
            modifier = Modifier.fillMaxWidth(),
        )

        OutlinedTextField(
            value = role,
            onValueChange = { role = it },
            label = { Text("Course or Affiliation") },
            placeholder = { Text("xxxxx", color = HailoColors.Outline) },
            singleLine = true,
            shape = fieldShape,
            colors = fieldColors,
            modifier = Modifier.fillMaxWidth(),
        )

        Surface(
            shape = RoundedCornerShape(HailoRadii.Card),
            color = HailoColors.Surface,
            border = BorderStroke(1.dp, HailoColors.Outline),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(HailoSpacing.Md),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Skills",
                        style = MaterialTheme.typography.labelLarge,
                        color = HailoColors.SupportingText,
                    )
                    val showAllSkills = skillsExpanded || selectableMask == 0
                    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            selectableSkills.forEach { (label, bit) ->
                                val selected = (selectableMask and bit) != 0
                                if (showAllSkills || selected) {
                                    FilterChip(
                                        selected = selected,
                                        onClick = { skillMask = selectableMask xor bit },
                                        shape = RoundedCornerShape(HailoRadii.Pill),
                                        leadingIcon = if (selected) {
                                            {
                                                CheckIcon(
                                                    color = HailoColors.OnSelectedContainer,
                                                    modifier = Modifier.size(13.dp),
                                                )
                                            }
                                        } else null,
                                        colors = FilterChipDefaults.filterChipColors(
                                            containerColor = HailoColors.Background,
                                            labelColor = HailoColors.SupportingText,
                                            selectedContainerColor = HailoColors.SelectedContainer,
                                            selectedLabelColor = HailoColors.OnSelectedContainer,
                                        ),
                                        border = FilterChipDefaults.filterChipBorder(
                                            enabled = true,
                                            selected = selected,
                                            borderColor = HailoColors.Outline,
                                            selectedBorderColor = HailoColors.PrimaryAction.copy(alpha = 0.45f),
                                        ),
                                        label = { Text(label, style = MaterialTheme.typography.labelMedium) },
                                    )
                                }
                            }
                            AssistChip(
                                onClick = { skillsExpanded = !skillsExpanded },
                                shape = RoundedCornerShape(HailoRadii.Pill),
                                colors = AssistChipDefaults.assistChipColors(
                                    containerColor = HailoColors.Background,
                                    labelColor = HailoColors.PrimaryText,
                                ),
                                border = BorderStroke(1.dp, HailoColors.Outline),
                                label = {
                                    Text(
                                        text = if (showAllSkills) "Done" else "Edit skills",
                                        style = MaterialTheme.typography.labelMedium,
                                    )
                                },
                            )
                        }
                    }
                }

                HorizontalDivider(color = HailoColors.Outline.copy(alpha = 0.5f))

                CardColorPicker(selected = cardStyle, onSelect = onCardStyleChange)
            }
        }

        val sanitizedLink = sanitizeHttpsLink(link)
        val linkError = link.isNotBlank() && sanitizedLink == null
        OutlinedTextField(
            value = link,
            onValueChange = { link = it },
            label = { Text("LinkedIn or GitHub profile link") },
            placeholder = { Text("https://linkedin.com/in/yourname", color = HailoColors.Outline) },
            isError = linkError,
            supportingText = {
                Text(
                    text = if (linkError) {
                        "Use a valid https:// link (for example, https://github.com/yourname)."
                    } else {
                        "HTTPS links only · shared only after a mutual handshake."
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            },
            leadingIcon = {
                LinkIcon(
                    color = HailoColors.SupportingText,
                    modifier = Modifier.size(18.dp),
                )
            },
            singleLine = true,
            shape = fieldShape,
            colors = fieldColors,
            modifier = Modifier.fillMaxWidth(),
        )

        OutlinedTextField(
            value = bio,
            onValueChange = { bio = it },
            label = { Text("Short bio") },
            placeholder = { Text("xxxxx", color = HailoColors.Outline) },
            maxLines = 3,
            shape = fieldShape,
            colors = fieldColors,
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(Modifier.height(HailoSpacing.Xs))

        HailoPrimaryButton(
            onClick = {
                vm.saveProfile(
                    name.trim(),
                    role.trim().ifBlank { "CS Student" },
                    sanitizedLink.orEmpty(),
                    bio.trim(),
                    selectableMask,
                    cardStyle.toAccentColor(),
                )
            },
            enabled = name.isNotBlank() && !linkError,
        ) {
            CardGlyphIcon(
                color = LocalContentColor.current,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(HailoSpacing.Sm))
            Text(
                text = if (user != null) "Save card" else "Create card",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
        }

        if (user != null) {
            val logs by vm.logs.collectAsState()
            var confirmDeleteAll by rememberSaveable { mutableStateOf(false) }
            var confirmPanicWipe by rememberSaveable { mutableStateOf(false) }

            HorizontalDivider(color = HailoColors.Outline.copy(alpha = 0.55f))
            Text(
                text = "Settings",
                style = MaterialTheme.typography.titleMedium,
            )
            if (signedInEmail != null) {
                Surface(
                    shape = RoundedCornerShape(HailoRadii.Card),
                    color = HailoColors.Surface,
                    border = BorderStroke(1.dp, HailoColors.Outline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = HailoSpacing.Sm)) {
                            Text("Signed in", style = MaterialTheme.typography.labelSmall, color = HailoColors.SupportingText)
                            Text(
                                text = signedInEmail.orEmpty(),
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TextButton(
                            onClick = {
                                vm.signOut()
                                stepName = AuthStep.Login.name
                            },
                        ) {
                            Text("Sign out", color = HailoColors.PrimaryAction)
                        }
                    }
                }
            } else {
                HailoSecondaryButton(
                    onClick = {
                        vm.clearAuthMessages()
                        stepName = AuthStep.Login.name
                    },
                ) {
                    Text("Log in or create account", style = MaterialTheme.typography.labelLarge)
                }
            }
            ThemeModeToggle(isDark = isDarkTheme, onDarkChange = onDarkThemeChange)
            HailoSecondaryButton(
                onClick = { confirmDeleteAll = true },
                enabled = logs.isNotEmpty(),
            ) {
                Text(
                    text = if (logs.isEmpty()) "Delete all connections (none saved)" else "Delete all connections (${logs.size})",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (logs.isEmpty()) HailoColors.DisabledContent else MaterialTheme.colorScheme.error,
                )
            }
            HailoSecondaryButton(
                onClick = { confirmPanicWipe = true },
            ) {
                Text(
                    text = "Clear local data",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Text(
                text = "Deletes your profile, saved connections, and local encryption key from this phone.",
                style = MaterialTheme.typography.bodySmall,
                color = HailoColors.SupportingText,
            )
            if (confirmDeleteAll) {
                AlertDialog(
                    onDismissRequest = { confirmDeleteAll = false },
                    title = { Text("Delete all connections?") },
                    text = { Text("This removes all ${logs.size} saved connection(s) from this phone.") },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                confirmDeleteAll = false
                                vm.clearConnections()
                            },
                        ) {
                            Text("Delete all", color = MaterialTheme.colorScheme.error)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirmDeleteAll = false }) {
                            Text("Cancel")
                        }
                    },
                )
            }
            if (confirmPanicWipe) {
                AlertDialog(
                    onDismissRequest = { confirmPanicWipe = false },
                    title = { Text("Clear all local data?") },
                    text = {
                        Text(
                            "This permanently deletes your profile, all saved connections, and the device encryption key from Android Keystore. This cannot be undone."
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                confirmPanicWipe = false
                                vm.stop()
                                onWipeLocalData?.invoke() ?: vm.wipeLocalDataFallback()
                            },
                        ) {
                            Text("Clear everything", color = MaterialTheme.colorScheme.error)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirmPanicWipe = false }) {
                            Text("Cancel")
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun EventEntryChoices(
    onSelectJoin: () -> Unit,
    onSelectCreate: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(HailoSpacing.Md)) {
        Surface(
            shape = RoundedCornerShape(HailoRadii.Card),
            color = HailoColors.Surface,
            border = BorderStroke(1.dp, HailoColors.PrimaryAction.copy(alpha = 0.4f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(HailoSpacing.Md),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(HailoSpacing.Md),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(HailoColors.SelectedContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        EventTicketIcon(
                            color = HailoColors.PrimaryAction,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Text(
                        text = "Join an event",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                }
                HailoPrimaryButton(onClick = onSelectJoin) {
                    ArrowRightIcon(color = LocalContentColor.current, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(HailoSpacing.Sm))
                    Text("Join event", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(HailoRadii.Card),
            color = HailoColors.Surface,
            border = BorderStroke(1.dp, HailoColors.ActiveConnection.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(HailoSpacing.Md),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(HailoSpacing.Md),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(HailoColors.VerifiedContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        PlusIcon(
                            color = HailoColors.ActiveConnection,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Text(
                        text = "Create an event",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                }
                Button(
                    onClick = onSelectCreate,
                    shape = RoundedCornerShape(HailoRadii.Pill),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = HailoColors.ActiveConnection,
                        contentColor = HailoColors.OnActiveConnection,
                    ),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 44.dp),
                ) {
                    PlusIcon(color = LocalContentColor.current, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(HailoSpacing.Sm))
                    Text("Create event", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun SixCharCodeInput(
    value: String,
    onValueChange: (String) -> Unit,
    hasError: Boolean,
    onDone: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val errorColor = MaterialTheme.colorScheme.error

    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        cursorBrush = SolidColor(Color.Transparent),
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Characters,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Ascii,
            imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        modifier = Modifier
            .fillMaxWidth()
            .onFocusChanged { focused = it.isFocused },
        decorationBox = { innerTextField ->
            Box(modifier = Modifier.fillMaxWidth()) {
                Box(modifier = Modifier.size(1.dp).alpha(0f)) {
                    innerTextField()
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (index in 0 until EVENT_CODE_LENGTH) {
                        val ch = value.getOrNull(index)
                        val isActiveBox = focused && index == value.length.coerceAtMost(EVENT_CODE_LENGTH - 1)
                        val borderColor = when {
                            hasError && (isActiveBox || value.length == EVENT_CODE_LENGTH) -> errorColor
                            isActiveBox -> HailoColors.PrimaryAction
                            ch != null -> HailoColors.PrimaryAction.copy(alpha = 0.55f)
                            else -> HailoColors.Outline
                        }
                        val borderWidth = if (isActiveBox) 2.dp else 1.dp
                        val boxShape = RoundedCornerShape(HailoRadii.Field)
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(54.dp)
                                .clip(boxShape)
                                .background(HailoColors.Surface)
                                .border(borderWidth, borderColor, boxShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = ch?.toString() ?: "",
                                style = eventCodeTextStyle(
                                    fontSize = 22.sp,
                                    color = HailoColors.PrimaryText,
                                    letterSpacing = 0.sp,
                                ),
                            )
                        }
                    }
                }
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EventJoinScreen(
    initialMode: EventFlowMode = EventFlowMode.Choice,
    initialLookingMask: Int = 0,
    knownCodes: Set<String> = emptySet(),
    knownHashes: Set<Int> = emptySet(),
    onCodeGenerated: (String) -> Unit = {},
    cardStyle: CardStyle = CardStyle.Black,
    onCardStyleChange: (CardStyle) -> Unit = {},
    onJoinEvent: (String, Int) -> Unit,
    onCreateEventComplete: (
        code: String,
        name: String,
        date: String,
        description: String,
        startDiscovery: Boolean,
    ) -> Unit,
    onBackToNearby: () -> Unit,
) {
    var modeName by rememberSaveable(initialMode) { mutableStateOf(initialMode.name) }
    val mode = EventFlowMode.entries.firstOrNull { it.name == modeName } ?: EventFlowMode.Choice

    var joinCode by rememberSaveable { mutableStateOf("") }
    var joinError by rememberSaveable { mutableStateOf<String?>(null) }
    var lookingMask by rememberSaveable(initialLookingMask) { mutableStateOf(initialLookingMask) }
    var createdName by rememberSaveable { mutableStateOf("") }
    var createdDate by rememberSaveable { mutableStateOf("") }
    var createdDescription by rememberSaveable { mutableStateOf("") }
    var generatedCode by rememberSaveable {
        mutableStateOf(generateUniqueEventCode(knownCodes, knownHashes))
    }
    var copied by remember(generatedCode) { mutableStateOf(false) }

    val clipboard = LocalClipboardManager.current
    val fieldShape = RoundedCornerShape(HailoRadii.Field)
    val fieldColors = hailoTextFieldColors()

    val submitJoin: () -> Unit = {
        val normalized = normalizeEventCode(joinCode)
        val validationError = validateJoinCode(normalized)
        if (validationError != null) {
            joinError = validationError
        } else {
            joinError = null
            onJoinEvent(normalized, lookingMask)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(bottom = HailoSpacing.Xl),
        verticalArrangement = Arrangement.spacedBy(HailoSpacing.Md),
    ) {
        when (mode) {
            EventFlowMode.Choice -> {
                ScreenEyebrow(label = "EVENTS")
                Text(
                    text = "Join or create",
                    style = MaterialTheme.typography.headlineLarge,
                )
                EventEntryChoices(
                    onSelectJoin = {
                        joinError = null
                        modeName = EventFlowMode.Join.name
                    },
                    onSelectCreate = { modeName = EventFlowMode.Create.name },
                )
                HailoSecondaryButton(onClick = onBackToNearby) {
                    ArrowLeftIcon(color = LocalContentColor.current, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(HailoSpacing.Sm))
                    Text("Back to Nearby", style = MaterialTheme.typography.labelLarge)
                }
            }

            EventFlowMode.Join -> {
                Text(
                    text = "Join an event",
                    style = MaterialTheme.typography.headlineLarge,
                )

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "6-character event code",
                        style = MaterialTheme.typography.labelLarge,
                        color = HailoColors.SupportingText,
                    )
                    SixCharCodeInput(
                        value = joinCode,
                        onValueChange = { raw ->
                            val stripped = raw.replace(" ", "").uppercase()
                            val hadSymbols = stripped.any { !it.isLetterOrDigit() }
                            val alnum = stripped.filter { it.isLetterOrDigit() }
                            val tooLong = alnum.length > EVENT_CODE_LENGTH
                            val next = alnum.take(EVENT_CODE_LENGTH)
                            joinCode = next
                            joinError = when {
                                hadSymbols -> "Use 6 letters or numbers only."
                                tooLong -> "Event codes are $EVENT_CODE_LENGTH characters."
                                else -> null
                            }
                        },
                        hasError = joinError != null,
                        onDone = submitJoin,
                    )
                    if (joinError != null) {
                        Text(
                            text = joinError!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                }

                HailoPrimaryButton(
                    enabled = joinCode.length == EVENT_CODE_LENGTH,
                    onClick = submitJoin,
                ) {
                    ArrowRightIcon(
                        color = LocalContentColor.current,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(HailoSpacing.Sm))
                    Text(
                        text = "Join event",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Looking for (optional)",
                        style = MaterialTheme.typography.labelLarge,
                        color = HailoColors.SupportingText,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(HailoSpacing.Sm),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Skills.all.filter { it.second != Skills.KOTLIN }.forEach { (label, bit) ->
                            val selected = (lookingMask and bit) != 0
                            FilterChip(
                                selected = selected,
                                onClick = { lookingMask = lookingMask xor bit },
                                shape = RoundedCornerShape(HailoRadii.Pill),
                                leadingIcon = if (selected) {
                                    {
                                        CheckIcon(
                                            color = HailoColors.OnSelectedContainer,
                                            modifier = Modifier.size(14.dp),
                                        )
                                    }
                                } else null,
                                colors = FilterChipDefaults.filterChipColors(
                                    containerColor = HailoColors.Surface,
                                    labelColor = HailoColors.SupportingText,
                                    selectedContainerColor = HailoColors.SelectedContainer,
                                    selectedLabelColor = HailoColors.OnSelectedContainer,
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = true,
                                    selected = selected,
                                    borderColor = HailoColors.Outline,
                                    selectedBorderColor = HailoColors.PrimaryAction.copy(alpha = 0.45f),
                                ),
                                label = { Text(label, style = MaterialTheme.typography.labelMedium) },
                            )
                        }
                    }
                    Text(
                        text = "Get notified when nearby peers have these skills.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Default summit event",
                        style = MaterialTheme.typography.bodySmall,
                        color = HailoColors.SupportingText,
                    )
                    HailoStatusPill(
                        text = "Join $DEFAULT_EVENT_CODE",
                        containerColor = HailoColors.VerifiedContainer,
                        contentColor = HailoColors.ActiveConnection,
                        borderColor = HailoColors.ActiveConnection.copy(alpha = 0.45f),
                        onClick = { onJoinEvent(DEFAULT_EVENT_CODE, lookingMask) },
                    )
                }

                Text(
                    text = "Event-scoped & encrypted · Only attendees with the same event code can see your encrypted skill tags. Switching events stops discovery and resets handshake tokens.",
                    style = MaterialTheme.typography.bodySmall,
                    color = HailoColors.SupportingText,
                )

                HailoSecondaryButton(
                    onClick = {
                        if (initialMode == EventFlowMode.Choice) {
                            modeName = EventFlowMode.Choice.name
                        } else {
                            onBackToNearby()
                        }
                    },
                ) {
                    ArrowLeftIcon(color = LocalContentColor.current, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(HailoSpacing.Sm))
                    Text(
                        text = if (initialMode == EventFlowMode.Choice) "Back" else "Back to Nearby",
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }

            EventFlowMode.Create -> {
                ScreenEyebrow(label = "CREATE AN EVENT")
                Text(
                    text = "Create an event",
                    style = MaterialTheme.typography.headlineLarge,
                )

                EventInvitationCard(
                    code = generatedCode,
                    style = cardStyle,
                    eventName = createdName.ifBlank { "xxxxx" },
                    eventDate = createdDate,
                )

                OutlinedTextField(
                    value = createdName,
                    onValueChange = { createdName = it },
                    label = { Text("Event name") },
                    placeholder = { Text("xxxxx", color = HailoColors.Outline) },
                    singleLine = true,
                    shape = fieldShape,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = createdDate,
                    onValueChange = { createdDate = it },
                    label = { Text("Event date") },
                    placeholder = { Text("Nov 25, 2026", color = HailoColors.Outline) },
                    singleLine = true,
                    shape = fieldShape,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = createdDescription,
                    onValueChange = { createdDescription = it.take(MAX_EVENT_DESCRIPTION_CHARS) },
                    label = { Text("Event description (optional)") },
                    placeholder = { Text("xxxxx", color = HailoColors.Outline) },
                    minLines = 2,
                    maxLines = 3,
                    supportingText = {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            Text(
                                text = "${createdDescription.length}/$MAX_EVENT_DESCRIPTION_CHARS",
                                style = MaterialTheme.typography.labelSmall,
                                color = HailoColors.SupportingText,
                            )
                        }
                    },
                    shape = fieldShape,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )

                Surface(
                    shape = RoundedCornerShape(HailoRadii.Card),
                    color = HailoColors.Surface,
                    border = BorderStroke(1.dp, HailoColors.Outline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Box(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                        CardColorPicker(selected = cardStyle, onSelect = onCardStyleChange)
                    }
                }

                Surface(
                    shape = RoundedCornerShape(HailoRadii.Field),
                    color = HailoColors.Surface,
                    border = BorderStroke(1.dp, HailoColors.ActiveConnection.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "EVENT CODE",
                                style = MaterialTheme.typography.labelSmall,
                                color = HailoColors.SupportingText,
                            )
                            Text(
                                text = generatedCode,
                                style = eventCodeTextStyle(
                                    fontSize = 18.sp,
                                    color = HailoColors.PrimaryText,
                                    letterSpacing = 2.sp,
                                ),
                            )
                        }
                        HailoStatusPill(
                            text = "New code",
                            containerColor = HailoColors.VerifiedContainer,
                            contentColor = HailoColors.ActiveConnection,
                            borderColor = HailoColors.ActiveConnection.copy(alpha = 0.45f),
                            onClick = {
                                val nextCode = generateUniqueEventCode(
                                    avoidCodes = knownCodes + generatedCode,
                                    avoidHashes = knownHashes + generatedCode.hashCode(),
                                )
                                generatedCode = nextCode
                                onCodeGenerated(nextCode)
                                copied = false
                            },
                        )
                    }
                }

                Button(
                    enabled = createdName.isNotBlank(),
                    onClick = {
                        onCodeGenerated(generatedCode)
                        copied = false
                        modeName = EventFlowMode.Created.name
                    },
                    shape = RoundedCornerShape(HailoRadii.Pill),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = HailoColors.ActiveConnection,
                        contentColor = HailoColors.OnActiveConnection,
                        disabledContainerColor = HailoColors.DisabledContainer,
                        disabledContentColor = HailoColors.DisabledContent,
                    ),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 44.dp),
                ) {
                    PlusIcon(color = LocalContentColor.current, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(HailoSpacing.Sm))
                    Text("Create event", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                }

                HailoSecondaryButton(
                    onClick = {
                        if (initialMode == EventFlowMode.Choice) {
                            modeName = EventFlowMode.Choice.name
                        } else {
                            onBackToNearby()
                        }
                    },
                ) {
                    ArrowLeftIcon(color = LocalContentColor.current, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(HailoSpacing.Sm))
                    Text(
                        text = if (initialMode == EventFlowMode.Choice) "Back" else "Back to Nearby",
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }

            EventFlowMode.Created -> {
                ScreenEyebrow(label = "EVENT CREATED")
                Text(
                    text = "Event created",
                    style = MaterialTheme.typography.headlineLarge,
                )

                EventInvitationCard(
                    code = generatedCode,
                    style = cardStyle,
                    eventName = createdName,
                    eventDate = createdDate,
                )

                if (createdDescription.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(HailoRadii.Field),
                        color = HailoColors.Surface,
                        border = BorderStroke(1.dp, HailoColors.Outline),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = "DESCRIPTION",
                                style = MaterialTheme.typography.labelSmall,
                                color = HailoColors.SupportingText,
                            )
                            Text(
                                text = createdDescription.trim(),
                                style = MaterialTheme.typography.bodyMedium,
                                color = HailoColors.PrimaryText,
                            )
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(HailoRadii.Card),
                    color = HailoColors.Surface,
                    border = BorderStroke(1.dp, HailoColors.ActiveConnection.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(HailoSpacing.Md),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MockEventQr(code = generatedCode)
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(HailoSpacing.Sm),
                        ) {
                            Text(
                                text = "SHARE CODE",
                                style = MaterialTheme.typography.labelSmall,
                                color = HailoColors.SupportingText,
                            )
                            Text(
                                text = generatedCode,
                                style = eventCodeTextStyle(
                                    fontSize = 22.sp,
                                    color = HailoColors.PrimaryText,
                                    letterSpacing = 2.sp,
                                ),
                                maxLines = 1,
                            )
                            HailoStatusPill(
                                text = if (copied) "Copied" else "Copy code",
                                containerColor = HailoColors.VerifiedContainer,
                                contentColor = HailoColors.ActiveConnection,
                                borderColor = HailoColors.ActiveConnection.copy(alpha = 0.45f),
                                leadingIcon = {
                                    if (copied) {
                                        CheckIcon(color = HailoColors.ActiveConnection, modifier = Modifier.size(13.dp))
                                    } else {
                                        CopyIcon(color = HailoColors.ActiveConnection, modifier = Modifier.size(13.dp))
                                    }
                                },
                                onClick = {
                                    clipboard.setText(AnnotatedString(generatedCode))
                                    copied = true
                                },
                            )
                        }
                    }
                }

                HailoPrimaryButton(
                    onClick = {
                        onCreateEventComplete(
                            generatedCode,
                            createdName,
                            createdDate,
                            createdDescription,
                            true,
                        )
                    },
                ) {
                    RadarIcon(color = LocalContentColor.current, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(HailoSpacing.Sm))
                    Text("Start discovery", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                }

                HailoSecondaryButton(
                    onClick = {
                        onCreateEventComplete(
                            generatedCode,
                            createdName,
                            createdDate,
                            createdDescription,
                            false,
                        )
                    },
                ) {
                    ArrowRightIcon(color = LocalContentColor.current, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(HailoSpacing.Sm))
                    Text("Open Nearby", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
fun NearbyScreen(
    vm: HailoViewModel,
    hasJoinedEvent: Boolean = true,
    eventCode: String = DEFAULT_EVENT_CODE,
    eventName: String = eventDisplayName(DEFAULT_EVENT_CODE),
    onOpenJoinEvent: () -> Unit = {},
    onOpenCreateEvent: () -> Unit = {},
    onViewEvent: () -> Unit = onOpenJoinEvent,
    ensurePermissions: (() -> Unit) -> Unit,
) {
    val peers by vm.peers.collectAsState()
    val running by vm.running.collectAsState()
    val exchange by vm.exchangeState.collectAsState()
    val currentEvent by vm.currentEvent.collectAsState()
    val lookingForMask by vm.lookingForMask.collectAsState()

    var radar by rememberSaveable { mutableStateOf(true) }
    var showPermissionRationale by rememberSaveable { mutableStateOf(false) }

    if (showPermissionRationale) {
        AlertDialog(
            onDismissRequest = { showPermissionRationale = false },
            title = { Text("Bluetooth & Nearby permissions") },
            text = {
                Text(
                    "Hailo uses Bluetooth Low Energy and Nearby Connections to discover encrypted skill tags around you and exchange cards offline. Hailo never tracks your GPS location (neverForLocation)."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showPermissionRationale = false
                        ensurePermissions { vm.start() }
                    },
                ) {
                    Text("Continue", color = HailoColors.PrimaryAction)
                }
            },
            dismissButton = {
                TextButton(onClick = { showPermissionRationale = false }) {
                    Text("Not now")
                }
            },
        )
    }

    if (!hasJoinedEvent) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = HailoSpacing.Xl),
            verticalArrangement = Arrangement.spacedBy(HailoSpacing.Md),
        ) {
            Text("Nearby", style = MaterialTheme.typography.headlineLarge)
            EventEntryChoices(
                onSelectJoin = onOpenJoinEvent,
                onSelectCreate = onOpenCreateEvent,
            )
        }
        return
    }

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(HailoSpacing.Md),
        contentPadding = PaddingValues(bottom = HailoSpacing.Xl),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(HailoSpacing.Md)) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Nearby", style = MaterialTheme.typography.headlineLarge)
                    Text(
                        text = "${peers.size} peers · " + if (running) "Finding connections…" else "Discovery paused",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }

                Surface(
                    shape = RoundedCornerShape(HailoRadii.Card),
                    color = HailoColors.Surface,
                    border = BorderStroke(1.dp, HailoColors.Outline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val displayFont = MaterialTheme.typography.headlineLarge.fontFamily
                        Column(
                            modifier = Modifier.weight(1f).padding(end = HailoSpacing.Md),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = "ACTIVE EVENT",
                                style = MaterialTheme.typography.labelSmall,
                                color = HailoColors.SupportingText,
                            )
                            Text(
                                text = eventName,
                                style = MaterialTheme.typography.titleMedium,
                                fontFamily = displayFont,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = currentEvent?.code ?: eventCode.uppercase(),
                                style = MaterialTheme.typography.labelSmall,
                                color = HailoColors.ActiveConnection,
                            )
                        }
                        HailoStatusPill(
                            text = "View event",
                            containerColor = HailoColors.SelectedContainer,
                            contentColor = HailoColors.PrimaryAction,
                            borderColor = HailoColors.PrimaryAction.copy(alpha = 0.5f),
                            onClick = onViewEvent,
                        )
                    }
                }

                if (running) {
                    HailoStatusPill(
                        text = "Broadcasting skills · Encrypted",
                        containerColor = HailoColors.VerifiedContainer,
                        contentColor = HailoColors.ActiveConnection,
                        borderColor = HailoColors.ActiveConnection.copy(alpha = 0.45f),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(HailoSpacing.Sm),
                ) {
                    if (running) {
                        OutlinedButton(
                            onClick = { vm.stop() },
                            shape = RoundedCornerShape(HailoRadii.Pill),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = HailoColors.Surface,
                                contentColor = HailoColors.PrimaryText,
                            ),
                            border = BorderStroke(1.dp, HailoColors.Outline),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 42.dp),
                        ) {
                            Text(
                                text = "Stop Bluetooth",
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } else {
                        Button(
                            onClick = { showPermissionRationale = true },
                            shape = RoundedCornerShape(HailoRadii.Pill),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = HailoColors.PrimaryAction,
                                contentColor = HailoColors.OnPrimaryAction,
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 42.dp),
                        ) {
                            Text(
                                text = "Pair Bluetooth",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            vm.startNfcFallback()
                            vm.go(Screen.Handshake)
                        },
                        enabled = vm.nfcSupported,
                        shape = RoundedCornerShape(HailoRadii.Pill),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = HailoColors.Surface,
                            contentColor = HailoColors.PrimaryText,
                            disabledContainerColor = HailoColors.DisabledContainer,
                            disabledContentColor = HailoColors.DisabledContent,
                        ),
                        border = BorderStroke(
                            1.dp,
                            if (vm.nfcSupported) HailoColors.Outline else HailoColors.Outline.copy(alpha = 0.4f),
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 42.dp),
                    ) {
                        Text(
                            text = if (vm.nfcSupported) "Tap NFC" else "No NFC",
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(HailoSpacing.Md)) {
                Surface(
                    shape = RoundedCornerShape(HailoRadii.Pill),
                    color = HailoColors.Surface,
                    border = BorderStroke(1.dp, HailoColors.Outline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 34.dp)
                                .clip(RoundedCornerShape(HailoRadii.Pill))
                                .background(if (radar) HailoColors.VerifiedContainer else Color.Transparent)
                                .clickable(role = Role.Tab) { radar = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "Radar",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (radar) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (radar) HailoColors.ActiveConnection else HailoColors.SupportingText,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 34.dp)
                                .clip(RoundedCornerShape(HailoRadii.Pill))
                                .background(if (!radar) HailoColors.VerifiedContainer else Color.Transparent)
                                .clickable(role = Role.Tab) { radar = false },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "List",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (!radar) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (!radar) HailoColors.ActiveConnection else HailoColors.SupportingText,
                            )
                        }
                    }
                }

                if (radar) {
                    SignalRadar(peers = peers, running = running)
                }

                Text(
                    text = "Tap Interested to open a 30-second mutual handshake. Your full card is only shared after both phones agree.",
                    style = MaterialTheme.typography.bodySmall,
                    color = HailoColors.SupportingText,
                )

                when (val state = exchange) {
                    is ExchangeState.Waiting -> {
                        val label = "#${state.peerId.toString().takeLast(4)}"
                        HailoStatusPill(
                            text = "Waiting for $label to tap Interested",
                            containerColor = HailoColors.SelectedContainer,
                            contentColor = HailoColors.OnSelectedContainer,
                            borderColor = HailoColors.PrimaryAction.copy(alpha = 0.45f),
                        )
                    }
                    is ExchangeState.Failed -> {
                        HailoStatusPill(
                            text = "Exchange interrupted · ${state.reason}",
                            containerColor = HailoColors.Surface,
                            contentColor = HailoColors.PrimaryText,
                            borderColor = HailoColors.Outline,
                        )
                    }
                    else -> Unit
                }

                if (peers.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(HailoRadii.Card),
                        color = HailoColors.Surface,
                        border = BorderStroke(1.dp, HailoColors.Outline),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(HailoSpacing.Lg),
                            verticalArrangement = Arrangement.spacedBy(HailoSpacing.Xs),
                        ) {
                            Text(
                                text = if (running) "Nobody nearby yet." else "Pair Bluetooth to find nearby peers.",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
            }
        }

        items(peers, key = { it.userShortId }) { peer ->
            val label = "#${peer.userShortId.toString().takeLast(4)}"
            PeerListCard(
                displayName = label,
                signalLabel = signalLabel(peer),
                skills = Skills.names(peer.skillMask),
                interested = peer.interested,
                matchedSkills = Skills.names(peer.skillMask and lookingForMask),
                onInterested = { vm.markInterested(peer.userShortId) },
            )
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
private fun SignalRadar(
    peers: List<DiscoveredPeer>,
    running: Boolean,
) {
    val reducedMotion = isReducedMotion()
    val pingProgress = remember { Animatable(0f) }

    // Lightweight expanding ring only while discovery is running and reduced motion is off.
    LaunchedEffect(running, reducedMotion) {
        val reduced = reducedMotion || (coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f) == 0f
        if (!running || reduced) {
            pingProgress.snapTo(0f)
            return@LaunchedEffect
        }
        while (true) {
            pingProgress.snapTo(0f)
            pingProgress.animateTo(1f, tween(durationMillis = 2200, easing = FastOutSlowInEasing))
        }
    }

    val rings = HailoColors.Outline.copy(alpha = 0.75f)
    val signal = HailoColors.ActiveConnection
    val me = HailoColors.PrimaryAction
    val statusText = if (running) "Finding connections…" else "Discovery paused"

    Surface(
        shape = RoundedCornerShape(HailoRadii.Card),
        color = HailoColors.Surface,
        border = BorderStroke(
            width = 1.dp,
            color = if (running) HailoColors.ActiveConnection.copy(alpha = 0.35f) else HailoColors.Outline,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(HailoSpacing.Sm),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = HailoSpacing.Sm)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (running) HailoColors.ActiveConnection else HailoColors.SupportingText.copy(alpha = 0.5f)),
                    )
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.titleSmall,
                        color = if (running) HailoColors.ActiveConnection else HailoColors.SupportingText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                HailoStatusPill(
                    text = "${peers.size} nearby",
                    containerColor = if (running) HailoColors.VerifiedContainer else HailoColors.Background,
                    contentColor = if (running) HailoColors.ActiveConnection else HailoColors.SupportingText,
                    borderColor = if (running) HailoColors.ActiveConnection.copy(alpha = 0.4f) else HailoColors.Outline,
                )
            }

            Canvas(Modifier.fillMaxWidth().height(140.dp)) {
                val radius = size.minDimension * 0.44f
                val axisColor = rings.copy(alpha = 0.35f)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(me.copy(alpha = 0.14f), Color.Transparent),
                        center = center,
                        radius = radius * 0.85f,
                    ),
                    radius = radius * 0.85f,
                    center = center,
                )
                drawLine(axisColor, Offset(center.x - radius, center.y), Offset(center.x + radius, center.y), 1.dp.toPx())
                drawLine(axisColor, Offset(center.x, center.y - radius), Offset(center.x, center.y + radius), 1.dp.toPx())
                for (i in 1..3) {
                    drawCircle(rings, radius * i / 3f, style = Stroke(1.dp.toPx()))
                }
                if (running) {
                    if (reducedMotion) {
                        drawCircle(signal.copy(alpha = 0.32f), radius, style = Stroke(1.4.dp.toPx()))
                    } else {
                        val p = pingProgress.value
                        if (p > 0f) {
                            drawCircle(
                                color = signal.copy(alpha = (1f - p) * 0.45f),
                                radius = radius * (0.18f + 0.82f * p),
                                style = Stroke(1.6.dp.toPx()),
                            )
                        }
                    }
                }
                drawCircle(me.copy(alpha = 0.22f), 11.dp.toPx())
                drawCircle(me, 5.dp.toPx())
                for (peer in peers) {
                    val angle = (peer.userShortId % 360) * kotlin.math.PI / 180.0
                    val range = when (signalLabel(peer)) {
                        "Very close" -> 0.26f
                        "Near" -> 0.58f
                        else -> 0.88f
                    }
                    val pos = center + Offset(cos(angle).toFloat(), sin(angle).toFloat()) * (radius * range)
                    drawCircle(signal.copy(alpha = 0.25f), 8.dp.toPx(), pos)
                    drawCircle(signal, 4.dp.toPx(), pos)
                }
            }
        }
    }
}

@Composable
fun HandshakeScreen(
    vm: HailoViewModel,
    myCardStyle: CardStyle = CardStyle.Black,
    previewState: ExchangeState? = null,
    onDismissPreview: (() -> Unit)? = null,
    onViewConnections: (() -> Unit)? = null,
    inBottomSheet: Boolean = false,
    onExpandSheet: (() -> Unit)? = null,
) {
    val state by vm.exchangeState.collectAsState()
    val user by vm.user.collectAsState()
    val exchangeDebug by vm.exchangeDebug.collectAsState()
    val nfcState by vm.nfcState.collectAsState()
    val current = previewState ?: state

    LaunchedEffect(current is ExchangeState.Done) {
        if (current is ExchangeState.Done) onExpandSheet?.invoke()
    }

    val announcementModifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    val isPendingConfirm = current is ExchangeState.Confirming && !current.localAccepted
    val isFinalSuccess = current is ExchangeState.Done
    val cardTrackColor = if (inBottomSheet) HailoColors.Background else HailoColors.Surface

    Column(
        modifier = Modifier
            .then(if (inBottomSheet) Modifier.fillMaxWidth() else Modifier.fillMaxSize())
            .verticalScroll(rememberScrollState())
            .then(
                if (inBottomSheet) {
                    Modifier
                        .navigationBarsPadding()
                        .padding(horizontal = HailoSpacing.Lg)
                        .padding(bottom = HailoSpacing.Lg)
                } else {
                    Modifier.padding(bottom = HailoSpacing.Xl)
                },
            ),
        verticalArrangement = Arrangement.spacedBy(HailoSpacing.Md),
    ) {
        if (isFinalSuccess || current is ExchangeState.Failed) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(HailoSpacing.Sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (current is ExchangeState.Done) {
                    val verifiedLabel = if (current.channel == "NFC_TAP") "NFC Tap Verified" else "Mutual Swipe Verified"
                    HailoStatusPill(
                        text = verifiedLabel,
                        containerColor = HailoColors.VerifiedContainer,
                        contentColor = HailoColors.ActiveConnection,
                        borderColor = HailoColors.ActiveConnection.copy(alpha = 0.45f),
                        leadingIcon = { CheckIcon(color = HailoColors.ActiveConnection, modifier = Modifier.size(13.dp)) },
                    )
                } else if (current is ExchangeState.Failed) {
                    HailoStatusPill(
                        text = "Interrupted",
                        containerColor = HailoColors.SelectedContainer,
                        contentColor = HailoColors.OnSelectedContainer,
                        borderColor = HailoColors.PrimaryAction.copy(alpha = 0.45f),
                    )
                }
            }
        }
        val headline = when (current) {
            ExchangeState.Idle -> when (nfcState) {
                is NfcState.Ready -> "Hold phones back-to-back"
                is NfcState.Failed -> "NFC tap interrupted"
                else -> "Ready to meet?"
            }
            is ExchangeState.Waiting -> "Waiting for #${current.peerId.toString().takeLast(4)}"
            is ExchangeState.Connecting -> "Connecting to #${current.peerId.toString().takeLast(4)}…"
            is ExchangeState.Confirming -> "Confirm connection?"
            is ExchangeState.Failed -> "Exchange interrupted"
            is ExchangeState.Done -> "Connection added"
        }
        val subtitle = when (current) {
            ExchangeState.Idle -> when (val nfc = nfcState) {
                is NfcState.Ready -> "Tap the upper-middle backs of both phones together and hold steady for 2 seconds."
                is NfcState.Failed -> nfc.reason
                else -> "Select a nearby peer to connect."
            }
            is ExchangeState.Waiting -> "No personal details are sent until both phones verify a fresh event token."
            is ExchangeState.Connecting -> "Verifying 30-second handshake token before revealing name & role…"
            is ExchangeState.Confirming -> "Only name, role, and skills are shown here. Full card shares only if both accept."
            is ExchangeState.Failed -> null
            is ExchangeState.Done -> "Encrypted and saved on this phone."
        }

        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = headline,
                style = MaterialTheme.typography.headlineMedium,
                modifier = announcementModifier,
            )
            if (subtitle != null) {
                Text(text = subtitle, style = MaterialTheme.typography.bodyMedium)
            }
        }

        if (!isFinalSuccess) {
            HandshakeCardPair(
                state = current,
                myRole = user?.courseOrRole ?: "",
                myStyle = myCardStyle,
            )
        }

        when (current) {
            ExchangeState.Idle -> {
                when (nfcState) {
                    is NfcState.Ready -> {
                        HailoStatusPill(
                            text = "NFC active · encrypted token tap",
                            containerColor = HailoColors.VerifiedContainer,
                            contentColor = HailoColors.ActiveConnection,
                            borderColor = HailoColors.ActiveConnection.copy(alpha = 0.45f),
                        )
                        LinearProgressIndicator(
                            color = HailoColors.ActiveConnection,
                            trackColor = cardTrackColor,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(RoundedCornerShape(HailoRadii.Pill)),
                        )
                    }
                    is NfcState.Failed -> {
                        HailoPrimaryButton(onClick = { vm.startNfcFallback() }) {
                            Text("Retry NFC tap", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    else -> Unit
                }
            }
            is ExchangeState.Waiting -> {
                var secondsLeft by remember(current.peerId) { mutableStateOf(30) }
                LaunchedEffect(current.peerId) {
                    while (secondsLeft > 0) {
                        delay(1_000L)
                        secondsLeft--
                    }
                }
                HailoStatusPill(
                    text = "Expires in ${secondsLeft}s · 30s token window",
                    containerColor = HailoColors.SelectedContainer,
                    contentColor = HailoColors.OnSelectedContainer,
                    borderColor = HailoColors.PrimaryAction.copy(alpha = 0.45f),
                )
                LinearProgressIndicator(
                    progress = { (secondsLeft / 30f).coerceIn(0f, 1f) },
                    color = HailoColors.ActiveConnection,
                    trackColor = cardTrackColor,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(HailoRadii.Pill)),
                )
                if (previewState == null && vm.nfcSupported) {
                    HailoSecondaryButton(
                        onClick = { vm.startNfcFallback() },
                        enabled = nfcState !is NfcState.Ready,
                    ) {
                        Text(
                            text = if (nfcState is NfcState.Ready) "Hold phones back-to-back…" else "Use NFC tap instead",
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                    when (val nfc = nfcState) {
                        is NfcState.Ready -> Text(
                            text = "NFC ready — hold phone backs together (upper-middle) for 2 seconds.",
                            style = MaterialTheme.typography.bodySmall,
                            color = HailoColors.ActiveConnection,
                        )
                        is NfcState.Failed -> Text(
                            text = nfc.reason,
                            style = MaterialTheme.typography.bodySmall,
                            color = HailoColors.SupportingText,
                        )
                        else -> Unit
                    }
                }
            }
            is ExchangeState.Connecting -> {
                LinearProgressIndicator(
                    color = HailoColors.ActiveConnection,
                    trackColor = cardTrackColor,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(HailoRadii.Pill)),
                )
            }
            is ExchangeState.Confirming -> {
                val preview = current.preview
                var secondsLeft by remember(preview.userId) { mutableStateOf(30) }
                LaunchedEffect(preview.userId) {
                    while (secondsLeft > 0) {
                        delay(1_000L)
                        secondsLeft--
                    }
                }
                HailoStatusPill(
                    text = if (current.localAccepted) {
                        "Waiting for ${preview.fullName} to accept · ${secondsLeft}s"
                    } else {
                        "Token verified · ${secondsLeft}s to respond"
                    },
                    containerColor = HailoColors.VerifiedContainer,
                    contentColor = HailoColors.ActiveConnection,
                    borderColor = HailoColors.ActiveConnection.copy(alpha = 0.45f),
                )
                Badge(
                    name = preview.fullName,
                    role = preview.courseOrRole,
                    skills = preview.skills,
                    style = cardStyleFromAccent(preview.accentColor),
                    showBrandHeader = true,
                    showInitials = false,
                )
                if (current.localAccepted) {
                    LinearProgressIndicator(
                        color = HailoColors.ActiveConnection,
                        trackColor = cardTrackColor,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(HailoRadii.Pill)),
                    )
                } else {
                    HailoPrimaryButton(onClick = { vm.acceptMatch() }) {
                        CheckIcon(color = LocalContentColor.current, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(HailoSpacing.Sm))
                        Text("Accept & share card", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    }
                    HailoSecondaryButton(onClick = { vm.declineMatch(preview.userId) }) {
                        Text(
                            text = "Reject",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
            is ExchangeState.Failed -> {
                Surface(
                    shape = RoundedCornerShape(HailoRadii.Card),
                    color = cardTrackColor,
                    border = BorderStroke(1.dp, HailoColors.Outline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "${current.reason.trimEnd('.')}. Return to Nearby and try again.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = HailoColors.PrimaryText,
                        modifier = Modifier.padding(12.dp),
                    )
                }
                if (previewState != null) {
                    HailoStatusPill(text = "NFC tap fallback · preview")
                } else if (vm.nfcSupported) {
                    HailoSecondaryButton(
                        onClick = { vm.startNfcFallback() },
                        enabled = nfcState !is NfcState.Ready,
                    ) {
                        Text(
                            text = if (nfcState is NfcState.Ready) "Hold phones back-to-back…" else "Try NFC tap fallback",
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                    when (val nfc = nfcState) {
                        is NfcState.Ready -> Text(
                            text = "NFC active on both phones — hold backs together (upper-middle) for 2 seconds.",
                            style = MaterialTheme.typography.bodySmall,
                            color = HailoColors.ActiveConnection,
                        )
                        is NfcState.Failed -> Text(
                            text = nfc.reason,
                            style = MaterialTheme.typography.bodySmall,
                            color = HailoColors.SupportingText,
                        )
                        else -> Unit
                    }
                } else {
                    HailoStatusPill(text = "NFC not supported on this phone")
                }
            }
            is ExchangeState.Done -> {
                val mySkills = remember(user?.skillMask) {
                    user?.let { Skills.names(it.skillMask and Skills.KOTLIN.inv()) } ?: emptyList()
                }
                Column(verticalArrangement = Arrangement.spacedBy(HailoSpacing.Sm)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "YOUR CARD",
                            style = MaterialTheme.typography.labelSmall,
                            color = HailoColors.SupportingText,
                        )
                        HailoStatusPill(
                            text = "Connected",
                            containerColor = HailoColors.VerifiedContainer,
                            contentColor = HailoColors.ActiveConnection,
                            borderColor = HailoColors.ActiveConnection.copy(alpha = 0.4f),
                        )
                    }
                    Badge(
                        name = user?.fullName?.ifBlank { "You" } ?: "You",
                        role = user?.courseOrRole ?: "",
                        skills = mySkills,
                        style = myCardStyle,
                        showBrandHeader = true,
                        showInitials = false,
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(HailoSpacing.Sm)) {
                    Text(
                        text = "NEW CONNECTION",
                        style = MaterialTheme.typography.labelSmall,
                        color = HailoColors.SupportingText,
                    )
                    ReceivedProfile(current.card)
                }
                HailoPrimaryButton(onClick = { onViewConnections?.invoke() ?: vm.go(Screen.Saved) }) {
                    PeopleIcon(color = LocalContentColor.current, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(HailoSpacing.Sm))
                    Text("View connections", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        if (previewState == null && state !is ExchangeState.Done) {
            Text(
                text = "Nearby: $exchangeDebug",
                style = MaterialTheme.typography.bodySmall,
                color = HailoColors.SupportingText,
            )
        }
        if (!isPendingConfirm) {
            HailoSecondaryButton(onClick = { onDismissPreview?.invoke() ?: vm.go(Screen.Nearby) }) {
                ArrowLeftIcon(color = LocalContentColor.current, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(HailoSpacing.Sm))
                Text("Back to Nearby", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
fun SavedScreen(vm: HailoViewModel) {
    val logs by vm.logs.collectAsState()
    val pendingCount by vm.pendingCount.collectAsState()
    val syncState by vm.syncState.collectAsState()
    val cloudSyncEnabled by vm.cloudSyncEnabled.collectAsState()
    val eventNames by vm.eventNames.collectAsState()
    var showCloudSyncConsent by rememberSaveable { mutableStateOf(false) }
    var expandedLogId by rememberSaveable { mutableStateOf<Long?>(null) }

    if (showCloudSyncConsent) {
        AlertDialog(
            onDismissRequest = { showCloudSyncConsent = false },
            title = { Text("Enable optional cloud sync?") },
            text = {
                Text(
                    "Hailo is offline-first and stores your cards encrypted on this phone. Turning on cloud sync uploads only anonymized connection metadata (IDs, event hash, method, and timestamp — never names, bios, or links) when online."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showCloudSyncConsent = false
                        vm.setCloudSyncEnabled(true)
                    },
                ) {
                    Text("Enable sync", color = HailoColors.PrimaryAction)
                }
            },
            dismissButton = {
                TextButton(onClick = { showCloudSyncConsent = false }) {
                    Text("Keep offline")
                }
            },
        )
    }

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(HailoSpacing.Md),
        contentPadding = PaddingValues(bottom = HailoSpacing.Xl),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(HailoSpacing.Md)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Connections", style = MaterialTheme.typography.headlineLarge)
                        Text(
                            text = "Encrypted on this phone · Offline-first",
                            style = MaterialTheme.typography.bodySmall,
                            color = HailoColors.SupportingText,
                        )
                    }
                    HailoStatusPill(
                        text = "${logs.size} saved",
                        containerColor = HailoColors.Surface,
                        contentColor = HailoColors.SupportingText,
                        borderColor = HailoColors.Outline,
                    )
                }

                Surface(
                    shape = RoundedCornerShape(HailoRadii.Card),
                    color = HailoColors.Surface,
                    border = BorderStroke(1.dp, HailoColors.Outline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f).padding(end = HailoSpacing.Md),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = "Cloud sync (optional)",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = if (cloudSyncEnabled) {
                                    "On · syncs anonymized connection logs when online"
                                } else {
                                    "Off · stays encrypted on this phone only"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = HailoColors.SupportingText,
                            )
                        }
                        Switch(
                            checked = cloudSyncEnabled,
                            onCheckedChange = { wantOn ->
                                if (wantOn) showCloudSyncConsent = true
                                else vm.setCloudSyncEnabled(false)
                            },
                        )
                    }
                }

                if (cloudSyncEnabled) {
                    HailoSecondaryButton(
                        onClick = { vm.syncNow() },
                        enabled = syncState !is SyncState.Syncing,
                    ) {
                        val label = when {
                            syncState is SyncState.Syncing -> "Syncing…"
                            pendingCount > 0 -> "Sync now ($pendingCount pending)"
                            else -> "Sync now · up to date"
                        }
                        Text(label, style = MaterialTheme.typography.labelLarge)
                    }
                    when (val s = syncState) {
                        is SyncState.Synced -> Text(
                            text = if (s.count > 0) "Synced ${s.count} connection(s)." else "All connections up to date.",
                            style = MaterialTheme.typography.bodySmall,
                            color = HailoColors.ActiveConnection,
                        )
                        is SyncState.Offline -> Text(
                            text = s.reason,
                            style = MaterialTheme.typography.bodySmall,
                            color = HailoColors.SupportingText,
                        )
                        else -> Unit
                    }
                }

                if (logs.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(HailoRadii.Card),
                        color = HailoColors.Surface,
                        border = BorderStroke(1.dp, HailoColors.Outline),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = HailoSpacing.Md, vertical = 18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(HailoSpacing.Md),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(HailoColors.SelectedContainer),
                                contentAlignment = Alignment.Center,
                            ) {
                                PeopleIcon(
                                    color = HailoColors.PrimaryAction,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                            Text(
                                text = "Your first introduction will appear here after you both share cards.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = HailoColors.PrimaryText,
                                textAlign = TextAlign.Center,
                            )
                            HailoPrimaryButton(onClick = { vm.go(Screen.Nearby) }) {
                                RadarIcon(color = LocalContentColor.current, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(HailoSpacing.Sm))
                                Text("Find peers", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }
        items(logs, key = { it.id }) { log ->
            val card = remember(log.cardJson) { log.cardJson?.let { runCatching { cardFromJson(it) }.getOrNull() } }
            if (card == null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Peer #${log.peerShortId.toString().takeLast(4)}")
                    TextButton(onClick = { vm.deleteConnection(log.id, log.peerShortId) }) {
                        Text("Delete", color = MaterialTheme.colorScheme.error)
                    }
                }
            } else {
                val expanded = if (logs.size == 1) true else expandedLogId == log.id
                ReceivedProfile(
                    card = card,
                    expanded = expanded,
                    eventLabel = eventNames[log.eventHash],
                    methodLabel = log.method,
                    onDelete = { vm.deleteConnection(log.id, log.peerShortId) },
                    onClick = if (logs.size == 1) null else {
                        { expandedLogId = if (expandedLogId == log.id) null else log.id }
                    },
                )
            }
        }
    }
}
