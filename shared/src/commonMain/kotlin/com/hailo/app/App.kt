package com.hailo.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hailo.app.data.DiscoveredPeer
import com.hailo.app.data.HailoDatabase
import com.hailo.app.exchange.CardExchanger
import com.hailo.app.exchange.ExchangeState
import com.hailo.app.model.Skills
import com.hailo.app.model.cardFromJson
import com.hailo.app.proximity.ProximityScanner
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.sin

private enum class AuthStep { Welcome, Login, SignUp, CardForm }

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

private fun eventDisplayName(code: String): String {
    val clean = code.trim().ifBlank { DEFAULT_EVENT_CODE }
    return if (clean.equals(DEFAULT_EVENT_CODE, ignoreCase = true)) "CICS Tech Summit" else clean.uppercase()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App(
    db: HailoDatabase,
    scanner: ProximityScanner,
    exchanger: CardExchanger,
    ensurePermissions: (onGranted: () -> Unit) -> Unit
) {
    val vm = viewModel { HailoViewModel(db.dao(), scanner, exchanger) }
    val screen by vm.screen.collectAsState()
    val user by vm.user.collectAsState()
    val peers by vm.peers.collectAsState()
    val running by vm.running.collectAsState()
    val bleStatus by vm.bleStatus.collectAsState()
    val rejected by vm.rejected.collectAsState()
    val exchangeState by vm.exchangeState.collectAsState()

    var demoSheetOpen by rememberSaveable { mutableStateOf(false) }
    var eventSheetOpen by rememberSaveable { mutableStateOf(false) }
    var incomingInterestPeerId by rememberSaveable { mutableStateOf<Long?>(null) }
    var previewExchange by remember { mutableStateOf<ExchangeState?>(null) }
    var previewLogin by rememberSaveable { mutableStateOf(false) }
    var myCardStyleName by rememberSaveable { mutableStateOf(CardStyle.Black.name) }
    val myCardStyle = CardStyle.entries.firstOrNull { it.name == myCardStyleName } ?: CardStyle.Black
    val scope = rememberCoroutineScope()

    // UI-only direct-to-Nearby + two-state Nearby (before joining / active event) without editing HailoViewModel.
    var currentEventCode by rememberSaveable { mutableStateOf(DEFAULT_EVENT_CODE) }
    var hasJoinedEvent by rememberSaveable { mutableStateOf(false) }
    var manualEventJoin by rememberSaveable { mutableStateOf(false) }
    var pendingSimulatePeer by remember { mutableStateOf(false) }

    // Single call site for vm.joinEvent(...) so adding offerMask/lookingMask in the next PR touches one line.
    val joinEvent: (String) -> Unit = { rawCode ->
        val clean = rawCode.trim().ifBlank { DEFAULT_EVENT_CODE }
        currentEventCode = clean
        hasJoinedEvent = true
        manualEventJoin = false
        vm.joinEvent(clean)
    }

    LaunchedEffect(exchangeState) {
        if (exchangeState is ExchangeState.Waiting ||
            exchangeState is ExchangeState.Connecting ||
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
                joinEvent(currentEventCode)
            } else {
                vm.go(Screen.Nearby)
            }
        }
    }

    LaunchedEffect(pendingSimulatePeer) {
        if (pendingSimulatePeer) {
            if (!hasJoinedEvent) {
                joinEvent(currentEventCode)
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
                    onOpenJoinEvent = {
                        manualEventJoin = true
                        vm.go(Screen.EventJoin)
                    },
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
                            onBackToNearby = { vm.go(Screen.Nearby) },
                        )
                        Screen.EventJoin -> {
                            if (manualEventJoin) {
                                EventJoinScreen(
                                    initialCode = currentEventCode,
                                    onJoinEvent = joinEvent,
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
                    eventName = eventDisplayName(currentEventCode),
                    eventCode = currentEventCode,
                    eventDate = if (currentEventCode.trim().equals(DEFAULT_EVENT_CODE, ignoreCase = true)) {
                        "Nov 25, 2026"
                    } else {
                        "Active session"
                    },
                    running = running,
                    peerCount = peers.size,
                    onChangeEvent = {
                        eventSheetOpen = false
                        manualEventJoin = true
                        vm.go(Screen.EventJoin)
                    },
                    onLeaveEvent = {
                        // Temporary UI-only leave: stops BLE/exchanger, clears peers, returns to join screen.
                        eventSheetOpen = false
                        vm.stop()
                        vm.clearPeers()
                        hasJoinedEvent = false
                        manualEventJoin = true
                        vm.go(Screen.EventJoin)
                    },
                    onDismiss = { eventSheetOpen = false },
                )
            }

            incomingInterestPeerId?.let { peerId ->
                IncomingInterestDialog(
                    peerId = peerId,
                    onInterestedToo = {
                        incomingInterestPeerId = null
                        vm.markInterested(peerId)
                    },
                    onDismiss = { incomingInterestPeerId = null },
                )
            }

            if (demoSheetOpen) {
                DemoToolsSheet(
                    myIdTail = vm.myIdTail,
                    bleStatus = bleStatus,
                    rejected = rejected,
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
                        incomingInterestPeerId = peers.firstOrNull()?.userShortId ?: 1234L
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
    onBackToNearby: () -> Unit = {},
) {
    val user by vm.user.collectAsState()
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
    // Temporary UI-only custom skills (not persisted to Room or broadcast until backend supports customSkills).
    var customSkillsRaw by rememberSaveable { mutableStateOf("") }
    var addingCustomSkill by rememberSaveable { mutableStateOf(false) }
    var customSkillDraft by rememberSaveable { mutableStateOf("") }
    val customSkills = remember(customSkillsRaw) {
        customSkillsRaw.split("|").map { it.trim() }.filter { it.isNotEmpty() }
    }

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
                    HailoPrimaryButton(onClick = { stepName = AuthStep.Login.name }) {
                        ArrowRightIcon(color = LocalContentColor.current, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(HailoSpacing.Sm))
                        Text("Log in", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    }
                    HailoSecondaryButton(onClick = { stepName = AuthStep.SignUp.name }) {
                        Text("Sign up", style = MaterialTheme.typography.labelLarge)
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

                Text(
                    text = "Welcome back.",
                    style = MaterialTheme.typography.headlineLarge,
                )

                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text("Email") },
                    placeholder = { Text("xxxxx@example.com", color = HailoColors.Outline) },
                    singleLine = true,
                    shape = fieldShape,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Password") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    shape = fieldShape,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(Modifier.height(HailoSpacing.Xs))

                HailoPrimaryButton(
                    enabled = email.isNotBlank() && password.isNotBlank(),
                    onClick = {
                        if (user != null) {
                            onBackToNearby()
                        } else {
                            vm.saveProfile(
                                displayNameFromEmail(email),
                                "CS Student",
                                "",
                                "",
                                Skills.UI_UX,
                            )
                        }
                    },
                ) {
                    ArrowRightIcon(color = LocalContentColor.current, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(HailoSpacing.Sm))
                    Text("Log in", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                }

                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    TextButton(onClick = { stepName = AuthStep.SignUp.name }) {
                        Text(
                            text = "Create account",
                            color = HailoColors.PrimaryAction,
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
            return
        }

        AuthStep.SignUp -> {
            val passwordMismatch = confirmPassword.isNotEmpty() && password != confirmPassword
            val canSignUp = email.isNotBlank() && password.isNotBlank() && password == confirmPassword
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .imePadding()
                    .padding(bottom = HailoSpacing.Xl),
                verticalArrangement = Arrangement.spacedBy(HailoSpacing.Md),
            ) {
                ScreenEyebrow(label = "ACCOUNT ACCESS")

                Text(
                    text = "Create account",
                    style = MaterialTheme.typography.headlineLarge,
                )

                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text("Email") },
                    placeholder = { Text("xxxxx@example.com", color = HailoColors.Outline) },
                    singleLine = true,
                    shape = fieldShape,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Password") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    shape = fieldShape,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = confirmPassword,
                    onValueChange = { confirmPassword = it },
                    label = { Text("Confirm password") },
                    isError = passwordMismatch,
                    supportingText = if (passwordMismatch) {
                        { Text("Passwords don’t match. Re-enter the same password.", style = MaterialTheme.typography.bodySmall) }
                    } else null,
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    shape = fieldShape,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(Modifier.height(HailoSpacing.Xs))

                HailoPrimaryButton(
                    enabled = canSignUp,
                    onClick = {
                        if (name.isBlank() && email.isNotBlank()) {
                            name = displayNameFromEmail(email)
                        }
                        stepName = AuthStep.CardForm.name
                    },
                ) {
                    ArrowRightIcon(color = LocalContentColor.current, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(HailoSpacing.Sm))
                    Text("Sign up", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                }

                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    TextButton(onClick = { stepName = AuthStep.Login.name }) {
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
            skills = Skills.names(selectableMask) + customSkills,
            style = cardStyle,
            showBrandHeader = true,
            showInitials = false,
        )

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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Skills",
                            style = MaterialTheme.typography.labelLarge,
                            color = HailoColors.SupportingText,
                        )
                        if (customSkills.isNotEmpty() || addingCustomSkill) {
                            HailoStatusPill(
                                text = "Custom · local only",
                                containerColor = HailoColors.VerifiedContainer,
                                contentColor = HailoColors.ActiveConnection,
                                borderColor = HailoColors.ActiveConnection.copy(alpha = 0.4f),
                            )
                        }
                    }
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
                            customSkills.forEach { term ->
                                FilterChip(
                                    selected = true,
                                    onClick = {
                                        customSkillsRaw = customSkills
                                            .filterNot { it.equals(term, ignoreCase = true) }
                                            .joinToString("|")
                                    },
                                    shape = RoundedCornerShape(HailoRadii.Pill),
                                    leadingIcon = {
                                        CheckIcon(
                                            color = HailoColors.OnSelectedContainer,
                                            modifier = Modifier.size(13.dp),
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = HailoColors.SelectedContainer,
                                        selectedLabelColor = HailoColors.OnSelectedContainer,
                                    ),
                                    border = FilterChipDefaults.filterChipBorder(
                                        enabled = true,
                                        selected = true,
                                        borderColor = HailoColors.Outline,
                                        selectedBorderColor = HailoColors.PrimaryAction.copy(alpha = 0.45f),
                                    ),
                                    label = { Text(term, style = MaterialTheme.typography.labelMedium) },
                                )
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
                            AssistChip(
                                onClick = { addingCustomSkill = !addingCustomSkill },
                                shape = RoundedCornerShape(HailoRadii.Pill),
                                colors = AssistChipDefaults.assistChipColors(
                                    containerColor = HailoColors.Background,
                                    labelColor = HailoColors.PrimaryAction,
                                ),
                                border = BorderStroke(1.dp, HailoColors.PrimaryAction.copy(alpha = 0.45f)),
                                label = {
                                    Text(
                                        text = "Add your own",
                                        style = MaterialTheme.typography.labelMedium,
                                    )
                                },
                            )
                        }
                    }

                    if (addingCustomSkill) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(HailoSpacing.Sm),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = customSkillDraft,
                                onValueChange = { raw ->
                                    customSkillDraft = raw.filter { !it.isWhitespace() }.take(18)
                                },
                                placeholder = { Text("xxxxx", color = HailoColors.Outline) },
                                singleLine = true,
                                shape = fieldShape,
                                colors = fieldColors,
                                modifier = Modifier.weight(1f),
                            )
                            Button(
                                enabled = customSkillDraft.isNotBlank(),
                                onClick = {
                                    val term = customSkillDraft.trim()
                                    val exists = customSkills.any { it.equals(term, ignoreCase = true) } ||
                                        selectableSkills.any { it.first.equals(term, ignoreCase = true) }
                                    if (term.isNotEmpty() && !exists) {
                                        customSkillsRaw = (customSkills + term).joinToString("|")
                                    }
                                    customSkillDraft = ""
                                    addingCustomSkill = false
                                },
                                shape = RoundedCornerShape(HailoRadii.Pill),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = HailoColors.PrimaryAction,
                                    contentColor = HailoColors.OnPrimaryAction,
                                    disabledContainerColor = HailoColors.DisabledContainer,
                                    disabledContentColor = HailoColors.DisabledContent,
                                ),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                modifier = Modifier.defaultMinSize(minHeight = 40.dp),
                            ) {
                                Text("Add", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }

                HorizontalDivider(color = HailoColors.Outline.copy(alpha = 0.5f))

                CardColorPicker(selected = cardStyle, onSelect = onCardStyleChange)
            }
        }

        OutlinedTextField(
            value = link,
            onValueChange = { link = it },
            label = { Text("LinkedIn or GitHub profile link") },
            placeholder = { Text("linkedin.com/in/xxxxx or github.com/xxxxx", color = HailoColors.Outline) },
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
                    link.trim(),
                    bio.trim(),
                    selectableMask,
                )
            },
            enabled = name.isNotBlank(),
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
            HorizontalDivider(color = HailoColors.Outline.copy(alpha = 0.55f))
            ThemeModeToggle(isDark = isDarkTheme, onDarkChange = onDarkThemeChange)
        }
    }
}

@Composable
fun EventJoinScreen(
    initialCode: String = DEFAULT_EVENT_CODE,
    onJoinEvent: (String) -> Unit,
    onBackToNearby: () -> Unit,
) {
    var code by rememberSaveable(initialCode) { mutableStateOf(initialCode) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(bottom = HailoSpacing.Xl),
        verticalArrangement = Arrangement.spacedBy(HailoSpacing.Md),
    ) {
        ScreenEyebrow(label = "EVENT ACCESS")

        Text(
            text = "Join an event",
            style = MaterialTheme.typography.headlineLarge,
        )

        EventInvitationCard(code = code)

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Event code",
                style = MaterialTheme.typography.labelLarge,
                color = HailoColors.SupportingText,
            )
            val displayFont = MaterialTheme.typography.headlineLarge.fontFamily
            OutlinedTextField(
                value = code,
                onValueChange = { code = it },
                singleLine = true,
                textStyle = TextStyle(
                    fontFamily = displayFont,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Normal,
                    letterSpacing = 0.5.sp,
                ),
                shape = RoundedCornerShape(HailoRadii.Field),
                colors = hailoTextFieldColors(),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        HailoPrimaryButton(
            enabled = code.isNotBlank(),
            onClick = { onJoinEvent(code.trim()) },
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

        HailoSecondaryButton(onClick = onBackToNearby) {
            ArrowLeftIcon(color = LocalContentColor.current, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(HailoSpacing.Sm))
            Text("Back to Nearby", style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
fun NearbyScreen(
    vm: HailoViewModel,
    hasJoinedEvent: Boolean = true,
    eventCode: String = DEFAULT_EVENT_CODE,
    onOpenJoinEvent: () -> Unit = {},
    onViewEvent: () -> Unit = onOpenJoinEvent,
    ensurePermissions: (() -> Unit) -> Unit,
) {
    val peers by vm.peers.collectAsState()
    val running by vm.running.collectAsState()
    val exchange by vm.exchangeState.collectAsState()

    var radar by rememberSaveable { mutableStateOf(true) }

    if (!hasJoinedEvent) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = HailoSpacing.Xl),
            verticalArrangement = Arrangement.spacedBy(HailoSpacing.Md),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Nearby", style = MaterialTheme.typography.headlineLarge)
                Text("No event selected", style = MaterialTheme.typography.bodySmall)
            }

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
                        RadarIcon(
                            color = HailoColors.PrimaryAction,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Text(
                        text = "Join an event to find nearby peers.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = HailoColors.PrimaryText,
                        textAlign = TextAlign.Center,
                    )
                    HailoPrimaryButton(onClick = onOpenJoinEvent) {
                        ArrowRightIcon(color = LocalContentColor.current, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(HailoSpacing.Sm))
                        Text("Join event", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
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
                                text = eventDisplayName(eventCode),
                                style = MaterialTheme.typography.titleMedium,
                                fontFamily = displayFont,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = eventCode.uppercase(),
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = displayFont,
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
                            onClick = { ensurePermissions { vm.start() } },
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
                        onClick = {},
                        enabled = false,
                        shape = RoundedCornerShape(HailoRadii.Pill),
                        colors = ButtonDefaults.outlinedButtonColors(
                            disabledContainerColor = HailoColors.DisabledContainer,
                            disabledContentColor = HailoColors.DisabledContent,
                        ),
                        border = BorderStroke(1.dp, HailoColors.Outline.copy(alpha = 0.4f)),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 42.dp),
                    ) {
                        Text(
                            text = "Tap NFC",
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
                    text = "Cards share only when both tap Interested.",
                    style = MaterialTheme.typography.bodySmall,
                    color = HailoColors.SupportingText,
                )

                when (val state = exchange) {
                    is ExchangeState.Waiting -> {
                        HailoStatusPill(
                            text = "Waiting for #${state.peerId.toString().takeLast(4)} to tap Interested",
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
            PeerListCard(
                shortId = peer.userShortId.toString().takeLast(4),
                signalLabel = signalLabel(peer),
                skills = Skills.names(peer.skillMask),
                interested = peer.interested,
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
    val current = previewState ?: state

    val doneCardKey = (current as? ExchangeState.Done)?.card?.let { "${it.userId}:${it.fullName}:${it.timestamp}" }
    var localConfirmed by remember(doneCardKey) { mutableStateOf(false) }

    // Temporary Step 4 adapter: replace these two lambdas with backend confirm/cancel actions once added.
    val onAddConnection: () -> Unit = {
        localConfirmed = true
        onExpandSheet?.invoke()
    }
    val onCancelPairing: () -> Unit = { onDismissPreview?.invoke() ?: vm.go(Screen.Nearby) }

    val announcementModifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    val isPendingConfirm = current is ExchangeState.Done && !localConfirmed
    val isFinalSuccess = current is ExchangeState.Done && localConfirmed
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
        if (previewState != null || isPendingConfirm || isFinalSuccess || current is ExchangeState.Failed) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(HailoSpacing.Sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (previewState != null) {
                    HailoStatusPill(
                        text = "UI preview",
                        containerColor = HailoColors.VerifiedContainer,
                        contentColor = HailoColors.ActiveConnection,
                        borderColor = HailoColors.ActiveConnection.copy(alpha = 0.45f),
                    )
                }
                if (isPendingConfirm) {
                    HailoStatusPill(
                        text = "Demo confirm · saved locally",
                        containerColor = HailoColors.VerifiedContainer,
                        contentColor = HailoColors.ActiveConnection,
                        borderColor = HailoColors.ActiveConnection.copy(alpha = 0.45f),
                    )
                } else if (isFinalSuccess) {
                    HailoStatusPill(
                        text = "Connection saved",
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
            ExchangeState.Idle -> "Ready to meet?"
            is ExchangeState.Waiting -> "Waiting for #${current.peerId.toString().takeLast(4)}"
            is ExchangeState.Connecting -> "Connecting to #${current.peerId.toString().takeLast(4)}…"
            is ExchangeState.Failed -> "Exchange interrupted"
            is ExchangeState.Done -> if (localConfirmed) "Connection added" else "Connected!"
        }
        val subtitle = when (current) {
            ExchangeState.Idle -> "Select a nearby peer to connect."
            is ExchangeState.Waiting -> "Shared once they tap Interested."
            is ExchangeState.Connecting -> "Exchanging cards…"
            is ExchangeState.Failed -> null
            is ExchangeState.Done -> if (localConfirmed) null else "New connection…"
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
            ExchangeState.Idle -> Unit
            is ExchangeState.Waiting,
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
                HailoStatusPill(text = "NFC tap fallback · planned")
            }
            is ExchangeState.Done -> {
                if (!localConfirmed) {
                    HailoPrimaryButton(onClick = onAddConnection) {
                        CheckIcon(color = LocalContentColor.current, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(HailoSpacing.Sm))
                        Text("Add connection", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    }
                    HailoSecondaryButton(onClick = onCancelPairing) {
                        Text("Cancel pairing", style = MaterialTheme.typography.labelLarge)
                    }
                } else {
                    val mySkills = remember(user?.skillMask) {
                        user?.let { Skills.names(it.skillMask) } ?: emptyList()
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
    var expandedLogId by rememberSaveable { mutableStateOf<Long?>(null) }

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
                    Text("Connections", style = MaterialTheme.typography.headlineLarge)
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
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f).padding(end = HailoSpacing.Sm),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = "Saved on phone",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = "Cloud sync unavailable",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        OutlinedButton(
                            onClick = {},
                            enabled = false,
                            shape = RoundedCornerShape(HailoRadii.Pill),
                            colors = ButtonDefaults.outlinedButtonColors(
                                disabledContainerColor = HailoColors.DisabledContainer,
                                disabledContentColor = HailoColors.DisabledContent,
                            ),
                            border = BorderStroke(1.dp, HailoColors.Outline.copy(alpha = 0.4f)),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            modifier = Modifier.defaultMinSize(minHeight = 34.dp),
                        ) {
                            Text("Sync now", style = MaterialTheme.typography.labelMedium)
                        }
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
                                text = "Saved connections will appear here.",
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
                Text("Peer #${log.peerShortId.toString().takeLast(4)}")
            } else {
                val expanded = if (logs.size == 1) true else expandedLogId == log.id
                ReceivedProfile(
                    card = card,
                    expanded = expanded,
                    onClick = if (logs.size == 1) null else {
                        { expandedLogId = if (expandedLogId == log.id) null else log.id }
                    },
                )
            }
        }
    }
}
