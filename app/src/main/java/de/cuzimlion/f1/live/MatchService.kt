package de.cuzimlion.f1.live

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import de.cuzimlion.f1.MainActivity
import de.cuzimlion.f1.R
import de.cuzimlion.f1.data.Espn
import de.cuzimlion.f1.data.FootballStore
import de.cuzimlion.f1.data.Match
import de.cuzimlion.f1.data.Lineup
import de.cuzimlion.f1.data.F1Store
import de.cuzimlion.f1.data.FootballData
import de.cuzimlion.f1.widget.BayernWidget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Verfolgt ein Bayern-Spiel: Spielstand in der Leiste und im Widget, Meldung bei Toren und zum Abpfiff. */
class MatchService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    /** Leiste unauffällig (keine Spielstand-Anzeige) – Ticker und Tor-Meldungen laufen trotzdem. */
    private var quiet = true
    /** Vom Nutzer weggewischt: bis zum Ende nicht wieder anzeigen. */
    private var dismissed = false
    private var lastShown: Match? = null
    private var lastAll: List<Match> = emptyList()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { finish(); return START_NOT_STICKY }
            ACTION_HIDE, ACTION_SHOW, ACTION_DISMISSED -> {
                if (job == null) { stopSelf(); return START_NOT_STICKY }
                when (intent.action) {
                    ACTION_HIDE -> { quiet = true; dismissed = false; repost() }
                    ACTION_SHOW -> { quiet = false; dismissed = false; repost() }
                    else -> dismissed = true
                }
                return START_STICKY
            }
        }
        Channels.create(this)
        if (job == null) quiet = !F1Store.get(this).settings.value.liveBar
        val data = FootballStore.get(this).data.value
        val ok = runCatching {
            ServiceCompat.startForeground(
                this, NOTIF_ID, ongoing(pick(this, System.currentTimeMillis()).firstOrNull() ?: data.nextFor()),
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
            )
        }.isSuccess
        if (!ok) { stopSelf(); return START_NOT_STICKY }
        if (job == null) {
            _running.value = true
            job = scope.launch { follow() }
        }
        return START_STICKY
    }

    private suspend fun follow() {
        val store = FootballStore.get(this)
        val prefs = getSharedPreferences("match_service", MODE_PRIVATE)
        val started = System.currentTimeMillis()
        val goals = HashMap<String, Int>()
        val followed = HashSet<String>()
        val finished = HashSet<String>()
        while (true) {
            store.refresh(force = true, quick = true)
            val now = System.currentTimeMillis()
            val st = F1Store.get(this).settings.value
            val active = pick(this, now).filter { it.id !in finished }
            if (active.isEmpty()) break
            val bayern = active.firstOrNull { it.involves(Espn.BAYERN) }

            // Aufstellung
            if (bayern != null && bayern.state == "pre" && st.bayernLineup && prefs.getString("lineup", "") != bayern.id &&
                bayern.time - now < 75 * 60_000L) {
                val lu = store.details(bayern, force = true)?.lineups?.firstOrNull { it.teamId == Espn.BAYERN }
                if (lu != null && lu.starters.size >= 11) {
                    lineupAlert(bayern, lu)
                    prefs.edit().putString("lineup", bayern.id).apply()
                }
            }

            // Tore
            for (m in active) {
                val total = (m.homeScore ?: 0) + (m.awayScore ?: 0)
                val prev = goals[m.id]
                val isBayern = m.involves(Espn.BAYERN)
                if (m.hasScore && prev != null && total > prev) {
                    if (isBayern && st.bayernLive) goalAlert(m) else if (!isBayern && st.rivalGoals) rivalGoalAlert(m)
                }
                if (m.hasScore) goals[m.id] = total else if (m.state == "pre") goals[m.id] = 0
                if (!m.isOver) followed += m.id
                if (m.isOver) {
                    if (isBayern && st.bayernLive && m.id in followed) finalAlert(m)
                    finished += m.id
                }
            }
            lastShown = bayern ?: active.first(); lastAll = active
            // Unauffälliger Modus: Leiste nur einmal setzen, nicht bei jedem Abruf neu
            if (!quiet && !dismissed) repost()
            runCatching { BayernWidget.updateNow(this) }
            if (active.all { it.isOver }) break
            if (now - started > 5 * 3_600_000L) break
            delay(if (active.any { it.isLive }) 40_000L else 60_000L)
        }
        finish()
    }

    private fun lineupAlert(m: Match, lu: Lineup) {
        if (!Channels.canNotify(this)) return
        val text = lu.starters.joinToString(", ") { it.name }
        val n = NotificationCompat.Builder(this, Channels.GOALS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Aufstellung: ${m.home.short} – ${m.away.short}" + if (lu.formation.isNotBlank()) " (${lu.formation})" else "")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open(m, 14))
            .setAutoCancel(true)
            .setColor(0xFFDC052D.toInt())
            .build()
        runCatching { NotificationManagerCompat.from(this).notify(LINEUP_ID, n) }
    }

    private fun rivalGoalAlert(m: Match) {
        if (!Channels.canNotify(this)) return
        val last = m.events.lastOrNull { it.kind != "red" }
        val n = NotificationCompat.Builder(this, Channels.GOALS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Tor: ${m.home.short} ${m.score} ${m.away.short}")
            .setContentText(listOfNotNull(last?.minute, last?.player?.takeIf { it.isNotBlank() }, m.comp.label).joinToString(" · "))
            .setContentIntent(open(m, 15))
            .setAutoCancel(true)
            .setGroup("rivals")
            .build()
        runCatching { NotificationManagerCompat.from(this).notify(m.id.hashCode(), n) }
    }

    private fun open(m: Match?, req: Int) = PendingIntent.getActivity(
        this, req,
        Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, m?.let { "match:${it.id}" } ?: "football")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun repost() {
        if (Channels.canNotify(this)) runCatching { NotificationManagerCompat.from(this).notify(NOTIF_ID, ongoing(lastShown, lastAll)) }
    }

    private fun action(a: String, req: Int) = PendingIntent.getService(
        this, req, Intent(this, MatchService::class.java).setAction(a),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun ongoing(m: Match?, all: List<Match> = listOfNotNull(m)): Notification {
        val stop = action(ACTION_STOP, 12)
        if (quiet) {
            val names = all.joinToString(", ") { "${it.home.abbr}–${it.away.abbr}" }.ifBlank { "FC Bayern" }
            return NotificationCompat.Builder(this, Channels.MATCH_QUIET)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("Live-Ticker läuft im Hintergrund")
                .setContentText("$names · Tore kommen als Meldung")
                .setOngoing(false)
                .setSilent(true)
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setContentIntent(open(m, 10))
                .setDeleteIntent(action(ACTION_DISMISSED, 18))
                .addAction(0, "Spielstand zeigen", action(ACTION_SHOW, 16))
                .addAction(0, "Ticker beenden", stop)
                .setColor(0xFFDC052D.toInt())
                .build()
        }
        val title = m?.let { "${it.home.short} ${it.score} ${it.away.short}" } ?: "Fußball live"
        val text = when {
            m == null -> "Verbinde …"
            m.isLive -> "${m.liveLabel} · ${m.comp.label}"
            m.isOver -> "Abpfiff · ${m.comp.label}"
            else -> "Anpfiff ${de.cuzimlion.f1.ui.Fmt.time(m.time)} · ${m.comp.label}"
        }
        val goals = m?.events?.joinToString("\n") { e ->
            val team = if (e.teamId == m.home.id) m.home.abbr else m.away.abbr
            "${e.minute}  $team  ${e.player}${if (e.kind == "red") " (Rot)" else if (e.kind == "own") " (ET)" else ""}"
        }.orEmpty()
        val others = all.filter { it.id != m?.id && !it.isOver }.joinToString("\n") {
            "${it.home.abbr} ${it.score} ${it.away.abbr}  " + if (it.isLive) it.liveLabel else de.cuzimlion.f1.ui.Fmt.time(it.time)
        }
        val big = listOf(text, goals, others).filter { it.isNotBlank() }.joinToString("\n")
        return NotificationCompat.Builder(this, Channels.MATCH)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(big))
            .setOngoing(false)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(open(m, 10))
            .setDeleteIntent(action(ACTION_DISMISSED, 18))
            .addAction(0, "Ausblenden", action(ACTION_HIDE, 17))
            .addAction(0, "Ticker beenden", stop)
            .setColor(0xFFDC052D.toInt())
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .build()
    }

    private fun goalAlert(m: Match) {
        if (!Channels.canNotify(this)) return
        val last = m.events.lastOrNull { it.kind != "red" }
        val forBayern = last?.let { (it.teamId == Espn.BAYERN) != (it.kind == "own") }
        val head = when (forBayern) { true -> "TOOOR für Bayern!"; false -> "Gegentor"; null -> "Tor!" }
        val n = NotificationCompat.Builder(this, Channels.GOALS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("$head ${m.home.short} ${m.score} ${m.away.short}")
            .setContentText(listOfNotNull(last?.minute, last?.player?.takeIf { it.isNotBlank() }).joinToString(" · ").ifBlank { m.liveLabel })
            .setContentIntent(open(m, 11))
            .setAutoCancel(true)
            .setColor(0xFFDC052D.toInt())
            .build()
        runCatching { NotificationManagerCompat.from(this).notify(GOAL_ID_BASE + ((m.homeScore ?: 0) + (m.awayScore ?: 0)), n) }
    }

    private fun finalAlert(m: Match) {
        if (!Channels.canNotify(this) || !m.hasScore) return
        val res = when (m.resultFor(Espn.BAYERN)) { 'S' -> "Sieg"; 'N' -> "Niederlage"; 'U' -> "Unentschieden"; else -> "Abpfiff" }
        val n = NotificationCompat.Builder(this, Channels.GOALS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("$res: ${m.home.short} ${m.score} ${m.away.short}")
            .setContentText(m.comp.label)
            .setContentIntent(open(m, 13))
            .setAutoCancel(true)
            .setColor(0xFFDC052D.toInt())
            .build()
        runCatching { NotificationManagerCompat.from(this).notify(FINAL_ID, n) }
    }

    private fun finish() {
        job?.cancel(); job = null
        _running.value = false
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
        scope.launch { runCatching { BayernWidget.updateNow(this@MatchService) } }
    }

    override fun onDestroy() {
        _running.value = false
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val NOTIF_ID = 43
        const val FINAL_ID = 44
        const val GOAL_ID_BASE = 500
        const val ACTION_STOP = "de.cuzimlion.f1.STOP_MATCH"
        const val ACTION_HIDE = "de.cuzimlion.f1.HIDE_MATCH"
        const val ACTION_SHOW = "de.cuzimlion.f1.SHOW_MATCH"
        const val ACTION_DISMISSED = "de.cuzimlion.f1.DISMISSED_MATCH"
        private val _running = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running.asStateFlow()

        const val LINEUP_ID = 45

        /** Welches Bayern-Spiel gerade dran ist: läuft, beginnt bald ([before]) oder ist vor < 2:45 Std. angepfiffen worden. */
        fun pick(games: List<Match>, now: Long, before: Long = 30 * 60_000L): Match? =
            games.firstOrNull { it.isLive }
                ?: games.firstOrNull { !it.isOver && it.time - now in -3 * 3_600_000L..before }
                ?: games.lastOrNull { it.isOver && now - it.time in 0..(2 * 3_600_000L + 45 * 60_000L) }

        /** Alle Spiele, die der Dienst gerade verfolgen soll (je nach Einstellungen). */
        fun pick(context: Context, now: Long): List<Match> {
            val st = F1Store.get(context).settings.value
            val data = FootballStore.get(context).data.value
            val out = ArrayList<Match>()
            val lineupPending = st.bayernLineup && context.getSharedPreferences("match_service", Context.MODE_PRIVATE).getString("lineup", "") != data.nextFor(now = now)?.id
            if (st.bayernLive || lineupPending) {
                pick(data.team(), now, if (lineupPending) 80 * 60_000L else 30 * 60_000L)
                    ?.takeIf { st.bayernLive || it.state == "pre" }?.let { out += it }
            }
            if (st.rivalGoals) {
                val rivals = Rivals.ids(st, data)
                out += data.matches.filter { m ->
                    !m.involves(Espn.BAYERN) && rivals.any { m.involves(it) } && !m.isCancelled &&
                        (m.isLive || (!m.isOver && m.time - now in -3 * 3_600_000L..5 * 60_000L))
                }
            }
            return out
        }

        fun start(context: Context) {
            if (_running.value) return
            runCatching { ContextCompat.startForegroundService(context, Intent(context, MatchService::class.java)) }
        }
    }
}

/** Konkurrenten für Tor-Meldungen: gewählte Vereine oder automatisch die Top 3 (ohne Bayern). */
object Rivals {
    fun ids(st: de.cuzimlion.f1.data.F1Settings, data: FootballData): Set<String> {
        val chosen = st.rivalIds.split(",").map { it.trim() }.filter { it.isNotBlank() }
        if (chosen.isNotEmpty()) return chosen.filter { it != "none" }.toSet()
        return data.tables[de.cuzimlion.f1.data.Comp.BL].orEmpty().map { it.team.id }.filter { it != Espn.BAYERN }.take(3).toSet()
    }
}
