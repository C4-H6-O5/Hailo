package com.hailo.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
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
    val bleStatus by vm.bleStatus.collectAsState()
    val rejected by vm.rejected.collectAsState()
    val exchangeState by vm.exchangeState.collectAsState()
    val lookingForMask by vm.lookingForMask.collectAsState()
    val rssiMin by vm.rssiMin.collectAsState()
    val sessionState by vm.sessionState.collectAsState()

    var demoSheetOpen by rememberSaveable { mutableStateOf(false) }
    var previewExchange by remember { mutableStateOf<ExchangeState?>(null) }
    var previewLogin by rememberSaveable { mutableStateOf(false) }
    var myCardStyleName by rememberSaveable { mutableStateOf(CardStyle.Black.name) }
    LaunchedEffect(user?.accentColor) {
        user?.accentColor?.let { myCardStyleName = cardStyleFromAccent(it).name }
    }
    val myCardStyle = CardStyle.entries.firstOrNull { it.name == myCardStyleName } ?: CardStyle.Black

    var currentEventCode by rememberSaveable { mutableStateOf(DEFAULT_EVENT_CODE) }
    var hasJoinedEvent by rememberSaveable { mutableStateOf(false) }
    var manualEventJoin by rememberSaveable { mutableStateOf(false) }
    var pendingSimulatePeer by remember { mutableStateOf(false) }

    val joinEvent: (String, Int) -> Unit = { rawCode, lookingMask ->
        val clean = rawCode.trim().ifBlank { DEFAULT_EVENT_CODE }
        currentEventCode = clean
        hasJoinedEvent = true
        manualEventJoin = false
        vm.joinEvent(clean, lookingMask)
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
            }
            vm.simulatePeer()
            pendingSimulatePeer = false
        }
    }

    val systemDark = isSystemInDarkTheme()
    var darkThemeOverride by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val isDarkTheme = darkThemeOverride ?: systemDark

    val activePreview = previewExchange
    val showBottomNav = activePreview == null && !previewLogin && (screen == Screen.Nearby || screen == Screen.Saved)
    val topStatusLabel = if (screen == Screen.Saved && activePreview == null && !previewLogin) "On this phone" else "Offline"

    HailoTheme(darkTheme = isDarkTheme) {
        Scaffold(
            containerColor = HailoColors.Background,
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
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(horizontal = HailoSpacing.Lg),
                verticalArrangement = Arrangement.spacedBy(HailoSpacing.Sm),
            ) {
                HailoTopBar(
                    statusLabel = topStatusLabel,
                    onOpenDemoTools = { demoSheetOpen = true },
                )

                if (activePreview != null) {
                    HandshakeScreen(
                        vm = vm,
                        previewState = activePreview,
                        onDismissPreview = { previewExchange = null },
                    )
                } else if (previewLogin) {
                    OnboardingScreen(
                        vm = vm,
                        cardStyle = myCardStyle,
                        onCardStyleChange = { myCardStyleName = it.name },
                        isDarkTheme = isDarkTheme,
                        onDarkThemeChange = { darkThemeOverride = it },
                        forceAuthPreview = true,
                        onBackToNearby = {
                            previewLogin = false
                            vm.go(Screen.Nearby)
                        },
                    )
                } else {
                    when (screen) {
                        Screen.Onboarding -> OnboardingScreen(
                            vm = vm,
                            cardStyle = myCardStyle,
                            onCardStyleChange = { myCardStyleName = it.name },
                            isDarkTheme = isDarkTheme,
                            onDarkThemeChange = { darkThemeOverride = it },
                            onWipeLocalData = onWipeLocalData,
                            onBackToNearby = { vm.go(Screen.Nearby) },
                        )
                        Screen.EventJoin -> {
                            if (manualEventJoin) {
                                EventJoinScreen(
                                    initialCode = currentEventCode,
                                    initialLookingMask = lookingForMask,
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
                        Screen.Nearby -> NearbyScreen(
                            vm = vm,
                            hasJoinedEvent = hasJoinedEvent,
                            eventCode = currentEventCode,
                            onOpenJoinEvent = {
                                manualEventJoin = true
                                vm.go(Screen.EventJoin)
                            },
                            ensurePermissions = ensurePermissions,
                        )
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
                    sessionState = sessionState,
                    rssiMin = rssiMin,
                    onRssiMinChange = vm::setRssiMin,
                    activePreview = previewExchange,
                    isDarkTheme = isDarkTheme,
                    onDarkThemeChange = { darkThemeOverride = it },
                    onPreviewLogin = {
                        previewExchange = null
                        previewLogin = true
                        demoSheetOpen = false
                    },
                    onSimulatePeer = {
                        previewLogin = false
                        previewExchange = null
                        demoSheetOpen = false
                        pendingSimulatePeer = true
                    },
                    onSimulateExchange = {
                        previewLogin = false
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
    var skillMask by remember(user) { mutableStateOf(user?.skillMask ?: Skills.KOTLIN) }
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
                            Text("Exit login preview", color = HailoColors.PrimaryAction, style = MaterialTheme.typography.labelLarge)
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
                    placeholder = { Text("mika@example.com", color = HailoColors.Outline) },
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
                            text = "New to Hailo? Sign up",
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
                    placeholder = { Text("mika@example.com", color = HailoColors.Outline) },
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
                        { Text("Passwords do not match.", style = MaterialTheme.typography.bodySmall) }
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
                            text = "Already have an account? Log in",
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(bottom = HailoSpacing.Xl),
        verticalArrangement = Arrangement.spacedBy(HailoSpacing.Md),
    ) {
        ScreenEyebrow(label = if (user != null && !forceAuthPreview) "MY PROFILE" else "CARD CUSTOMIZATION")

        Column(verticalArrangement = Arrangement.spacedBy(HailoSpacing.Xs)) {
            Text(
                text = if (user != null) "Edit your card." else "Make your card.",
                style = MaterialTheme.typography.headlineLarge,
            )
            Text(
                text = "Built to make your network grow.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        Badge(
            name = name.trim().ifBlank { "Your name" },
            role = role.trim().ifBlank { "Course or role" },
            skills = Skills.names(skillMask),
            style = cardStyle,
            showBrandHeader = true,
            showInitials = false,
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
            placeholder = { Text("Mika Reyes", color = HailoColors.Outline) },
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
            label = { Text("Course or role") },
            placeholder = { Text("Product designer", color = HailoColors.Outline) },
            singleLine = true,
            shape = fieldShape,
            colors = fieldColors,
            modifier = Modifier.fillMaxWidth(),
        )

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Skills",
                style = MaterialTheme.typography.labelLarge,
                color = HailoColors.SupportingText,
            )
            val showAllSkills = skillsExpanded || skillMask == 0
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(HailoSpacing.Sm),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Skills.all.forEach { (label, bit) ->
                    val selected = (skillMask and bit) != 0
                    if (showAllSkills || selected) {
                        FilterChip(
                            selected = selected,
                            onClick = { skillMask = skillMask xor bit },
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
                AssistChip(
                    onClick = { skillsExpanded = !skillsExpanded },
                    shape = RoundedCornerShape(HailoRadii.Pill),
                    colors = AssistChipDefaults.assistChipColors(
                        containerColor = HailoColors.Surface,
                        labelColor = HailoColors.PrimaryText,
                    ),
                    border = BorderStroke(1.dp, HailoColors.Outline),
                    label = {
                        Text(
                            text = if (showAllSkills) "Done" else "+ Edit skills",
                            style = MaterialTheme.typography.labelMedium,
                        )
                    },
                )
            }
        }

        val sanitizedLink = sanitizeHttpsLink(link)
        val linkError = link.isNotBlank() && sanitizedLink == null
        OutlinedTextField(
            value = link,
            onValueChange = { link = it },
            label = { Text("LinkedIn or GitHub link") },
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
            placeholder = { Text("I design tools for student teams.", color = HailoColors.Outline) },
            maxLines = 3,
            shape = fieldShape,
            colors = fieldColors,
            modifier = Modifier.fillMaxWidth(),
        )

        CardColorPicker(selected = cardStyle, onSelect = onCardStyleChange)

        Spacer(Modifier.height(HailoSpacing.Xs))

        HailoPrimaryButton(
            onClick = {
                vm.saveProfile(
                    name.trim(),
                    role.trim().ifBlank { "CS Student" },
                    sanitizedLink.orEmpty(),
                    bio.trim(),
                    skillMask,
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
                text = if (user != null) "Save my card" else "Create my card",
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
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                TextButton(onClick = onBackToNearby) {
                    ArrowLeftIcon(color = HailoColors.PrimaryAction, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Back to nearby", color = HailoColors.PrimaryAction, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EventJoinScreen(
    initialCode: String = DEFAULT_EVENT_CODE,
    initialLookingMask: Int = 0,
    onJoinEvent: (String, Int) -> Unit,
    onBackToNearby: () -> Unit,
) {
    var code by rememberSaveable(initialCode) { mutableStateOf(initialCode) }
    var lookingMask by rememberSaveable(initialLookingMask) { mutableStateOf(initialLookingMask) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(bottom = HailoSpacing.Xl),
        verticalArrangement = Arrangement.spacedBy(HailoSpacing.Md),
    ) {
        ScreenEyebrow(label = "EVENT ACCESS")

        Column(verticalArrangement = Arrangement.spacedBy(HailoSpacing.Xs)) {
            Text(
                text = "Join your event.",
                style = MaterialTheme.typography.headlineLarge,
            )
            Text(
                text = "Enter an event code to discover peers at that event.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        EventInvitationCard(code = code)

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Event code",
                style = MaterialTheme.typography.labelLarge,
                color = HailoColors.SupportingText,
            )
            OutlinedTextField(
                value = code,
                onValueChange = { code = it },
                singleLine = true,
                textStyle = TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.sp,
                ),
                shape = RoundedCornerShape(HailoRadii.Field),
                colors = hailoTextFieldColors(),
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = "Use the code on your event invitation.",
                style = MaterialTheme.typography.bodySmall,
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
                Skills.all.forEach { (label, bit) ->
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

        HailoPrimaryButton(
            enabled = code.isNotBlank(),
            onClick = { onJoinEvent(code.trim(), lookingMask) },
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

        Text(
            text = "Event-scoped & encrypted · Only attendees with the same event code can see your encrypted skill tags. Switching events stops discovery and resets handshake tokens.",
            style = MaterialTheme.typography.bodySmall,
            color = HailoColors.SupportingText,
        )

        HailoSecondaryButton(onClick = onBackToNearby) {
            ArrowLeftIcon(color = LocalContentColor.current, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(HailoSpacing.Sm))
            Text("Back to nearby", style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
fun NearbyScreen(
    vm: HailoViewModel,
    hasJoinedEvent: Boolean = true,
    eventCode: String = DEFAULT_EVENT_CODE,
    onOpenJoinEvent: () -> Unit = {},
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
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f).padding(end = HailoSpacing.Md),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = "EVENT",
                            style = MaterialTheme.typography.labelSmall,
                            color = HailoColors.SupportingText,
                        )
                        Text(
                            text = "At an event?",
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                    HailoStatusPill(
                        text = "Join event",
                        containerColor = HailoColors.SelectedContainer,
                        contentColor = HailoColors.PrimaryAction,
                        borderColor = HailoColors.PrimaryAction.copy(alpha = 0.5f),
                        onClick = onOpenJoinEvent,
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 56.dp, bottom = 24.dp, start = HailoSpacing.Lg, end = HailoSpacing.Lg),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(HailoSpacing.Sm),
            ) {
                RadarIcon(
                    color = HailoColors.SupportingText,
                    modifier = Modifier.size(34.dp),
                )
                Spacer(Modifier.height(HailoSpacing.Xs))
                Text(
                    text = "Meet people at your event",
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = "Join with an event code whenever you’re ready.",
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                )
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
                        text = "${peers.size} peers · " + if (running) "Discovery active" else "Discovery paused",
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
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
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
                                text = currentEvent?.name ?: eventDisplayName(eventCode),
                                style = MaterialTheme.typography.titleMedium,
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
                            onClick = onOpenJoinEvent,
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
                    HailoSecondaryButton(onClick = { vm.stop() }) {
                        Text(
                            text = "Stop discovery",
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                } else {
                    HailoPrimaryButton(onClick = { showPermissionRationale = true }) {
                        Text(
                            text = "Start discovery",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(HailoSpacing.Md)) {
                Row(horizontalArrangement = Arrangement.spacedBy(HailoSpacing.Sm)) {
                    FilterChip(
                        selected = radar,
                        onClick = { radar = true },
                        shape = RoundedCornerShape(HailoRadii.Pill),
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = HailoColors.Surface,
                            labelColor = HailoColors.SupportingText,
                            selectedContainerColor = HailoColors.VerifiedContainer,
                            selectedLabelColor = HailoColors.ActiveConnection,
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = radar,
                            borderColor = HailoColors.Outline,
                            selectedBorderColor = HailoColors.ActiveConnection.copy(alpha = 0.45f),
                        ),
                        label = { Text("Radar", style = MaterialTheme.typography.labelMedium) },
                    )
                    FilterChip(
                        selected = !radar,
                        onClick = { radar = false },
                        shape = RoundedCornerShape(HailoRadii.Pill),
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = HailoColors.Surface,
                            labelColor = HailoColors.SupportingText,
                            selectedContainerColor = HailoColors.VerifiedContainer,
                            selectedLabelColor = HailoColors.ActiveConnection,
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = !radar,
                            borderColor = HailoColors.Outline,
                            selectedBorderColor = HailoColors.ActiveConnection.copy(alpha = 0.45f),
                        ),
                        label = { Text("List", style = MaterialTheme.typography.labelMedium) },
                    )
                }

                if (radar) {
                    SignalRadar(peers)
                }

                Text(
                    text = "Tap Interested to open a 30-second mutual handshake. Your full card is only shared after both phones agree.",
                    style = MaterialTheme.typography.bodySmall,
                    color = HailoColors.PrimaryText,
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
                                text = if (running) "Nobody nearby yet" else "Ready to meet people?",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = if (running) {
                                    "Leave discovery on while other attendees join this event."
                                } else {
                                    "Start discovery when you’re ready to share your skill tags with others here."
                                },
                                style = MaterialTheme.typography.bodySmall,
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
private fun SignalRadar(peers: List<DiscoveredPeer>) {
    val rings = HailoColors.Outline.copy(alpha = 0.75f)
    val signal = HailoColors.ActiveConnection
    val me = HailoColors.PrimaryAction
    Canvas(Modifier.fillMaxWidth().height(168.dp)) {
        val radius = size.minDimension * 0.44f
        for (i in 1..3) {
            drawCircle(rings, radius * i / 3f, style = Stroke(1.dp.toPx()))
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

@Composable
fun HandshakeScreen(
    vm: HailoViewModel,
    previewState: ExchangeState? = null,
    onDismissPreview: (() -> Unit)? = null,
) {
    val state by vm.exchangeState.collectAsState()
    val exchangeDebug by vm.exchangeDebug.collectAsState()
    val nfcState by vm.nfcState.collectAsState()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = HailoSpacing.Xl),
        verticalArrangement = Arrangement.spacedBy(HailoSpacing.Md),
    ) {
        if (previewState != null) {
            HailoStatusPill(
                text = "UI preview · local state only",
                containerColor = HailoColors.VerifiedContainer,
                contentColor = HailoColors.ActiveConnection,
                borderColor = HailoColors.ActiveConnection.copy(alpha = 0.45f),
            )
        }
        when (val current = previewState ?: state) {
            ExchangeState.Idle -> {
                when (val nfc = nfcState) {
                    is NfcState.Ready -> {
                        Text("Hold phones back-to-back", style = MaterialTheme.typography.headlineLarge)
                        HailoStatusPill(
                            text = "NFC active · encrypted token tap",
                            containerColor = HailoColors.VerifiedContainer,
                            contentColor = HailoColors.ActiveConnection,
                            borderColor = HailoColors.ActiveConnection.copy(alpha = 0.45f),
                        )
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(
                            text = "Tap the upper-middle backs of both phones together and hold steady for 2 seconds.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    is NfcState.Failed -> {
                        Text("NFC tap interrupted", style = MaterialTheme.typography.headlineLarge)
                        Text(nfc.reason, style = MaterialTheme.typography.bodyMedium)
                        HailoPrimaryButton(onClick = { vm.startNfcFallback() }) {
                            Text("Retry NFC tap", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    else -> Text("Ready to meet?", style = MaterialTheme.typography.headlineLarge)
                }
            }
            is ExchangeState.Waiting -> {
                val label = "#${current.peerId.toString().takeLast(4)}"
                var secondsLeft by remember(current.peerId) { mutableStateOf(30) }
                LaunchedEffect(current.peerId) {
                    while (secondsLeft > 0) {
                        delay(1_000L)
                        secondsLeft--
                    }
                }
                Text("Waiting for $label", style = MaterialTheme.typography.headlineLarge)
                HailoStatusPill(
                    text = "Expires in ${secondsLeft}s · 30s token window",
                    containerColor = HailoColors.SelectedContainer,
                    contentColor = HailoColors.OnSelectedContainer,
                    borderColor = HailoColors.PrimaryAction.copy(alpha = 0.45f),
                )
                LinearProgressIndicator(
                    progress = { (secondsLeft / 30f).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = "No personal details are sent until both phones verify a fresh event token.",
                    style = MaterialTheme.typography.bodySmall,
                    color = HailoColors.SupportingText,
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
                val label = "#${current.peerId.toString().takeLast(4)}"
                Text("Connecting to $label…", style = MaterialTheme.typography.headlineLarge)
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    text = "Verifying 30-second handshake token before revealing name & role…",
                    style = MaterialTheme.typography.bodySmall,
                    color = HailoColors.SupportingText,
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
                Text("Confirm connection?", style = MaterialTheme.typography.headlineLarge)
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
                    showBrandHeader = false,
                    showInitials = true,
                )
                Text(
                    text = "Only name, role, and skills are shown here. Your bio and social link are shared and saved only if you both accept.",
                    style = MaterialTheme.typography.bodySmall,
                    color = HailoColors.SupportingText,
                )
                if (current.localAccepted) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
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
                Text("Exchange interrupted", style = MaterialTheme.typography.headlineLarge)
                Text(current.reason, style = MaterialTheme.typography.bodyMedium)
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
                val verifiedLabel = if (current.channel == "NFC_TAP") "NFC Tap Verified" else "Mutual Swipe Verified"
                Text("Connected!", style = MaterialTheme.typography.headlineLarge)
                HailoStatusPill(
                    text = verifiedLabel,
                    containerColor = HailoColors.VerifiedContainer,
                    contentColor = HailoColors.ActiveConnection,
                    borderColor = HailoColors.ActiveConnection.copy(alpha = 0.45f),
                )
                ReceivedProfile(current.card)
                Text("Encrypted and saved on this phone.", style = MaterialTheme.typography.bodyMedium)
                HailoPrimaryButton(onClick = { vm.go(Screen.Saved) }) {
                    PeopleIcon(color = LocalContentColor.current, modifier = Modifier.size(18.dp))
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
        HailoSecondaryButton(onClick = { onDismissPreview?.invoke() ?: vm.go(Screen.Nearby) }) {
            ArrowLeftIcon(color = LocalContentColor.current, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(HailoSpacing.Sm))
            Text("Back to nearby", style = MaterialTheme.typography.labelLarge)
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
            Column(verticalArrangement = Arrangement.spacedBy(HailoSpacing.Sm)) {
                Text("Connections", style = MaterialTheme.typography.headlineLarge)
                Text(
                    text = "Encrypted on this phone · Offline-first · ${logs.size}",
                    style = MaterialTheme.typography.bodyMedium,
                )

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
                    Text(
                        text = "Your first introduction will appear here after you both share cards.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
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
                ReceivedProfile(
                    card = card,
                    eventLabel = eventNames[log.eventHash],
                    methodLabel = log.method,
                    onDelete = { vm.deleteConnection(log.id, log.peerShortId) },
                )
            }
        }
    }
}
