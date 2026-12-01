package com.hailo.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hailo.app.exchange.ExchangeState
import com.hailo.app.model.CardPayload
import com.hailo.app.proximity.BleStatus
import hailo.shared.generated.resources.Res
import hailo.shared.generated.resources.balsamiq_sans_bold
import hailo.shared.generated.resources.balsamiq_sans_bold_italic
import hailo.shared.generated.resources.balsamiq_sans_italic
import hailo.shared.generated.resources.balsamiq_sans_regular
import hailo.shared.generated.resources.logo_mark_black
import hailo.shared.generated.resources.logo_mark_purple
import hailo.shared.generated.resources.logo_mark_white
import hailo.shared.generated.resources.logo_wordmark_black
import hailo.shared.generated.resources.logo_wordmark_white
import hailo.shared.generated.resources.mochiy_pop_one_regular
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.Font
import org.jetbrains.compose.resources.painterResource

// Flip to false before final demo to hide the visible button while keeping HaiLO long-press active.
internal const val SHOW_DEMO_TOOLS_BUTTON = true

internal object HailoColors {
    // Visual system dark palette (PDF p. 10)
    val Background = Color(0xFF111015)
    val Surface = Color(0xFF201E26)
    val PrimaryText = Color(0xFFFAF6FC)
    val SupportingText = Color(0xFFC4BBCB)
    val PrimaryAction = Color(0xFFE0AEFF)
    val OnPrimaryAction = Color(0xFF2A0D3A)
    val ActiveConnection = Color(0xFF74E4E2)
    val OnActiveConnection = Color(0xFF003737)
    val SelectedContainer = Color(0xFF432654)
    val OnSelectedContainer = Color(0xFFF4DFFF)
    val VerifiedContainer = Color(0xFF173C3C)
    val OnVerifiedContainer = Color(0xFFD9F3EF)
    val Outline = Color(0xFF46404E)
    val DisabledContainer = Color(0xFF2A2633)
    val DisabledContent = Color(0xFF7D7487)
}

internal object HailoSpacing {
    val Xs = 4.dp
    val Sm = 8.dp
    val Md = 12.dp
    val Lg = 16.dp
    val Xl = 20.dp
}

internal object HailoRadii {
    val Field = 12.dp
    val Card = 16.dp
    val Pill = 999.dp
}

// Landscape business-card ratio (~328x193 dp on a 360 dp phone; ~28 dp shorter than 1.481).
private const val CARD_LANDSCAPE_RATIO = 1.70f
private const val MARK_ASPECT_RATIO = 364f / 512f

private val ICON_STROKE = 1.6.dp

private val HailoDarkColors = darkColorScheme(
    primary = HailoColors.PrimaryAction,
    onPrimary = HailoColors.OnPrimaryAction,
    primaryContainer = HailoColors.SelectedContainer,
    onPrimaryContainer = HailoColors.OnSelectedContainer,
    secondary = HailoColors.ActiveConnection,
    onSecondary = HailoColors.OnActiveConnection,
    secondaryContainer = HailoColors.VerifiedContainer,
    onSecondaryContainer = HailoColors.OnVerifiedContainer,
    background = HailoColors.Background,
    onBackground = HailoColors.PrimaryText,
    surface = HailoColors.Surface,
    onSurface = HailoColors.PrimaryText,
    surfaceVariant = HailoColors.DisabledContainer,
    onSurfaceVariant = HailoColors.SupportingText,
    outline = HailoColors.Outline,
    outlineVariant = HailoColors.Outline.copy(alpha = 0.55f),
)

@Composable
private fun hailoTypography(): Typography {
    val displayFont = FontFamily(
        Font(Res.font.mochiy_pop_one_regular, FontWeight.Normal),
        Font(Res.font.mochiy_pop_one_regular, FontWeight.Medium),
        Font(Res.font.mochiy_pop_one_regular, FontWeight.SemiBold),
        Font(Res.font.mochiy_pop_one_regular, FontWeight.Bold),
        Font(Res.font.mochiy_pop_one_regular, FontWeight.ExtraBold),
        Font(Res.font.mochiy_pop_one_regular, FontWeight.Black),
    )
    val bodyFont = FontFamily(
        Font(Res.font.balsamiq_sans_regular, FontWeight.Normal, FontStyle.Normal),
        Font(Res.font.balsamiq_sans_regular, FontWeight.Medium, FontStyle.Normal),
        Font(Res.font.balsamiq_sans_bold, FontWeight.SemiBold, FontStyle.Normal),
        Font(Res.font.balsamiq_sans_bold, FontWeight.Bold, FontStyle.Normal),
        Font(Res.font.balsamiq_sans_italic, FontWeight.Normal, FontStyle.Italic),
        Font(Res.font.balsamiq_sans_bold_italic, FontWeight.Bold, FontStyle.Italic),
    )
    return remember(displayFont, bodyFont) {
        Typography(
            displaySmall = TextStyle(
                fontFamily = displayFont,
                fontSize = 21.sp,
                lineHeight = 26.sp,
                fontWeight = FontWeight.Normal,
                color = HailoColors.PrimaryText,
            ),
            headlineLarge = TextStyle(
                fontFamily = displayFont,
                fontSize = 25.sp,
                lineHeight = 32.sp,
                fontWeight = FontWeight.Normal,
                color = HailoColors.PrimaryText,
            ),
            headlineMedium = TextStyle(
                fontFamily = displayFont,
                fontSize = 21.sp,
                lineHeight = 27.sp,
                fontWeight = FontWeight.Normal,
                color = HailoColors.PrimaryText,
            ),
            headlineSmall = TextStyle(
                fontFamily = displayFont,
                fontSize = 18.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.Normal,
                color = HailoColors.PrimaryText,
            ),
            titleLarge = TextStyle(
                fontFamily = displayFont,
                fontSize = 18.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.Normal,
                color = HailoColors.PrimaryText,
            ),
            titleMedium = TextStyle(
                fontFamily = bodyFont,
                fontSize = 16.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.Bold,
                color = HailoColors.PrimaryText,
            ),
            titleSmall = TextStyle(
                fontFamily = bodyFont,
                fontSize = 14.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.Bold,
                color = HailoColors.PrimaryText,
            ),
            bodyLarge = TextStyle(
                fontFamily = bodyFont,
                fontSize = 16.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.Normal,
                color = HailoColors.PrimaryText,
            ),
            bodyMedium = TextStyle(
                fontFamily = bodyFont,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Normal,
                color = HailoColors.SupportingText,
            ),
            bodySmall = TextStyle(
                fontFamily = bodyFont,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                fontWeight = FontWeight.Normal,
                color = HailoColors.SupportingText,
            ),
            labelLarge = TextStyle(
                fontFamily = bodyFont,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Bold,
            ),
            labelMedium = TextStyle(
                fontFamily = bodyFont,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Normal,
            ),
            labelSmall = TextStyle(
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = 0.6.sp,
            ),
        )
    }
}

@Composable
internal fun HailoTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = HailoDarkColors,
        typography = hailoTypography(),
        content = content,
    )
}

// --- Official Logo Assets & Minimal Zero-Dependency Canvas Icons (1.6 dp unified stroke) ---

internal fun CardStyle.markResource(): DrawableResource = when (this) {
    CardStyle.Black -> Res.drawable.logo_mark_purple
    CardStyle.White -> Res.drawable.logo_mark_black
    CardStyle.Purple -> Res.drawable.logo_mark_white
}

internal fun CardStyle.wordmarkResource(): DrawableResource = when (this) {
    CardStyle.Black -> Res.drawable.logo_wordmark_white
    CardStyle.White -> Res.drawable.logo_wordmark_black
    CardStyle.Purple -> Res.drawable.logo_wordmark_black
}

@Composable
internal fun HailoMarkLogo(
    style: CardStyle = CardStyle.Black,
    modifier: Modifier = Modifier,
) {
    Image(
        painter = painterResource(style.markResource()),
        contentDescription = null,
        contentScale = ContentScale.Fit,
        modifier = modifier,
    )
}

@Composable
internal fun HailoWordmarkLogo(
    darkInk: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Image(
        painter = painterResource(if (darkInk) Res.drawable.logo_wordmark_black else Res.drawable.logo_wordmark_white),
        contentDescription = "HaiLO",
        contentScale = ContentScale.Fit,
        modifier = modifier,
    )
}

@Composable
internal fun DemoToolsIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = ICON_STROKE.toPx()
        val r = 2.1.dp.toPx()
        val rows = listOf(0.25f to 0.35f, 0.50f to 0.70f, 0.75f to 0.45f)
        for ((yFrac, knobFrac) in rows) {
            val y = size.height * yFrac
            drawLine(color, Offset(0f, y), Offset(size.width, y), stroke, StrokeCap.Round)
            drawCircle(color, r, Offset(size.width * knobFrac, y))
        }
    }
}

@Composable
internal fun RadarIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = Stroke(ICON_STROKE.toPx(), cap = StrokeCap.Round)
        val r = size.minDimension * 0.44f
        drawCircle(color, r, center, style = stroke)
        drawCircle(color, r * 0.54f, center, style = stroke)
        drawCircle(color, 1.8.dp.toPx(), center)
    }
}

@Composable
internal fun PeopleIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = Stroke(ICON_STROKE.toPx(), cap = StrokeCap.Round)
        val w = size.width
        val h = size.height
        // Primary person
        drawCircle(color, w * 0.16f, Offset(w * 0.36f, h * 0.32f), style = stroke)
        drawArc(
            color = color,
            startAngle = 195f,
            sweepAngle = 150f,
            useCenter = false,
            topLeft = Offset(w * 0.08f, h * 0.54f),
            size = Size(w * 0.56f, h * 0.50f),
            style = stroke,
        )
        // Secondary person
        drawCircle(color, w * 0.13f, Offset(w * 0.72f, h * 0.36f), style = stroke)
        drawArc(
            color = color,
            startAngle = 215f,
            sweepAngle = 120f,
            useCenter = false,
            topLeft = Offset(w * 0.50f, h * 0.58f),
            size = Size(w * 0.44f, h * 0.44f),
            style = stroke,
        )
    }
}

@Composable
internal fun PersonIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = Stroke(ICON_STROKE.toPx(), cap = StrokeCap.Round)
        drawCircle(color, size.minDimension * 0.21f, Offset(size.width * 0.5f, size.height * 0.30f), style = stroke)
        drawArc(
            color = color,
            startAngle = 195f,
            sweepAngle = 150f,
            useCenter = false,
            topLeft = Offset(size.width * 0.14f, size.height * 0.54f),
            size = Size(size.width * 0.72f, size.height * 0.58f),
            style = stroke,
        )
    }
}

@Composable
internal fun LinkIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = Stroke(ICON_STROKE.toPx(), cap = StrokeCap.Round)
        val w = size.width
        val h = size.height
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.08f, h * 0.44f),
            size = Size(w * 0.46f, h * 0.38f),
            cornerRadius = CornerRadius(h * 0.19f, h * 0.19f),
            style = stroke,
        )
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.46f, h * 0.18f),
            size = Size(w * 0.46f, h * 0.38f),
            cornerRadius = CornerRadius(h * 0.19f, h * 0.19f),
            style = stroke,
        )
        drawLine(color, Offset(w * 0.38f, h * 0.56f), Offset(w * 0.62f, h * 0.44f), ICON_STROKE.toPx(), StrokeCap.Round)
    }
}

@Composable
internal fun CheckIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val path = Path().apply {
            moveTo(size.width * 0.16f, size.height * 0.52f)
            lineTo(size.width * 0.40f, size.height * 0.76f)
            lineTo(size.width * 0.84f, size.height * 0.26f)
        }
        drawPath(path, color, style = Stroke(ICON_STROKE.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
internal fun CardGlyphIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = Stroke(ICON_STROKE.toPx(), cap = StrokeCap.Round)
        val w = size.width
        val h = size.height
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.06f, h * 0.16f),
            size = Size(w * 0.88f, h * 0.68f),
            cornerRadius = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx()),
            style = stroke,
        )
        drawCircle(color, w * 0.08f, Offset(w * 0.30f, h * 0.44f))
        drawLine(color, Offset(w * 0.50f, h * 0.40f), Offset(w * 0.78f, h * 0.40f), ICON_STROKE.toPx(), StrokeCap.Round)
        drawLine(color, Offset(w * 0.50f, h * 0.60f), Offset(w * 0.72f, h * 0.60f), ICON_STROKE.toPx(), StrokeCap.Round)
    }
}

@Composable
internal fun ArrowRightIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = ICON_STROKE.toPx()
        val y = size.height * 0.5f
        drawLine(color, Offset(size.width * 0.14f, y), Offset(size.width * 0.84f, y), stroke, StrokeCap.Round)
        val head = Path().apply {
            moveTo(size.width * 0.56f, size.height * 0.22f)
            lineTo(size.width * 0.84f, y)
            lineTo(size.width * 0.56f, size.height * 0.78f)
        }
        drawPath(head, color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
internal fun ArrowLeftIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = ICON_STROKE.toPx()
        val y = size.height * 0.5f
        drawLine(color, Offset(size.width * 0.86f, y), Offset(size.width * 0.16f, y), stroke, StrokeCap.Round)
        val head = Path().apply {
            moveTo(size.width * 0.44f, size.height * 0.22f)
            lineTo(size.width * 0.16f, y)
            lineTo(size.width * 0.44f, size.height * 0.78f)
        }
        drawPath(head, color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
internal fun EventTicketIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = Stroke(ICON_STROKE.toPx(), cap = StrokeCap.Round)
        val w = size.width
        val h = size.height
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.10f, h * 0.20f),
            size = Size(w * 0.80f, h * 0.64f),
            cornerRadius = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx()),
            style = stroke,
        )
        drawLine(color, Offset(w * 0.10f, h * 0.44f), Offset(w * 0.90f, h * 0.44f), ICON_STROKE.toPx())
        drawLine(color, Offset(w * 0.34f, h * 0.10f), Offset(w * 0.34f, h * 0.28f), ICON_STROKE.toPx(), StrokeCap.Round)
        drawLine(color, Offset(w * 0.66f, h * 0.10f), Offset(w * 0.66f, h * 0.28f), ICON_STROKE.toPx(), StrokeCap.Round)
    }
}

// --- Shared Shell & UI Primitives ---

@Composable
internal fun HailoStatusPill(
    text: String,
    containerColor: Color = HailoColors.Surface,
    contentColor: Color = HailoColors.SupportingText,
    borderColor: Color = HailoColors.Outline,
    leadingIcon: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(HailoRadii.Pill)
    Surface(
        shape = shape,
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = if (onClick != null) {
            Modifier.clip(shape).clickable(onClick = onClick)
        } else {
            Modifier
        },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            leadingIcon?.invoke()
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HailoTopBar(
    statusLabel: String,
    onOpenDemoTools: () -> Unit,
    showDemoButton: Boolean = SHOW_DEMO_TOOLS_BUTTON,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .clip(RoundedCornerShape(HailoRadii.Field))
                .combinedClickable(
                    onClick = {},
                    onLongClick = onOpenDemoTools,
                    onLongClickLabel = "Open demo tools",
                )
                .semantics { contentDescription = "HaiLO. Long-press to open demo tools." }
                .padding(end = 10.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            HailoWordmarkLogo(
                darkInk = false,
                modifier = Modifier.height(22.dp),
            )
        }

        if (showDemoButton) {
            HailoStatusPill(
                text = "Demo tools",
                containerColor = HailoColors.Surface,
                contentColor = HailoColors.SupportingText,
                borderColor = HailoColors.Outline,
                leadingIcon = {
                    DemoToolsIcon(
                        color = HailoColors.SupportingText,
                        modifier = Modifier.size(14.dp),
                    )
                },
                onClick = onOpenDemoTools,
            )
        } else {
            HailoStatusPill(text = statusLabel)
        }
    }
}

@Composable
internal fun ScreenEyebrow(label: String) {
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = HailoColors.SupportingText,
    )
}

@Composable
internal fun HailoBottomNav(
    currentScreen: Screen,
    onSelectNearby: () -> Unit,
    onSelectConnections: () -> Unit,
    onSelectProfile: () -> Unit,
) {
    Surface(
        color = HailoColors.Surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.fillMaxWidth()) {
            HorizontalDivider(color = HailoColors.Outline.copy(alpha = 0.65f))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = HailoSpacing.Md, vertical = HailoSpacing.Sm),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BottomNavItem(
                    label = "Nearby",
                    selected = currentScreen == Screen.Nearby,
                    onClick = onSelectNearby,
                    icon = { color -> RadarIcon(color, Modifier.size(18.dp)) },
                )
                BottomNavItem(
                    label = "Connections",
                    selected = currentScreen == Screen.Saved,
                    onClick = onSelectConnections,
                    icon = { color -> PeopleIcon(color, Modifier.size(18.dp)) },
                )
                BottomNavItem(
                    label = "My profile",
                    selected = currentScreen == Screen.Onboarding,
                    onClick = onSelectProfile,
                    icon = { color -> PersonIcon(color, Modifier.size(18.dp)) },
                )
            }
        }
    }
}

@Composable
private fun RowScope.BottomNavItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    icon: @Composable (Color) -> Unit,
) {
    val contentColor = if (selected) HailoColors.PrimaryAction else HailoColors.SupportingText
    Column(
        modifier = Modifier
            .weight(1f)
            .defaultMinSize(minHeight = 48.dp)
            .clip(RoundedCornerShape(HailoRadii.Field))
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(HailoRadii.Pill))
                .background(if (selected) HailoColors.SelectedContainer else Color.Transparent)
                .padding(horizontal = 18.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            icon(contentColor)
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = contentColor,
            maxLines = 1,
        )
    }
}

@Composable
internal fun hailoTextFieldColors(): TextFieldColors = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = HailoColors.PrimaryAction,
    unfocusedBorderColor = HailoColors.Outline,
    focusedContainerColor = HailoColors.Surface,
    unfocusedContainerColor = HailoColors.Background,
    focusedTextColor = HailoColors.PrimaryText,
    unfocusedTextColor = HailoColors.PrimaryText,
    focusedLabelColor = HailoColors.SupportingText,
    unfocusedLabelColor = HailoColors.SupportingText,
    cursorColor = HailoColors.PrimaryAction,
)

@Composable
internal fun HailoPrimaryButton(
    onClick: () -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(HailoRadii.Pill),
        colors = ButtonDefaults.buttonColors(
            containerColor = HailoColors.PrimaryAction,
            contentColor = HailoColors.OnPrimaryAction,
            disabledContainerColor = HailoColors.DisabledContainer,
            disabledContentColor = HailoColors.DisabledContent,
        ),
        contentPadding = PaddingValues(horizontal = HailoSpacing.Xl, vertical = 14.dp),
        modifier = modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp),
        content = content,
    )
}

@Composable
internal fun HailoSecondaryButton(
    onClick: () -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(HailoRadii.Pill),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = HailoColors.Surface,
            contentColor = HailoColors.PrimaryText,
            disabledContainerColor = HailoColors.DisabledContainer,
            disabledContentColor = HailoColors.DisabledContent,
        ),
        border = BorderStroke(1.dp, if (enabled) HailoColors.Outline else HailoColors.Outline.copy(alpha = 0.4f)),
        contentPadding = PaddingValues(horizontal = HailoSpacing.Xl, vertical = 12.dp),
        modifier = modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp),
        content = content,
    )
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
        containerColor = HailoColors.Surface,
        contentColor = HailoColors.PrimaryText,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = HailoSpacing.Xl)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(HailoSpacing.Md),
        ) {
            Text(
                text = "Demo tools",
                style = MaterialTheme.typography.titleLarge,
            )

            Surface(
                shape = RoundedCornerShape(HailoRadii.Field),
                color = HailoColors.Background,
                border = BorderStroke(1.dp, HailoColors.Outline.copy(alpha = 0.65f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "BLE status",
                        style = MaterialTheme.typography.labelMedium,
                        color = HailoColors.SupportingText,
                    )
                    DiagnosticRow("Scanner", bleStatus.scanning)
                    DiagnosticRow("Advertising", bleStatus.advertising)
                    DiagnosticRow("My ID", "#$myIdTail")
                    DiagnosticRow("Packets seen", bleStatus.packetsSeen.toString())
                    DiagnosticRow("Rejected", rejected)
                }
            }

            HailoPrimaryButton(onClick = onSimulatePeer) {
                Text("+ Simulate nearby peer", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            }

            HailoSecondaryButton(onClick = onSimulateExchange) {
                PeopleIcon(color = LocalContentColor.current, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(HailoSpacing.Sm))
                Text("Simulate exchange (Done)", style = MaterialTheme.typography.labelLarge)
            }

            HailoSecondaryButton(onClick = onClearPeers) {
                Text("Clear nearby list", style = MaterialTheme.typography.labelLarge)
            }

            HorizontalDivider(color = HailoColors.Outline.copy(alpha = 0.65f))

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Handshake UI preview",
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = "Local UI preview only. Does not change ViewModel state.",
                    style = MaterialTheme.typography.bodySmall,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(HailoSpacing.Sm),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilterChip(
                        selected = activePreview is ExchangeState.Idle,
                        onClick = { onPreviewHandshake(ExchangeState.Idle) },
                        shape = RoundedCornerShape(HailoRadii.Pill),
                        label = { Text("Idle", style = MaterialTheme.typography.labelMedium) },
                    )
                    FilterChip(
                        selected = activePreview is ExchangeState.Waiting,
                        onClick = { onPreviewHandshake(ExchangeState.Waiting(1234L)) },
                        shape = RoundedCornerShape(HailoRadii.Pill),
                        label = { Text("Waiting", style = MaterialTheme.typography.labelMedium) },
                    )
                    FilterChip(
                        selected = activePreview is ExchangeState.Connecting,
                        onClick = { onPreviewHandshake(ExchangeState.Connecting(1234L)) },
                        shape = RoundedCornerShape(HailoRadii.Pill),
                        label = { Text("Connecting", style = MaterialTheme.typography.labelMedium) },
                    )
                    FilterChip(
                        selected = activePreview is ExchangeState.Failed,
                        onClick = { onPreviewHandshake(ExchangeState.Failed("Connection timed out")) },
                        shape = RoundedCornerShape(HailoRadii.Pill),
                        label = { Text("Failed", style = MaterialTheme.typography.labelMedium) },
                    )
                }
                if (activePreview != null) {
                    TextButton(onClick = onClearPreview) {
                        Text("Exit UI preview", color = HailoColors.PrimaryAction)
                    }
                }
            }

            TextButton(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Close", color = HailoColors.PrimaryAction)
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
            modifier = Modifier.padding(end = HailoSpacing.Md),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall,
            color = HailoColors.PrimaryText,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

// --- Card Styles & Shared Cards ---

enum class CardStyle(
    val start: Color,
    val mid: Color,
    val end: Color,
    val ink: Color,
    val subInk: Color,
    val mark: Color,
    val wave: Color,
    val border: Color,
    val swatch: Color,
) {
    Black(
        start = Color(0xFF06040A),
        mid = Color(0xFF2E0446),
        end = Color(0xFF6B0189),
        ink = HailoColors.PrimaryText,
        subInk = HailoColors.SupportingText,
        mark = Color(0xFFD500FF),
        wave = HailoColors.PrimaryAction,
        border = Color(0x1EFFFFFF),
        swatch = HailoColors.Background,
    ),
    White(
        start = Color(0xFFFFFFFF),
        mid = Color(0xFFF2F0F5),
        end = Color(0xFFDCD8E2),
        ink = HailoColors.Background,
        subInk = Color(0xFF4D4655),
        mark = HailoColors.Background,
        wave = Color(0xFF7B7384),
        border = Color(0xFFCFC8D6),
        swatch = Color(0xFFFFFFFF),
    ),
    Purple(
        start = Color(0xFFD500FF),
        mid = Color(0xFFC75DF0),
        end = Color(0xFFBEA4C6),
        ink = HailoColors.OnPrimaryAction,
        subInk = Color(0xFF3A1A48),
        mark = Color(0xFFFFFFFF),
        wave = Color(0xFFFFFFFF),
        border = Color(0x3DFFFFFF),
        swatch = Color(0xFFD500FF),
    ),
}

private fun cardGradient(style: CardStyle): Brush = when (style) {
    CardStyle.Black -> Brush.linearGradient(
        colorStops = arrayOf(
            0.00f to Color(0xFF000000),
            0.50f to Color(0xFF280030),
            1.00f to Color(0xFF630076),
        ),
    )
    CardStyle.White -> Brush.linearGradient(
        colorStops = arrayOf(
            0.00f to Color(0xFFFFFFFF),
            0.55f to Color(0xFFF2F0F5),
            1.00f to Color(0xFFDCD8E2),
        ),
    )
    CardStyle.Purple -> Brush.linearGradient(
        colorStops = arrayOf(
            0.00f to Color(0xFFD500FF),
            0.52f to Color(0xFFC75DF0),
            1.00f to Color(0xFFBEA4C6),
        ),
    )
}

internal fun initialsOf(name: String): String {
    val parts = name.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
    return when {
        parts.isEmpty() -> "?"
        parts.size == 1 -> parts[0].take(2).uppercase()
        else -> "${parts.first().first()}${parts.last().first()}".uppercase()
    }
}

@Composable
internal fun Badge(
    name: String,
    role: String,
    skills: List<String>,
    style: CardStyle = CardStyle.Black,
    showBrandHeader: Boolean = true,
    showInitials: Boolean = false,
) {
    val shape = RoundedCornerShape(HailoRadii.Card)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(CARD_LANDSCAPE_RATIO)
            .clip(shape)
            .background(cardGradient(style))
            .border(1.dp, style.border, shape),
    ) {
        val markHeight = maxHeight * 0.72f
        val markWidth = markHeight * MARK_ASPECT_RATIO
        val visibleMarkEndPadding = markWidth * 0.56f + 16.dp

        HailoMarkLogo(
            style = style,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .height(markHeight)
                .offset(x = markWidth * 0.49f),
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 20.dp, top = 18.dp, bottom = 18.dp, end = visibleMarkEndPadding),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (showInitials) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(if (style == CardStyle.Black) HailoColors.Background else Color.White)
                            .border(1.dp, style.border, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = initialsOf(name),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = if (style == CardStyle.Black) HailoColors.PrimaryText else HailoColors.Background,
                        )
                    }
                }
                if (showBrandHeader || showInitials) {
                    Image(
                        painter = painterResource(style.wordmarkResource()),
                        contentDescription = "HaiLO",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.height(if (showInitials) 15.dp else 18.dp),
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = name,
                    style = MaterialTheme.typography.headlineMedium,
                    color = style.ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (role.isNotBlank()) {
                    Text(
                        text = role,
                        style = MaterialTheme.typography.bodyLarge,
                        fontSize = 15.sp,
                        color = style.subInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (skills.isNotEmpty()) {
                    Text(
                        text = skills.joinToString(" · "),
                        style = MaterialTheme.typography.labelMedium,
                        color = style.subInk.copy(alpha = 0.88f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
internal fun EventInvitationCard(code: String) {
    val cleanCode = code.trim().ifBlank { "CICS-2026" }
    val isDefaultEvent = cleanCode.equals("CICS-2026", ignoreCase = true)
    val style = CardStyle.Black
    val shape = RoundedCornerShape(HailoRadii.Card)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(CARD_LANDSCAPE_RATIO)
            .clip(shape)
            .background(cardGradient(style))
            .border(1.dp, style.border, shape),
    ) {
        val markHeight = maxHeight * 0.72f
        val markWidth = markHeight * MARK_ASPECT_RATIO

        HailoMarkLogo(
            style = CardStyle.Black,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .height(markHeight)
                .offset(x = markWidth * 0.14f),
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            HailoWordmarkLogo(
                darkInk = false,
                modifier = Modifier.height(18.dp),
            )

            Column(
                modifier = Modifier.padding(end = markWidth * 0.92f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (isDefaultEvent) {
                    Text(
                        text = "CICS",
                        style = MaterialTheme.typography.headlineLarge,
                        color = style.ink,
                    )
                    Text(
                        text = "Tech Summit",
                        style = MaterialTheme.typography.titleMedium,
                        color = style.ink,
                    )
                } else {
                    Text(
                        text = cleanCode.uppercase(),
                        style = MaterialTheme.typography.headlineMedium,
                        color = style.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "Offline event room",
                        style = MaterialTheme.typography.bodyMedium,
                        color = style.subInk,
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                HorizontalDivider(color = Color.White.copy(alpha = 0.20f))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (isDefaultEvent) "NOV 25, 2026" else cleanCode.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = style.subInk,
                    )
                    Text(
                        text = "EVENT INVITATION",
                        style = MaterialTheme.typography.labelSmall,
                        color = style.subInk,
                    )
                }
            }
        }
    }
}

@Composable
internal fun CardColorPicker(
    selected: CardStyle,
    onSelect: (CardStyle) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(HailoSpacing.Sm)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Card color",
                style = MaterialTheme.typography.labelLarge,
                color = HailoColors.SupportingText,
            )
            Text(
                text = selected.name,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = HailoColors.PrimaryText,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CardStyle.entries.forEach { choice ->
                val isSelected = selected == choice
                Row(
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(RoundedCornerShape(HailoRadii.Field))
                        .clickable(role = Role.RadioButton) { onSelect(choice) }
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(HailoSpacing.Sm),
                ) {
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(choice.swatch)
                            .border(
                                width = if (isSelected) 2.dp else 1.dp,
                                color = if (isSelected) HailoColors.PrimaryAction else HailoColors.Outline,
                                shape = CircleShape,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isSelected) {
                            CheckIcon(
                                color = if (choice == CardStyle.White) HailoColors.Background else HailoColors.PrimaryText,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                    Text(
                        text = choice.name,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (isSelected) HailoColors.PrimaryText else HailoColors.SupportingText,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReceivedProfile(
    card: CardPayload,
    expanded: Boolean = true,
    onClick: (() -> Unit)? = null,
) {
    val containerShape = RoundedCornerShape(HailoRadii.Card)
    Surface(
        shape = containerShape,
        color = HailoColors.Surface,
        border = BorderStroke(1.dp, HailoColors.Outline),
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clip(containerShape).clickable(onClick = onClick) else Modifier),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Badge(
                name = card.fullName,
                role = card.courseOrRole,
                skills = if (expanded) emptyList() else card.skills,
                style = CardStyle.Black,
                showBrandHeader = false,
                showInitials = true,
            )
            if (expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(HailoSpacing.Lg),
                    verticalArrangement = Arrangement.spacedBy(HailoSpacing.Md),
                ) {
                    if (card.skills.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(HailoSpacing.Sm),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            card.skills.forEach { skill ->
                                HailoStatusPill(
                                    text = skill,
                                    containerColor = HailoColors.SelectedContainer,
                                    contentColor = HailoColors.OnSelectedContainer,
                                    borderColor = HailoColors.PrimaryAction.copy(alpha = 0.35f),
                                )
                            }
                        }
                    }
                    if (card.bio.isNotBlank()) {
                        Text(
                            text = card.bio,
                            style = MaterialTheme.typography.bodyMedium,
                            color = HailoColors.PrimaryText,
                        )
                    }
                    if (card.socialLink.isNotBlank()) {
                        val uri = LocalUriHandler.current
                        val link = card.socialLink.trim()
                        val address = if ("://" in link) link else "https://$link"
                        ProfileLink(link, address, uri)
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileLink(label: String, address: String, uri: UriHandler) {
    val failed = remember(address) { mutableStateOf(false) }
    val valid = address.startsWith("https://", true) || address.startsWith("http://", true)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(HailoSpacing.Sm),
        ) {
            LinkIcon(color = HailoColors.SupportingText, modifier = Modifier.size(15.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = HailoColors.SupportingText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        HailoSecondaryButton(
            onClick = { failed.value = runCatching { uri.openUri(address) }.isFailure },
            enabled = valid,
        ) {
            LinkIcon(color = LocalContentColor.current, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(HailoSpacing.Sm))
            Text("Open profile link", style = MaterialTheme.typography.labelLarge)
        }
        if (failed.value) {
            Text("Couldn’t open the profile link.", style = MaterialTheme.typography.bodySmall)
        }
    }
}
