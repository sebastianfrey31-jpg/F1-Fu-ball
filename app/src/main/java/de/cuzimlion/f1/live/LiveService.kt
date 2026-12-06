package de.cuzimlion.f1.live

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import de.cuzimlion.f1.MainActivity
import de.cuzimlion.f1.R
import de.cuzimlion.f1.data.F1Store
import de.cuzimlion.f1.data.LiveHub
import de.cuzimlion.f1.data.LiveView
import de.cuzimlion.f1.widget.F1Widget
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

object Channels {
    const val LIVE = "live"
    const val REMIND = "remind"
    const val MATCH = "match"
    const val MATCH_QUIET = "match_quiet"
    const val GOALS = "goals"

    fun create(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(LIVE, "Live-Ticker", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Positionen während einer Session"
            setShowBadge(false)
        })
        nm.createNotificationChannel(NotificationChannel(REMIND, "Session-Erinnerungen", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Kurz vor Training, Quali, Sprint und Rennen – und vor Bayern-Spielen"
        })
        nm.createNotificationChannel(NotificationChannel(MATCH, "Bayern live", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Spielstand während eines Bayern-Spiels"
            setShowBadge(false)
        })
        nm.createNotificationChannel(NotificationChannel(MATCH_QUIET, "Live im Hintergrund", NotificationManager.IMPORTANCE_MIN).apply {
            description = "Unauffälliger Hinweis, dass F1 oder Fußball live verfolgt wird (ohne Symbol oben)"
            setShowBadge(false)
        })
        nm.createNotificationChannel(NotificationChannel(GOALS, "Tore & Endstand", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Meldung bei jedem Tor in Bayern-Spielen und zum Abpfiff"
        })
    }

    fun canNotify(context: Context) = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
}

/** Hält die Live-Verbindung im Hintergrund, zeigt den Ticker als Benachrichtigung und im Widget. */
class LiveService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var watcher: Job? = null
    private var startedAt = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    /** Unauffällig: kein Live-Stand in der Leiste – Widget und App laufen trotzdem live weiter. */
    private var quiet = true
    private var dismissed = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopLive(); return START_NOT_STICKY }
            ACTION_HIDE, ACTION_SHOW, ACTION_DISMISSED -> {
                if (watcher == null) { stopSelf(); return START_NOT_STICKY }
                when (intent.action) {
                    ACTION_HIDE -> { quiet = true; dismissed = false; repost() }
                    ACTION_SHOW -> { quiet = false; dismissed = false; repost() }
                    else -> dismissed = true
                }
                return START_STICKY
            }
        }
        Channels.create(this)
        if (watcher == null) quiet = !de.cuzimlion.f1.data.F1Store.get(this).settings.value.f1LiveBar
        val n = notification(LiveHub.view.value)
        val ok = runCatching {
            ServiceCompat.startForeground(
                this, NOTIF_ID, n,
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
            )
        }.isSuccess
        if (!ok) { stopSelf(); return START_NOT_STICKY }
        if (watcher == null) {
            startedAt = System.currentTimeMillis()
            _running.value = true
            LiveHub.acquire("service")
            watcher = scope.launch { watch() }
        }
        return START_STICKY
    }

    private suspend fun watch() {
        var lastWidget = 0L
        var finishedSince = 0L
        LiveHub.view.collect { v ->
            val now = System.currentTimeMillis()
            // Unauffälliger Modus oder weggewischt: Leiste nicht anfassen, Widget läuft weiter
            if (!quiet && !dismissed && Channels.canNotify(this)) {
                runCatching { NotificationManagerCompat.from(this).notify(NOTIF_ID, notification(v)) }
            }
            if (now - lastWidget > 5_000) {
                lastWidget = now
                scope.launch { runCatching { F1Widget.updateNow(this@LiveService) } }
            }
            // Automatisch beenden: Session vorbei, oder sehr lange gelaufen
            if (v?.isFinished == true) { if (finishedSince == 0L) finishedSince = now } else finishedSince = 0L
            if (finishedSince > 0 && now - finishedSince > 15 * 60_000L) stopLive()
            if (v?.allIn == true && finishedSince > 0 && now - finishedSince > 5 * 60_000L) stopLive()
            if (now - startedAt > 4 * 3_600_000L) stopLive()
        }
    }

    private fun stopLive() {
        watcher?.cancel(); watcher = null
        if (_running.value) LiveHub.release("service")
        _running.value = false
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
        scope.launch { runCatching { F1Widget.updateNow(this@LiveService) } }
    }

    override fun onDestroy() {
        if (_running.value) LiveHub.release("service")
        _running.value = false
        scope.cancel()
        super.onDestroy()
    }

    private fun repost() {
        if (Channels.canNotify(this)) runCatching { NotificationManagerCompat.from(this).notify(NOTIF_ID, notification(LiveHub.view.value)) }
    }

    private fun action(a: String, req: Int) = PendingIntent.getService(
        this, req, Intent(this, LiveService::class.java).setAction(a),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun notification(v: LiveView?): android.app.Notification {
        val open = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, "live"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = action(ACTION_STOP, 2)
        if (quiet) {
            return NotificationCompat.Builder(this, Channels.MATCH_QUIET)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("F1 live läuft im Hintergrund")
                .setContentText("Widget und App bleiben live")
                .setOngoing(false)
                .setSilent(true)
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setContentIntent(open)
                .setDeleteIntent(action(ACTION_DISMISSED, 5))
                .addAction(0, "Live-Stand zeigen", action(ACTION_SHOW, 3))
                .addAction(0, "Beenden", stop)
                .setColor(0xFFE10600.toInt())
                .build()
        }
        val title = if (v == null || v.drivers.isEmpty()) "F1 Live – verbinde …"
        else listOf(v.meeting, v.session).filter { it.isNotBlank() }.joinToString(" · ")
        val line = v?.let { tickerLine(it) }.orEmpty()
        val sub = if (v?.isFinished == true) v.statusLabel
            else listOfNotNull(v?.progress?.takeIf { it.isNotBlank() }, v?.flagLabel?.takeIf { it.isNotBlank() && it != "Grün" }).joinToString(" · ")
        val big = v?.drivers?.take(10)?.joinToString("\n") { d -> "%2d  %s  %s%s".format(d.position, d.tla, gapText(d, v), if (d.finished && d.position != 1) "  🏁" else "") }.orEmpty()
        return NotificationCompat.Builder(this, Channels.LIVE)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(listOf(sub, line).filter { it.isNotBlank() }.joinToString(" – "))
            .setSubText(sub.ifBlank { null })
            .setStyle(NotificationCompat.BigTextStyle().bigText(if (big.isBlank()) line else big))
            .setOngoing(false)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(open)
            .setDeleteIntent(action(ACTION_DISMISSED, 5))
            .addAction(0, "Ausblenden", action(ACTION_HIDE, 4))
            .addAction(0, "Beenden", stop)
            .setColor(0xFFE10600.toInt())
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .build()
    }

    companion object {
        const val NOTIF_ID = 42
        const val ACTION_STOP = "de.cuzimlion.f1.STOP_LIVE"
        const val ACTION_HIDE = "de.cuzimlion.f1.HIDE_LIVE"
        const val ACTION_SHOW = "de.cuzimlion.f1.SHOW_LIVE"
        const val ACTION_DISMISSED = "de.cuzimlion.f1.DISMISSED_LIVE"
        private val _running = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running.asStateFlow()

        fun start(context: Context) {
            runCatching { ContextCompat.startForegroundService(context, Intent(context, LiveService::class.java)) }
        }

        fun stop(context: Context) {
            if (_running.value) runCatching { context.startService(Intent(context, LiveService::class.java).setAction(ACTION_STOP)) }
        }

        fun gapText(d: de.cuzimlion.f1.data.LiveDriver, v: LiveView): String = when {
            d.out -> "aus"
            d.position == 1 && v.isRace && d.finished -> "🏁 Sieger"
            d.inPit && !v.isFinished -> "Box"
            d.position == 1 -> if (v.isRace) "Führung" else d.bestLap.ifBlank { "–" }
            v.isRace -> d.interval.ifBlank { d.gap }.ifBlank { "–" }
            else -> d.gap.ifBlank { "–" }
        }

        /** „VER · NOR +1.2 · PIA +3.4“ */
        fun tickerLine(v: LiveView, count: Int = 3): String =
            (if (v.isFinished) "🏁 " else "") +
                v.drivers.take(count).joinToString(" · ") { d -> if (d.position == 1) d.tla else "${d.tla} ${gapText(d, v)}" }
    }
}

// =====================================================================
// Wecker: Erinnerungen und automatisches Einschalten des Tickers
// =====================================================================

object Scheduler {
    private const val REQ_REMIND = 100
    private const val REQ_LIVE = 101
    private const val REQ_FCB_REMIND = 102
    private const val REQ_FCB_LIVE = 103
    const val ACTION_REMIND = "de.cuzimlion.f1.REMIND"
    const val ACTION_LIVE = "de.cuzimlion.f1.AUTO_LIVE"
    const val ACTION_FCB_LIVE = "de.cuzimlion.f1.FCB_LIVE"

    data class Event(val at: Long, val title: String, val text: String)

    /** Nächste Erinnerung und nächster Auto-Start (falls eingeschaltet). */
    fun schedule(context: Context) {
        val store = F1Store.get(context)
        val s = store.settings.value
        val now = System.currentTimeMillis()
        val all = store.season.value.allRaces.flatMap { r -> r.sessions.map { r to it } }
        val remind = if (s.remindMinutes <= 0) null else all
            .filter { (_, ses) -> s.remindPractice || !ses.key.endsWith("Practice") }
            .map { (r, ses) -> ses.time - s.remindMinutes * 60_000L to (r to ses) }
            .firstOrNull { it.first > now }
        set(context, REQ_REMIND, ACTION_REMIND, remind?.first, remind?.second?.let { (r, ses) ->
            Event(ses.time, "${ses.name} in ${s.remindMinutes} Min.", "${r.name} · ${r.circuit}")
        })
        val live = if (!s.autoLive) null else all.map { (r, ses) -> ses.time - 3 * 60_000L to (r to ses) }
            .firstOrNull { it.first > now }
        set(context, REQ_LIVE, ACTION_LIVE, live?.first, null)

        // FC Bayern
        val fb = de.cuzimlion.f1.data.FootballStore.get(context).data.value
        val games = fb.team().filter { !it.isOver && !it.isLive }
        val remindMin = s.remindMinutes.takeIf { it > 0 } ?: 15
        val fcbRemind = if (!s.bayernRemind) null else games.map { it.time - remindMin * 60_000L to it }.firstOrNull { it.first > now }
        set(context, REQ_FCB_REMIND, ACTION_REMIND, fcbRemind?.first, fcbRemind?.second?.let { m ->
            Event(m.time, "Bayern in $remindMin Min.: ${m.home.short} – ${m.away.short}", "${m.comp.label}${if (m.venue.isNotBlank()) " · " + m.venue else ""}")
        })
        // Live-Dienst starten: für Aufstellung 75 Min. vorher, sonst 2 Min. vor Anpfiff; auch für Spiele der Konkurrenz
        val starts = ArrayList<Long>()
        games.firstOrNull { it.time > now }?.let { g ->
            if (s.bayernLineup) starts += g.time - 75 * 60_000L
            if (s.bayernLive) starts += g.time - 2 * 60_000L
        }
        if (s.rivalGoals) {
            val rivals = Rivals.ids(s, fb)
            fb.matches.firstOrNull { m -> !m.isOver && !m.isLive && m.time > now && !m.involves(de.cuzimlion.f1.data.Espn.BAYERN) && rivals.any { m.involves(it) } }
                ?.let { starts += it.time - 2 * 60_000L }
        }
        set(context, REQ_FCB_LIVE, ACTION_FCB_LIVE, starts.filter { it > now }.minOrNull(), null)
    }

    private fun set(context: Context, req: Int, action: String, at: Long?, ev: Event?) {
        val am = context.getSystemService(AlarmManager::class.java)
        val intent = Intent(context, AlarmReceiver::class.java).setAction(action).apply {
            ev?.let { putExtra("title", it.title); putExtra("text", it.text) }
        }
        val pi = PendingIntent.getBroadcast(context, req, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        am.cancel(pi)
        if (at == null) return
        val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        runCatching {
            if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Scheduler.ACTION_REMIND -> {
                Channels.create(context)
                if (Channels.canNotify(context)) {
                    val open = PendingIntent.getActivity(
                        context, 3, Intent(context, MainActivity::class.java),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    )
                    val n = NotificationCompat.Builder(context, Channels.REMIND)
                        .setSmallIcon(R.drawable.ic_notification)
                        .setContentTitle(intent.getStringExtra("title") ?: "F1")
                        .setContentText(intent.getStringExtra("text").orEmpty())
                        .setContentIntent(open)
                        .setAutoCancel(true)
                        .setColor(0xFFE10600.toInt())
                        .build()
                    runCatching { NotificationManagerCompat.from(context).notify((System.currentTimeMillis() % 100000).toInt() + 1000, n) }
                }
            }
            Scheduler.ACTION_LIVE -> LiveService.start(context)
            Scheduler.ACTION_FCB_LIVE -> MatchService.start(context)
        }
        // Gleich den nächsten Termin stellen (nach kurzer Pause, damit „jetzt“ vorbei ist)
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            delay(1_000)
            runCatching { Scheduler.schedule(context) }
            pending.finish()
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        runCatching { Scheduler.schedule(context) }
    }
}
