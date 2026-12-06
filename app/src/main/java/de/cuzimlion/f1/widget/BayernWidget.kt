package de.cuzimlion.f1.widget

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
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
import de.cuzimlion.f1.data.Espn
import de.cuzimlion.f1.data.FootballData
import de.cuzimlion.f1.data.FootballStore
import de.cuzimlion.f1.data.Logos
import de.cuzimlion.f1.data.Match
import de.cuzimlion.f1.ui.Fmt
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private object B {
    val frame = Color(0x59141518)
    val tile = Color(0xBB2B2D31)
    val text = Color(0xFFF2F3F5)
    val muted = Color(0xFFB5BAC1)
    val faint = Color(0xFF949BA4)
    val red = Color(0xFFDC052D)
    val live = Color(0xFFEF4444)
    val win = Color(0xFF23A55A)
    val loss = Color(0xFFF23F43)
    val draw = Color(0xFF6D717A)
}

private fun st(color: Color, size: Int, weight: FontWeight = FontWeight.Normal, align: TextAlign = TextAlign.Start) =
    TextStyle(color = ColorProvider(color), fontSize = size.sp, fontWeight = weight, textAlign = align)

/** Homescreen-Widget: nächstes/laufendes Bayern-Spiel, Form und Tabellenplatz. */
class BayernWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val data = FootballStore.get(context).data.value
        val now = System.currentTimeMillis()
        val m = data.nextFor(now = now)
        val tip = m?.takeIf { it.state == "pre" && de.cuzimlion.f1.data.F1Store.get(context).settings.value.predictions }?.let {
            val p = de.cuzimlion.f1.data.Predictor.predict(it, data)
            "Tipp ${p.tip} · ${p.pct(if (it.home.id == Espn.BAYERN) p.home else p.away)} % Sieg"
        }
        val logos = listOfNotNull(m?.home?.id, m?.away?.id).associateWith { runCatching { Logos.get(context, it) }.getOrNull() }
        provideContent { Content(context, data, m, logos, now, tip) }
    }

    companion object {
        private val mutex = Mutex()
        suspend fun updateNow(context: Context) = mutex.withLock { BayernWidget().updateAll(context) }
    }
}

class BayernWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = BayernWidget()
}

@Composable
private fun Content(context: Context, data: FootballData, m: Match?, logos: Map<String, Bitmap?>, now: Long, tip: String?) {
    val size = LocalSize.current
    val open = actionStartActivity(
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(MainActivity.EXTRA_TAB, m?.let { "match:${it.id}" } ?: "football")
    )
    Box(GlanceModifier.fillMaxSize().appWidgetBackground().cornerRadius(26.dp).background(B.frame).padding(10.dp).clickable(open)) {
        Box(GlanceModifier.fillMaxSize().cornerRadius(18.dp).background(if (m?.isLive == true) Color(0xCC3A1416) else B.tile).padding(12.dp)) {
            if (m == null) {
                Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    Text("FC BAYERN", style = st(B.red, 12, FontWeight.Bold))
                    Text(if (data.matches.isEmpty()) "Öffne die App einmal zum Laden" else "Kein Spiel in Sicht", style = st(B.text, 13, FontWeight.Bold))
                }
            } else if (size.width.value >= 250) WideContent(data, m, logos, now, size, tip)
            else MatchContent(data, m, logos, now, size, tip)
        }
    }
}

@Composable
private fun Logo(m: Match, home: Boolean, logos: Map<String, Bitmap?>, px: Int) {
    val t = if (home) m.home else m.away
    val bmp = logos[t.id]
    if (bmp != null) Image(ImageProvider(bmp), t.name, GlanceModifier.size(px.dp))
    else Box(GlanceModifier.size(px.dp).cornerRadius((px / 2).dp).background(Color(t.argb)), contentAlignment = Alignment.Center) {
        Text(t.abbr.take(3), style = st(Color.White, (px / 3.5).toInt(), FontWeight.Bold, TextAlign.Center))
    }
}

@Composable
private fun MatchContent(data: FootballData, m: Match, logos: Map<String, Bitmap?>, now: Long, size: DpSize, tip: String?) {
    val narrow = size.width.value < 200
    val logoPx = if (narrow) 36 else 44
    Column(GlanceModifier.fillMaxSize()) {
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(if (m.isLive) "● LIVE" else "FC BAYERN", style = st(if (m.isLive) B.live else B.red, 11, FontWeight.Bold), modifier = GlanceModifier.defaultWeight())
            Text(m.comp.short.uppercase(), style = st(B.faint, 10, FontWeight.Bold))
        }
        Spacer(GlanceModifier.height(8.dp))
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(GlanceModifier.defaultWeight(), contentAlignment = Alignment.Center) { Logo(m, true, logos, logoPx) }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (m.hasScore) {
                    Text(m.score, style = st(B.text, if (narrow) 24 else 28, FontWeight.Bold, TextAlign.Center))
                } else {
                    Text(Fmt.time(m.time), style = st(B.text, if (narrow) 20 else 24, FontWeight.Bold, TextAlign.Center))
                }
            }
            Box(GlanceModifier.defaultWeight(), contentAlignment = Alignment.Center) { Logo(m, false, logos, logoPx) }
        }
        Spacer(GlanceModifier.height(4.dp))
        val sub = when {
            m.isLive -> m.liveLabel
            m.isOver -> "Endstand"
            else -> "${de.cuzimlion.f1.ui.FbFmt.when_(m.time, now).substringBefore(" ·")} · in ${Fmt.countdown(m.time, now)}"
        }
        Text("${m.home.abbr} – ${m.away.abbr}", style = st(B.muted, 12, FontWeight.Bold, TextAlign.Center), modifier = GlanceModifier.fillMaxWidth())
        Text(sub, style = st(if (m.isLive) B.live else B.faint, 11, FontWeight.Medium, TextAlign.Center), modifier = GlanceModifier.fillMaxWidth(), maxLines = 1)
        if (tip != null && size.height.value > 170) Text(tip, style = st(B.muted, 10, FontWeight.Medium, TextAlign.Center), modifier = GlanceModifier.fillMaxWidth(), maxLines = 1)

        // Tore (live)
        val h = size.height.value
        var used = 150f
        if (m.events.isNotEmpty() && h > used + 40) {
            Spacer(GlanceModifier.height(6.dp))
            val rows = ((h - used - 10) / 16).toInt().coerceIn(1, 4)
            Column(GlanceModifier.fillMaxWidth()) {
                m.events.takeLast(rows).forEach { e ->
                    val abbr = if (e.teamId == m.home.id) m.home.abbr else m.away.abbr
                    Text("${e.minute} $abbr ${e.player}${if (e.kind == "red") " 🟥" else ""}", style = st(B.muted, 11), maxLines = 1)
                }
            }
            used += 10 + rows * 16
        }
        // Form + Tabellenplatz
        val last = data.lastFor().take(5).reversed()
        if (!m.isLive && last.isNotEmpty() && h > used + 46) {
            Spacer(GlanceModifier.height(10.dp))
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                last.forEach { g ->
                    val r = g.resultFor(Espn.BAYERN) ?: return@forEach
                    Box(GlanceModifier.size(18.dp).cornerRadius(5.dp).background(when (r) { 'S' -> B.win; 'N' -> B.loss; else -> B.draw }),
                        contentAlignment = Alignment.Center) { Text(r.toString(), style = st(Color.White, 10, FontWeight.Bold, TextAlign.Center)) }
                    Spacer(GlanceModifier.width(3.dp))
                }
                Spacer(GlanceModifier.defaultWeight())
                data.rankOf()?.let { Text("BL ${it.rank}.", style = st(B.text, 12, FontWeight.Bold)) }
            }
            used += 46
        }
        // Weitere Spiele
        val more = data.team().filter { !it.isOver && it.id != m.id }
        if (more.isNotEmpty() && h > used + 40) {
            Spacer(GlanceModifier.height(8.dp))
            val rows = ((h - used - 10) / 18).toInt().coerceIn(1, 5)
            Column(GlanceModifier.fillMaxWidth()) {
                more.take(rows).forEach { g ->
                    val opp = if (g.home.id == Espn.BAYERN) g.away.abbr else "@" + g.home.abbr
                    Row(GlanceModifier.fillMaxWidth().height(18.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(opp, style = st(B.text, 11, FontWeight.Bold), modifier = GlanceModifier.width(46.dp), maxLines = 1)
                        Text(g.comp.short, style = st(B.faint, 10), modifier = GlanceModifier.defaultWeight(), maxLines = 1)
                        Text(Fmt.date(g.time), style = st(B.faint, 11), maxLines = 1)
                    }
                }
            }
        }
    }
}

/** 4×2: links das Spiel, rechts Tore (live) bzw. Form, Tabellenplatz und nächste Spiele. */
@Composable
private fun WideContent(data: FootballData, m: Match, logos: Map<String, Bitmap?>, now: Long, size: DpSize, tip: String?) {
    val h = size.height.value
    val ctx = androidx.glance.LocalContext.current
    fun go(target: String) = actionStartActivity(
        Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(MainActivity.EXTRA_TAB, target)
    )
    Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        // Links: Spiel (antippen = Spiel-Details)
        Column(GlanceModifier.defaultWeight().clickable(go("match:${m.id}")), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(if (m.isLive) "● LIVE" else "FC BAYERN", style = st(if (m.isLive) B.live else B.red, 11, FontWeight.Bold), modifier = GlanceModifier.defaultWeight())
                Text(m.comp.short.uppercase(), style = st(B.faint, 10, FontWeight.Bold))
            }
            Spacer(GlanceModifier.height(if (h > 150) 10.dp else 4.dp))
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(GlanceModifier.defaultWeight(), contentAlignment = Alignment.Center) { Logo(m, true, logos, 40) }
                Text(if (m.hasScore) m.score else Fmt.time(m.time), style = st(B.text, if (m.hasScore) 26 else 22, FontWeight.Bold, TextAlign.Center))
                Box(GlanceModifier.defaultWeight(), contentAlignment = Alignment.Center) { Logo(m, false, logos, 40) }
            }
            Spacer(GlanceModifier.height(4.dp))
            Text("${m.home.abbr} – ${m.away.abbr}", style = st(B.muted, 12, FontWeight.Bold, TextAlign.Center), modifier = GlanceModifier.fillMaxWidth())
            val sub = when {
                m.isLive -> m.liveLabel
                m.isOver -> "Endstand"
                else -> "${de.cuzimlion.f1.ui.FbFmt.when_(m.time, now).substringBefore(" ·")} · in ${Fmt.countdown(m.time, now)}"
            }
            Text(sub, style = st(if (m.isLive) B.live else B.faint, 11, FontWeight.Medium, TextAlign.Center), modifier = GlanceModifier.fillMaxWidth(), maxLines = 1)
        if (tip != null && size.height.value > 170) Text(tip, style = st(B.muted, 10, FontWeight.Medium, TextAlign.Center), modifier = GlanceModifier.fillMaxWidth(), maxLines = 1)
        }
        Spacer(GlanceModifier.width(12.dp))
        Box(GlanceModifier.width(1.dp).height((h - 40).coerceAtLeast(40f).dp).background(Color(0x33FFFFFF))) {}
        Spacer(GlanceModifier.width(12.dp))
        // Rechts (antippen = Spielplan bzw. Spiel, wenn es läuft)
        Column(GlanceModifier.defaultWeight().clickable(go(if (m.isLive) "match:${m.id}" else "schedule"))) {
            val rowsFit = ((h - 30) / 18).toInt().coerceIn(2, 8)
            if (m.isLive || (m.isOver && m.events.isNotEmpty())) {
                Text("TORE", style = st(B.faint, 10, FontWeight.Bold))
                Spacer(GlanceModifier.height(4.dp))
                if (m.events.isEmpty()) Text("Noch keine Tore", style = st(B.muted, 11))
                m.events.takeLast(rowsFit).forEach { e ->
                    val abbr = if (e.teamId == m.home.id) m.home.abbr else m.away.abbr
                    Text("${e.minute} $abbr ${e.player}${if (e.kind == "red") " 🟥" else ""}", style = st(B.muted, 11), maxLines = 1)
                }
            } else {
                val last = data.lastFor().take(5).reversed()
                Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    last.forEach { g ->
                        val r = g.resultFor(Espn.BAYERN) ?: return@forEach
                        Box(GlanceModifier.size(16.dp).cornerRadius(4.dp).background(when (r) { 'S' -> B.win; 'N' -> B.loss; else -> B.draw }),
                            contentAlignment = Alignment.Center) { Text(r.toString(), style = st(Color.White, 9, FontWeight.Bold, TextAlign.Center)) }
                        Spacer(GlanceModifier.width(2.dp))
                    }
                    Spacer(GlanceModifier.defaultWeight())
                    data.rankOf()?.let { Text("BL ${it.rank}.", style = st(B.text, 12, FontWeight.Bold)) }
                }
                Spacer(GlanceModifier.height(6.dp))
                data.team().filter { !it.isOver && it.id != m.id }.take(rowsFit - 1).forEach { g ->
                    val opp = if (g.home.id == Espn.BAYERN) g.away.abbr else "@" + g.home.abbr
                    Row(GlanceModifier.fillMaxWidth().height(18.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(opp, style = st(B.text, 11, FontWeight.Bold), modifier = GlanceModifier.width(44.dp), maxLines = 1)
                        Text(g.comp.short, style = st(B.faint, 10), modifier = GlanceModifier.defaultWeight(), maxLines = 1)
                        Text(Fmt.date(g.time), style = st(B.faint, 11), maxLines = 1)
                    }
                }
            }
        }
    }
}
