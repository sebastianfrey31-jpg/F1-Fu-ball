package de.cuzimlion.f1.ui

import android.Manifest
import android.app.AlarmManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.cuzimlion.f1.data.F1Season
import de.cuzimlion.f1.data.F1Store
import de.cuzimlion.f1.data.Race
import de.cuzimlion.f1.data.RaceResults
import de.cuzimlion.f1.data.ResultRow
import de.cuzimlion.f1.data.teamArgb
import de.cuzimlion.f1.live.Channels
import de.cuzimlion.f1.live.Scheduler
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun rememberNow(stepMs: Long = 1000): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(stepMs) { while (true) { delay(stepMs); now = System.currentTimeMillis() } }
    return now
}

fun teamColor(team: String) = Color(teamArgb(team))

private val listPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 110.dp)

// =====================================================================
// Start
// =====================================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen() {
    val context = LocalContext.current
    val store = remember { F1Store.get(context) }
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val season by store.season.collectAsState()
    var refreshing by remember { mutableStateOf(false) }
    val now = rememberNow()
    val race = season.nextRace(now)
    val running = season.runningSession(now)
    val fb = rememberFootball()
    val fbLive = fb.liveFor() != null
    // Ohne Kalender: alle 20 Sekunden still neu versuchen
    LaunchedEffect(season.races.isEmpty()) {
        while (store.season.value.races.isEmpty()) { kotlinx.coroutines.delay(20_000); store.refreshSeason(force = true) }
    }

    PullToRefreshBox(isRefreshing = refreshing, onRefresh = {
        refreshing = true
        scope.launch {
            val r = store.refreshSeason(force = true)
            de.cuzimlion.f1.data.FootballStore.get(context).refresh(force = true)
            refreshing = false
            if (r.isFailure) toast(context, "Keine Verbindung")
        }
    }) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                ScreenHeader(
                    "F1 & Fußball",
                    subtitle = if (season.races.isEmpty()) "Lädt …"
                    else "F1-Saison ${season.season} · FC Bayern",
                    trailing = { IconButton(onClick = { nav.settings = true }) { Icon(Icons.Filled.Settings, "Einstellungen", tint = Gray.textMuted) } },
                )
            }
            if (season.races.isEmpty()) {
                item {
                    val err by store.seasonError.collectAsState()
                    AppCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(if (err == null) "F1-Kalender wird geladen …" else "F1-Daten konnten nicht geladen werden", fontWeight = FontWeight.Bold)
                            Text(err?.let { "$it – die App versucht es automatisch weiter." } ?: "Einen Moment …", color = Gray.textMuted, style = MaterialTheme.typography.bodySmall)
                            if (err != null) OutlinedButton(onClick = { scope.launch { store.refreshSeason(force = true) } }) { Text("Jetzt erneut versuchen") }
                        }
                    }
                }
            }
            if (season.seasonOver(now) && season.drivers.isNotEmpty()) item { SeasonOverCard(season) }
            if (running != null) {
                item {
                    val live by de.cuzimlion.f1.data.LiveHub.view.collectAsState()
                    val done = live?.isFinished == true && live?.drivers?.isNotEmpty() == true
                    val shape = RoundedCornerShape(20.dp)
                    Row(
                        Modifier.fillMaxWidth().glow(LiveRed, shape, strength = 0.6f).background(Gray.liveBg, shape)
                            .clickable { nav.tab = Tab.LIVE }.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (done) Text("🏁") else Box(Modifier.size(10.dp).background(LiveRed, CircleShape))
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(if (done) live!!.statusLabel else "Jetzt: ${running.second.name}", style = MaterialTheme.typography.titleMedium)
                            Text(if (done) "${running.first.name} · Sieger: ${live!!.drivers.first().name}" else running.first.name,
                                style = MaterialTheme.typography.bodySmall, color = Gray.textMuted)
                        }
                        Text(if (done) "Ergebnis ›" else "Live ›", color = LiveRed, fontWeight = FontWeight.Bold)
                    }
                }
            }
            if (fbLive) item { BayernHomeCard(fb, now) }
            if (race != null) item { NextRaceCard(race, now) }
            if (!fbLive && fb.nextFor(now = now) != null) item { BayernHomeCard(fb, now) }
            if (season.lastResults.isNotEmpty() && season.lastRace != null) {
                item { PodiumCard(season) }
            }
            if (season.drivers.isNotEmpty()) {
                item {
                    AppCard(Modifier.fillMaxWidth(), onClick = { nav.tab = Tab.STANDINGS }) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                SmallCaps("Fahrer-WM", Modifier.weight(1f))
                                Text("Alle ›", color = F1Red, style = MaterialTheme.typography.labelLarge)
                            }
                            val leader = season.drivers.first().points.toDoubleOrNull() ?: 0.0
                            season.drivers.take(5).forEach { d ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("${d.position}", color = Gray.textFaint, fontWeight = FontWeight.Bold, modifier = Modifier.width(24.dp))
                                    TeamBar(teamColor(d.teamId), 20.dp)
                                    Text(d.name, modifier = Modifier.weight(1f).padding(start = 10.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    val behind = leader - (d.points.toDoubleOrNull() ?: 0.0)
                                    if (d.position > 1 && behind > 0) Text("-${fmtPts(behind)}  ", color = Gray.textFaint, style = MaterialTheme.typography.bodySmall)
                                    Text("${d.points} P", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

fun fmtPts(p: Double) = if (p % 1.0 == 0.0) p.toInt().toString() else p.toString()

@Composable
private fun SeasonOverCard(season: de.cuzimlion.f1.data.F1Season) {
    val nav = LocalNav.current
    val champ = season.drivers.first()
    val team = season.teams.firstOrNull()
    val shape = RoundedCornerShape(24.dp)
    Column(
        Modifier.fillMaxWidth().glow(Gray.gold, shape, strength = 0.35f).background(Gray.card, shape)
            .clickable { nav.tab = Tab.STANDINGS }.padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SmallCaps("Saison ${season.season} beendet", color = Gray.gold)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("🏆", fontSize = 30.sp)
            Column(Modifier.padding(start = 12.dp)) {
                Text(champ.name, style = MaterialTheme.typography.headlineSmall)
                Text("Weltmeister · ${champ.team} · ${champ.points} Punkte · ${champ.wins} Siege", style = MaterialTheme.typography.bodySmall, color = Gray.textMuted)
            }
        }
        if (team != null) Text("Konstrukteurs-Weltmeister: ${team.name} (${team.points} P)", style = MaterialTheme.typography.bodySmall, color = Gray.textSoft)
        Text(
            season.nextSeason.firstOrNull()?.let { "Saison ${it.season} startet am ${Fmt.date(it.start)} – ${it.name}" }
                ?: "Der Kalender der nächsten Saison ist noch nicht veröffentlicht.",
            style = MaterialTheme.typography.bodySmall, color = Gray.textFaint,
        )
    }
}

/** Grobe Siegchancen fürs nächste Rennen aus Punkten pro Rennen, Siegen und dem letzten Ergebnis. */
fun f1Favorites(season: de.cuzimlion.f1.data.F1Season, race: Race): List<Pair<de.cuzimlion.f1.data.DriverStanding, Double>> {
    if (season.drivers.isEmpty() || race.season != season.season) return emptyList()
    val done = season.races.count { it.raceTime + 3 * 3_600_000L < System.currentTimeMillis() }.coerceAtLeast(1)
    val lastPos = season.lastResults.associate { it.code to (it.position.toIntOrNull() ?: 20) }
    val w = season.drivers.take(12).map { d ->
        val ppr = (d.points.toDoubleOrNull() ?: 0.0) / done
        val form = lastPos[d.code]?.let { 1.0 + (10 - it.coerceAtMost(10)) * 0.04 } ?: 1.0
        d to Math.pow(ppr.coerceAtLeast(0.1), 2.6) * (1 + 0.12 * d.wins) * form
    }
    val sum = w.sumOf { it.second }.takeIf { it > 0 } ?: return emptyList()
    return w.map { it.first to it.second / sum }.sortedByDescending { it.second }.take(3)
}

@Composable
private fun NextRaceCard(race: Race, now: Long) {
    val nav = LocalNav.current
    val next = race.sessions.firstOrNull { it.end > now }
    val shape = RoundedCornerShape(24.dp)
    Column(
        Modifier.fillMaxWidth().glow(F1Red, shape, strength = 0.35f).background(Gray.card, shape)
            .clickable { nav.race = race.season to race.round }.padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SmallCaps("Runde ${race.round}" + if (race.isSprintWeekend) " · Sprint-Wochenende" else "", Modifier.weight(1f), color = F1Red)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(Fmt.flag(race.country), fontSize = 28.sp)
            Column(Modifier.padding(start = 12.dp)) {
                Text(race.name, style = MaterialTheme.typography.headlineSmall)
                Text(listOf(race.circuit, race.locality).filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = Gray.textMuted)
            }
        }
        if (de.cuzimlion.f1.ui.predictionsOn()) {
            val season by F1Store.get(LocalContext.current).season.collectAsState()
            val fav = remember(season.fetchedAt, race.round) { f1Favorites(season, race) }
            if (fav.isNotEmpty()) Text(
                "Favoriten: " + fav.joinToString(" · ") { (d, p) -> "${d.code.ifBlank { d.name.substringAfterLast(' ') }} ${(p * 100).toInt()} %" },
                style = MaterialTheme.typography.labelMedium, color = Gray.textFaint,
            )
        }
        if (next != null) {
            val live = now >= next.time
            Text(if (live) "${next.name} läuft" else "bis ${next.name}", style = MaterialTheme.typography.labelLarge, color = Gray.textMuted)
            if (!live) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Fmt.countdownParts(next.time, now).forEach { (v, l) ->
                        Column(
                            Modifier.weight(1f).background(Gray.raised, RoundedCornerShape(14.dp)).padding(vertical = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(v, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
                            Text(l, style = MaterialTheme.typography.labelSmall, color = Gray.textFaint)
                        }
                    }
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            race.sessions.forEach { s ->
                val done = s.end < now
                val isNext = s == next
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
                        when {
                            done -> Icon(Icons.Filled.Check, null, tint = Gray.textFaint, modifier = Modifier.size(14.dp))
                            isNext -> Box(Modifier.size(8.dp).background(F1Red, CircleShape))
                            else -> Box(Modifier.size(6.dp).background(Gray.high, CircleShape))
                        }
                    }
                    Text(
                        s.name, modifier = Modifier.weight(1f).padding(start = 8.dp),
                        color = if (done) Gray.textFaint else Gray.text,
                        fontWeight = if (s.key == "Race" || isNext) FontWeight.Bold else FontWeight.Normal,
                    )
                    Text(Fmt.dayTime(s.time), color = if (done) Gray.textFaint else Gray.textMuted, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun PodiumCard(season: F1Season) {
    val nav = LocalNav.current
    val race = season.lastRace ?: return
    AppCard(Modifier.fillMaxWidth(), onClick = { nav.race = race.season to race.round }) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SmallCaps("Letztes Rennen · ${race.name}", Modifier.weight(1f))
                Text("Alle ›", color = F1Red, style = MaterialTheme.typography.labelLarge)
            }
            val medals = listOf(Color(0xFFF0B232), Color(0xFFC0C4CC), Color(0xFFCD7F32))
            season.lastResults.take(3).forEachIndexed { i, r ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(26.dp).background(medals[i].copy(alpha = 0.2f), CircleShape), contentAlignment = Alignment.Center) {
                        Text("${i + 1}", color = medals[i], fontWeight = FontWeight.ExtraBold)
                    }
                    Column(Modifier.weight(1f).padding(start = 10.dp)) {
                        Text(r.driver, fontWeight = FontWeight.SemiBold)
                        Text(r.team, style = MaterialTheme.typography.bodySmall, color = Gray.textFaint)
                    }
                    Text(r.time, style = MaterialTheme.typography.bodySmall, color = Gray.textMuted)
                }
            }
        }
    }
}

@Composable
fun EmptyCard(text: String) {
    AppCard(Modifier.fillMaxWidth()) {
        Text(text, color = Gray.textMuted, modifier = Modifier.padding(20.dp), textAlign = TextAlign.Center)
    }
}

// =====================================================================
// Kalender
// =====================================================================

@Composable
fun CalendarScreen() {
    val context = LocalContext.current
    val store = remember { F1Store.get(context) }
    val nav = LocalNav.current
    val season by store.season.collectAsState()
    val now = rememberNow(30_000)
    val next = season.nextRace(now)
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(season.races.size, season.nextSeason.size) {
        val n = season.nextRace()
        val i = season.races.indexOf(n).let { if (it >= 0) it else season.nextSeason.indexOf(n).let { j -> if (j >= 0) season.races.size + 1 + j else -1 } }
        if (i > 1) listState.scrollToItem(i) // etwas Luft über dem nächsten Rennen (Index + Kopfzeile − 1)
    }
    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = listPadding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { ScreenHeader("Kalender", subtitle = "Saison ${season.season} · Zeiten in deiner Zeitzone") }
        if (season.races.isEmpty()) item { EmptyCard("Noch kein Kalender geladen.") }
        val list: List<Any> = season.races + (if (season.nextSeason.isNotEmpty()) listOf("Saison ${season.nextSeason.first().season}") + season.nextSeason else emptyList())
        items(list, key = { if (it is Race) "${it.season}-${it.round}" else it.toString() }) { item ->
            if (item is String) { SmallCaps(item, Modifier.padding(start = 8.dp, top = 12.dp), color = F1Red); return@items }
            val r = item as Race
            val done = r.raceTime + 3 * 3_600_000L < now
            val isNext = r == next
            val shape = RoundedCornerShape(18.dp)
            Row(
                Modifier.fillMaxWidth()
                    .then(if (isNext) Modifier.glow(F1Red, shape, radius = 12.dp, strength = 0.35f) else Modifier)
                    .background(if (done) Gray.card.copy(alpha = 0.6f) else Gray.card, shape)
                    .clickable { nav.race = r.season to r.round }
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("${r.round}", color = if (isNext) F1Red else Gray.textFaint, fontWeight = FontWeight.ExtraBold, modifier = Modifier.width(28.dp))
                Text(Fmt.flag(r.country), fontSize = 22.sp)
                Column(Modifier.weight(1f).padding(start = 10.dp)) {
                    Text(r.name, fontWeight = FontWeight.Bold, color = if (done) Gray.textMuted else Gray.text)
                    Text(
                        "${Fmt.date(r.start)} – ${Fmt.date(r.raceTime)}" + if (r.isSprintWeekend) " · Sprint" else "",
                        style = MaterialTheme.typography.bodySmall, color = Gray.textFaint,
                    )
                }
                when {
                    isNext -> Text(Fmt.countdown(r.raceTime, now), color = F1Red, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
                    done -> Text("vorbei", color = Gray.textFaint, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

// =====================================================================
// Ein Rennen: Sessions + Ergebnisse
// =====================================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RaceScreen(seasonYear: String, round: Int) {
    val context = LocalContext.current
    val store = remember { F1Store.get(context) }
    val nav = LocalNav.current
    val season by store.season.collectAsState()
    val race = season.allRaces.firstOrNull { it.season == seasonYear && it.round == round }
        ?: season.lastRace?.takeIf { it.round == round }
    var results by remember { mutableStateOf<RaceResults?>(null) }
    var loading by remember { mutableStateOf(true) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val now = rememberNow(30_000)

    LaunchedEffect(seasonYear, round) {
        loading = true
        results = runCatching { store.results(seasonYear, round) }.getOrNull()
        loading = false
        val r = results
        if (r != null && r.race.isEmpty() && r.qualifying.isNotEmpty()) tab = 1
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück") }
                Column(Modifier.weight(1f)) {
                    Text(race?.name ?: "Runde $round", style = MaterialTheme.typography.headlineSmall)
                    if (race != null) Text("Runde $round · ${race.circuit}", style = MaterialTheme.typography.bodySmall, color = Gray.textFaint)
                }
                if (race != null) Text(Fmt.flag(race.country), fontSize = 28.sp, modifier = Modifier.padding(end = 8.dp))
            }
        }
        if (race != null) {
            item {
                AppCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SmallCaps("Zeitplan")
                        race.sessions.forEach { s ->
                            Row {
                                Text(s.name, modifier = Modifier.weight(1f), color = if (s.end < now) Gray.textFaint else Gray.text,
                                    fontWeight = if (s.key == "Race") FontWeight.Bold else FontWeight.Normal)
                                Text(Fmt.full(s.time), color = Gray.textMuted, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
        val r = results
        val tabs = buildList {
            add("Rennen" to (r?.race.orEmpty()))
            add("Qualifying" to (r?.qualifying.orEmpty()))
            if (race?.isSprintWeekend == true || r?.sprint?.isNotEmpty() == true) add("Sprint" to (r?.sprint.orEmpty()))
        }
        item {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                tabs.forEachIndexed { i, (label, _) ->
                    SegmentedButton(selected = tab == i, onClick = { tab = i }, shape = SegmentedButtonDefaults.itemShape(i, tabs.size)) { Text(label) }
                }
            }
        }
        val rows = tabs.getOrNull(tab)?.second.orEmpty()
        when {
            loading -> item { EmptyCard("Lädt Ergebnisse …") }
            rows.isEmpty() -> item {
                EmptyCard(if (race != null && race.raceTime > now) "Noch keine Ergebnisse – das Wochenende kommt erst." else "Keine Ergebnisse gefunden.")
            }
            else -> items(rows, key = { "${tab}_${it.position}_${it.code}" }) { row -> ResultLine(row, quali = tabs[tab].first == "Qualifying") }
        }
    }
}

@Composable
private fun ResultLine(r: ResultRow, quali: Boolean) {
    Row(
        Modifier.fillMaxWidth().background(Gray.card, RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(r.position, fontWeight = FontWeight.ExtraBold, color = Gray.textMuted, modifier = Modifier.width(28.dp))
        TeamBar(teamColor(r.teamId))
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(r.driver, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (r.fastest) Text("  ⏱", color = Color(0xFFA855F7))
            }
            Text(
                r.team + if (!quali && r.grid > 0) " · Start ${r.grid}" else "",
                style = MaterialTheme.typography.bodySmall, color = Gray.textFaint, maxLines = 1,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(r.time, style = MaterialTheme.typography.bodySmall, color = Gray.textSoft)
            if (!quali && (r.points.toDoubleOrNull() ?: 0.0) > 0) Text("+${r.points} P", style = MaterialTheme.typography.labelSmall, color = Gray.gold)
        }
    }
}

// =====================================================================
// WM-Stand
// =====================================================================

@Composable
fun StandingsScreen() {
    val context = LocalContext.current
    val store = remember { F1Store.get(context) }
    val season by store.season.collectAsState()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            ScreenHeader("WM-Stand", subtitle = season.lastRace?.let { "nach ${it.name}" } ?: "Saison ${season.season}")
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp)) {
                listOf("Fahrer", "Teams").forEachIndexed { i, l ->
                    SegmentedButton(selected = tab == i, onClick = { tab = i }, shape = SegmentedButtonDefaults.itemShape(i, 2)) { Text(l) }
                }
            }
        }
        if (tab == 0) {
            if (season.drivers.isEmpty()) item { EmptyCard("Noch kein WM-Stand geladen.") }
            val max = season.drivers.firstOrNull()?.points?.toDoubleOrNull()?.takeIf { it > 0 } ?: 1.0
            items(season.drivers, key = { "d${it.code}${it.position}" }) { d ->
                StandingLine(d.position, d.name, d.team, d.points, d.wins, teamColor(d.teamId), ((d.points.toDoubleOrNull() ?: 0.0) / max).toFloat(), d.number)
            }
        } else {
            if (season.teams.isEmpty()) item { EmptyCard("Noch kein WM-Stand geladen.") }
            val max = season.teams.firstOrNull()?.points?.toDoubleOrNull()?.takeIf { it > 0 } ?: 1.0
            items(season.teams, key = { "t${it.teamId}" }) { t ->
                StandingLine(t.position, t.name, "", t.points, t.wins, teamColor(t.teamId), ((t.points.toDoubleOrNull() ?: 0.0) / max).toFloat(), "")
            }
        }
    }
}

@Composable
private fun StandingLine(pos: Int, name: String, sub: String, points: String, wins: Int, color: Color, frac: Float, number: String) {
    Column(Modifier.fillMaxWidth().background(Gray.card, RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("$pos", fontWeight = FontWeight.ExtraBold, color = if (pos == 1) Gray.gold else Gray.textMuted, modifier = Modifier.width(28.dp))
            TeamBar(color)
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text(name + if (number.isNotBlank()) "  #$number" else "", fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(sub.ifBlank { null }, if (wins > 0) "$wins ${if (wins == 1) "Sieg" else "Siege"}" else null).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = Gray.textFaint)
            }
            Text("$points P", fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth().height(4.dp).background(Gray.high, RoundedCornerShape(2.dp))) {
            Box(Modifier.fillMaxWidth(frac.coerceIn(0.01f, 1f)).height(4.dp).background(color, RoundedCornerShape(2.dp)))
        }
    }
}

// =====================================================================
// News
// =====================================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewsScreen() {
    val context = LocalContext.current
    val store = remember { F1Store.get(context) }
    val scope = rememberCoroutineScope()
    val news by store.news.collectAsState()
    var refreshing by remember { mutableStateOf(false) }
    var source by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { store.refreshNews() }
    val now = rememberNow(60_000)
    val shown = news.filter { n ->
        when (source) {
            null -> true
            "f1" -> !de.cuzimlion.f1.data.News.isFootball(n.source)
            "fb" -> de.cuzimlion.f1.data.News.isFootball(n.source)
            "fcb" -> n.source == "kicker · FC Bayern"
            else -> n.source == source
        }
    }

    PullToRefreshBox(isRefreshing = refreshing, onRefresh = {
        refreshing = true
        scope.launch { val r = store.refreshNews(force = true); refreshing = false; if (r.isFailure) toast(context, "Keine Verbindung") }
    }) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                ScreenHeader("News", subtitle = "formel1.de, Formula1.com und kicker")
                Row(Modifier.padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(null to "Alle", "f1" to "F1", "fb" to "Fußball", "fcb" to "FC Bayern").forEach { (k, l) ->
                        FilterChip(selected = source == k, onClick = { source = k }, label = { Text(l) })
                    }
                }
            }
            if (shown.isEmpty()) item { EmptyCard("News werden geladen … Zieh nach unten zum Aktualisieren.") }
            items(shown, key = { it.link }) { n ->
                AppCard(Modifier.fillMaxWidth(), onClick = {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(n.link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(if (n.dated) "${n.source} · ${Fmt.ago(n.publishedAt, now)}" else n.source, style = MaterialTheme.typography.labelSmall,
                            color = if (de.cuzimlion.f1.data.News.isFootball(n.source)) Color(0xFFFF6B78) else F1Red)
                        Text(n.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        if (n.summary.isNotBlank()) Text(n.summary, style = MaterialTheme.typography.bodySmall, color = Gray.textMuted, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

// =====================================================================
// Einstellungen
// =====================================================================

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen() {
    val context = LocalContext.current
    val store = remember { F1Store.get(context) }
    val nav = LocalNav.current
    val s by store.settings.collectAsState()
    var notifyOk by remember { mutableStateOf(Channels.canNotify(context)) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { notifyOk = it }
    val am = context.getSystemService(AlarmManager::class.java)
    val exactOk = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()

    fun update(change: (de.cuzimlion.f1.data.F1Settings) -> de.cuzimlion.f1.data.F1Settings) {
        store.updateSettings(change)
        Scheduler.schedule(context)
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                IconButton(onClick = { nav.settings = false }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück") }
                Text("Einstellungen", style = MaterialTheme.typography.headlineSmall)
            }
        }
        if (!notifyOk) {
            item {
                AppCard(Modifier.fillMaxWidth(), color = Gray.liveBg) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Benachrichtigungen sind aus", fontWeight = FontWeight.Bold)
                        Text("Ohne sie gibt es keine Erinnerungen und keinen Live-Ticker in der Leiste.", style = MaterialTheme.typography.bodySmall, color = Gray.textMuted)
                        OutlinedButton(onClick = {
                            if (Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }) { Text("Einschalten") }
                    }
                }
            }
        }
        item {
            AppCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Erinnerung vor der Session", fontWeight = FontWeight.Bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(0 to "Aus", 5 to "5 Min", 15 to "15 Min", 30 to "30 Min", 60 to "1 Std").forEach { (m, l) ->
                            FilterChip(selected = s.remindMinutes == m, onClick = { update { it.copy(remindMinutes = m) } }, label = { Text(l) })
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Auch bei Trainings")
                            Text("Sonst nur Quali, Sprint und Rennen", style = MaterialTheme.typography.bodySmall, color = Gray.textFaint)
                        }
                        Switch(checked = s.remindPractice, onCheckedChange = { v -> update { it.copy(remindPractice = v) } })
                    }
                }
            }
        }
        item {
            AppCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Live-Ticker automatisch", fontWeight = FontWeight.Bold)
                            Text("Startet kurz vor jeder Session: Positionen im Widget und in der Benachrichtigung. Endet von selbst.",
                                style = MaterialTheme.typography.bodySmall, color = Gray.textFaint)
                        }
                        Switch(checked = s.autoLive, onCheckedChange = { v -> update { it.copy(autoLive = v) } })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("F1-Live oben in der Leiste")
                            Text(if (s.f1LiveBar) "Positionen bleiben in der Benachrichtigung sichtbar" else "Aus: keine Live-Benachrichtigung, Widget und App bleiben trotzdem live",
                                style = MaterialTheme.typography.bodySmall, color = Gray.textFaint)
                        }
                        Switch(checked = s.f1LiveBar, onCheckedChange = { v -> update { it.copy(f1LiveBar = v) } })
                    }
                    if (!exactOk) {
                        Text("Für pünktliche Erinnerungen braucht die App „Wecker & Erinnerungen“.", style = MaterialTheme.typography.bodySmall, color = Gray.gold)
                        OutlinedButton(onClick = {
                            runCatching {
                                context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}"))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }
                        }) { Text("Erlauben") }
                    }
                }
            }
        }
        item {
            AppCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("FC Bayern", fontWeight = FontWeight.Bold, color = BayernRed)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Erinnerung vor Anpfiff")
                            Text("Gleiche Vorlaufzeit wie bei der F1 (oben)", style = MaterialTheme.typography.bodySmall, color = Gray.textFaint)
                        }
                        Switch(checked = s.bayernRemind, onCheckedChange = { v -> update { it.copy(bayernRemind = v) } })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Live-Ergebnis & Tor-Meldungen")
                            Text("Während Bayern spielt: Spielstand in der Leiste und im Widget, Meldung bei jedem Tor",
                                style = MaterialTheme.typography.bodySmall, color = Gray.textFaint)
                        }
                        Switch(checked = s.bayernLive, onCheckedChange = { v -> update { it.copy(bayernLive = v) } })
                    }
                    if (s.bayernLive || s.rivalGoals) Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Spielstand oben in der Leiste")
                            Text(if (s.liveBar) "Spielstand bleibt während des Spiels sichtbar" else "Aus: Ticker läuft unauffällig im Hintergrund, Tore kommen trotzdem als Meldung",
                                style = MaterialTheme.typography.bodySmall, color = Gray.textFaint)
                        }
                        Switch(checked = s.liveBar, onCheckedChange = { v -> update { it.copy(liveBar = v) } })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Aufstellung melden")
                            Text("Sobald die Bayern-Aufstellung feststeht (ca. 1 Std. vor Anpfiff)", style = MaterialTheme.typography.bodySmall, color = Gray.textFaint)
                        }
                        Switch(checked = s.bayernLineup, onCheckedChange = { v -> update { it.copy(bayernLineup = v) } })
                    }
                }
            }
        }
        item { RivalSettings(s) { change -> update(change) } }
        item {
            AppCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Prognosen", fontWeight = FontWeight.Bold)
                            Text("Chancen und Tipp für kommende Spiele (aus Toren, Form, Heimvorteil und Quoten)", style = MaterialTheme.typography.bodySmall, color = Gray.textFaint)
                        }
                        Switch(checked = s.predictions, onCheckedChange = { v -> update { it.copy(predictions = v) } })
                    }
                }
            }
        }
        if (s.predictions) item { TipStatsCard() }
        item {
            AppCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Design", fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("dark" to "Dunkel", "light" to "Hell", "system" to "Wie Handy").forEach { (k, l) ->
                            FilterChip(selected = s.theme == k, onClick = { update { it.copy(theme = k) } }, label = { Text(l) })
                        }
                    }
                }
            }
        }
        item {
            AppCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Datenquellen", fontWeight = FontWeight.Bold)
                    Text(
                        "Kalender, Ergebnisse, WM: Jolpica-F1 (frei)\nLive: offizielles F1 Live Timing (öffentliche Daten)\nFußball: ESPN (Spiele, Tabellen, Live)\nNews: formel1.de, Formula1.com, kicker\n\nInoffizielle App, nicht mit der Formel 1, der DFL, der UEFA oder dem FC Bayern verbunden.",
                        style = MaterialTheme.typography.bodySmall, color = Gray.textMuted,
                    )
                }
            }
        }
    }
}

fun toast(context: android.content.Context, text: String) {
    android.os.Handler(android.os.Looper.getMainLooper()).post {
        android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_SHORT).show()
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun RivalSettings(s: de.cuzimlion.f1.data.F1Settings, update: ((de.cuzimlion.f1.data.F1Settings) -> de.cuzimlion.f1.data.F1Settings) -> Unit) {
    val data = rememberFootball()
    val chosen = s.rivalIds.split(",").filter { it.isNotBlank() }.toSet()
    val auto = de.cuzimlion.f1.live.Rivals.ids(s.copy(rivalIds = ""), data)
    AppCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Tore der Konkurrenz", fontWeight = FontWeight.Bold)
                    Text(if (chosen.isEmpty()) "Automatisch: die besten 3 der Tabelle (ohne Bayern)" else "${chosen.size} Verein(e) gewählt",
                        style = MaterialTheme.typography.bodySmall, color = Gray.textFaint)
                }
                Switch(checked = s.rivalGoals, onCheckedChange = { v -> update { it.copy(rivalGoals = v) } })
            }
            if (s.rivalGoals) {
                val teams = data.tables[de.cuzimlion.f1.data.Comp.BL].orEmpty().map { it.team }.filter { it.id != de.cuzimlion.f1.data.Espn.BAYERN }
                if (teams.isEmpty()) Text("Tabelle wird geladen …", color = Gray.textFaint)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    teams.forEach { t ->
                        val on = if (chosen.isEmpty()) t.id in auto else t.id in chosen
                        FilterChip(selected = on, onClick = {
                            val base = if (chosen.isEmpty()) auto.toSet() else chosen
                            val next = if (t.id in base) base - t.id else base + t.id
                            update { it.copy(rivalIds = next.joinToString(",").ifBlank { "none" }) }
                        }, label = { Text(t.short) }, leadingIcon = { TeamLogo(t, 18.dp) })
                    }
                }
                if (chosen.isNotEmpty()) TextButton(onClick = { update { it.copy(rivalIds = "") } }) { Text("Zurück auf automatisch") }
            }
        }
    }
}
