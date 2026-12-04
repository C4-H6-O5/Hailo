package com.hailo.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hailo.app.exchange.ExchangeState
import com.hailo.app.model.CARD_BLACK
import com.hailo.app.model.CARD_PURPLE
import com.hailo.app.model.CARD_WHITE
import com.hailo.app.model.sanitizeHttpsLink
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
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.Font
import org.jetbrains.compose.resources.painterResource
import kotlin.math.PI
import kotlin.math.sin

// Flip to false before final demo to hide the visible button while keeping HaiLO long-press active.
internal const val SHOW_DEMO_TOOLS_BUTTON = true

internal data class HailoPalette(
    val isDark: Boolean,
    val background: Color,
    val surface: Color,
    val primaryText: Color,
    val supportingText: Color,
    val primaryAction: Color,
    val onPrimaryAction: Color,
    val activeConnection: Color,
    val onActiveConnection: Color,
    val selectedContainer: Color,
    val onSelectedContainer: Color,
    val verifiedContainer: Color,
    val onVerifiedContainer: Color,
    val outline: Color,
    val disabledContainer: Color,
    val disabledContent: Color,
)

// Visual system dark + light palettes (PDF p. 11)
internal val HailoDarkPalette = HailoPalette(
    isDark = true,
    background = Color(0xFF111015),
    surface = Color(0xFF201E26),
    primaryText = Color(0xFFFAF6FC),
    supportingText = Color(0xFFC4BBCB),
    primaryAction = Color(0xFFE0AEFF),
    onPrimaryAction = Color(0xFF2A0D3A),
    activeConnection = Color(0xFF74E4E2),
    onActiveConnection = Color(0xFF003737),
    selectedContainer = Color(0xFF432654),
    onSelectedContainer = Color(0xFFF4DFFF),
    verifiedContainer = Color(0xFF173C3C),
    onVerifiedContainer = Color(0xFFD9F3EF),
    outline = Color(0xFF46404E),
    disabledContainer = Color(0xFF2A2633),
    disabledContent = Color(0xFF7D7487),
)

internal val HailoLightPalette = HailoPalette(
    isDark = false,
    background = Color(0xFFFBF8FC),
    surface = Color(0xFFFFFFFF),
    primaryText = Color(0xFF201921),
    supportingText = Color(0xFF605966),
    primaryAction = Color(0xFF71358B),
    onPrimaryAction = Color(0xFFFFFFFF),
    activeConnection = Color(0xFF006C6C),
    onActiveConnection = Color(0xFFFFFFFF),
    selectedContainer = Color(0xFFF2DFFF),
    onSelectedContainer = Color(0xFF321042),
    verifiedContainer = Color(0xFFD9F3EF),
    onVerifiedContainer = Color(0xFF003737),
    outline = Color(0xFFCBC2D0),
    disabledContainer = Color(0xFFECE6F0),
    disabledContent = Color(0xFF8C8294),
)

internal val LocalHailoColors = staticCompositionLocalOf { HailoDarkPalette }

internal object HailoColors {
    val IsDark: Boolean @Composable get() = LocalHailoColors.current.isDark
    val Background: Color @Composable get() = LocalHailoColors.current.background
    val Surface: Color @Composable get() = LocalHailoColors.current.surface
    val PrimaryText: Color @Composable get() = LocalHailoColors.current.primaryText
    val SupportingText: Color @Composable get() = LocalHailoColors.current.supportingText
    val PrimaryAction: Color @Composable get() = LocalHailoColors.current.primaryAction
    val OnPrimaryAction: Color @Composable get() = LocalHailoColors.current.onPrimaryAction
    val ActiveConnection: Color @Composable get() = LocalHailoColors.current.activeConnection
    val OnActiveConnection: Color @Composable get() = LocalHailoColors.current.onActiveConnection
    val SelectedContainer: Color @Composable get() = LocalHailoColors.current.selectedContainer
    val OnSelectedContainer: Color @Composable get() = LocalHailoColors.current.onSelectedContainer
    val VerifiedContainer: Color @Composable get() = LocalHailoColors.current.verifiedContainer
    val OnVerifiedContainer: Color @Composable get() = LocalHailoColors.current.onVerifiedContainer
    val Outline: Color @Composable get() = LocalHailoColors.current.outline
    val DisabledContainer: Color @Composable get() = LocalHailoColors.current.disabledContainer
    val DisabledContent: Color @Composable get() = LocalHailoColors.current.disabledContent
}

internal object HailoSpacing {
    val Xs = 4.dp
    val Sm = 6.dp
    val Md = 10.dp
    val Lg = 14.dp
    val Xl = 16.dp
}

internal object HailoRadii {
    val Field = 10.dp
    val Card = 12.dp
    val Pill = 999.dp
}

// Compact landscape ratio for list/sheet cards; ISO credit/business card ratio (1.586f) for profile & event cards.
private const val CARD_LANDSCAPE_RATIO = 2.05f
internal const val CARD_FULL_RATIO = 1.586f
private const val MARK_ASPECT_RATIO = 364f / 512f

private val ICON_STROKE = 1.6.dp

private val HailoDarkColorScheme = darkColorScheme(
    primary = HailoDarkPalette.primaryAction,
    onPrimary = HailoDarkPalette.onPrimaryAction,
    primaryContainer = HailoDarkPalette.selectedContainer,
    onPrimaryContainer = HailoDarkPalette.onSelectedContainer,
    secondary = HailoDarkPalette.activeConnection,
    onSecondary = HailoDarkPalette.onActiveConnection,
    secondaryContainer = HailoDarkPalette.verifiedContainer,
    onSecondaryContainer = HailoDarkPalette.onVerifiedContainer,
    background = HailoDarkPalette.background,
    onBackground = HailoDarkPalette.primaryText,
    surface = HailoDarkPalette.surface,
    onSurface = HailoDarkPalette.primaryText,
    surfaceVariant = HailoDarkPalette.disabledContainer,
    onSurfaceVariant = HailoDarkPalette.supportingText,
    outline = HailoDarkPalette.outline,
    outlineVariant = HailoDarkPalette.outline.copy(alpha = 0.55f),
)

private val HailoLightColorScheme = lightColorScheme(
    primary = HailoLightPalette.primaryAction,
    onPrimary = HailoLightPalette.onPrimaryAction,
    primaryContainer = HailoLightPalette.selectedContainer,
    onPrimaryContainer = HailoLightPalette.onSelectedContainer,
    secondary = HailoLightPalette.activeConnection,
    onSecondary = HailoLightPalette.onActiveConnection,
    secondaryContainer = HailoLightPalette.verifiedContainer,
    onSecondaryContainer = HailoLightPalette.onVerifiedContainer,
    background = HailoLightPalette.background,
    onBackground = HailoLightPalette.primaryText,
    surface = HailoLightPalette.surface,
    onSurface = HailoLightPalette.primaryText,
    surfaceVariant = HailoLightPalette.disabledContainer,
    onSurfaceVariant = HailoLightPalette.supportingText,
    outline = HailoLightPalette.outline,
    outlineVariant = HailoLightPalette.outline.copy(alpha = 0.55f),
)

@Composable
private fun hailoTypography(palette: HailoPalette): Typography {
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
    return remember(displayFont, bodyFont, palette.primaryText, palette.supportingText) {
        Typography(
            displaySmall = TextStyle(
                fontFamily = displayFont,
                fontSize = 21.sp,
                lineHeight = 26.sp,
                fontWeight = FontWeight.Normal,
                color = palette.primaryText,
            ),
            headlineLarge = TextStyle(
                fontFamily = displayFont,
                fontSize = 25.sp,
                lineHeight = 32.sp,
                fontWeight = FontWeight.Normal,
                color = palette.primaryText,
            ),
            headlineMedium = TextStyle(
                fontFamily = displayFont,
                fontSize = 21.sp,
                lineHeight = 27.sp,
                fontWeight = FontWeight.Normal,
                color = palette.primaryText,
            ),
            headlineSmall = TextStyle(
                fontFamily = displayFont,
                fontSize = 18.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.Normal,
                color = palette.primaryText,
            ),
            titleLarge = TextStyle(
                fontFamily = displayFont,
                fontSize = 18.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.Normal,
                color = palette.primaryText,
            ),
            titleMedium = TextStyle(
                fontFamily = bodyFont,
                fontSize = 16.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.Bold,
                color = palette.primaryText,
            ),
            titleSmall = TextStyle(
                fontFamily = bodyFont,
                fontSize = 14.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.Bold,
                color = palette.primaryText,
            ),
            bodyLarge = TextStyle(
                fontFamily = bodyFont,
                fontSize = 16.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.Normal,
                color = palette.primaryText,
            ),
            bodyMedium = TextStyle(
                fontFamily = bodyFont,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Normal,
                color = palette.supportingText,
            ),
            bodySmall = TextStyle(
                fontFamily = bodyFont,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                fontWeight = FontWeight.Normal,
                color = palette.supportingText,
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

// Distinct monospace code typography (OpenType dotted/slashed zero + tabular figures) so 0/O and 1/I/L stay clear.
internal fun eventCodeTextStyle(
    fontSize: TextUnit,
    color: Color,
    letterSpacing: TextUnit = 2.sp,
): TextStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontSize = fontSize,
    fontWeight = FontWeight.Bold,
    letterSpacing = letterSpacing,
    fontFeatureSettings = "zero, tnum",
    color = color,
)

@Composable
internal fun HailoTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val palette = if (darkTheme) HailoDarkPalette else HailoLightPalette
    val colorScheme = if (darkTheme) HailoDarkColorScheme else HailoLightColorScheme
    CompositionLocalProvider(LocalHailoColors provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = hailoTypography(palette),
            content = content,
        )
    }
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

@Composable
internal fun PlusIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val sw = ICON_STROKE.toPx()
        drawLine(color, Offset(size.width * 0.50f, size.height * 0.18f), Offset(size.width * 0.50f, size.height * 0.82f), sw, StrokeCap.Round)
        drawLine(color, Offset(size.width * 0.18f, size.height * 0.50f), Offset(size.width * 0.82f, size.height * 0.50f), sw, StrokeCap.Round)
    }
}

@Composable
internal fun CopyIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = Stroke(ICON_STROKE.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = size.width
        val h = size.height
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.32f, h * 0.32f),
            size = Size(w * 0.56f, h * 0.56f),
            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
            style = stroke,
        )
        val backPath = Path().apply {
            moveTo(w * 0.32f, h * 0.68f)
            lineTo(w * 0.14f, h * 0.68f)
            lineTo(w * 0.14f, h * 0.14f)
            lineTo(w * 0.68f, h * 0.14f)
            lineTo(w * 0.68f, h * 0.32f)
        }
        drawPath(backPath, color, style = stroke)
    }
}

@Composable
internal fun SunIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = ICON_STROKE.toPx()
        val r = size.minDimension * 0.22f
        drawCircle(color, r, center, style = Stroke(stroke))
        val inner = size.minDimension * 0.34f
        val outer = size.minDimension * 0.46f
        for (deg in 0 until 360 step 45) {
            val rad = deg * kotlin.math.PI / 180.0
            val dx = kotlin.math.cos(rad).toFloat()
            val dy = kotlin.math.sin(rad).toFloat()
            drawLine(
                color = color,
                start = center + Offset(dx * inner, dy * inner),
                end = center + Offset(dx * outer, dy * outer),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
        }
    }
}

@Composable
internal fun MoonIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = Stroke(ICON_STROKE.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val path = Path().apply {
            moveTo(size.width * 0.62f, size.height * 0.14f)
            cubicTo(
                size.width * 0.28f, size.height * 0.18f,
                size.width * 0.14f, size.height * 0.56f,
                size.width * 0.38f, size.height * 0.78f,
            )
            cubicTo(
                size.width * 0.56f, size.height * 0.92f,
                size.width * 0.80f, size.height * 0.84f,
                size.width * 0.86f, size.height * 0.66f,
            )
            cubicTo(
                size.width * 0.62f, size.height * 0.70f,
                size.width * 0.44f, size.height * 0.44f,
                size.width * 0.62f, size.height * 0.14f,
            )
            close()
        }
        drawPath(path, color, style = stroke)
    }
}

@Composable
internal fun ThemeModeToggle(
    isDark: Boolean,
    onDarkChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "Appearance",
            style = MaterialTheme.typography.labelLarge,
            color = HailoColors.SupportingText,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(HailoSpacing.Sm)) {
            FilterChip(
                selected = isDark,
                onClick = { onDarkChange(true) },
                shape = RoundedCornerShape(HailoRadii.Pill),
                leadingIcon = {
                    MoonIcon(
                        color = if (isDark) HailoColors.OnSelectedContainer else HailoColors.SupportingText,
                        modifier = Modifier.size(14.dp),
                    )
                },
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = HailoColors.Surface,
                    labelColor = HailoColors.SupportingText,
                    selectedContainerColor = HailoColors.SelectedContainer,
                    selectedLabelColor = HailoColors.OnSelectedContainer,
                ),
                border = FilterChipDefaults.filterChipBorder(
                    enabled = true,
                    selected = isDark,
                    borderColor = HailoColors.Outline,
                    selectedBorderColor = HailoColors.PrimaryAction.copy(alpha = 0.5f),
                ),
                label = { Text("Dark", style = MaterialTheme.typography.labelMedium) },
            )
            FilterChip(
                selected = !isDark,
                onClick = { onDarkChange(false) },
                shape = RoundedCornerShape(HailoRadii.Pill),
                leadingIcon = {
                    SunIcon(
                        color = if (!isDark) HailoColors.OnSelectedContainer else HailoColors.SupportingText,
                        modifier = Modifier.size(14.dp),
                    )
                },
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = HailoColors.Surface,
                    labelColor = HailoColors.SupportingText,
                    selectedContainerColor = HailoColors.SelectedContainer,
                    selectedLabelColor = HailoColors.OnSelectedContainer,
                ),
                border = FilterChipDefaults.filterChipBorder(
                    enabled = true,
                    selected = !isDark,
                    borderColor = HailoColors.Outline,
                    selectedBorderColor = HailoColors.PrimaryAction.copy(alpha = 0.5f),
                ),
                label = { Text("Light", style = MaterialTheme.typography.labelMedium) },
            )
        }
    }
}

@Composable
internal fun AccountAccessHero(modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(HailoRadii.Card)
    val ringColor = HailoColors.Outline.copy(alpha = if (HailoColors.IsDark) 0.55f else 0.70f)
    val glowColor = HailoColors.SelectedContainer.copy(alpha = if (HailoColors.IsDark) 0.50f else 0.45f)
    val peerColor = HailoColors.ActiveConnection

    Surface(
        shape = shape,
        color = HailoColors.Surface,
        border = BorderStroke(1.dp, HailoColors.Outline),
        modifier = modifier.fillMaxWidth().height(144.dp),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val maxR = size.minDimension * 0.68f
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(glowColor, Color.Transparent),
                        center = center,
                        radius = maxR * 0.9f,
                    ),
                    radius = maxR * 0.9f,
                    center = center,
                )
                for (scale in listOf(0.34f, 0.62f, 0.92f)) {
                    drawCircle(ringColor, maxR * scale, center, style = Stroke(1.dp.toPx()))
                }
                val peers = listOf(
                    Offset(size.width * 0.19f, size.height * 0.66f),
                    Offset(size.width * 0.34f, size.height * 0.25f),
                    Offset(size.width * 0.74f, size.height * 0.72f),
                    Offset(size.width * 0.84f, size.height * 0.31f),
                )
                for (p in peers) {
                    drawLine(ringColor.copy(alpha = 0.55f), center, p, 1.dp.toPx())
                    drawCircle(peerColor.copy(alpha = 0.22f), 7.dp.toPx(), p)
                    drawCircle(peerColor, 3.dp.toPx(), p)
                }
            }
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(HailoColors.SelectedContainer)
                    .border(1.5.dp, HailoColors.PrimaryAction, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                HailoMarkLogo(
                    style = CardStyle.Black,
                    modifier = Modifier.height(21.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PeerListCard(
    displayName: String,
    signalLabel: String,
    skills: List<String>,
    interested: Boolean,
    matchedSkills: List<String> = emptyList(),
    onInterested: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val shape = RoundedCornerShape(HailoRadii.Card)
    val strongSignal = signalLabel == "Very close" || signalLabel == "Near"

    Surface(
        shape = shape,
        color = HailoColors.Surface,
        border = BorderStroke(
            width = 1.dp,
            color = when {
                interested -> HailoColors.PrimaryAction.copy(alpha = 0.50f)
                matchedSkills.isNotEmpty() -> HailoColors.ActiveConnection.copy(alpha = 0.45f)
                else -> HailoColors.Outline
            },
        ),
        modifier = Modifier
            .fillMaxWidth()
            .pointerInput(displayName, interested) {
                var dragX = 0f
                detectHorizontalDragGestures(
                    onDragStart = { dragX = 0f },
                    onDragEnd = {
                        if (dragX > 72.dp.toPx() && !interested) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onInterested()
                        }
                    },
                ) { _, dx -> dragX += dx }
            },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(11.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.titleMedium,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = HailoSpacing.Sm),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (matchedSkills.isNotEmpty()) {
                        HailoStatusPill(
                            text = "Match",
                            containerColor = HailoColors.VerifiedContainer,
                            contentColor = HailoColors.ActiveConnection,
                            borderColor = HailoColors.ActiveConnection.copy(alpha = 0.45f),
                        )
                    }
                    if (interested) {
                        HailoStatusPill(
                            text = "Interest sent",
                            containerColor = HailoColors.SelectedContainer,
                            contentColor = HailoColors.OnSelectedContainer,
                            borderColor = HailoColors.PrimaryAction.copy(alpha = 0.4f),
                        )
                    } else {
                        HailoStatusPill(
                            text = signalLabel,
                            containerColor = if (strongSignal) HailoColors.VerifiedContainer else HailoColors.Background,
                            contentColor = if (strongSignal) HailoColors.ActiveConnection else HailoColors.SupportingText,
                            borderColor = if (strongSignal) HailoColors.ActiveConnection.copy(alpha = 0.40f) else HailoColors.Outline,
                        )
                    }
                }
            }

            if (skills.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    skills.forEach { skill ->
                        HailoStatusPill(
                            text = skill,
                            containerColor = HailoColors.SelectedContainer.copy(alpha = 0.72f),
                            contentColor = HailoColors.OnSelectedContainer,
                            borderColor = HailoColors.PrimaryAction.copy(alpha = 0.30f),
                        )
                    }
                }
            } else {
                Text(
                    text = "No skills listed",
                    style = MaterialTheme.typography.bodySmall,
                    color = HailoColors.SupportingText,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = onInterested,
                    enabled = !interested,
                    shape = RoundedCornerShape(HailoRadii.Pill),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = HailoColors.SelectedContainer,
                        contentColor = HailoColors.PrimaryAction,
                        disabledContainerColor = HailoColors.DisabledContainer,
                        disabledContentColor = HailoColors.DisabledContent,
                    ),
                    border = BorderStroke(
                        1.dp,
                        if (interested) HailoColors.Outline.copy(alpha = 0.4f) else HailoColors.PrimaryAction.copy(alpha = 0.55f),
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 5.dp),
                    modifier = Modifier.defaultMinSize(minHeight = 36.dp),
                ) {
                    if (interested) {
                        CheckIcon(color = LocalContentColor.current, modifier = Modifier.size(14.dp))
                    } else {
                        PeopleIcon(color = LocalContentColor.current, modifier = Modifier.size(14.dp))
                    }
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = if (interested) "Sent" else "Interested",
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                    )
                }
            }
        }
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
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            leadingIcon?.invoke()
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                fontSize = 11.sp,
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
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .defaultMinSize(minHeight = 40.dp)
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
                darkInk = !HailoColors.IsDark,
                modifier = Modifier.height(20.dp),
            )
        }

        if (showDemoButton) {
            Surface(
                shape = CircleShape,
                color = HailoColors.Surface,
                border = BorderStroke(1.dp, HailoColors.Outline),
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onOpenDemoTools)
                    .semantics { contentDescription = "Open demo tools" },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    DemoToolsIcon(
                        color = HailoColors.SupportingText,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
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
            .defaultMinSize(minHeight = 42.dp)
            .clip(RoundedCornerShape(HailoRadii.Field))
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(vertical = 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(HailoRadii.Pill))
                .background(if (selected) HailoColors.SelectedContainer else Color.Transparent)
                .padding(horizontal = 14.dp, vertical = 3.dp),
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
    unfocusedContainerColor = if (HailoColors.IsDark) HailoColors.Background else HailoColors.Surface,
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
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        modifier = modifier.fillMaxWidth().defaultMinSize(minHeight = 42.dp),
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
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 7.dp),
        modifier = modifier.fillMaxWidth().defaultMinSize(minHeight = 40.dp),
        content = content,
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun DemoToolsSheet(
    myIdTail: String,
    bleStatus: BleStatus,
    rejected: String,
    sessionState: String = "Idle",
    rssiMin: Int = -80,
    onRssiMinChange: (Int) -> Unit = {},
    activePreview: ExchangeState?,
    isDarkTheme: Boolean,
    onDarkThemeChange: (Boolean) -> Unit,
    onPreviewLogin: () -> Unit,
    onSimulatePeer: () -> Unit,
    onSimulateExchange: () -> Unit,
    onSimulateIncomingInterest: () -> Unit,
    onClearPeers: () -> Unit,
    onPreviewHandshake: (ExchangeState) -> Unit,
    onClearPreview: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = HailoColors.Surface,
        contentColor = HailoColors.PrimaryText,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = HailoSpacing.Xl)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "Demo tools",
                style = MaterialTheme.typography.titleLarge,
            )

            ThemeModeToggle(isDark = isDarkTheme, onDarkChange = onDarkThemeChange)

            Surface(
                shape = RoundedCornerShape(HailoRadii.Field),
                color = HailoColors.Background,
                border = BorderStroke(1.dp, HailoColors.Outline.copy(alpha = 0.65f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "BLE status",
                        style = MaterialTheme.typography.labelMedium,
                        color = HailoColors.SupportingText,
                    )
                    DiagnosticRow("Session", sessionState)
                    DiagnosticRow("Scanner", bleStatus.scanning)
                    DiagnosticRow("Advertising", bleStatus.advertising)
                    DiagnosticRow("My ID", "#$myIdTail")
                    DiagnosticRow("Packets seen", bleStatus.packetsSeen.toString())
                    DiagnosticRow("Rejected", rejected)
                    DiagnosticRow("RSSI threshold", "$rssiMin dBm")
                    Slider(
                        value = rssiMin.toFloat(),
                        onValueChange = { onRssiMinChange(it.toInt()) },
                        valueRange = -100f..-40f,
                        colors = SliderDefaults.colors(
                            thumbColor = HailoColors.PrimaryAction,
                            activeTrackColor = HailoColors.PrimaryAction,
                        ),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(HailoSpacing.Sm),
            ) {
                Button(
                    onClick = onSimulatePeer,
                    shape = RoundedCornerShape(HailoRadii.Pill),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = HailoColors.PrimaryAction,
                        contentColor = HailoColors.OnPrimaryAction,
                    ),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 38.dp),
                ) {
                    Text(
                        text = "Simulate peer",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                OutlinedButton(
                    onClick = onSimulateExchange,
                    shape = RoundedCornerShape(HailoRadii.Pill),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = HailoColors.Background,
                        contentColor = HailoColors.PrimaryText,
                    ),
                    border = BorderStroke(1.dp, HailoColors.Outline),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 38.dp),
                ) {
                    Text(
                        text = "Simulate exchange",
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(HailoSpacing.Sm),
            ) {
                OutlinedButton(
                    onClick = onClearPeers,
                    shape = RoundedCornerShape(HailoRadii.Pill),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = HailoColors.Background,
                        contentColor = HailoColors.PrimaryText,
                    ),
                    border = BorderStroke(1.dp, HailoColors.Outline),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 38.dp),
                ) {
                    Text("Clear peers", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                }
                OutlinedButton(
                    onClick = onPreviewLogin,
                    shape = RoundedCornerShape(HailoRadii.Pill),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = HailoColors.Background,
                        contentColor = HailoColors.PrimaryText,
                    ),
                    border = BorderStroke(1.dp, HailoColors.Outline),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 38.dp),
                ) {
                    Text("Preview login", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                }
            }

            OutlinedButton(
                onClick = onSimulateIncomingInterest,
                shape = RoundedCornerShape(HailoRadii.Pill),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = HailoColors.SelectedContainer,
                    contentColor = HailoColors.PrimaryAction,
                ),
                border = BorderStroke(1.dp, HailoColors.PrimaryAction.copy(alpha = 0.5f)),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 38.dp),
            ) {
                PeopleIcon(color = LocalContentColor.current, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(6.dp))
                Text("Simulate incoming interest", style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }

            HorizontalDivider(color = HailoColors.Outline.copy(alpha = 0.65f))

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Handshake preview · local",
                    style = MaterialTheme.typography.titleSmall,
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
                        selected = activePreview is ExchangeState.Done,
                        onClick = {
                            onPreviewHandshake(
                                ExchangeState.Done(
                                    CardPayload(
                                        userId = 1234L,
                                        fullName = "Leo Santos",
                                        courseOrRole = "Android developer",
                                        skills = listOf("Kotlin", "Web"),
                                        bio = "Building offline event tools.",
                                        socialLink = "https://github.com/leosantos",
                                        timestamp = 0L,
                                        sessionToken = "PREVIEW",
                                    ),
                                ),
                            )
                        },
                        shape = RoundedCornerShape(HailoRadii.Pill),
                        label = { Text("Confirm", style = MaterialTheme.typography.labelMedium) },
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
                        Text("Exit preview", color = HailoColors.PrimaryAction)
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EventDetailsSheet(
    eventName: String,
    eventDate: String,
    eventDescription: String? = null,
    running: Boolean,
    peerCount: Int,
    organizerShareCode: String? = null,
    onChangeEvent: () -> Unit,
    onLeaveEvent: () -> Unit,
    onDismiss: () -> Unit,
) {
    val displayFont = MaterialTheme.typography.headlineLarge.fontFamily
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val clipboard = LocalClipboardManager.current
    var copied by remember(organizerShareCode) { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = HailoColors.Surface,
        contentColor = HailoColors.PrimaryText,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = HailoSpacing.Xl)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(HailoSpacing.Md),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ScreenEyebrow(label = "ACTIVE EVENT")
                Text(
                    text = eventName,
                    style = MaterialTheme.typography.headlineMedium,
                    fontFamily = displayFont,
                )
            }

            Surface(
                shape = RoundedCornerShape(HailoRadii.Field),
                color = HailoColors.Background,
                border = BorderStroke(1.dp, HailoColors.Outline.copy(alpha = 0.65f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    DiagnosticRow("Date", eventDate)
                    DiagnosticRow("Discovery", if (running) "Finding connections…" else "Discovery paused")
                    DiagnosticRow("Nearby", "$peerCount nearby")
                    if (!eventDescription.isNullOrBlank()) {
                        HorizontalDivider(color = HailoColors.Outline.copy(alpha = 0.4f))
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Description",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text(
                                text = eventDescription,
                                style = MaterialTheme.typography.bodyMedium,
                                color = HailoColors.PrimaryText,
                            )
                        }
                    }
                    if (!organizerShareCode.isNullOrBlank()) {
                        HorizontalDivider(color = HailoColors.Outline.copy(alpha = 0.4f))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "Share code",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                Text(
                                    text = organizerShareCode,
                                    style = eventCodeTextStyle(
                                        fontSize = 15.sp,
                                        color = HailoColors.ActiveConnection,
                                        letterSpacing = 1.5.sp,
                                    ),
                                )
                            }
                            HailoStatusPill(
                                text = if (copied) "Copied" else "Copy",
                                containerColor = HailoColors.VerifiedContainer,
                                contentColor = HailoColors.ActiveConnection,
                                borderColor = HailoColors.ActiveConnection.copy(alpha = 0.45f),
                                leadingIcon = {
                                    if (copied) {
                                        CheckIcon(HailoColors.ActiveConnection, Modifier.size(12.dp))
                                    } else {
                                        CopyIcon(HailoColors.ActiveConnection, Modifier.size(12.dp))
                                    }
                                },
                                onClick = {
                                    clipboard.setText(AnnotatedString(organizerShareCode))
                                    copied = true
                                },
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(HailoSpacing.Sm),
            ) {
                OutlinedButton(
                    onClick = onChangeEvent,
                    shape = RoundedCornerShape(HailoRadii.Pill),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = HailoColors.Background,
                        contentColor = HailoColors.PrimaryText,
                    ),
                    border = BorderStroke(1.dp, HailoColors.Outline),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 40.dp),
                ) {
                    Text("Change event", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                }
                Button(
                    onClick = onLeaveEvent,
                    shape = RoundedCornerShape(HailoRadii.Pill),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = HailoColors.SelectedContainer,
                        contentColor = HailoColors.PrimaryAction,
                    ),
                    border = BorderStroke(1.dp, HailoColors.PrimaryAction.copy(alpha = 0.5f)),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 40.dp),
                ) {
                    Text("Leave event", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
        }
    }
}

@Composable
internal fun IncomingInterestDialog(
    peerId: Long,
    isDemoPreview: Boolean = false,
    onInterestedToo: () -> Unit,
    onDismiss: () -> Unit,
) {
    val shortId = peerId.toString().takeLast(4)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = HailoColors.Surface,
        titleContentColor = HailoColors.PrimaryText,
        textContentColor = HailoColors.SupportingText,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                HailoStatusPill(
                    text = if (isDemoPreview) "Demo preview · local" else "Nearby · 30s window",
                    containerColor = HailoColors.VerifiedContainer,
                    contentColor = HailoColors.ActiveConnection,
                    borderColor = HailoColors.ActiveConnection.copy(alpha = 0.45f),
                )
                Text(
                    text = "#$shortId is interested in you",
                    style = MaterialTheme.typography.titleLarge,
                )
            }
        },
        text = {
            Text(
                text = "Tap Interested too to preview each other's name and role before sharing full cards.",
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = {
            Button(
                onClick = onInterestedToo,
                shape = RoundedCornerShape(HailoRadii.Pill),
                colors = ButtonDefaults.buttonColors(
                    containerColor = HailoColors.PrimaryAction,
                    contentColor = HailoColors.OnPrimaryAction,
                ),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                modifier = Modifier.defaultMinSize(minHeight = 38.dp),
            ) {
                Text("Interested too", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Dismiss", color = HailoColors.SupportingText, style = MaterialTheme.typography.labelMedium)
            }
        },
    )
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
        ink = HailoDarkPalette.primaryText,
        subInk = HailoDarkPalette.supportingText,
        mark = Color(0xFFD500FF),
        wave = HailoDarkPalette.primaryAction,
        border = Color(0x1EFFFFFF),
        swatch = HailoDarkPalette.background,
    ),
    White(
        start = Color(0xFFFFFFFF),
        mid = Color(0xFFF2F0F5),
        end = Color(0xFFDCD8E2),
        ink = HailoDarkPalette.background,
        subInk = Color(0xFF4D4655),
        mark = HailoDarkPalette.background,
        wave = Color(0xFF7B7384),
        border = Color(0xFFCFC8D6),
        swatch = Color(0xFFFFFFFF),
    ),
    Purple(
        start = Color(0xFFD500FF),
        mid = Color(0xFFC75DF0),
        end = Color(0xFFBEA4C6),
        ink = HailoDarkPalette.onPrimaryAction,
        subInk = Color(0xFF3A1A48),
        mark = Color(0xFFFFFFFF),
        wave = Color(0xFFFFFFFF),
        border = Color(0x3DFFFFFF),
        swatch = Color(0xFFD500FF),
    ),
}

internal fun CardStyle.toAccentColor(): Long = when (this) {
    CardStyle.Black -> CARD_BLACK
    CardStyle.White -> CARD_WHITE
    CardStyle.Purple -> CARD_PURPLE
}

internal fun cardStyleFromAccent(accentColor: Long): CardStyle = when (accentColor) {
    CARD_WHITE -> CardStyle.White
    CARD_PURPLE -> CardStyle.Purple
    else -> CardStyle.Black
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
    aspectRatio: Float = CARD_LANDSCAPE_RATIO,
) {
    val shape = RoundedCornerShape(HailoRadii.Card)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(aspectRatio)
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
                .padding(start = 16.dp, top = 14.dp, bottom = 14.dp, end = visibleMarkEndPadding),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (showInitials) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(if (style == CardStyle.Black) HailoDarkPalette.background else Color.White)
                            .border(1.dp, style.border, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = initialsOf(name),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (style == CardStyle.Black) HailoDarkPalette.primaryText else HailoDarkPalette.background,
                        )
                    }
                }
                if (showBrandHeader || showInitials) {
                    Image(
                        painter = painterResource(style.wordmarkResource()),
                        contentDescription = "HaiLO",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.height(if (showInitials) 13.dp else 16.dp),
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = name,
                    style = MaterialTheme.typography.titleLarge,
                    color = style.ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (role.isNotBlank()) {
                    Text(
                        text = role,
                        style = MaterialTheme.typography.bodyMedium,
                        color = style.subInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (skills.isNotEmpty()) {
                    val shown = skills.take(3)
                    val extra = skills.size - shown.size
                    val skillsText = if (extra > 0) {
                        "${shown.joinToString(" · ")} · +$extra"
                    } else {
                        shown.joinToString(" · ")
                    }
                    Text(
                        text = skillsText,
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
internal fun EventInvitationCard(
    code: String,
    style: CardStyle = CardStyle.Black,
    eventName: String? = null,
    eventDate: String? = null,
) {
    val cleanCode = code.trim().ifBlank { "CICS-2026" }
    val isDefaultEvent = eventName.isNullOrBlank() && cleanCode.equals("CICS-2026", ignoreCase = true)
    val customTitle = eventName?.trim().orEmpty()
    val customDate = eventDate?.trim().orEmpty()
    val shape = RoundedCornerShape(HailoRadii.Card)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(CARD_FULL_RATIO)
            .clip(shape)
            .background(cardGradient(style))
            .border(1.dp, style.border, shape),
    ) {
        val markHeight = maxHeight * 0.72f
        val markWidth = markHeight * MARK_ASPECT_RATIO
        val visibleMarkEndPadding = markWidth * 0.56f + 16.dp

        // Left half of the Hailo mark reaching toward the right edge (matches Badge).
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
                .padding(start = 16.dp, top = 16.dp, bottom = 16.dp, end = visibleMarkEndPadding),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Image(
                painter = painterResource(style.wordmarkResource()),
                contentDescription = "HaiLO",
                contentScale = ContentScale.Fit,
                modifier = Modifier.height(16.dp),
            )

            val displayFont = MaterialTheme.typography.headlineLarge.fontFamily
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (customTitle.isNotEmpty()) {
                    Text(
                        text = customTitle,
                        style = MaterialTheme.typography.headlineSmall,
                        fontFamily = displayFont,
                        color = style.ink,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else if (isDefaultEvent) {
                    Text(
                        text = "CICS",
                        style = MaterialTheme.typography.headlineLarge,
                        fontFamily = displayFont,
                        color = style.ink,
                    )
                    Text(
                        text = "Tech Summit",
                        style = MaterialTheme.typography.titleMedium,
                        fontFamily = displayFont,
                        color = style.ink,
                    )
                } else {
                    Text(
                        text = "Offline event",
                        style = MaterialTheme.typography.headlineMedium,
                        fontFamily = displayFont,
                        color = style.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Text(
                text = when {
                    customDate.isNotEmpty() -> customDate.uppercase()
                    isDefaultEvent -> "NOV 25, 2026"
                    else -> "EVENT INVITATION"
                },
                style = MaterialTheme.typography.labelSmall,
                color = style.subInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun MockEventQr(
    code: String,
    modifier: Modifier = Modifier,
) {
    // Deterministic lightweight mock QR pattern seeded from the generated code (no external dependency).
    val seed = remember(code) { code.uppercase().hashCode() }
    Surface(
        shape = RoundedCornerShape(HailoRadii.Card),
        color = Color.White,
        border = BorderStroke(1.dp, HailoColors.Outline),
        modifier = modifier.size(136.dp),
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .padding(10.dp),
        ) {
            val grid = 17
            val cell = size.minDimension / grid
            val ink = HailoDarkPalette.background

            fun drawFinder(col: Int, row: Int) {
                for (r in 0 until 5) {
                    for (c in 0 until 5) {
                        val border = r == 0 || r == 4 || c == 0 || c == 4
                        val core = r == 2 && c == 2
                        if (border || core) {
                            drawRect(
                                color = ink,
                                topLeft = Offset((col + c) * cell, (row + r) * cell),
                                size = Size(cell + 0.4f, cell + 0.4f),
                            )
                        }
                    }
                }
            }

            drawFinder(0, 0)
            drawFinder(grid - 5, 0)
            drawFinder(0, grid - 5)

            for (r in 0 until grid) {
                for (c in 0 until grid) {
                    val inTopLeft = r < 6 && c < 6
                    val inTopRight = r < 6 && c >= grid - 6
                    val inBottomLeft = r >= grid - 6 && c < 6
                    if (inTopLeft || inTopRight || inBottomLeft) continue
                    val mix = (seed xor (r * 73856093) xor (c * 19349663))
                    if ((mix and 3) == 0 || ((r + c) % 5 == 0 && (mix and 1) == 1)) {
                        drawRect(
                            color = ink,
                            topLeft = Offset(c * cell, r * cell),
                            size = Size(cell + 0.4f, cell + 0.4f),
                        )
                    }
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
                                color = if (choice == CardStyle.White) HailoDarkPalette.background else HailoDarkPalette.primaryText,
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
    eventLabel: String? = null,
    methodLabel: String? = null,
    onDelete: (() -> Unit)? = null,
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
                style = cardStyleFromAccent(card.accentColor),
                showBrandHeader = true,
                showInitials = false,
            )
            if (expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val meta = listOfNotNull(
                        eventLabel?.takeIf { it.isNotBlank() },
                        methodLabel?.takeIf { it.isNotBlank() },
                    ).joinToString(" · ")
                    if (meta.isNotEmpty() || onDelete != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = meta,
                                style = MaterialTheme.typography.labelSmall,
                                color = HailoColors.SupportingText,
                                modifier = Modifier.weight(1f),
                            )
                            if (onDelete != null) {
                                TextButton(
                                    onClick = onDelete,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                ) {
                                    Text(
                                        text = "Delete",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                        }
                    }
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
                        val safeUrl = sanitizeHttpsLink(card.socialLink)
                        if (!safeUrl.isNullOrEmpty()) {
                            val uri = LocalUriHandler.current
                            ProfileLink(card.socialLink.trim(), safeUrl, uri)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileLink(label: String, address: String, uri: UriHandler) {
    val failed = remember(address) { mutableStateOf(false) }
    val valid = sanitizeHttpsLink(address) != null && address.startsWith("https://")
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
            Text("Link failed to open. Check the URL.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

// --- Handshake Card Pair Animation (HandshakeScreen only; Badge & other screens untouched) ---

@Composable
internal fun isReducedMotion(): Boolean {
    val scope = rememberCoroutineScope()
    return (scope.coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f) == 0f
}

private fun handshakeStaticGap(state: ExchangeState): Float = when (state) {
    ExchangeState.Idle -> 28f
    is ExchangeState.Waiting -> 26f
    is ExchangeState.Connecting -> 10f
    is ExchangeState.Confirming -> 6f
    is ExchangeState.Done -> 4f
    is ExchangeState.Failed -> 36f
}

private fun DrawScope.drawFourPointSparkle(
    path: Path,
    center: Offset,
    radius: Float,
    color: Color,
) {
    if (radius <= 0.5f) return
    path.reset()
    path.moveTo(center.x, center.y - radius)
    path.quadraticTo(center.x, center.y, center.x + radius, center.y)
    path.quadraticTo(center.x, center.y, center.x, center.y + radius)
    path.quadraticTo(center.x, center.y, center.x - radius, center.y)
    path.quadraticTo(center.x, center.y, center.x, center.y - radius)
    path.close()
    drawPath(path, color)
}

@Composable
internal fun HandshakeCardPair(
    state: ExchangeState,
    myRole: String,
    myStyle: CardStyle = CardStyle.Black,
    modifier: Modifier = Modifier,
) {
    val reducedMotion = isReducedMotion()

    // Initial gap lets direct Demo previews (Connecting, Done, Failed) show natural entry motion.
    val initialGap = remember {
        when {
            reducedMotion -> handshakeStaticGap(state)
            state is ExchangeState.Connecting -> 22f
            state is ExchangeState.Done -> 24f
            state is ExchangeState.Failed -> 22f
            else -> handshakeStaticGap(state)
        }
    }
    val gapAnim = remember { Animatable(initialGap) }
    val pulseAnim = remember { Animatable(if (state is ExchangeState.Connecting && reducedMotion) 0.20f else 0f) }
    val settleScale = remember { Animatable(1f) }
    val finishProgress = remember { Animatable(if (state is ExchangeState.Done && reducedMotion) 1f else 0f) }
    val revealAlpha = remember { Animatable(if (state is ExchangeState.Done && reducedMotion) 1f else 0f) }
    val sparklePath = remember { Path() }

    val stateKey = when (state) {
        ExchangeState.Idle -> "idle"
        is ExchangeState.Waiting -> "waiting:${state.peerId}"
        is ExchangeState.Connecting -> "connecting:${state.peerId}"
        is ExchangeState.Confirming -> "confirming:${state.preview.userId}:${state.localAccepted}"
        is ExchangeState.Done -> "done:${state.card.fullName}:${state.card.courseOrRole}"
        is ExchangeState.Failed -> "failed:${state.reason}"
    }

    // Drive motion only while active; Idle, Failed, reduced-motion, and settled Done exit with zero redraws.
    LaunchedEffect(stateKey, reducedMotion) {
        val reduced = reducedMotion || (coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f) == 0f
        if (reduced) {
            gapAnim.snapTo(handshakeStaticGap(state))
            pulseAnim.snapTo(if (state is ExchangeState.Connecting) 0.20f else 0f)
            settleScale.snapTo(1f)
            finishProgress.snapTo(if (state is ExchangeState.Done) 1f else 0f)
            revealAlpha.snapTo(if (state is ExchangeState.Done || state is ExchangeState.Confirming) 1f else 0f)
            return@LaunchedEffect
        }

        when (state) {
            ExchangeState.Idle -> {
                pulseAnim.snapTo(0f)
                settleScale.snapTo(1f)
                finishProgress.snapTo(0f)
                revealAlpha.snapTo(0f)
                if (gapAnim.value != 28f) {
                    gapAnim.animateTo(28f, tween(durationMillis = 450, easing = FastOutSlowInEasing))
                }
            }
            is ExchangeState.Waiting -> {
                settleScale.snapTo(1f)
                finishProgress.snapTo(0f)
                revealAlpha.snapTo(0f)
                coroutineScope {
                    launch {
                        while (true) {
                            gapAnim.animateTo(23f, tween(durationMillis = 1800, easing = FastOutSlowInEasing))
                            gapAnim.animateTo(29f, tween(durationMillis = 1800, easing = FastOutSlowInEasing))
                        }
                    }
                    launch {
                        pulseAnim.snapTo(0.14f)
                        while (true) {
                            pulseAnim.animateTo(0.42f, tween(durationMillis = 1800, easing = FastOutSlowInEasing))
                            pulseAnim.animateTo(0.14f, tween(durationMillis = 1800, easing = FastOutSlowInEasing))
                        }
                    }
                }
            }
            is ExchangeState.Connecting -> {
                settleScale.snapTo(1f)
                finishProgress.snapTo(0f)
                revealAlpha.snapTo(0f)
                coroutineScope {
                    // Indeterminate smooth closing-in motion without touching until Done.
                    launch {
                        while (true) {
                            gapAnim.animateTo(7f, tween(durationMillis = 1500, easing = FastOutSlowInEasing))
                            gapAnim.animateTo(18f, tween(durationMillis = 1500, easing = FastOutSlowInEasing))
                        }
                    }
                    launch {
                        while (true) {
                            pulseAnim.animateTo(0.38f, tween(durationMillis = 1500, easing = FastOutSlowInEasing))
                            pulseAnim.animateTo(0.08f, tween(durationMillis = 1500, easing = FastOutSlowInEasing))
                        }
                    }
                }
            }
            is ExchangeState.Confirming -> {
                pulseAnim.snapTo(0f)
                settleScale.snapTo(1f)
                finishProgress.snapTo(0f)
                revealAlpha.snapTo(1f)
                gapAnim.animateTo(6f, tween(durationMillis = 360, easing = FastOutSlowInEasing))
            }
            is ExchangeState.Done -> {
                pulseAnim.snapTo(0f)
                settleScale.snapTo(1f)
                finishProgress.snapTo(0f)
                revealAlpha.snapTo(0f)
                val glideMs = (((gapAnim.value - 4f).coerceAtLeast(0f) / 20f) * 650f).toInt().coerceIn(360, 700)
                gapAnim.animateTo(4f, tween(durationMillis = glideMs, easing = FastOutSlowInEasing))
                coroutineScope {
                    launch {
                        settleScale.animateTo(1.032f, tween(durationMillis = 140, easing = FastOutSlowInEasing))
                        settleScale.animateTo(1.0f, tween(durationMillis = 240, easing = FastOutSlowInEasing))
                    }
                    launch {
                        finishProgress.animateTo(1f, tween(durationMillis = 480, easing = FastOutSlowInEasing))
                    }
                    launch {
                        delay(140)
                        revealAlpha.animateTo(1f, tween(durationMillis = 340, easing = FastOutSlowInEasing))
                    }
                }
            }
            is ExchangeState.Failed -> {
                pulseAnim.snapTo(0f)
                settleScale.snapTo(1f)
                finishProgress.snapTo(0f)
                revealAlpha.snapTo(0f)
                gapAnim.animateTo(36f, tween(durationMillis = 520, easing = FastOutSlowInEasing))
            }
        }
    }

    val peerTitle = when (state) {
        ExchangeState.Idle -> "Nearby peer"
        is ExchangeState.Waiting -> "#${state.peerId.toString().takeLast(4)}"
        is ExchangeState.Connecting -> "#${state.peerId.toString().takeLast(4)}"
        is ExchangeState.Confirming -> state.preview.fullName
        is ExchangeState.Done -> state.card.fullName
        is ExchangeState.Failed -> "Nearby peer"
    }
    val peerSubtitle = when (state) {
        ExchangeState.Idle -> "Ready"
        is ExchangeState.Waiting -> "Nearby peer"
        is ExchangeState.Connecting -> "Nearby peer"
        is ExchangeState.Confirming -> state.preview.courseOrRole.ifBlank { "Nearby peer" }
        is ExchangeState.Done -> state.card.courseOrRole.ifBlank { "Connected" }
        is ExchangeState.Failed -> "Not saved"
    }
    val peerStyle = when (state) {
        is ExchangeState.Confirming -> cardStyleFromAccent(state.preview.accentColor)
        is ExchangeState.Done -> cardStyleFromAccent(state.card.accentColor)
        else -> CardStyle.Black
    }

    val pulseColor = HailoColors.PrimaryAction
    val connectGlowColor = HailoColors.ActiveConnection

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = HailoSpacing.Xs),
    ) {
        val cardWidth = ((maxWidth - 40.dp) / 2f).coerceIn(96.dp, 120.dp)
        val cardHeight = cardWidth * 1.32f

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(cardHeight + 16.dp)
                .graphicsLayer {
                    val s = settleScale.value
                    scaleX = s
                    scaleY = s
                },
            contentAlignment = Alignment.Center,
        ) {
            if (state is ExchangeState.Waiting && !reducedMotion) {
                Canvas(Modifier.matchParentSize()) {
                    val alpha = pulseAnim.value
                    if (alpha > 0f) {
                        val stroke = Stroke(1.2.dp.toPx())
                        val ringRadius = size.minDimension * 0.44f
                        drawCircle(
                            color = pulseColor.copy(alpha = alpha * 0.65f),
                            radius = ringRadius,
                            center = center,
                            style = stroke,
                        )
                        drawCircle(
                            color = pulseColor.copy(alpha = alpha * 0.35f),
                            radius = ringRadius * 1.18f,
                            center = center,
                            style = stroke,
                        )
                    }
                }
            } else if (state is ExchangeState.Connecting) {
                Canvas(Modifier.matchParentSize()) {
                    val alpha = pulseAnim.value
                    if (alpha > 0f) {
                        val cardH = cardHeight.toPx()
                        val glowCenter = Offset(center.x, center.y + cardH * 0.025f)
                        val glowRadius = cardWidth.toPx() * 0.44f
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(connectGlowColor.copy(alpha = alpha), Color.Transparent),
                                center = glowCenter,
                                radius = glowRadius,
                            ),
                            radius = glowRadius,
                            center = glowCenter,
                        )
                    }
                }
            }

            HandshakeHalfCard(
                width = cardWidth,
                height = cardHeight,
                title = "You",
                subtitle = myRole.ifBlank { "Attendee" },
                style = myStyle,
                isLeft = true,
                modifier = Modifier.graphicsLayer {
                    translationX = -((cardWidth.toPx() + gapAnim.value.dp.toPx()) / 2f)
                },
            )

            HandshakeHalfCard(
                width = cardWidth,
                height = cardHeight,
                title = peerTitle,
                subtitle = peerSubtitle,
                style = peerStyle,
                isLeft = false,
                textAlpha = { if (state is ExchangeState.Done) revealAlpha.value else 1f },
                modifier = Modifier.graphicsLayer {
                    translationX = (cardWidth.toPx() + gapAnim.value.dp.toPx()) / 2f
                },
            )

            if (state is ExchangeState.Done) {
                Canvas(Modifier.matchParentSize()) {
                    val p = finishProgress.value
                    if (p > 0f) {
                        val bloom = sin(p * PI.toFloat()).coerceAtLeast(0f)
                        val cardW = cardWidth.toPx()
                        val cardH = cardHeight.toPx()
                        val handCenter = Offset(center.x, center.y + cardH * 0.025f)

                        // Soft glow centered where the two reaching hands meet across the 4.dp seam.
                        val glowRadius = cardW * (0.24f + 0.14f * bloom)
                        val glowAlpha = (bloom * 0.40f + p * 0.22f).coerceIn(0f, 0.55f)
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    pulseColor.copy(alpha = glowAlpha),
                                    connectGlowColor.copy(alpha = glowAlpha * 0.45f),
                                    Color.Transparent,
                                ),
                                center = handCenter,
                                radius = glowRadius,
                            ),
                            radius = glowRadius,
                            center = handCenter,
                        )
                        if (bloom > 0.02f) {
                            val coreRadius = cardW * 0.10f * bloom
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(Color.White.copy(alpha = bloom * 0.42f), Color.Transparent),
                                    center = handCenter,
                                    radius = coreRadius.coerceAtLeast(1f),
                                ),
                                radius = coreRadius,
                                center = handCenter,
                            )
                        }

                        // Three crisp 4-point sparkles clamped safely inside small phone bounds.
                        val pairHalfW = cardW + 2.dp.toPx()
                        val leftX = (center.x - pairHalfW - 10.dp.toPx()).coerceAtLeast(8.dp.toPx())
                        val rightX = (center.x + pairHalfW + 10.dp.toPx()).coerceAtMost(size.width - 8.dp.toPx())
                        val rightLowerX = (center.x + pairHalfW + 8.dp.toPx()).coerceAtMost(size.width - 7.dp.toPx())
                        val sparkAlpha = (p * 1.35f).coerceIn(0f, 0.88f)
                        val sparkScale = 0.35f + 0.65f * p + 0.16f * bloom
                        val sparkColor = pulseColor.copy(alpha = sparkAlpha)

                        drawFourPointSparkle(
                            path = sparklePath,
                            center = Offset(leftX, center.y - cardH * 0.30f),
                            radius = 6.dp.toPx() * sparkScale,
                            color = sparkColor,
                        )
                        drawFourPointSparkle(
                            path = sparklePath,
                            center = Offset(rightX, center.y - cardH * 0.06f),
                            radius = 5.5.dp.toPx() * sparkScale,
                            color = sparkColor,
                        )
                        drawFourPointSparkle(
                            path = sparklePath,
                            center = Offset(rightLowerX, center.y + cardH * 0.32f),
                            radius = 4.5.dp.toPx() * sparkScale,
                            color = sparkColor,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HandshakeHalfCard(
    width: Dp,
    height: Dp,
    title: String,
    subtitle: String,
    style: CardStyle,
    isLeft: Boolean,
    textAlpha: () -> Float = { 1f },
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(14.dp)
    val markHeight = height * 0.62f
    val markWidth = markHeight * MARK_ASPECT_RATIO
    val scrimColor = if (style == CardStyle.White) Color.White.copy(alpha = 0.72f) else Color.Black.copy(alpha = 0.50f)

    Box(
        modifier = modifier
            .size(width = width, height = height)
            .clip(shape)
            .background(cardGradient(style))
            .border(1.dp, style.border, shape),
    ) {
        // Slice the symmetric twin-figure logo down its exact 50% vertical centerline so both inner arms align.
        HailoMarkLogo(
            style = style,
            modifier = Modifier
                .align(if (isLeft) Alignment.CenterEnd else Alignment.CenterStart)
                .height(markHeight)
                .offset(x = if (isLeft) markWidth * 0.50f else -markWidth * 0.50f),
        )

        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(height * 0.40f)
                .background(Brush.verticalGradient(listOf(Color.Transparent, scrimColor))),
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Image(
                painter = painterResource(style.wordmarkResource()),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.height(11.dp),
            )
            Column(
                modifier = Modifier.graphicsLayer { alpha = textAlpha() },
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontSize = 13.sp,
                    color = style.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        fontSize = 11.sp,
                        color = style.subInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
