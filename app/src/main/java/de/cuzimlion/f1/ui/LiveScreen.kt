package de.cuzimlion.f1.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.cuzimlion.f1.data.F1Store
import de.cuzimlion.f1.data.LiveConnection
import de.cuzimlion.f1.data.LiveDriver
import de.cuzimlion.f1.data.LiveHub
import de.cuzimlion.f1.data.LiveView
import de.cuzimlion.f1.live.LiveService
import de.cuzimlion.f1.widget.tyreColor

@Composable
fun LiveScreen() {
    val context = LocalContext.current
    val store = remember { F1Store.get(context) }
    val season by store.season.collectAsState()
    val view by LiveHub.view.collectAsState()
    val conn by LiveHub.connection.collectAsState()
    val error by LiveHub.error.collectAsState()
    val serviceOn by LiveService.running.collectAsState()
    val now = rememberNow(30_000)
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { LiveService.start(context) }

    DisposableEffect(Unit) {
        LiveHub.acquire("screen")
        onDispose { LiveHub.release("screen") }
    }

    val v = view
    val scheduled = season.runningSession(now)
    val next = season.nextSession(now)

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 110.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            ScreenHeader(
                "Live",
                subtitle = when (conn) {
                    LiveConnection.CONNECTED -> if (v?.isRunning == true) "Verbunden · Live-Daten" else "Verbunden · gerade keine Session"
                    LiveConnection.CONNECTING -> "Verbinde mit F1 Live Timing …"
                    LiveConnection.ERROR -> "Keine Verbindung" + (error?.let { " ($it)" } ?: "")
                    LiveConnection.OFF -> "Aus"
                },
                trailing = { if (conn == LiveConnection.CONNECTING) CircularProgressIndicator(Modifier.size(22.dp).padding(end = 4.dp), strokeWidth = 2.dp) },
            )
        }
        item {
            AppCard(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Ticker im Widget & in der Leiste", fontWeight = FontWeight.SemiBold)
                        Text(
                            if (serviceOn) "Läuft – endet nach der Session von selbst" else "Zeigt die Top-Positionen auch, wenn die App zu ist",
                            style = MaterialTheme.typography.bodySmall, color = Gray.textFaint,
                        )
                    }
                    if (serviceOn) OutlinedButton(onClick = { LiveService.stop(context) }) { Text("Stopp") }
                    else Button(
                        onClick = {
                            if (Build.VERSION.SDK_INT >= 33 && !de.cuzimlion.f1.live.Channels.canNotify(context)) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                            else LiveService.start(context)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = LiveRed),
                    ) { Text("Start") }
                }
            }
        }
        if (v == null || v.drivers.isEmpty()) {
            item {
                EmptyCard(
                    when {
                        conn == LiveConnection.ERROR && error?.contains("403") == true ->
                            "Der F1-Server lehnt die Verbindung gerade ab. Das passiert z. B. mit VPN oder in manchen WLANs – probier mobile Daten. Die App versucht es weiter."
                        conn == LiveConnection.ERROR -> "Live-Daten gerade nicht erreichbar. Die App versucht es weiter."
                        scheduled != null -> "${scheduled.second.name} sollte gleich losgehen – warte auf Daten …"
                        next != null -> "Gerade läuft keine Session.\nNächste: ${next.second.name} · ${next.first.name}\n${Fmt.full(next.second.time)} (in ${Fmt.countdown(next.second.time, now)})"
                        else -> "Gerade läuft keine Session."
                    }
                )
            }
        } else {
            item { SessionHeader(v) }
            item { TableHead(v) }
            items(v.drivers, key = { it.number }) { d -> DriverLine(d, v) }
            if (v.messages.isNotEmpty()) {
                item { SmallCaps("Rennleitung", Modifier.padding(start = 6.dp, top = 10.dp)) }
                items(v.messages.take(12), key = { "m${it.time}${it.message.hashCode()}" }) { m ->
                    Row(
                        Modifier.fillMaxWidth().background(Gray.card, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text(
                            (m.lap?.let { "R$it" } ?: Fmt.time(m.time)),
                            style = MaterialTheme.typography.labelSmall, color = Gray.textFaint, modifier = Modifier.width(44.dp),
                        )
                        Box(Modifier.padding(top = 4.dp, end = 8.dp).size(8.dp).background(flagColor(m.flag, m.category), CircleShape))
                        Text(m.message, style = MaterialTheme.typography.bodySmall, color = Gray.textSoft)
                    }
                }
            }
        }
    }
}

private fun flagColor(flag: String, category: String): Color = when (flag.uppercase()) {
    "GREEN", "CLEAR" -> Gray.green
    "YELLOW", "DOUBLE YELLOW" -> Gray.gold
    "RED" -> LiveRed
    "BLUE" -> Color(0xFF3B82F6)
    "CHEQUERED" -> Gray.text
    "BLACK AND WHITE" -> Gray.textMuted
    else -> if (category.equals("SafetyCar", true)) Color(0xFFF59E0B) else Gray.high
}

@Composable
private fun SessionHeader(v: LiveView) {
    val shape = RoundedCornerShape(20.dp)
    val flagColor = Color(LiveView.trackArgb(v.trackStatus))
    Column(
        Modifier.fillMaxWidth().glow(if (v.isRunning) LiveRed else Gray.high, shape, strength = 0.35f).background(Gray.card, shape).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (v.isRunning) {
                Box(Modifier.size(9.dp).background(LiveRed, CircleShape))
                Text(" LIVE  ", color = LiveRed, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
            } else if (v.isFinished) {
                Text("🏁 ", style = MaterialTheme.typography.labelLarge)
                Text(v.statusLabel.uppercase() + "  ", color = Gray.text, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
            } else {
                SmallCaps("Letzte Session")
                Text("  ")
            }
            Text(v.meeting, style = MaterialTheme.typography.labelLarge, color = Gray.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(v.session, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            Text(v.progress, style = MaterialTheme.typography.titleMedium, color = Gray.textSoft)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (v.flagLabel.isNotBlank()) {
                Text(
                    v.flagLabel, color = if (v.trackStatus == "1") Color.White else Color.Black, fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.background(flagColor, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
            val w = listOfNotNull(v.airTemp?.let { "Luft $it°" }, v.trackTemp?.let { "Strecke $it°" }, if (v.rain) "Regen" else null)
            if (w.isNotEmpty()) Text(w.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = Gray.textFaint)
        }
    }
}

@Composable
private fun TableHead(v: LiveView) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp)) {
        Text("POS", style = headStyle(), modifier = Modifier.width(32.dp))
        Text("FAHRER", style = headStyle(), modifier = Modifier.weight(1f).padding(start = 14.dp))
        Text("REIFEN", style = headStyle(), modifier = Modifier.width(54.dp))
        Text(if (v.isRace) "ABSTAND" else "BESTE / ABST.", style = headStyle(), modifier = Modifier.width(96.dp), textAlign = TextAlign.End)
    }
}

@Composable
private fun headStyle() = MaterialTheme.typography.labelSmall.copy(color = Gray.textFaint, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)

@Composable
private fun DriverLine(d: LiveDriver, v: LiveView) {
    val mono = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
    Row(
        Modifier.fillMaxWidth().background(if (d.out) Gray.card.copy(alpha = 0.5f) else Gray.card, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(if (d.position in 1..30) "${d.position}" else "–", fontWeight = FontWeight.ExtraBold, color = Gray.textMuted, modifier = Modifier.width(32.dp))
        TeamBar(Color(d.color), 28.dp)
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(d.tla, fontWeight = FontWeight.Bold, color = if (d.out) Gray.textFaint else Gray.text)
                if (d.inPit) Text("  BOX", color = Gray.gold, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall)
                if (d.out) Text("  AUS", color = Gray.textFaint, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall)
                if (d.finished) Text("  🏁 IM ZIEL", color = Gray.green, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall)
            }
            Text(d.lastLap.ifBlank { d.team }, style = mono, color = Gray.textFaint, maxLines = 1)
        }
        Row(Modifier.width(54.dp), verticalAlignment = Alignment.CenterVertically) {
            if (d.tyre.isNotBlank()) {
                Box(
                    Modifier.size(20.dp).background(Gray.bar, CircleShape).padding(2.dp).background(tyreColor(d.tyre), CircleShape).padding(2.dp)
                        .background(Gray.bar, CircleShape),
                    contentAlignment = Alignment.Center,
                ) { Text(d.tyre.take(1), fontSize = 9.sp, fontWeight = FontWeight.Bold, color = tyreColor(d.tyre)) }
                Text(" ${d.tyreAge}", style = MaterialTheme.typography.labelSmall, color = Gray.textFaint)
            }
        }
        Column(Modifier.width(96.dp), horizontalAlignment = Alignment.End) {
            Text(LiveService.gapText(d, v), style = mono, fontWeight = FontWeight.Bold, color = Gray.textSoft, maxLines = 1)
            val sub = if (v.isRace) d.gap.takeIf { it.isNotBlank() && d.position > 1 && it != d.interval } else d.bestLap.takeIf { d.position > 1 }
            if (!sub.isNullOrBlank()) Text(sub, style = mono, color = Gray.textFaint, maxLines = 1)
        }
    }
}
