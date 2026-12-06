package de.cuzimlion.f1.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.cuzimlion.f1.data.Comp
import de.cuzimlion.f1.data.Espn
import de.cuzimlion.f1.data.FootballData
import de.cuzimlion.f1.data.FootballStore
import de.cuzimlion.f1.data.Logos
import de.cuzimlion.f1.data.Match
import de.cuzimlion.f1.data.Prediction
import de.cuzimlion.f1.data.Predictor
import de.cuzimlion.f1.data.TipBook
import de.cuzimlion.f1.data.MatchDetails
import de.cuzimlion.f1.data.Player
import de.cuzimlion.f1.data.Scorer
import de.cuzimlion.f1.data.StatLine
import de.cuzimlion.f1.data.TableRow
import de.cuzimlion.f1.data.Team
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

val BayernRed = Color(0xFFDC052D)
val WinGreen = Color(0xFF23A55A)

private val fbPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 110.dp)

fun compColor(c: Comp) = Color(c.argb)

/** Hält die Fußball-Daten frisch, solange der Bildschirm offen ist (live: alle 30 Sek.). */
@Composable
fun rememberFootball(): FootballData {
    val context = LocalContext.current
    val store = remember { FootballStore.get(context) }
    val data by store.data.collectAsState()
    LaunchedEffect(Unit) {
        while (true) {
            val live = store.data.value.anyLive()
            store.refresh(quick = live)
            delay(if (store.data.value.anyLive()) 30_000L else 5 * 60_000L)
        }
    }
    return data
}

@Composable
fun TeamLogo(team: Team, size: Dp = 28.dp) {
    val context = LocalContext.current
    val bmp by produceState(Logos.cached(team.id), team.id) { if (value == null) value = Logos.get(context, team.id) }
    val b = bmp
    if (b != null) {
        Image(b.asImageBitmap(), team.name, Modifier.size(size))
    } else {
        Box(Modifier.size(size).background(Color(team.argb).copy(alpha = 0.85f), CircleShape), contentAlignment = Alignment.Center) {
            Text(team.abbr.take(3), fontSize = (size.value * 0.3f).sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
        }
    }
}

@Composable
fun CompBadge(c: Comp, modifier: Modifier = Modifier) {
    Text(
        c.short.uppercase(), modifier = modifier.background(compColor(c).copy(alpha = 0.2f), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
        color = compColor(c).let { if (c == Comp.BL) Color(0xFFFF6B78) else it }, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold,
    )
}

object FbFmt {
    private val dayFmt = DateTimeFormatter.ofPattern("EEEE, d. MMMM", Locale.GERMAN)
    private val shortDay = DateTimeFormatter.ofPattern("EE d.M.", Locale.GERMAN)
    private fun date(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()

    fun dayHeader(ms: Long, now: Long = System.currentTimeMillis()): String {
        val d = date(ms); val t = date(now)
        return when (d) {
            t -> "Heute"
            t.plusDays(1) -> "Morgen"
            t.minusDays(1) -> "Gestern"
            else -> Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(dayFmt)
        }
    }

    fun when_(ms: Long, now: Long = System.currentTimeMillis()): String {
        val d = date(ms); val t = date(now)
        val day = when (d) {
            t -> "Heute"
            t.plusDays(1) -> "Morgen"
            t.minusDays(1) -> "Gestern"
            else -> Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(shortDay).replace(".,", ",")
        }
        return "$day · ${Fmt.time(ms)}"
    }
}

@Composable
fun predictionsOn(): Boolean {
    val context = LocalContext.current
    val st by remember { de.cuzimlion.f1.data.F1Store.get(context) }.settings.collectAsState()
    return st.predictions
}

/** Balken Heim / Remis / Gast mit Tipp. */
@Composable
fun PredictionBar(m: Match, p: Prediction, showTip: Boolean = true) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("PROGNOSE", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = Gray.textFaint, letterSpacing = 1.2.sp)
            Spacer(Modifier.weight(1f))
            if (showTip) Text("Tipp ${p.tip}", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.ExtraBold)
        }
        Row(Modifier.fillMaxWidth().height(8.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Box(Modifier.weight(p.home.toFloat().coerceAtLeast(0.03f)).fillMaxHeight().background(if (m.home.id == Espn.BAYERN) BayernRed else Color(0xFF3D6BFF), RoundedCornerShape(4.dp)))
            Box(Modifier.weight(p.draw.toFloat().coerceAtLeast(0.03f)).fillMaxHeight().background(Gray.textFaint, RoundedCornerShape(4.dp)))
            Box(Modifier.weight(p.away.toFloat().coerceAtLeast(0.03f)).fillMaxHeight().background(if (m.away.id == Espn.BAYERN) BayernRed else Color(0xFF3D6BFF), RoundedCornerShape(4.dp)))
        }
        Row {
            Text("${m.home.short} ${p.pct(p.home)} %", style = MaterialTheme.typography.labelSmall, color = Gray.textMuted, maxLines = 1)
            Text("Remis ${p.pct(p.draw)} %", Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall, color = Gray.textMuted)
            Text("${m.away.short} ${p.pct(p.away)} %", style = MaterialTheme.typography.labelSmall, color = Gray.textMuted, maxLines = 1)
        }
    }
}

// =====================================================================
// Fußball-Reiter
// =====================================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FootballScreen() {
    val context = LocalContext.current
    val store = remember { FootballStore.get(context) }
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val data = rememberFootball()
    var refreshing by remember { mutableStateOf(false) }
    val now = rememberNow()
    val pager = androidx.compose.foundation.pager.rememberPagerState(initialPage = nav.footballPage) { 3 }
    // Reiter-Knöpfe, Zurück-Taste und Wischen bleiben synchron
    LaunchedEffect(nav.footballPage) { if (pager.currentPage != nav.footballPage) pager.animateScrollToPage(nav.footballPage) }
    LaunchedEffect(pager.currentPage) { nav.footballPage = pager.currentPage }
    LaunchedEffect(nav.reselect) { if (nav.reselect > 0) nav.footballPage = 0 }

    PullToRefreshBox(isRefreshing = refreshing, onRefresh = {
        refreshing = true
        scope.launch { val r = store.refresh(force = true); refreshing = false; if (r.isFailure) toast(context, "Keine Verbindung") }
    }) {
        Column(Modifier.fillMaxSize()) {
            ScreenHeader(
                "Fußball",
                subtitle = "FC Bayern · Bundesliga · CL · Pokal",
                trailing = { IconButton(onClick = { nav.settings = true }) { Icon(Icons.Filled.Settings, "Einstellungen", tint = Gray.textMuted) } },
            )
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                listOf("Bayern", "Spiele", "Tabelle").forEachIndexed { i, l ->
                    SegmentedButton(selected = nav.footballPage == i, onClick = { nav.footballPage = i }, shape = SegmentedButtonDefaults.itemShape(i, 3), label = { Text(l) })
                }
            }
            androidx.compose.foundation.pager.HorizontalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1) { page ->
                when (page) {
                    0 -> BayernView(data, now)
                    1 -> GamesView(data, now)
                    else -> TableView(data)
                }
            }
        }
    }
}

@Composable
private fun BayernView(data: FootballData, now: Long) {
    val next = data.nextFor(now = now)
    val last = data.lastFor()
    val upcoming = data.team().filter { !it.isOver && it.id != next?.id }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = fbPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (data.matches.isEmpty()) item { EmptyCard("Spiele werden geladen … Zieh nach unten, falls nichts kommt.") }
        if (next != null) item { MatchHero(next, now) }
        if (data.matches.isNotEmpty()) item {
            val nav = LocalNav.current
            AppCard(Modifier.fillMaxWidth(), onClick = { nav.schedule = true }) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.CalendarMonth, null, tint = BayernRed)
                    Text("Ganzer Spielplan der Saison", Modifier.weight(1f).padding(start = 12.dp), fontWeight = FontWeight.SemiBold)
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Gray.textFaint)
                }
            }
        }
        if (next != null && next.state == "pre") item { AvailabilityCard(next) }
        if (last.isNotEmpty()) {
            item {
                AppCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SmallCaps("Letzte Spiele", Modifier.weight(1f))
                            FormDots(last.take(5).reversed().mapNotNull { it.resultFor(Espn.BAYERN) })
                        }
                        last.take(5).forEach { MatchLine(it, now) }
                    }
                }
            }
        }
        item { if (predictionsOn()) TipStatsCard() }
        if (upcoming.isNotEmpty()) {
            item {
                AppCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SmallCaps("Nächste Spiele")
                        upcoming.take(5).forEach { MatchLine(it, now) }
                    }
                }
            }
        }
        data.tables[Comp.BL]?.takeIf { it.isNotEmpty() }?.let { table ->
            item {
                AppCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        SmallCaps("Bundesliga", Modifier.padding(horizontal = 16.dp).padding(bottom = 6.dp))
                        val idx = table.indexOfFirst { it.team.id == Espn.BAYERN }.coerceAtLeast(0)
                        val from = (idx - 2).coerceIn(0, (table.size - 5).coerceAtLeast(0))
                        table.subList(from, (from + 5).coerceAtMost(table.size)).forEach { TableLine(it, compact = true) }
                    }
                }
            }
        }
        data.tables[Comp.CL]?.firstOrNull { it.team.id == Espn.BAYERN }?.let { r ->
            item {
                AppCard(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        CompBadge(Comp.CL)
                        Text("Ligaphase: Platz ${r.rank}", Modifier.weight(1f).padding(start = 10.dp), fontWeight = FontWeight.Bold)
                        Text("${r.points} P", color = Gray.textMuted)
                    }
                }
            }
        }
    }
}

@Composable
fun FormDots(results: List<Char>) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        results.forEach { r ->
            val c = when (r) { 'S' -> WinGreen; 'N' -> Color(0xFFF23F43); else -> Gray.textFaint }
            Box(Modifier.size(20.dp).background(c, RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
                Text(r.toString(), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }
        }
    }
}

/** Große Karte: nächstes oder laufendes Bayern-Spiel. */
@Composable
fun MatchHero(m: Match, now: Long, onClick: (() -> Unit)? = null, prediction: Prediction? = null) {
    val nav = LocalNav.current
    val shape = RoundedCornerShape(24.dp)
    val accent = if (m.isLive) LiveRed else BayernRed
    Column(
        Modifier.fillMaxWidth().glow(accent, shape, strength = if (m.isLive) 0.6f else 0.35f)
            .background(if (m.isLive) Gray.liveBg else Gray.card, shape)
            .clickable { onClick?.invoke() ?: run { nav.match = m.id } }.padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CompBadge(m.comp)
            Spacer(Modifier.width(8.dp))
            if (m.isLive) {
                Box(Modifier.size(8.dp).background(LiveRed, CircleShape))
                Text(" LIVE · ${m.liveLabel}", color = LiveRed, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
            } else {
                Text(FbFmt.when_(m.time, now), color = Gray.textMuted, style = MaterialTheme.typography.labelLarge)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            HeroTeam(m.home, Modifier.weight(1f))
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 6.dp)) {
                if (m.hasScore) {
                    Text(m.score, fontSize = 40.sp, fontWeight = FontWeight.ExtraBold)
                } else {
                    val parts = Fmt.countdownParts(m.time, now)
                    val big = if (parts[0].first != "00") "${parts[0].first.trimStart('0')}T ${parts[1].first}h"
                    else "${parts[1].first}:${parts[2].first}:${parts[3].first}"
                    Text(big, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold)
                    Text("bis Anpfiff", style = MaterialTheme.typography.labelSmall, color = Gray.textFaint)
                }
            }
            HeroTeam(m.away, Modifier.weight(1f))
        }
        if (m.events.isNotEmpty()) GoalList(m, max = 6)
        if (m.state == "pre" && predictionsOn()) {
            val data = FootballStore.get(LocalContext.current).data.collectAsState().value
            PredictionBar(m, prediction ?: remember(m.id, data.fetchedAt) { Predictor.predict(m, data) })
        }
        if (m.venue.isNotBlank() && !m.isLive) Text(m.venue, style = MaterialTheme.typography.bodySmall, color = Gray.textFaint, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
    }
}

@Composable
private fun HeroTeam(t: Team, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TeamLogo(t, 52.dp)
        Text(t.short, fontWeight = if (t.id == Espn.BAYERN) FontWeight.ExtraBold else FontWeight.SemiBold, maxLines = 1,
            overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

@Composable
fun GoalList(m: Match, max: Int = 20) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        m.events.take(max).forEach { e ->
            val home = e.teamId == m.home.id
            val icon = when (e.kind) { "red" -> "🟥"; "own" -> "⚽ (ET)"; "pen" -> "⚽ (11m)"; else -> "⚽" }
            val line = "${e.minute}  ${e.player.ifBlank { "Tor" }}  $icon"
            Row(Modifier.fillMaxWidth()) {
                Text(if (home) line else "", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = Gray.textSoft, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (!home) line else "", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = Gray.textSoft, textAlign = TextAlign.End, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Eine Zeile: Datum/Minute, Heim, Ergebnis, Gast. */
@Composable
fun MatchLine(m: Match, now: Long, showComp: Boolean = true) {
    val nav = LocalNav.current
    val bayern = m.involves(Espn.BAYERN)
    val res = m.resultFor(Espn.BAYERN)
    Column(Modifier.fillMaxWidth().clickable { nav.match = m.id }.padding(vertical = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (showComp) { CompBadge(m.comp); Spacer(Modifier.width(6.dp)) }
            Text(
                when { m.isLive -> "● ${m.liveLabel}"; m.isCancelled -> "abgesagt"; else -> FbFmt.when_(m.time, now) },
                style = MaterialTheme.typography.labelSmall, color = if (m.isLive) LiveRed else Gray.textFaint,
                fontWeight = if (m.isLive) FontWeight.Bold else FontWeight.Normal,
            )
            if (m.state == "pre" && !m.isCancelled && predictionsOn()) {
                val data = FootballStore.get(LocalContext.current).data.collectAsState().value
                val p = remember(m.id, data.fetchedAt) { Predictor.predict(m, data) }
                Spacer(Modifier.weight(1f))
                Text("Tipp ${p.tip}", style = MaterialTheme.typography.labelSmall, color = Gray.textFaint, fontWeight = FontWeight.SemiBold)
            }
        }
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(m.home.short, Modifier.weight(1f), textAlign = TextAlign.End, maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontWeight = if (m.home.id == Espn.BAYERN) FontWeight.Bold else FontWeight.Normal)
            Spacer(Modifier.width(8.dp)); TeamLogo(m.home, 22.dp)
            val scoreBg = when {
                m.isLive -> LiveRed
                bayern && res == 'S' -> WinGreen
                bayern && res == 'N' -> Color(0xFFF23F43)
                else -> Gray.high
            }
            Box(Modifier.padding(horizontal = 8.dp).width(54.dp).background(if (m.hasScore) scoreBg else Color.Transparent, RoundedCornerShape(8.dp)).padding(vertical = 3.dp),
                contentAlignment = Alignment.Center) {
                Text(if (m.hasScore) m.score else Fmt.time(m.time), fontWeight = FontWeight.Bold,
                    color = if (!m.hasScore) Gray.textMuted else if (scoreBg == Gray.high) Gray.text else Color.White)
            }
            TeamLogo(m.away, 22.dp); Spacer(Modifier.width(8.dp))
            Text(m.away.short, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontWeight = if (m.away.id == Espn.BAYERN) FontWeight.Bold else FontWeight.Normal)
        }
    }
}

@Composable
private fun GamesView(data: FootballData, now: Long) {
    var comp by rememberSaveable { mutableStateOf<String?>(null) }
    var onlyBayern by rememberSaveable { mutableStateOf(false) }
    val shown = data.matches.filter { (comp == null || it.comp.name == comp) && (!onlyBayern || it.involves(Espn.BAYERN)) }
    val groups = shown.groupBy { FbFmt.dayHeader(it.time, now) to Instant.ofEpochMilli(it.time).atZone(ZoneId.systemDefault()).toLocalDate() }
        .toList().sortedBy { it.first.second }
    // Beim Öffnen: zum ersten Tag springen, der heute oder später ist (bzw. gerade läuft)
    val firstIdx = groups.indexOfFirst { (_, ms) -> ms.any { it.isLive || !it.isOver } }.let { if (it < 0) groups.size - 1 else it }
    val state = rememberLazyListState(initialFirstVisibleItemIndex = (firstIdx + 1).coerceAtLeast(0))
    // Kamen die Spiele erst nach dem Öffnen an, einmal zu heute springen
    var jumped by rememberSaveable { mutableStateOf(groups.isNotEmpty()) }
    LaunchedEffect(groups.isNotEmpty(), comp, onlyBayern) {
        if (groups.isNotEmpty() && (!jumped || state.firstVisibleItemIndex == 0)) { state.scrollToItem((firstIdx + 1).coerceAtLeast(0)); jumped = true }
    }
    LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = fbPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = comp == null, onClick = { comp = null }, label = { Text("Alle") })
                Comp.entries.forEach { c -> FilterChip(selected = comp == c.name, onClick = { comp = c.name }, label = { Text(c.short) }) }
                FilterChip(selected = onlyBayern, onClick = { onlyBayern = !onlyBayern }, label = { Text("FCB") })
            }
        }
        if (groups.isEmpty()) item { EmptyCard(if (data.matches.isEmpty()) "Spiele werden geladen …" else "Keine Spiele in diesem Zeitraum.") }
        items(groups, key = { it.first.second.toString() }) { (key, ms) ->
            AppCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SmallCaps(key.first, color = if (key.first == "Heute") BayernRed else Gray.textFaint)
                    ms.forEach { m ->
                        val box = if (m.involves(Espn.BAYERN)) Modifier.background(BayernRed.copy(alpha = 0.08f), RoundedCornerShape(10.dp)).padding(4.dp) else Modifier
                        Box(box) { MatchLine(m, now, showComp = comp == null) }
                    }
                }
            }
        }
    }
}

@Composable
private fun TableView(data: FootballData) {
    // BL, CL, TBL (Torjäger BL), TCL (Torjäger CL)
    var view by rememberSaveable { mutableStateOf("BL") }
    val scorersOf = if (view.startsWith("T")) Comp.of(view.removePrefix("T")) else null
    val c = Comp.of(view) ?: Comp.BL
    val rows = data.tables[c].orEmpty()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = fbPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("BL" to "Bundesliga", "CL" to "CL", "TBL" to "Torjäger BL", "TCL" to "Torjäger CL").forEach { (k, l) ->
                    FilterChip(selected = view == k, onClick = { view = k }, label = { Text(l) })
                }
            }
        }
        if (scorersOf != null) { item { ScorersCard(scorersOf) }; return@LazyColumn }
        if (rows.isEmpty()) item { EmptyCard("Tabelle wird geladen …") }
        else item {
            AppCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(vertical = 12.dp)) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                        Text("#", Modifier.width(26.dp), style = MaterialTheme.typography.labelSmall, color = Gray.textFaint)
                        Text("Verein", Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = Gray.textFaint)
                        listOf("Sp", "Tore", "Diff", "Pkt").forEach { h ->
                            Text(h, Modifier.width(if (h == "Tore") 44.dp else 32.dp), style = MaterialTheme.typography.labelSmall, color = Gray.textFaint, textAlign = TextAlign.End)
                        }
                    }
                    rows.forEach { TableLine(it, compact = false) }
                }
            }
        }
        val notes = rows.filter { it.note.isNotBlank() && it.noteArgb != null }.distinctBy { it.note }
        if (notes.isNotEmpty()) item {
            Column(Modifier.padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                notes.forEach { n ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).background(Color(n.noteArgb!!), CircleShape))
                        Text(n.note, Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodySmall, color = Gray.textMuted)
                    }
                }
            }
        }
    }
}

@Composable
private fun ScorersCard(comp: Comp) {
    val context = LocalContext.current
    val list by produceState<List<Scorer>?>(null, comp) { value = FootballStore.get(context).scorers(comp) }
    val l = list
    when {
        l == null -> EmptyCard("Torjäger werden geladen …")
        l.isEmpty() -> EmptyCard("Keine Torjäger-Daten gefunden.")
        else -> AppCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(vertical = 12.dp)) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                    Text("#", Modifier.width(26.dp), style = MaterialTheme.typography.labelSmall, color = Gray.textFaint)
                    Text("Spieler", Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = Gray.textFaint)
                    listOf("Sp", "Vorl.", "Tore").forEach { h ->
                        Text(h, Modifier.width(40.dp), style = MaterialTheme.typography.labelSmall, color = Gray.textFaint, textAlign = TextAlign.End)
                    }
                }
                l.take(25).forEach { p ->
                    val me = p.teamId == Espn.BAYERN
                    Row(
                        Modifier.fillMaxWidth().background(if (me) BayernRed.copy(alpha = 0.16f) else Color.Transparent).padding(horizontal = 16.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("${p.rank}", Modifier.width(26.dp), color = Gray.textMuted, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall)
                        TeamLogo(Team(p.teamId, p.team, p.team, p.team, "", 0xFF949BA4), 20.dp)
                        Column(Modifier.weight(1f).padding(start = 8.dp)) {
                            Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (me) FontWeight.ExtraBold else FontWeight.Normal)
                        }
                        Text("${p.games}", Modifier.width(40.dp), textAlign = TextAlign.End, color = Gray.textMuted, style = MaterialTheme.typography.bodySmall)
                        Text("${p.assists}", Modifier.width(40.dp), textAlign = TextAlign.End, color = Gray.textMuted, style = MaterialTheme.typography.bodySmall)
                        Text("${p.goals}", Modifier.width(40.dp), textAlign = TextAlign.End, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun TableLine(r: TableRow, compact: Boolean) {
    val me = r.team.id == Espn.BAYERN
    Row(
        Modifier.fillMaxWidth().background(if (me) BayernRed.copy(alpha = 0.16f) else Color.Transparent).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(3.dp, 18.dp).background(r.noteArgb?.let { Color(it) } ?: Color.Transparent, RoundedCornerShape(2.dp)))
        Text("${r.rank}", Modifier.width(23.dp).padding(start = 5.dp), color = Gray.textMuted, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall)
        TeamLogo(r.team, 20.dp)
        Text(r.team.short, Modifier.weight(1f).padding(start = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
            fontWeight = if (me) FontWeight.ExtraBold else FontWeight.Normal)
        Text("${r.played}", Modifier.width(32.dp), textAlign = TextAlign.End, color = Gray.textMuted, style = MaterialTheme.typography.bodySmall)
        if (!compact) Text("${r.goalsFor}:${r.goalsAgainst}", Modifier.width(44.dp), textAlign = TextAlign.End, color = Gray.textMuted, style = MaterialTheme.typography.bodySmall)
        Text(if (r.diff > 0) "+${r.diff}" else "${r.diff}", Modifier.width(32.dp), textAlign = TextAlign.End, color = Gray.textMuted, style = MaterialTheme.typography.bodySmall)
        Text("${r.points}", Modifier.width(32.dp), textAlign = TextAlign.End, fontWeight = FontWeight.Bold)
    }
}

// =====================================================================
// Spiel-Details
// =====================================================================

@Composable
fun MatchScreen(id: String) {
    val nav = LocalNav.current
    val data = rememberFootball()
    val now = rememberNow()
    val m = data.match(id)
    val context = LocalContext.current
    var details by remember(id) { mutableStateOf<MatchDetails?>(null) }
    LaunchedEffect(id, m?.state) {
        val store = FootballStore.get(context)
        while (true) {
            val cur = store.data.value.match(id) ?: break
            details = store.details(cur) ?: details
            if (!cur.isLive) break
            delay(40_000L)
        }
    }
    val on = predictionsOn()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück") }
                Text(m?.comp?.label ?: "Spiel", style = MaterialTheme.typography.headlineSmall)
            }
        }
        if (m == null) { item { EmptyCard("Spiel nicht gefunden.") }; return@LazyColumn }
        val pred = if (m.state == "pre" && on) Predictor.predict(m, data, details?.odds) else null
        item { MatchHero(m, now, onClick = {}, prediction = pred) }
        if (on) item { PredictionCard(m, pred) }
        if (m.state == "pre" && m.involves(Espn.BAYERN)) item { AvailabilityCard(m) }
        item {
            AppCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallCaps("Spielverlauf")
                    if (m.events.isEmpty()) Text(if (m.state == "pre") "Noch nicht angepfiffen." else "Keine Tore.", color = Gray.textMuted)
                    m.events.forEach { e ->
                        val team = if (e.teamId == m.home.id) m.home else m.away
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(e.minute, Modifier.width(52.dp), color = Gray.textFaint, fontWeight = FontWeight.Bold)
                            TeamLogo(team, 20.dp)
                            Text(e.player.ifBlank { team.short }, Modifier.weight(1f).padding(start = 10.dp))
                            Text(when (e.kind) { "red" -> "Rot"; "own" -> "Eigentor"; "pen" -> "Elfmeter"; else -> "Tor" },
                                style = MaterialTheme.typography.labelSmall, color = if (e.kind == "red") Color(0xFFF23F43) else Gray.textMuted)
                        }
                    }
                }
            }
        }
        details?.stats?.takeIf { it.isNotEmpty() }?.let { stats ->
            item {
                AppCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SmallCaps("Statistik")
                        stats.forEach { StatBar(it) }
                    }
                }
            }
        }
        details?.lineups?.takeIf { it.isNotEmpty() }?.let { lineups ->
            item {
                AppCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmallCaps("Aufstellung")
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            lineups.take(2).forEach { lu ->
                                val team = if (lu.teamId == m.away.id) m.away else m.home
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        TeamLogo(team, 20.dp)
                                        Text(lu.formation.ifBlank { team.short }, Modifier.padding(start = 6.dp), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall)
                                    }
                                    lu.starters.forEach { PlayerLine(it) }
                                    val subs = lu.bench.filter { it.subIn }
                                    if (subs.isNotEmpty()) {
                                        Text("Eingewechselt", Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelSmall, color = Gray.textFaint)
                                        subs.forEach { PlayerLine(it) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        item {
            AppCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SmallCaps("Infos")
                    Text(Fmt.full(m.time), color = Gray.textSoft)
                    if (m.venue.isNotBlank()) Text(m.venue, color = Gray.textMuted)
                    if (m.detail.isNotBlank() && m.isOver) Text(m.detail, color = Gray.textFaint, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun PredictionCard(m: Match, pred: Prediction?) {
    val context = LocalContext.current
    val saved = remember(m.id, m.state) { TipBook(context).all()[m.id] }
    if (pred == null && saved == null) return
    AppCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (pred != null) {
                SmallCaps("Warum dieser Tipp")
                Text("Erwartete Tore: %.1f – %.1f".format(Locale.GERMAN, pred.xgHome, pred.xgAway), color = Gray.textSoft, style = MaterialTheme.typography.bodySmall)
                pred.reasons.forEach { Text("• $it", color = Gray.textMuted, style = MaterialTheme.typography.bodySmall) }
                Text("Nur eine Schätzung – Fußball bleibt Fußball.", color = Gray.textFaint, style = MaterialTheme.typography.labelSmall)
            } else if (saved != null) {
                SmallCaps("Prognose")
                val res = saved.result
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Tipp vor dem Spiel: ${saved.tip}", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                    when {
                        res == null -> Text(if (m.isLive) "läuft" else "", color = Gray.textFaint)
                        saved.exactHit -> Text("Exakt richtig!", color = WinGreen, fontWeight = FontWeight.Bold)
                        saved.tendencyHit -> Text("Tendenz richtig", color = WinGreen, fontWeight = FontWeight.Bold)
                        else -> Text("Daneben", color = Color(0xFFF23F43), fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

/** Gesperrte, gelb-gefährdete Spieler und Verletzungs-Meldungen vor einem Bayern-Spiel. */
@Composable
fun AvailabilityCard(next: Match) {
    val context = LocalContext.current
    val news by remember { de.cuzimlion.f1.data.F1Store.get(context) }.news.collectAsState()
    LaunchedEffect(Unit) { de.cuzimlion.f1.data.F1Store.get(context).refreshNews() }
    val av by produceState<de.cuzimlion.f1.data.Availability?>(null, next.id, news.size) {
        value = runCatching { FootballStore.get(context).availability(next, news) }.getOrNull()
    }
    AppCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SmallCaps("Ausfälle & Sperren", Modifier.weight(1f))
                CompBadge(next.comp)
            }
            val a = av
            if (a == null) { Text("Wird geprüft …", color = Gray.textFaint, style = MaterialTheme.typography.bodySmall); return@Column }
            if (a.suspended.isEmpty()) Text("Keine Sperren", color = WinGreen, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
            a.suspended.forEach { x ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp, 14.dp).background(Color(0xFFF23F43), RoundedCornerShape(2.dp)))
                    Text(x.player, Modifier.padding(start = 10.dp).weight(1f), fontWeight = FontWeight.Bold)
                    Text("gesperrt", color = Color(0xFFF23F43), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                }
                Text(x.reason, Modifier.padding(start = 20.dp), color = Gray.textFaint, style = MaterialTheme.typography.labelSmall)
            }
            a.atRisk.forEach { x ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp, 14.dp).background(Gray.gold, RoundedCornerShape(2.dp)))
                    Text(x.player, Modifier.padding(start = 10.dp).weight(1f))
                    Text(x.reason, color = Gray.textFaint, style = MaterialTheme.typography.labelSmall)
                }
            }
            if (a.injuryNews.isNotEmpty()) {
                Text("Verletzungs-Meldungen (kicker)", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelMedium, color = Gray.textMuted, fontWeight = FontWeight.Bold)
                a.injuryNews.forEach { n ->
                    Column(Modifier.fillMaxWidth().clickable {
                        runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(n.link)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }.padding(vertical = 2.dp)) {
                        Text(n.title, style = MaterialTheme.typography.bodySmall, color = Gray.textSoft, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(Fmt.ago(n.publishedAt), style = MaterialTheme.typography.labelSmall, color = Gray.textFaint)
                    }
                }
            } else Text("Keine aktuellen Verletzungs-Meldungen bei kicker", color = Gray.textFaint, style = MaterialTheme.typography.labelSmall)
            Text("Sperren aus den Karten von ${a.checkedGames} Saisonspielen berechnet", color = Gray.textFaint, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
fun TipStatsCard() {
    val context = LocalContext.current
    val stats by produceState<Pair<de.cuzimlion.f1.data.TipStats, de.cuzimlion.f1.data.TipStats>?>(null) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { TipBook(context).let { it.stats(true) to it.stats(false) } }
    }
    val (b, a) = stats ?: return
    if (a.count == 0) return
    AppCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SmallCaps("Prognose-Bilanz")
            if (b.count > 0) Text("Bayern: Tendenz ${b.tendencyPct} % richtig · exakt ${b.exactPct} %  (${b.count} Spiele)", style = MaterialTheme.typography.bodySmall, color = Gray.textSoft)
            Text("Alle Spiele: Tendenz ${a.tendencyPct} % · exakt ${a.exactPct} %  (${a.count} Spiele)", style = MaterialTheme.typography.bodySmall, color = Gray.textMuted)
        }
    }
}

@Composable
private fun StatBar(st: StatLine) {
    val h = st.home.filter { it.isDigit() || it == '.' }.toFloatOrNull() ?: 0f
    val a = st.away.filter { it.isDigit() || it == '.' }.toFloatOrNull() ?: 0f
    val share = if (h + a > 0f) h / (h + a) else 0.5f
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row {
            Text(st.home, fontWeight = if (h > a) FontWeight.Bold else FontWeight.Normal, style = MaterialTheme.typography.bodySmall)
            Text(st.label, Modifier.weight(1f), textAlign = TextAlign.Center, color = Gray.textMuted, style = MaterialTheme.typography.bodySmall)
            Text(st.away, fontWeight = if (a > h) FontWeight.Bold else FontWeight.Normal, style = MaterialTheme.typography.bodySmall)
        }
        Row(Modifier.fillMaxWidth().height(5.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Box(Modifier.weight(share.coerceIn(0.02f, 0.98f)).fillMaxHeight().background(if (h >= a) BayernRed else Gray.textFaint, RoundedCornerShape(3.dp)))
            Box(Modifier.weight((1f - share).coerceIn(0.02f, 0.98f)).fillMaxHeight().background(if (a > h) Color(0xFF3D6BFF) else Gray.high, RoundedCornerShape(3.dp)))
        }
    }
}

@Composable
private fun PlayerLine(p: Player) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(p.jersey, Modifier.width(24.dp), color = Gray.textFaint, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.End)
        Text(p.name, Modifier.weight(1f).padding(start = 6.dp), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = if (p.subOut) Gray.textMuted else Gray.textSoft)
        if (p.subOut) Text("↓", color = Color(0xFFF23F43), style = MaterialTheme.typography.labelSmall)
        if (p.subIn) Text("↑", color = WinGreen, style = MaterialTheme.typography.labelSmall)
    }
}

// =====================================================================
// Kleine Bayern-Karte für die Startseite
// =====================================================================

@Composable
fun BayernHomeCard(data: FootballData, now: Long) {
    val nav = LocalNav.current
    val next = data.nextFor(now = now) ?: return
    val shape = RoundedCornerShape(20.dp)
    val live = next.isLive
    Column(
        Modifier.fillMaxWidth().glow(if (live) LiveRed else BayernRed, shape, strength = if (live) 0.6f else 0.3f)
            .background(if (live) Gray.liveBg else Gray.card, shape)
            .clickable { nav.tab = Tab.FOOTBALL; nav.footballPage = 0; nav.match = next.id }.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SmallCaps("FC Bayern", Modifier.weight(1f), color = BayernRed)
            CompBadge(next.comp)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TeamLogo(next.home, 34.dp)
            Column(Modifier.weight(1f).padding(horizontal = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (next.hasScore) {
                    Text(next.score, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold)
                    Text(if (live) "● ${next.liveLabel}" else "Endstand", color = if (live) LiveRed else Gray.textFaint, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                } else {
                    Text("${next.home.short} – ${next.away.short}", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${FbFmt.when_(next.time, now)} · in ${Fmt.countdown(next.time, now)}", color = Gray.textMuted, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                    if (predictionsOn()) {
                        val p = remember(next.id, data.fetchedAt) { Predictor.predict(next, data) }
                        val bayernPct = if (next.home.id == Espn.BAYERN) p.home else p.away
                        Text("Tipp ${p.tip} · Bayern-Sieg ${p.pct(bayernPct)} %", color = Gray.textFaint, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            TeamLogo(next.away, 34.dp)
        }
        data.rankOf()?.let { r ->
            Text("Bundesliga: Platz ${r.rank} · ${r.points} Punkte", style = MaterialTheme.typography.bodySmall, color = Gray.textFaint)
        }
    }
}

// =====================================================================
// Spielplan der ganzen Saison
// =====================================================================

@Composable
fun BayernScheduleScreen() {
    val context = LocalContext.current
    val nav = LocalNav.current
    val now = rememberNow(60_000)
    val list by produceState<List<Match>?>(null) { value = FootballStore.get(context).season() }
    var comp by rememberSaveable { mutableStateOf<String?>(null) }
    val all = list
    val shown = all.orEmpty().filter { comp == null || it.comp.name == comp }
    val months = shown.groupBy { Instant.ofEpochMilli(it.time).atZone(ZoneId.systemDefault()).let { z -> z.year * 100 + z.monthValue } }.toList()
    val firstOpen = months.indexOfFirst { (_, ms) -> ms.any { !it.isOver } }.coerceAtLeast(0)
    val state = rememberLazyListState(initialFirstVisibleItemIndex = firstOpen + 2)
    LaunchedEffect(all) { if (all != null && firstOpen > 0) state.scrollToItem(firstOpen + 2) }
    val record = all.orEmpty().mapNotNull { it.resultFor(Espn.BAYERN) }
    LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück") }
                Column {
                    Text("Spielplan FC Bayern", style = MaterialTheme.typography.headlineSmall)
                    if (record.isNotEmpty()) Text("${record.count { it == 'S' }} Siege · ${record.count { it == 'U' }} Remis · ${record.count { it == 'N' }} Niederlagen",
                        style = MaterialTheme.typography.bodySmall, color = Gray.textFaint)
                }
            }
        }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = comp == null, onClick = { comp = null }, label = { Text("Alle") })
                Comp.entries.forEach { c -> FilterChip(selected = comp == c.name, onClick = { comp = c.name }, label = { Text(c.label) }) }
            }
        }
        if (all == null) item { EmptyCard("Spielplan wird geladen …") }
        else if (shown.isEmpty()) item { EmptyCard("Keine Spiele gefunden.") }
        items(months, key = { it.first }) { (ym, ms) ->
            AppCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val name = java.time.YearMonth.of(ym / 100, ym % 100).format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.GERMAN))
                    SmallCaps(name, color = if (ms.any { it.isLive || (!it.isOver && it.time - now < 7 * 86_400_000L) }) BayernRed else Gray.textFaint)
                    ms.forEach { MatchLine(it, now, showComp = comp == null) }
                }
            }
        }
    }
}
