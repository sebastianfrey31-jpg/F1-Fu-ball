package de.cuzimlion.f1.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import de.cuzimlion.f1.MainActivity
import de.cuzimlion.f1.data.F1Season
import de.cuzimlion.f1.data.F1Store
import de.cuzimlion.f1.data.LiveHub
import de.cuzimlion.f1.data.LiveView
import de.cuzimlion.f1.live.LiveService
import de.cuzimlion.f1.ui.Fmt
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private object W {
    val frame = Color(0x59141518)
    val tile = Color(0xBB2B2D31)
    val text = Color(0xFFF2F3F5)
    val muted = Color(0xFFB5BAC1)
    val faint = Color(0xFF949BA4)
    val red = Color(0xFFE10600)
    val live = Color(0xFFEF4444)
}

private fun cp(c: Color) = ColorProvider(c)
private fun style(color: Color, size: Int, weight: FontWeight = FontWeight.Normal, align: TextAlign = TextAlign.Start) =
    TextStyle(color = cp(color), fontSize = size.sp, fontWeight = weight, textAlign = align)

class F1Widget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val season = F1Store.get(context).season.value
        val live = preview ?: if (LiveService.running.value) LiveHub.view.value else null
        provideContent { Content(context, season, live, System.currentTimeMillis()) }
    }

    companion object {
        private val mutex = Mutex()

        /** Nur für Vorschau-Bilder in Tests. */
        @Volatile var preview: LiveView? = null
        suspend fun updateNow(context: Context) = mutex.withLock { F1Widget().updateAll(context) }
    }
}

class F1WidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = F1Widget()
}

class StartLiveAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        LiveService.start(context)
    }
}

@Composable
private fun Content(context: Context, season: F1Season, live: LiveView?, now: Long) {
    val size = LocalSize.current
    val open = actionStartActivity(
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(MainActivity.EXTRA_TAB, if (live != null) "live" else "home")
    )
    Box(
        GlanceModifier.fillMaxSize().appWidgetBackground().cornerRadius(26.dp).background(W.frame).padding(10.dp)
            .clickable(open),
    ) {
        Box(GlanceModifier.fillMaxSize().cornerRadius(18.dp).background(W.tile).padding(12.dp)) {
            if (live != null && live.drivers.isNotEmpty()) LiveContent(live, size)
            else CountdownContent(season, now, size)
        }
    }
}

@Composable
private fun LiveContent(v: LiveView, size: DpSize) {
    if (size.width.value < 200) return LiveNarrow(v, size)
    val rows = ((size.height.value - 70) / 20).toInt().coerceIn(3, 10)
    Column(GlanceModifier.fillMaxSize()) {
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(if (v.isFinished) "🏁 ZIEL" else "● LIVE", style = style(if (v.isFinished) W.text else W.live, 11, FontWeight.Bold))
            Spacer(GlanceModifier.width(6.dp))
            Text(
                listOf(v.session, v.meeting).filter { it.isNotBlank() }.joinToString(" · "),
                style = style(W.text, 12, FontWeight.Bold), maxLines = 1,
                modifier = GlanceModifier.defaultWeight(),
            )
            Text(v.progress, style = style(W.muted, 12, FontWeight.Bold))
        }
        val flag = v.flagLabel
        if (flag.isNotBlank() && flag != "Grün") {
            Spacer(GlanceModifier.height(4.dp))
            Box(
                GlanceModifier.fillMaxWidth().cornerRadius(8.dp).background(Color(LiveView.trackArgb(v.trackStatus))).padding(vertical = 2.dp),
                contentAlignment = Alignment.Center,
            ) { Text(flag.uppercase(), style = style(Color.Black, 11, FontWeight.Bold, TextAlign.Center)) }
        }
        Spacer(GlanceModifier.height(6.dp))
        Column(GlanceModifier.fillMaxWidth()) { v.drivers.take(rows).chunked(8).forEach { block -> Column(GlanceModifier.fillMaxWidth()) { block.forEach { d ->
            Row(GlanceModifier.fillMaxWidth().height(20.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${d.position}", style = style(W.faint, 12, FontWeight.Bold, TextAlign.End), modifier = GlanceModifier.width(20.dp))
                Spacer(GlanceModifier.width(6.dp))
                Box(GlanceModifier.size(3.dp, 13.dp).cornerRadius(2.dp).background(Color(d.color))) {}
                Spacer(GlanceModifier.width(6.dp))
                Text(d.tla, style = style(W.text, 13, FontWeight.Bold), modifier = GlanceModifier.defaultWeight())
                if (d.tyre.isNotBlank()) {
                    Text(d.tyre.take(1), style = style(tyreColor(d.tyre), 12, FontWeight.Bold))
                    Spacer(GlanceModifier.width(8.dp))
                }
                Text(LiveService.gapText(d, v), style = style(if (d.inPit || d.out) W.faint else W.muted, 12, FontWeight.Medium, TextAlign.End))
            }
        } } } }
    }
}

private fun shortName(key: String, name: String) = when (key) {
    "FirstPractice" -> "FP1"; "SecondPractice" -> "FP2"; "ThirdPractice" -> "FP3"
    "SprintQualifying", "SprintShootout" -> "Sprint-Q"; "Qualifying" -> "Quali"
    else -> name
}

fun tyreColor(compound: String): Color = when (compound.uppercase()) {
    "SOFT" -> Color(0xFFEF4444)
    "MEDIUM" -> Color(0xFFF0B232)
    "HARD" -> Color(0xFFF2F3F5)
    "INTERMEDIATE" -> Color(0xFF23A55A)
    "WET" -> Color(0xFF3B82F6)
    else -> Color(0xFF949BA4)
}

/** 2 breit: untereinander, ohne Reifen. */
@Composable
private fun LiveNarrow(v: LiveView, size: DpSize) {
    val flag = v.flagLabel.takeIf { it.isNotBlank() && it != "Grün" }
    val rows = ((size.height.value - (if (flag != null) 96 else 74)) / 20).toInt().coerceIn(2, 12)
    Column(GlanceModifier.fillMaxSize()) {
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(if (v.isFinished) "🏁 ZIEL" else "● LIVE", style = style(if (v.isFinished) W.text else W.live, 11, FontWeight.Bold), modifier = GlanceModifier.defaultWeight())
            Text(v.lap?.let { l -> v.totalLaps?.let { "$l/$it" } ?: "R$l" } ?: v.remaining.orEmpty(), style = style(W.muted, 11, FontWeight.Bold))
        }
        Text(v.session, style = style(W.text, 13, FontWeight.Bold), maxLines = 1)
        if (flag != null) {
            Spacer(GlanceModifier.height(3.dp))
            Box(
                GlanceModifier.fillMaxWidth().cornerRadius(8.dp).background(Color(LiveView.trackArgb(v.trackStatus))).padding(vertical = 2.dp),
                contentAlignment = Alignment.Center,
            ) { Text(flag.uppercase(), style = style(Color.Black, 10, FontWeight.Bold, TextAlign.Center), maxLines = 1) }
        }
        Spacer(GlanceModifier.height(4.dp))
        DriverRows(v, rows)
    }
}

@Composable
private fun DriverRows(v: LiveView, rows: Int) {
    // Glance zeigt höchstens 10 Kinder je Spalte → in Blöcke teilen
    Column(GlanceModifier.fillMaxWidth()) { v.drivers.take(rows).chunked(8).forEach { block -> Column(GlanceModifier.fillMaxWidth()) { block.forEach { d ->
            Row(GlanceModifier.fillMaxWidth().height(20.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${d.position}", style = style(W.faint, 11, FontWeight.Bold, TextAlign.End), modifier = GlanceModifier.width(16.dp))
                Spacer(GlanceModifier.width(4.dp))
                Box(GlanceModifier.size(3.dp, 12.dp).cornerRadius(2.dp).background(Color(d.color))) {}
                Spacer(GlanceModifier.width(4.dp))
                Text(d.tla, style = style(W.text, 12, FontWeight.Bold), modifier = GlanceModifier.defaultWeight())
                Text(LiveService.gapText(d, v).replace("Führung", "1."), style = style(if (d.inPit || d.out) W.faint else W.muted, 11, FontWeight.Medium, TextAlign.End), maxLines = 1)
            }
    } } } }
}

/** 2 breit: Countdown groß, Sessions darunter. */
@Composable
private fun CountdownNarrow(season: F1Season, now: Long, size: DpSize) {
    val race = season.nextRace(now) ?: return
    val running = season.runningSession(now)?.takeIf { it.first == race }
    val next = race.sessions.firstOrNull { it.end > now }
    Column(GlanceModifier.fillMaxSize()) {
        Text("F1 · R${race.round}" + if (race.isSprintWeekend) " · SPRINT" else "", style = style(W.red, 10, FontWeight.Bold), maxLines = 1)
        Text(race.name.removePrefix("GP "), style = style(W.text, 16, FontWeight.Bold), maxLines = 2)
        Spacer(GlanceModifier.height(6.dp))
        if (running != null) {
            Box(
                GlanceModifier.fillMaxWidth().cornerRadius(12.dp).background(W.live).padding(vertical = 8.dp)
                    .clickable(actionRunCallback<StartLiveAction>()),
                contentAlignment = Alignment.Center,
            ) { Text("▶ LIVE", style = style(Color.White, 14, FontWeight.Bold, TextAlign.Center)) }
            Text(running.second.name, style = style(W.muted, 11), maxLines = 1)
        } else if (next != null) {
            val parts = Fmt.countdownParts(next.time, now)
            val big = if (parts[0].first != "00") "${parts[0].first.trimStart('0').ifEmpty { "0" }}T ${parts[1].first}h" else "${parts[1].first}:${parts[2].first}"
            Text(big, style = style(W.text, 26, FontWeight.Bold))
            Text((if (parts[0].first == "00") "Std · " else "") + "bis ${shortName(next.key, next.name)}", style = style(W.muted, 11), maxLines = 1)
        }
        if (size.height.value > 170) {
            Spacer(GlanceModifier.height(8.dp))
            val rows = ((size.height.value - 150) / 18).toInt().coerceIn(1, 5)
            Column(GlanceModifier.fillMaxWidth()) { race.sessions.filter { it.end > now }.take(rows).forEach { s ->
                Row(GlanceModifier.fillMaxWidth().height(18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(shortName(s.key, s.name), style = style(if (s.key == "Race") W.text else W.muted, 11,
                        if (s.key == "Race") FontWeight.Bold else FontWeight.Normal), modifier = GlanceModifier.defaultWeight(), maxLines = 1)
                    Text(Fmt.dayTime(s.time), style = style(W.faint, 11), maxLines = 1)
                }
            } }
        }
        // Freier Platz: WM-Spitze
        val left = race.sessions.count { it.end > now }.coerceAtMost(5)
        if (season.drivers.isNotEmpty() && size.height.value > 150 + 18 * left + 80) {
            Column(GlanceModifier.fillMaxWidth().padding(top = 10.dp)) {
            Text("WM", style = style(W.red, 10, FontWeight.Bold))
            season.drivers.take(3).forEach { d ->
                Row(GlanceModifier.fillMaxWidth().height(18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${d.position}", style = style(W.faint, 11, FontWeight.Bold), modifier = GlanceModifier.width(14.dp))
                    Box(GlanceModifier.size(3.dp, 11.dp).cornerRadius(2.dp).background(Color(de.cuzimlion.f1.data.teamArgb(d.teamId)))) {}
                    Spacer(GlanceModifier.width(4.dp))
                    Text(d.code.ifBlank { d.name.takeLast(3).uppercase() }, style = style(W.text, 11, FontWeight.Bold), modifier = GlanceModifier.defaultWeight())
                    Text(d.points, style = style(W.muted, 11))
                }
            }
            }
        }
    }
}

@Composable
private fun CountdownContent(season: F1Season, now: Long, size: DpSize) {
    if (size.width.value < 200 && season.nextRace(now) != null) return CountdownNarrow(season, now, size)
    val race = season.nextRace(now)
    if (race == null) {
        Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Text("F1", style = style(W.red, 14, FontWeight.Bold))
            Text(if (season.races.isEmpty()) "Öffne die App einmal zum Laden" else "Saison vorbei – bis nächstes Jahr!", style = style(W.text, 14, FontWeight.Bold))
        }
        return
    }
    val running = season.runningSession(now)?.takeIf { it.first == race }
    val nextSes = race.sessions.firstOrNull { it.end > now }
    Column(GlanceModifier.fillMaxSize()) {
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("F1 · RUNDE ${race.round}", style = style(W.red, 11, FontWeight.Bold), modifier = GlanceModifier.defaultWeight())
            if (race.isSprintWeekend) Text("SPRINT", style = style(W.faint, 10, FontWeight.Bold))
        }
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(GlanceModifier.defaultWeight()) {
                Text(race.name, style = style(W.text, 16, FontWeight.Bold), maxLines = 1)
                Text(nextSes?.let { "${it.name} · ${Fmt.dayTime(it.time)}" } ?: race.circuit, style = style(W.muted, 12), maxLines = 1)
            }
            Column(horizontalAlignment = Alignment.End) {
                if (running != null) {
                    Box(
                        GlanceModifier.cornerRadius(12.dp).background(W.live).padding(horizontal = 10.dp, vertical = 6.dp)
                            .clickable(actionRunCallback<StartLiveAction>()),
                    ) { Text("▶ LIVE", style = style(Color.White, 13, FontWeight.Bold)) }
                } else {
                    Text(nextSes?.let { Fmt.countdown(it.time, now) } ?: "", style = style(W.text, 22, FontWeight.Bold, TextAlign.End))
                }
            }
        }
        if (size.height.value > 120) {
            Spacer(GlanceModifier.height(8.dp))
            val shown = race.sessions.filter { it.end > now }.take(if (size.height.value > 170) 5 else 3)
            shown.forEach { s ->
                Row(GlanceModifier.fillMaxWidth().height(18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(s.name, style = style(if (s.key == "Race") W.text else W.muted, 12, if (s.key == "Race") FontWeight.Bold else FontWeight.Normal),
                        modifier = GlanceModifier.defaultWeight())
                    Text(Fmt.dayTime(s.time), style = style(W.faint, 12))
                }
            }
        }
    }
}
