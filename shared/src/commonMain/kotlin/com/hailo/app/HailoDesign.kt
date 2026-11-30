package com.hailo.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hailo.app.model.CardPayload

private val night = darkColorScheme(
    primary = Color(0xFFE0AEFF), onPrimary = Color(0xFF321042),
    primaryContainer = Color(0xFF432654), onPrimaryContainer = Color(0xFFF4DFFF),
    secondary = Color(0xFF74E4E2), background = Color(0xFF111015),
    surface = Color(0xFF201E26), onSurface = Color(0xFFFAF6FC)
)
private val day = lightColorScheme(
    primary = Color(0xFF71358B), secondary = Color(0xFF006C6C),
    background = Color(0xFFFBF8FC), surface = Color.White
)

@Composable
internal fun HailoTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) night else day, content = content)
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
        val uri = androidx.compose.ui.platform.LocalUriHandler.current
        val link = card.socialLink.trim()
        val address = if ("://" in link) link else "https://$link"
        ProfileLink(link, address, uri)
    }
}

@Composable
private fun ProfileLink(label: String, address: String, uri: androidx.compose.ui.platform.UriHandler) {
    val failed = androidx.compose.runtime.remember(address) { androidx.compose.runtime.mutableStateOf(false) }
    TextButton(onClick = {
        failed.value = runCatching { uri.openUri(address) }.isFailure
    }, enabled = address.startsWith("https://", true) || address.startsWith("http://", true)) { Text(label) }
    if (failed.value) Text("Couldn’t open the profile link.")
}