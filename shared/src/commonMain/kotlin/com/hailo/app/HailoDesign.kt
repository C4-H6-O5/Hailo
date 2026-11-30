package com.hailo.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hailo.app.exchange.ExchangeState
import com.hailo.app.model.CardPayload
import com.hailo.app.proximity.BleStatus

// Flip to false before final polish to hide the visible button while keeping HAILO long-press active.
internal const val SHOW_DEMO_TOOLS_BUTTON = true

private val HailoDarkColors = darkColorScheme(
    primary = Color(0xFFE0AEFF),
    onPrimary = Color(0xFF321042),
    primaryContainer = Color(0xFF432654),
    onPrimaryContainer = Color(0xFFF4DFFF),
    secondary = Color(0xFF74E4E2),
    onSecondary = Color(0xFF003737),
    secondaryContainer = Color(0xFF173C3C),
    onSecondaryContainer = Color(0xFFD9F3EF),
    background = Color(0xFF111015),
    onBackground = Color(0xFFFAF6FC),
    surface = Color(0xFF201E26),
    onSurface = Color(0xFFFAF6FC),
    surfaceVariant = Color(0xFF2A2633),
    onSurfaceVariant = Color(0xFFC4BBCB),
    outline = Color(0xFF46404E),
    outlineVariant = Color(0xFF332E3B),
)

@Composable
internal fun HailoTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = HailoDarkColors, content = content)
}

@Composable
internal fun HailoMarkIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = w * 0.22f
        for (x in listOf(0.24f, 0.76f)) {
            drawCircle(color, w * 0.13f, Offset(w * x, h * 0.18f))
            drawLine(color, Offset(w * x, h * 0.40f), Offset(w * x, h * 0.86f), stroke, StrokeCap.Round)
        }
        drawArc(
            color = color,
            startAngle = 0f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(w * 0.24f, h * 0.24f),
            size = Size(w * 0.52f, h * 0.36f),
            style = Stroke(stroke, cap = StrokeCap.Round),
        )
    }
}

@Composable
internal fun DemoToolsIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = 1.6.dp.toPx()
        val r = 2.2.dp.toPx()
        val rows = listOf(0.25f to 0.35f, 0.50f to 0.70f, 0.75f to 0.45f)
        for ((yFrac, knobFrac) in rows) {
            val y = size.height * yFrac
            drawLine(color, Offset(0f, y), Offset(size.width, y), stroke, StrokeCap.Round)
            drawCircle(color, r, Offset(size.width * knobFrac, y))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HailoTopBar(
    onOpenDemoTools: () -> Unit,
    showDemoButton: Boolean = SHOW_DEMO_TOOLS_BUTTON,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .clip(RoundedCornerShape(10.dp))
                .combinedClickable(
                    onClick = {},
                    onLongClick = onOpenDemoTools,
                    onLongClickLabel = "Open demo tools",
                )
                .semantics { contentDescription = "HAILO. Long-press to open demo tools." }
                .padding(end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            HailoMarkIcon(
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
            Text(
                text = "HAILO",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }

        if (showDemoButton) {
            OutlinedButton(
                onClick = onOpenDemoTools,
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            ) {
                DemoToolsIcon(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Demo tools",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        } else {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            ) {
                Text(
                    text = "Offline",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun DemoToolsSheet(
    myIdTail: String,
    bleStatus: BleStatus,
    rejected: String,
    activePreview: ExchangeState?,
    onSimulatePeer: () -> Unit,
    onSimulateExchange: () -> Unit,
    onClearPeers: () -> Unit,
    onPreviewHandshake: (ExchangeState) -> Unit,
    onClearPreview: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Demo controls",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.background,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "BLE status",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    DiagnosticRow("Scanner", bleStatus.scanning)
                    DiagnosticRow("Advertising", bleStatus.advertising)
                    DiagnosticRow("My ID", "#$myIdTail")
                    DiagnosticRow("Packets seen", bleStatus.packetsSeen.toString())
                    DiagnosticRow("Rejected", rejected)
                }
            }

            Button(
                onClick = onSimulatePeer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("+ Simulate nearby peer")
            }

            OutlinedButton(
                onClick = onSimulateExchange,
                modifier = Modifier.fillMaxWidth(),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            ) {
                Text("Simulate exchange (Done)")
            }

            OutlinedButton(
                onClick = onClearPeers,
                modifier = Modifier.fillMaxWidth(),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            ) {
                Text("Clear nearby list")
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Handshake UI preview",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "Local UI preview only. Does not change ViewModel state.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilterChip(
                        selected = activePreview is ExchangeState.Idle,
                        onClick = { onPreviewHandshake(ExchangeState.Idle) },
                        label = { Text("Idle") },
                    )
                    FilterChip(
                        selected = activePreview is ExchangeState.Waiting,
                        onClick = { onPreviewHandshake(ExchangeState.Waiting(1234L)) },
                        label = { Text("Waiting") },
                    )
                    FilterChip(
                        selected = activePreview is ExchangeState.Connecting,
                        onClick = { onPreviewHandshake(ExchangeState.Connecting(1234L)) },
                        label = { Text("Connecting") },
                    )
                    FilterChip(
                        selected = activePreview is ExchangeState.Failed,
                        onClick = { onPreviewHandshake(ExchangeState.Failed("Connection timed out")) },
                        label = { Text("Failed") },
                    )
                }
                if (activePreview != null) {
                    TextButton(onClick = onClearPreview) {
                        Text("Exit UI preview")
                    }
                }
            }

            TextButton(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Close")
            }
        }
    }
}

@Composable
private fun DiagnosticRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 12.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

internal enum class CardStyle(val start: Color, val end: Color, val ink: Color, val mark: Color) {
    Black(Color.Black, Color(0xFF640178), Color.White, Color(0xFFD500FF)),
    White(Color.White, Color(0xFFDEDDDD), Color.Black, Color.Black),
    Purple(Color(0xFFD400FE), Color(0xFFBBA5C1), Color.Black, Color.White)
}

@Composable
internal fun Badge(name: String, role: String, skills: List<String>, style: CardStyle = CardStyle.Black) {
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
        .background(Brush.linearGradient(listOf(style.start, style.end))).padding(16.dp)) {
        Canvas(Modifier.align(Alignment.CenterEnd).size(54.dp, 80.dp)) {
            val w = size.width
            for (fraction in listOf(.22f, .78f)) {
                drawCircle(style.mark, w * .14f, Offset(w * fraction, w * .17f))
                drawLine(style.mark, Offset(w * fraction, w * .42f), Offset(w * fraction, w * 1.2f), w * .25f)
            }
            drawArc(style.mark, 0f, 180f, false, Offset(w * .22f, w * .15f),
                Size(w * .56f, w * .56f), style = Stroke(w * .25f))
        }
        Column(Modifier.padding(end = 68.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("HAILO", color = style.ink, style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.height(6.dp))
            Text(name, color = style.ink, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            if (role.isNotBlank()) Text(role, color = style.ink)
            if (skills.isNotEmpty()) Text(skills.joinToString(" · "), color = style.ink, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
internal fun ReceivedProfile(card: CardPayload) {
    Badge(card.fullName, card.courseOrRole, card.skills)
    if (card.bio.isNotBlank()) Text(card.bio)
    if (card.socialLink.isNotBlank()) {
        val uri = LocalUriHandler.current
        val link = card.socialLink.trim()
        val address = if ("://" in link) link else "https://$link"
        ProfileLink(link, address, uri)
    }
}

@Composable
private fun ProfileLink(label: String, address: String, uri: UriHandler) {
    val failed = remember(address) { mutableStateOf(false) }
    TextButton(onClick = {
        failed.value = runCatching { uri.openUri(address) }.isFailure
    }, enabled = address.startsWith("https://", true) || address.startsWith("http://", true)) { Text(label) }
    if (failed.value) Text("Couldn’t open the profile link.")
}