package de.cuzimlion.f1.data

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.concurrent.TimeUnit

// =====================================================================
// Live-Timing: offizieller F1-Feed (SignalR Core). Ohne Konto gibt es
// Positionen, Abstände, Rundenzeiten, Reifen, Flaggen und Rennleitung.
// =====================================================================

/** Hält den Rohzustand aller Themen und wendet Teil-Updates an. */
class LiveState {
    val topics = HashMap<String, Any>()
    var lastMessageAt = 0L

    fun reset(initial: JSONObject) {
        topics.clear()
        initial.keys().forEach { k -> topics[k] = initial.get(k) }
    }

    fun apply(topic: String, data: Any) {
        val cur = topics[topic]
        topics[topic] = if (cur == null) data else merge(cur, data)
    }

    companion object {
        /** Tiefes Zusammenführen wie beim F1-Feed: Objekte werden ergänzt, Listen per Index-Objekt aktualisiert. */
        fun merge(target: Any, patch: Any): Any {
            if (patch is JSONObject && target is JSONObject) {
                patch.keys().forEach { k ->
                    if (k == "_kf") return@forEach
                    val p = patch.get(k)
                    val t = target.opt(k)
                    target.put(k, if (t == null || t == JSONObject.NULL) p else merge(t, p))
                }
                return target
            }
            if (patch is JSONObject && target is JSONArray) {
                patch.keys().forEach { k ->
                    val i = k.toIntOrNull() ?: return@forEach
                    val p = patch.get(k)
                    val t = if (i < target.length()) target.opt(i) else null
                    target.put(i, if (t == null || t == JSONObject.NULL) p else merge(t, p))
                }
                return target
            }
            return patch
        }
    }
}

data class LiveDriver(
    val number: String,
    val tla: String,
    val name: String,
    val team: String,
    val color: Long,
    val position: Int,
    val gap: String,
    val interval: String,
    val lastLap: String,
    val bestLap: String,
    val laps: Int,
    val inPit: Boolean,
    val out: Boolean,
    val tyre: String,
    val tyreAge: Int,
    /** Nach der Zielflagge über die Linie gefahren. */
    val finished: Boolean = false,
)

data class RaceControl(val time: Long, val lap: Int?, val category: String, val flag: String, val message: String)

data class LiveView(
    val meeting: String,
    val session: String,
    val sessionType: String,
    val status: String,
    val trackStatus: String,
    val trackMessage: String,
    val lap: Int?,
    val totalLaps: Int?,
    val remaining: String?,
    val airTemp: String?,
    val trackTemp: String?,
    val rain: Boolean,
    val drivers: List<LiveDriver>,
    val messages: List<RaceControl>,
    val updatedAt: Long,
    /** Zielflagge wurde gezeigt (Rennen/Session ist vorbei, Autos fahren noch über die Linie). */
    val chequered: Boolean = false,
) {
    val isRace: Boolean get() = sessionType.equals("Race", true) || sessionType.equals("Sprint", true)
    val isFinished: Boolean get() = chequered || status in setOf("Finished", "Finalised", "Ends")
    val isRunning: Boolean get() = !isFinished && (status in setOf("Started", "Aborted") || (status.isBlank() && drivers.isNotEmpty()))
    /** Alle (nicht ausgefallenen) Autos sind im Ziel. */
    val allIn: Boolean get() = isFinished && drivers.filter { !it.out }.all { it.finished }
    val finishedCount: Int get() = drivers.count { it.finished }
    val statusLabel: String get() = when {
        !isFinished -> ""
        isRace && !allIn && status !in setOf("Finalised", "Ends") -> "Zielflagge – ${finishedCount} im Ziel"
        isRace -> "Rennen beendet"
        else -> "Session beendet"
    }

    /** „Runde 12/57“ oder „noch 23:41“. */
    val progress: String get() = when {
        lap != null && totalLaps != null && totalLaps > 0 -> "Runde $lap/$totalLaps"
        lap != null -> "Runde $lap"
        remaining != null -> "noch $remaining"
        else -> ""
    }

    val flagLabel: String get() = trackLabel(trackStatus)

    companion object {
        fun trackLabel(code: String) = when (code) {
            "1" -> "Grün"
            "2" -> "Gelb"
            "4" -> "Safety Car"
            "5" -> "Rote Flagge"
            "6" -> "VSC"
            "7" -> "VSC endet"
            else -> ""
        }

        fun trackArgb(code: String): Long = when (code) {
            "2" -> 0xFFF0B232
            "4", "6", "7" -> 0xFFF59E0B
            "5" -> 0xFFEF4444
            else -> 0xFF23A55A
        }

        private fun obj(state: LiveState, topic: String) = state.topics[topic] as? JSONObject

        private fun valueOf(o: JSONObject?, key: String): String {
            val v = o?.opt(key) ?: return ""
            return when (v) {
                is JSONObject -> v.optString("Value")
                JSONObject.NULL -> ""
                else -> v.toString()
            }
        }

        fun from(state: LiveState, now: Long = System.currentTimeMillis()): LiveView {
            val info = obj(state, "SessionInfo")
            val driverList = obj(state, "DriverList")
            val lines = obj(state, "TimingData")?.optJSONObject("Lines")
            val app = obj(state, "TimingAppData")?.optJSONObject("Lines")
            val type = info?.optString("Type").orEmpty()

            val numbers = (driverList?.keys()?.asSequence()?.toList().orEmpty() + lines?.keys()?.asSequence()?.toList().orEmpty())
                .filter { it.toIntOrNull() != null }.distinct()
            val drivers = numbers.map { n ->
                val d = driverList?.optJSONObject(n)
                val t = lines?.optJSONObject(n)
                val stints = app?.optJSONObject(n)?.opt("Stints")
                val lastStint: JSONObject? = when (stints) {
                    is JSONArray -> (stints.length() - 1 downTo 0).firstNotNullOfOrNull { stints.optJSONObject(it) }
                    is JSONObject -> stints.keys().asSequence().mapNotNull { k -> k.toIntOrNull()?.let { it to stints.optJSONObject(k) } }
                        .maxByOrNull { it.first }?.second
                    else -> null
                }
                val gap = valueOf(t, "GapToLeader").ifBlank { valueOf(t, "TimeDiffToFastest") }
                val interval = t?.optJSONObject("IntervalToPositionAhead")?.optString("Value").orEmpty()
                    .ifBlank { valueOf(t, "TimeDiffToPositionAhead") }
                val color = d?.optString("TeamColour")?.takeIf { it.length == 6 }?.toLongOrNull(16)?.let { 0xFF000000 or it }
                    ?: teamArgb(d?.optString("TeamName").orEmpty())
                LiveDriver(
                    number = n,
                    tla = d?.optString("Tla")?.takeIf { it.isNotBlank() } ?: n,
                    name = d?.optString("FullName")?.takeIf { it.isNotBlank() }
                        ?: listOfNotNull(d?.optString("FirstName"), d?.optString("LastName")).filter { it.isNotBlank() }.joinToString(" ")
                            .ifBlank { d?.optString("BroadcastName").orEmpty() },
                    team = d?.optString("TeamName").orEmpty(),
                    color = color,
                    position = valueOf(t, "Position").toIntOrNull() ?: d?.optString("Line")?.toIntOrNull() ?: 99,
                    gap = gap,
                    interval = interval,
                    lastLap = valueOf(t, "LastLapTime"),
                    bestLap = valueOf(t, "BestLapTime"),
                    laps = t?.optInt("NumberOfLaps") ?: 0,
                    inPit = t?.optBoolean("InPit") == true,
                    out = t?.optBoolean("Retired") == true || t?.optBoolean("Stopped") == true || t?.optBoolean("KnockedOut") == true,
                    tyre = lastStint?.optString("Compound").orEmpty(),
                    tyreAge = lastStint?.optInt("TotalLaps") ?: 0,
                )
            }.sortedBy { it.position }

            val rcm = obj(state, "RaceControlMessages")?.opt("Messages")
            val messages = when (rcm) {
                is JSONArray -> (0 until rcm.length()).mapNotNull { rcm.optJSONObject(it) }
                is JSONObject -> rcm.keys().asSequence().sortedBy { it.toIntOrNull() ?: 0 }.mapNotNull { rcm.optJSONObject(it) }.toList()
                else -> emptyList()
            }.map {
                RaceControl(
                    time = runCatching { Instant.parse(it.optString("Utc").let { u -> if (u.endsWith("Z")) u else u + "Z" }).toEpochMilli() }.getOrDefault(0L),
                    lap = it.optInt("Lap").takeIf { l -> l > 0 },
                    category = it.optString("Category"),
                    flag = it.optString("Flag"),
                    message = it.optString("Message"),
                )
            }.reversed()

            // Zielflagge: Meldung der Rennleitung. Ab da gilt jeder als im Ziel, der seine letzte Runde beendet hat:
            // Führender = Runde der Flagge, überrundete Autos entsprechend weniger.
            val flag = messages.firstOrNull { it.flag.equals("CHEQUERED", true) }
            val chequered = flag != null
            val lapCount = obj(state, "LapCount")
            val finalLap = flag?.lap ?: lapCount?.optInt("CurrentLap")?.takeIf { it > 0 } ?: drivers.maxOfOrNull { it.laps } ?: 0
            val isRaceType = type.equals("Race", true) || type.equals("Sprint", true)
            val finishedDrivers = if (!chequered || !isRaceType || finalLap <= 0) drivers else drivers.map { d ->
                val down = Regex("(\\d+)\\s*L", RegexOption.IGNORE_CASE).find(d.gap)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                d.copy(finished = !d.out && d.laps >= finalLap - down && d.laps > 0)
            }
            val clock = obj(state, "ExtrapolatedClock")
            val remaining = clock?.optString("Remaining")?.takeIf { it.isNotBlank() }?.let { rem ->
                val parts = rem.split(":").mapNotNull { it.toIntOrNull() }
                if (parts.size != 3) return@let rem
                var secs = parts[0] * 3600L + parts[1] * 60 + parts[2]
                if (clock.optBoolean("Extrapolating")) {
                    val utc = runCatching { Instant.parse(clock.optString("Utc").let { u -> if (u.endsWith("Z")) u else u + "Z" }).toEpochMilli() }.getOrNull()
                    if (utc != null) secs -= (now - utc) / 1000
                }
                secs = secs.coerceAtLeast(0)
                if (secs >= 3600) "%d:%02d:%02d".format(secs / 3600, secs / 60 % 60, secs % 60) else "%d:%02d".format(secs / 60, secs % 60)
            }
            val weather = obj(state, "WeatherData")
            val track = obj(state, "TrackStatus")
            return LiveView(
                meeting = info?.optJSONObject("Meeting")?.optString("Name")?.let { Ergast.germanRaceName(it) }.orEmpty(),
                session = germanSession(info?.optString("Name").orEmpty()),
                sessionType = type,
                status = obj(state, "SessionStatus")?.optString("Status")?.takeIf { it.isNotBlank() }
                    ?: info?.optJSONObject("ArchiveStatus")?.optString("Status").orEmpty(),
                trackStatus = track?.optString("Status").orEmpty(),
                trackMessage = track?.optString("Message").orEmpty(),
                lap = lapCount?.optInt("CurrentLap")?.takeIf { it > 0 },
                totalLaps = lapCount?.optInt("TotalLaps")?.takeIf { it > 0 },
                remaining = if (type.equals("Race", true)) null else remaining,
                airTemp = weather?.optString("AirTemp")?.takeIf { it.isNotBlank() },
                trackTemp = weather?.optString("TrackTemp")?.takeIf { it.isNotBlank() },
                rain = weather?.optString("Rainfall") == "1",
                drivers = finishedDrivers,
                messages = messages.take(40),
                updatedAt = state.lastMessageAt,
                chequered = chequered && (state.lastMessageAt == 0L || flag!!.time == 0L || flag.time > state.lastMessageAt - 6 * 3_600_000L),
            )
        }

        fun germanSession(name: String) = when (name) {
            "Practice 1" -> "1. Training"
            "Practice 2" -> "2. Training"
            "Practice 3" -> "3. Training"
            "Qualifying" -> "Qualifying"
            "Sprint Qualifying", "Sprint Shootout" -> "Sprint-Quali"
            "Sprint" -> "Sprint"
            "Race" -> "Rennen"
            else -> name
        }
    }
}

enum class LiveConnection { OFF, CONNECTING, CONNECTED, ERROR }

/** Eine Verbindung für die ganze App (Live-Seite und Live-Dienst teilen sie). */
object LiveHub {
    private const val TAG = "F1Live"
    private const val HOST = "livetiming.formula1.com"
    private const val RS = '\u001e'
    val topics = listOf(
        "Heartbeat", "DriverList", "ExtrapolatedClock", "RaceControlMessages", "SessionInfo", "SessionStatus",
        "TimingAppData", "TimingData", "TrackStatus", "WeatherData", "LapCount", "TopThree",
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private val _view = MutableStateFlow<LiveView?>(null)
    val view: StateFlow<LiveView?> = _view.asStateFlow()
    private val _connection = MutableStateFlow(LiveConnection.OFF)
    val connection: StateFlow<LiveConnection> = _connection.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val state = LiveState()
    private val users = HashSet<String>()
    private var job: Job? = null
    private var socket: WebSocket? = null
    private var tick: Job? = null

    /** [who] möchte Live-Daten (z. B. "screen", "service"). */
    @Synchronized
    fun acquire(who: String) {
        users += who
        if (job?.isActive != true) job = scope.launch { runLoop() }
        if (tick?.isActive != true) tick = scope.launch {
            // Uhr weiterlaufen lassen, auch ohne neue Nachrichten
            while (isActive) { delay(1000); if (state.topics.isNotEmpty()) publish() }
        }
    }

    @Synchronized
    fun release(who: String) {
        users -= who
        if (users.isEmpty()) {
            job?.cancel(); job = null
            tick?.cancel(); tick = null
            socket?.close(1000, null); socket = null
            _connection.value = LiveConnection.OFF
        }
    }

    private fun publish() {
        _view.value = runCatching { synchronized(state) { LiveView.from(state) } }
            .onFailure { Log.w(TAG, "Auswerten fehlgeschlagen", it) }.getOrNull()
    }

    private suspend fun runLoop() {
        var wait = 2_000L
        while (scope.isActive && users.isNotEmpty()) {
            _connection.value = LiveConnection.CONNECTING
            val closed = kotlinx.coroutines.CompletableDeferred<Unit>()
            try {
                val ws = connect(onClosed = { if (!closed.isCompleted) closed.complete(Unit) })
                socket = ws
                closed.await()
            } catch (e: kotlinx.coroutines.CancellationException) {
                socket?.cancel(); throw e
            } catch (e: Exception) {
                Log.w(TAG, "Verbindung fehlgeschlagen", e)
                _error.value = e.message ?: e.javaClass.simpleName
                _connection.value = LiveConnection.ERROR
            }
            socket = null
            if (users.isEmpty()) break
            if (_connection.value != LiveConnection.ERROR) _connection.value = LiveConnection.CONNECTING
            delay(wait)
            wait = (wait * 2).coerceAtMost(60_000L)
        }
    }

    /** Letzte Schritte der Verbindung (zur Fehlersuche). */
    val log = java.util.Collections.synchronizedList(ArrayList<String>())
    private fun note(msg: String) { log += msg; if (log.size > 30) log.removeAt(0); Log.i(TAG, msg) }

    private fun connect(onClosed: () -> Unit): WebSocket {
        // Wie die bekannten freien Clients: 1) Cookie des Lastverteilers, 2) aushandeln, 3) Websocket mit Token
        val negotiate = "https://$HOST/signalrcore/negotiate?negotiateVersion=1"
        var cookie: String? = null
        runCatching {
            http.newCall(Request.Builder().url(negotiate).method("OPTIONS", null).build()).execute().use { r ->
                cookie = r.headers("Set-Cookie").map { it.substringBefore(";") }.firstOrNull { it.startsWith("AWSALBCORS=") }
                note("OPTIONS ${r.code}, Cookie: ${cookie != null}")
            }
        }.onFailure { note("OPTIONS fehlgeschlagen: ${it.message}") }
        val token: String = http.newCall(Request.Builder().url(negotiate).post(ByteArray(0).toRequestBody(null))
            .apply { cookie?.let { header("Cookie", it) } }.build()).execute().use { r ->
            val body = r.body?.string().orEmpty()
            note("negotiate ${r.code}: ${body.take(120)}")
            if (!r.isSuccessful) error("Aushandeln: HTTP ${r.code}")
            val j = JSONObject(body)
            j.optString("connectionToken").ifBlank { j.optString("ConnectionToken") }.ifBlank { error("Kein Verbindungs-Token") }
        }
        val url = "wss://$HOST/signalrcore?id=" + java.net.URLEncoder.encode(token, "UTF-8")
        val req = Request.Builder().url(url).apply { cookie?.let { header("Cookie", it) } }.build()
        return http.newWebSocket(req, object : WebSocketListener() {
            private val buffer = StringBuilder()

            override fun onOpen(webSocket: WebSocket, response: Response) {
                note("Websocket offen (${response.code})")
                webSocket.send("""{"protocol":"json","version":1}$RS""")
                val args = JSONArray().put(JSONArray(topics))
                webSocket.send(JSONObject().put("type", 1).put("invocationId", "0").put("target", "Subscribe").put("arguments", args).toString() + RS)
                scope.launch {
                    // SignalR erwartet regelmäßige Pings vom Client
                    while (isActive && socket === webSocket) { delay(15_000); webSocket.send("""{"type":6}$RS""") }
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                buffer.append(text)
                var idx = buffer.indexOf(RS)
                while (idx >= 0) {
                    val msg = buffer.substring(0, idx)
                    buffer.delete(0, idx + 1)
                    if (msg.isNotBlank()) handle(msg)
                    idx = buffer.indexOf(RS)
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = onClosed()

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                note("Websocket-Fehler ${response?.code}: ${t.message} ${response?.headers?.get("Server") ?: ""}")
                _error.value = response?.code?.let { "HTTP $it" } ?: (t.message ?: "Verbindung getrennt")
                _connection.value = LiveConnection.ERROR
                onClosed()
            }
        })
    }

    /** Eine SignalR-Nachricht verarbeiten (auch für Tests). */
    fun handle(msg: String) {
        val j = runCatching { JSONObject(msg) }.getOrNull() ?: return
        when (j.optInt("type", -1)) {
            -1 -> { // Handshake-Antwort „{}“
                if (j.has("error")) { _error.value = j.optString("error"); _connection.value = LiveConnection.ERROR }
                else { _connection.value = LiveConnection.CONNECTED; _error.value = null }
            }
            1 -> if (j.optString("target").equals("feed", true)) {
                if (state.topics.isEmpty()) note("erste Feed-Nachricht: ${j.optJSONArray("arguments")?.optString(0)}")
                val args = j.optJSONArray("arguments") ?: return
                val topic = args.optString(0)
                val data = args.opt(1)
                if (topic.endsWith(".z") || data == null || data is String) return
                synchronized(state) {
                    state.apply(topic, data)
                    state.lastMessageAt = System.currentTimeMillis()
                }
                publish()
            }
            3 -> {
                val result = j.optJSONObject("result")
                note("Subscribe-Antwort: ${result?.keys()?.asSequence()?.toList()} ${j.optString("error")}")
                if (result != null) {
                    synchronized(state) {
                        state.reset(result)
                        state.lastMessageAt = System.currentTimeMillis()
                    }
                    _connection.value = LiveConnection.CONNECTED
                    publish()
                } else if (j.has("error")) {
                    _error.value = j.optString("error")
                }
            }
            7 -> { note("Server schließt: ${j.optString("error")}"); _error.value = j.optString("error").ifBlank { null }; socket?.close(1000, null) }
        }
    }

    /** Nur für Tests. */
    fun resetForTest() {
        synchronized(state) { state.topics.clear() }
        _view.value = null
    }
}
