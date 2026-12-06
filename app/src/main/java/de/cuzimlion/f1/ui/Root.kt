package de.cuzimlion.f1.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.Text
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.animation.togetherWith
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Newspaper
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.SportsSoccer
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import de.cuzimlion.f1.data.F1Store
import de.cuzimlion.f1.live.LiveService

enum class Tab(val label: String, val icon: ImageVector) {
    HOME("Start", Icons.Filled.Home),
    CALENDAR("Kalender", Icons.Filled.CalendarMonth),
    STANDINGS("WM", Icons.Filled.EmojiEvents),
    LIVE("Live", Icons.Filled.Sensors),
    FOOTBALL("Fußball", Icons.Filled.SportsSoccer),
    NEWS("News", Icons.Filled.Newspaper),
}

/** Einfache Navigation: Reiter + darüber gelegte Seiten. */
class Nav {
    var tab by mutableStateOf(Tab.HOME)
    var race by mutableStateOf<Pair<String, Int>?>(null)
    var match by mutableStateOf<String?>(null)
    var schedule by mutableStateOf(false)
    var settings by mutableStateOf(false)
    /** Unterseite im Fußball-Reiter (0 Bayern, 1 Spiele, 2 Tabelle). */
    var footballPage by mutableStateOf(0)
    /** Wird erhöht, wenn der aktive Reiter nochmal angetippt wird – Listen springen dann nach oben. */
    var reselect by mutableStateOf(0)
    val bottomBarHeight = 96.dp

    val overlay get() = settings || match != null || race != null || schedule

    fun closeOverlays() { settings = false; match = null; race = null; schedule = false }

    fun open(t: Tab) {
        if (t == tab && !overlay) reselect++
        closeOverlays()
        tab = t
    }

    fun back(): Boolean = when {
        settings -> { settings = false; true }
        match != null -> { match = null; true }
        schedule -> { schedule = false; true }
        race != null -> { race = null; true }
        tab == Tab.FOOTBALL && footballPage != 0 -> { footballPage = 0; true }
        tab != Tab.HOME -> { tab = Tab.HOME; true }
        else -> false
    }
}

val LocalNav = staticCompositionLocalOf<Nav> { error("Nav fehlt") }

@Composable
fun F1Root(requested: MutableState<String?>) {
    val context = LocalContext.current
    val store = remember { F1Store.get(context) }
    val nav = remember { Nav() }
    val liveRunning by LiveService.running.collectAsState()

    LaunchedEffect(requested.value) {
        when (requested.value) {
            "live" -> { nav.closeOverlays(); nav.tab = Tab.LIVE }
            "home" -> { nav.closeOverlays(); nav.tab = Tab.HOME }
            "football" -> { nav.closeOverlays(); nav.tab = Tab.FOOTBALL; nav.footballPage = 0 }
            "schedule" -> { nav.closeOverlays(); nav.tab = Tab.FOOTBALL; nav.schedule = true }
            "table" -> { nav.closeOverlays(); nav.tab = Tab.FOOTBALL; nav.footballPage = 2 }
            else -> requested.value?.takeIf { it.startsWith("match:") }?.let {
                nav.closeOverlays(); nav.tab = Tab.FOOTBALL; nav.match = it.removePrefix("match:")
            }
        }
        requested.value = null
    }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.coroutineScope {
            launch { store.refreshSeason() }
            launch { de.cuzimlion.f1.data.FootballStore.get(context).refresh() }
        }
        de.cuzimlion.f1.live.Scheduler.schedule(context)
        runCatching { de.cuzimlion.f1.widget.F1Widget.updateNow(context) }
        runCatching { de.cuzimlion.f1.widget.BayernWidget.updateNow(context) }
        // Läuft gerade ein Bayern-Spiel? Dann den Live-Ticker nachholen (z. B. nach Neustart des Handys)
        if (de.cuzimlion.f1.live.MatchService.pick(context, System.currentTimeMillis()).any { !it.isOver }) de.cuzimlion.f1.live.MatchService.start(context)
    }

    val settings by store.settings.collectAsState()
    val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
    val light = when (settings.theme) { "light" -> true; "system" -> !systemDark; else -> false }
    Appearance.light = light
    LaunchedEffect(light) {
        (context as? androidx.activity.ComponentActivity)?.enableEdgeToEdge(
            statusBarStyle = if (light) androidx.activity.SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
            else androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = if (light) androidx.activity.SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
            else androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
    }
    val saveable = androidx.compose.runtime.saveable.rememberSaveableStateHolder()

    F1Theme {
        androidx.compose.runtime.CompositionLocalProvider(LocalNav provides nav) {
            BackHandler(enabled = nav.overlay || nav.tab != Tab.HOME || (nav.tab == Tab.FOOTBALL && nav.footballPage != 0)) { nav.back() }
            Box(Modifier.fillMaxSize().statusBarsPadding()) {
                val screen = when {
                    nav.settings -> "settings"
                    nav.match != null -> "match:" + nav.match
                    nav.schedule -> "schedule"
                    nav.race != null -> "race:${nav.race!!.first}:${nav.race!!.second}"
                    else -> "tab:" + nav.tab.name
                }
                androidx.compose.animation.AnimatedContent(
                    targetState = screen,
                    transitionSpec = {
                        val deeper = !targetState.startsWith("tab:") && initialState.startsWith("tab:")
                        val shallower = targetState.startsWith("tab:") && !initialState.startsWith("tab:")
                        when {
                            deeper -> (androidx.compose.animation.slideInHorizontally { it / 4 } + androidx.compose.animation.fadeIn()) togetherWith androidx.compose.animation.fadeOut()
                            shallower -> androidx.compose.animation.fadeIn() togetherWith (androidx.compose.animation.slideOutHorizontally { it / 4 } + androidx.compose.animation.fadeOut())
                            else -> androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(180)) togetherWith androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(120))
                        }
                    },
                    label = "screen",
                ) { target ->
                    when {
                        target == "settings" -> SettingsScreen()
                        target.startsWith("match:") -> MatchScreen(target.removePrefix("match:"))
                        target == "schedule" -> BayernScheduleScreen()
                        target.startsWith("race:") -> target.split(":").let { RaceScreen(it[1], it[2].toInt()) }
                        else -> saveable.SaveableStateProvider(target) {
                            when (Tab.valueOf(target.removePrefix("tab:"))) {
                                Tab.HOME -> HomeScreen()
                                Tab.CALENDAR -> CalendarScreen()
                                Tab.STANDINGS -> StandingsScreen()
                                Tab.LIVE -> LiveScreen()
                                Tab.FOOTBALL -> FootballScreen()
                                Tab.NEWS -> NewsScreen()
                            }
                        }
                    }
                }
                androidx.compose.animation.AnimatedVisibility(
                    visible = !nav.overlay,
                    modifier = Modifier.align(Alignment.BottomCenter),
                    enter = androidx.compose.animation.slideInVertically { it } + androidx.compose.animation.fadeIn(),
                    exit = androidx.compose.animation.slideOutVertically { it } + androidx.compose.animation.fadeOut(),
                ) {
                    BottomBar(nav, liveRunning)
                }
            }
        }
    }
}

@Composable
private fun BottomBar(nav: Nav, liveRunning: Boolean) {
    val fbLive by de.cuzimlion.f1.live.MatchService.running.collectAsState()
    val shape = RoundedCornerShape(28.dp)
    Row(
        Modifier
            .navigationBarsPadding()
            .padding(bottom = 12.dp)
            .shadow(16.dp, shape)
            .background(Gray.bar, shape)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Tab.entries.forEach { t ->
            val selected = nav.tab == t
            val bg by androidx.compose.animation.animateColorAsState(if (selected) Gray.barSelected else Color.Transparent, label = "tab")
            Column(
                Modifier
                    .size(54.dp, 50.dp)
                    .background(bg, RoundedCornerShape(20.dp))
                    .clickable { nav.open(t) }
                    .semantics { contentDescription = t.label },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Box {
                    Icon(t.icon, null, tint = if (selected) Gray.bar else Gray.textMuted, modifier = Modifier.size(21.dp))
                    if ((t == Tab.LIVE && liveRunning) || (t == Tab.FOOTBALL && fbLive)) {
                        Box(Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-2).dp).size(8.dp).background(LiveRed, CircleShape))
                    }
                }
                Text(t.label, fontSize = 10.sp, maxLines = 1, color = if (selected) Gray.bar else Gray.textFaint,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
            }
        }
    }
}
