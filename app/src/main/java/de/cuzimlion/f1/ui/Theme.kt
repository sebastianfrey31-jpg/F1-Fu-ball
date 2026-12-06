package de.cuzimlion.f1.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Hell oder dunkel – wird in F1Root gesetzt, alle Farben lesen es live. */
object Appearance {
    var light by androidx.compose.runtime.mutableStateOf(false)
}

private fun c(dark: Long, light: Long) = Color(if (Appearance.light) light else dark)

object Gray {
    val bg get() = c(0xFF1E1F22, 0xFFF2F3F5)
    val card get() = c(0xFF2B2D31, 0xFFFFFFFF)
    val raised get() = c(0xFF313338, 0xFFEBEDEF)
    val high get() = c(0xFF3F4147, 0xFFDCDFE4)
    val bar get() = c(0xFF111214, 0xFFFFFFFF)
    val barSelected get() = c(0xFFFFFFFF, 0xFF1E1F22)
    val text get() = c(0xFFF2F3F5, 0xFF1E1F22)
    val textSoft get() = c(0xFFDBDEE1, 0xFF2E3035)
    val textMuted get() = c(0xFFB5BAC1, 0xFF4E5058)
    val textFaint get() = c(0xFF949BA4, 0xFF6D717A)
    val outline get() = c(0xFF4E5058, 0xFFC4C9CE)
    val liveBg get() = c(0xFF3A1416, 0xFFFFE4E6)
    val gold = Color(0xFFF0B232)
    val green = Color(0xFF23A55A)
    val glowBlue = Color(0xFF5B8DEF)
}

val F1Red = Color(0xFFE10600)
val LiveRed = Color(0xFFEF4444)

private fun scheme() = if (Appearance.light) androidx.compose.material3.lightColorScheme(
    primary = F1Red, onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDAD6), onPrimaryContainer = Gray.text,
    secondary = F1Red, onSecondary = Color.White,
    secondaryContainer = Gray.high, onSecondaryContainer = Gray.text,
    background = Gray.bg, onBackground = Gray.text,
    surface = Gray.card, onSurface = Gray.text,
    surfaceVariant = Gray.raised, onSurfaceVariant = Gray.textMuted,
    outline = Gray.outline, outlineVariant = Gray.high,
    error = Color(0xFFD92D30),
    surfaceContainerLowest = Gray.card, surfaceContainerLow = Gray.bg, surfaceContainer = Gray.card,
    surfaceContainerHigh = Gray.raised, surfaceContainerHighest = Gray.high,
) else darkColorScheme(
    primary = F1Red, onPrimary = Color.White,
    primaryContainer = Color(0xFF4A1A1A), onPrimaryContainer = Gray.text,
    secondary = F1Red, onSecondary = Color.White,
    secondaryContainer = Gray.high, onSecondaryContainer = Gray.text,
    background = Gray.bg, onBackground = Gray.text,
    surface = Gray.card, onSurface = Gray.text,
    surfaceVariant = Gray.raised, onSurfaceVariant = Gray.textMuted,
    outline = Gray.outline, outlineVariant = Gray.high,
    error = Color(0xFFF23F43),
    surfaceContainerLowest = Gray.bar, surfaceContainerLow = Gray.bg, surfaceContainer = Gray.card,
    surfaceContainerHigh = Gray.raised, surfaceContainerHighest = Gray.high,
)

private val base = Typography()
private val typography = base.copy(
    headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.3).sp),
    headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.ExtraBold),
    titleLarge = base.titleLarge.copy(fontWeight = FontWeight.Bold),
    titleMedium = base.titleMedium.copy(fontWeight = FontWeight.Bold),
    titleSmall = base.titleSmall.copy(fontWeight = FontWeight.SemiBold),
    labelLarge = base.labelLarge.copy(fontWeight = FontWeight.SemiBold),
)

@Composable
fun F1Theme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme(), typography = typography) {
        Box(Modifier.fillMaxSize().background(Gray.bg)) {
            Box(
                Modifier.offset(x = (-150).dp, y = (-20).dp).size(420.dp)
                    .background(Brush.radialGradient(listOf(F1Red.copy(alpha = if (Appearance.light) 0.08f else 0.18f), Color.Transparent)), CircleShape)
            )
            Box(
                Modifier.align(Alignment.CenterEnd).offset(x = 180.dp, y = 80.dp).size(400.dp)
                    .background(Brush.radialGradient(listOf(Gray.glowBlue.copy(alpha = if (Appearance.light) 0.07f else 0.12f), Color.Transparent)), CircleShape)
            )
            CompositionLocalProvider(LocalContentColor provides Gray.text) { content() }
        }
    }
}

fun Modifier.glow(color: Color, shape: Shape = RoundedCornerShape(20.dp), radius: Dp = 18.dp, strength: Float = 0.5f): Modifier =
    this.shadow(radius, shape, clip = false, ambientColor = color.copy(alpha = strength), spotColor = color.copy(alpha = strength))
        .border(1.dp, color.copy(alpha = 0.45f), shape)

@Composable
fun AppCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, color: Color = Gray.card, content: @Composable ColumnScope.() -> Unit) {
    val colors = CardDefaults.cardColors(containerColor = color, contentColor = Gray.text)
    val shape = RoundedCornerShape(20.dp)
    val el = CardDefaults.cardElevation(defaultElevation = 0.dp)
    if (onClick != null) Card(onClick = onClick, modifier = modifier, shape = shape, colors = colors, elevation = el, content = content)
    else Card(modifier = modifier, shape = shape, colors = colors, elevation = el, content = content)
}

@Composable
fun ScreenHeader(title: String, subtitle: String? = null, trailing: @Composable (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 16.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineMedium, color = Gray.text)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = Gray.textFaint, modifier = Modifier.padding(top = 2.dp))
        }
        trailing?.invoke()
    }
}

@Composable
fun SmallCaps(text: String, modifier: Modifier = Modifier, color: Color = Gray.textFaint) {
    Text(text.uppercase(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp, color = color, modifier = modifier)
}

@Composable
fun TeamBar(color: Color, height: Dp = 26.dp) {
    Box(Modifier.size(width = 4.dp, height = height).background(color, RoundedCornerShape(2.dp)))
}

/** Zeit- und Countdown-Formatierung (auch fürs Widget). */
object Fmt {
    private val zone get() = ZoneId.systemDefault()
    private val dayTimeFmt = DateTimeFormatter.ofPattern("EE HH:mm", Locale.GERMAN)
    private val dateFmt = DateTimeFormatter.ofPattern("d. MMM", Locale.GERMAN)
    private val fullFmt = DateTimeFormatter.ofPattern("EEEE, d. MMMM · HH:mm", Locale.GERMAN)
    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm", Locale.GERMAN)

    private fun z(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone)
    fun dayTime(ms: Long): String = z(ms).format(dayTimeFmt).replace(".", "")
    fun date(ms: Long): String = z(ms).format(dateFmt)
    fun full(ms: Long): String = z(ms).format(fullFmt)
    fun time(ms: Long): String = z(ms).format(timeFmt)

    /** „2T 05:11“, „5:11 Std“, „12 Min“, „jetzt“ */
    fun countdown(target: Long, now: Long = System.currentTimeMillis()): String {
        val s = (target - now) / 1000
        if (s <= 0) return "jetzt"
        val d = s / 86400; val h = s / 3600 % 24; val m = s / 60 % 60
        return when {
            d > 0 -> "${d}T %02d:%02d".format(h, m)
            h > 0 -> "%d:%02d Std".format(h, m)
            m > 0 -> "$m Min"
            else -> "< 1 Min"
        }
    }

    /** Sekundengenau für die große Anzeige. */
    fun countdownParts(target: Long, now: Long = System.currentTimeMillis()): List<Pair<String, String>> {
        val s = ((target - now) / 1000).coerceAtLeast(0)
        return listOf(
            "%02d".format(s / 86400) to "Tage",
            "%02d".format(s / 3600 % 24) to "Std",
            "%02d".format(s / 60 % 60) to "Min",
            "%02d".format(s % 60) to "Sek",
        )
    }

    fun ago(ms: Long, now: Long = System.currentTimeMillis()): String {
        val m = (now - ms) / 60_000
        return when {
            m < 1 -> "gerade eben"
            m < 60 -> "vor $m Min."
            m < 24 * 60 -> "vor ${m / 60} Std."
            else -> date(ms)
        }
    }

    fun flag(country: String): String {
        val code = when (country) {
            "Australia" -> "AU"; "China" -> "CN"; "Japan" -> "JP"; "Bahrain" -> "BH"; "Saudi Arabia" -> "SA"
            "USA", "United States" -> "US"; "Italy" -> "IT"; "Monaco" -> "MC"; "Spain" -> "ES"; "Canada" -> "CA"
            "Austria" -> "AT"; "UK", "United Kingdom" -> "GB"; "Belgium" -> "BE"; "Hungary" -> "HU"
            "Netherlands" -> "NL"; "Azerbaijan" -> "AZ"; "Singapore" -> "SG"; "Mexico" -> "MX"; "Brazil" -> "BR"
            "Qatar" -> "QA"; "UAE", "United Arab Emirates" -> "AE"; "Germany" -> "DE"; "France" -> "FR"; "Portugal" -> "PT"
            "Malaysia" -> "MY"; "Turkey", "Türkiye" -> "TR"; "Russia" -> "RU"; "Korea", "South Korea" -> "KR"; "India" -> "IN"
            "Vietnam" -> "VN"; "South Africa" -> "ZA"; "Argentina" -> "AR"; "Thailand" -> "TH"; "Morocco" -> "MA"; "Rwanda" -> "RW"
            "Switzerland" -> "CH"; "Sweden" -> "SE"; "Finland" -> "FI"; "Denmark" -> "DK"
            else -> return "🏁"
        }
        return code.map { Character.toChars(0x1F1E6 + (it - 'A')).concatToString() }.joinToString("")
    }
}
