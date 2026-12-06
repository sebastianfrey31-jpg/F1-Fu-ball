package de.cuzimlion.f1.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class F1Settings(
    /** Minuten vor jeder Session erinnern (0 = aus). */
    val remindMinutes: Int = 15,
    val remindPractice: Boolean = false,
    /** Live-Ticker automatisch zum Session-Start einschalten. */
    val autoLive: Boolean = true,
    val notificationAsked: Boolean = false,
    /** Bayern-Spiele: Erinnerung vor Anpfiff. */
    val bayernRemind: Boolean = true,
    /** Bayern-Spiele: Live-Ergebnis in Benachrichtigung und Widget, Tor-Meldungen. */
    val bayernLive: Boolean = true,
    /** Meldung, sobald die Bayern-Aufstellung feststeht. */
    val bayernLineup: Boolean = true,
    /** Tor-Meldungen für Konkurrenten. */
    val rivalGoals: Boolean = true,
    /** Gewählte Konkurrenten (ESPN-IDs, Komma); leer = automatisch die Top 3 der Tabelle. */
    val rivalIds: String = "",
    /** Design: system, dark, light */
    val theme: String = "dark",
    /** Prognosen für Spiele anzeigen. */
    val predictions: Boolean = true,
    /** Spielstand dauerhaft in der Benachrichtigungsleiste (sonst unauffällig im Hintergrund). */
    val liveBar: Boolean = false,
    /** F1-Live-Stand dauerhaft in der Benachrichtigungsleiste (sonst unauffällig, Widget läuft trotzdem). */
    val f1LiveBar: Boolean = false,
)

object Net {
    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    fun get(url: String): String {
        // Jolpica steht hinter einer Bot-Sperre, die vorgetäuschte Browser blockt – dort ehrlich als App melden
        val ua = if ("jolpi.ca" in url || "espn.com" in url) "F1-App/2.0 (Android; +https://github.com/sebastianfrey31-jpg/F1-Fu-ball)"
        else "Mozilla/5.0 (Linux; Android 14) F1-App"
        val req = Request.Builder().url(url)
            .header("User-Agent", ua)
            .header("Accept-Language", "de-DE,de;q=0.9,en;q=0.8")
            .build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) error("HTTP ${r.code}")
            return r.body?.string().orEmpty()
        }
    }
}

/** Lädt und speichert alles (Zwischenspeicher, damit die App offline sofort etwas zeigt). */
class F1Store private constructor(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("f1", Context.MODE_PRIVATE)
    private val cache: SharedPreferences = context.getSharedPreferences("f1_cache", Context.MODE_PRIVATE)
    private val mutex = Mutex()

    private val _season = MutableStateFlow(loadSeason())
    private val _seasonError = MutableStateFlow<String?>(null)
    /** Letzter Fehler beim Laden des F1-Kalenders (null = ok). */
    val seasonError: StateFlow<String?> = _seasonError.asStateFlow()
    val season: StateFlow<F1Season> = _season.asStateFlow()

    private val _news = MutableStateFlow(loadNews())
    val news: StateFlow<List<NewsItem>> = _news.asStateFlow()

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<F1Settings> = _settings.asStateFlow()

    // ---------------- Einstellungen ----------------

    private fun loadSettings() = F1Settings(
        remindMinutes = prefs.getInt("remindMinutes", 15),
        remindPractice = prefs.getBoolean("remindPractice", false),
        autoLive = prefs.getBoolean("autoLive", true),
        notificationAsked = prefs.getBoolean("notificationAsked", false),
        bayernRemind = prefs.getBoolean("bayernRemind", true),
        bayernLive = prefs.getBoolean("bayernLive", true),
        bayernLineup = prefs.getBoolean("bayernLineup", true),
        rivalGoals = prefs.getBoolean("rivalGoals", true),
        rivalIds = prefs.getString("rivalIds", "") ?: "",
        theme = prefs.getString("theme", "dark") ?: "dark",
        predictions = prefs.getBoolean("predictions", true),
        liveBar = prefs.getBoolean("liveBar", false),
        f1LiveBar = prefs.getBoolean("f1LiveBar", false),
    )

    fun updateSettings(change: (F1Settings) -> F1Settings) {
        val s = change(_settings.value)
        prefs.edit()
            .putInt("remindMinutes", s.remindMinutes)
            .putBoolean("remindPractice", s.remindPractice)
            .putBoolean("autoLive", s.autoLive)
            .putBoolean("notificationAsked", s.notificationAsked)
            .putBoolean("bayernRemind", s.bayernRemind)
            .putBoolean("bayernLive", s.bayernLive)
            .putBoolean("bayernLineup", s.bayernLineup)
            .putBoolean("rivalGoals", s.rivalGoals)
            .putString("rivalIds", s.rivalIds)
            .putString("theme", s.theme)
            .putBoolean("predictions", s.predictions)
            .putBoolean("liveBar", s.liveBar)
            .putBoolean("f1LiveBar", s.f1LiveBar)
            .apply()
        _settings.value = s
    }

    // ---------------- Saison ----------------

    private fun loadSeason(): F1Season {
        val schedule = cache.getString("schedule", null) ?: return F1Season()
        return runCatching {
            build(
                mapOf(
                    "schedule" to schedule,
                    "drivers" to cache.getString("drivers", "").orEmpty(),
                    "teams" to cache.getString("teams", "").orEmpty(),
                    "last" to cache.getString("last", "").orEmpty(),
                    "next" to cache.getString("next", "").orEmpty(),
                ),
                cache.getLong("seasonAt", 0L),
            )
        }.getOrDefault(F1Season())
    }

    private fun build(raw: Map<String, String>, at: Long): F1Season {
        val races = Ergast.parseSchedule(raw.getValue("schedule"))
        val (lastRace, lastResults) = raw["last"]?.takeIf { it.isNotBlank() }?.let { runCatching { Ergast.parseResults(it, "race") }.getOrNull() }
            ?: (null to emptyList())
        return F1Season(
            season = races.firstOrNull()?.season.orEmpty(),
            races = races,
            drivers = raw["drivers"]?.takeIf { it.isNotBlank() }?.let { runCatching { Ergast.parseDrivers(it) }.getOrNull() }.orEmpty(),
            teams = raw["teams"]?.takeIf { it.isNotBlank() }?.let { runCatching { Ergast.parseTeams(it) }.getOrNull() }.orEmpty(),
            lastRace = lastRace,
            lastResults = lastResults,
            fetchedAt = at,
            nextSeason = raw["next"]?.takeIf { it.isNotBlank() }?.let { runCatching { Ergast.parseSchedule(it) }.getOrNull() }.orEmpty()
                .filter { it.season != races.firstOrNull()?.season },
        )
    }

    /** Saison neu laden (höchstens alle 10 Minuten, außer [force]). */
    suspend fun refreshSeason(force: Boolean = false): Result<F1Season> = mutex.withLock {
        val cur = _season.value
        if (!force && cur.races.isNotEmpty() && System.currentTimeMillis() - cur.fetchedAt < 10 * 60_000L) return@withLock Result.success(cur)
        runCatching {
            var raw = withContext(Dispatchers.IO) {
                coroutineScope {
                    val schedule = async { Net.get("${Ergast.BASE}/current.json") }
                    val drivers = async { runCatching { Net.get("${Ergast.BASE}/current/driverStandings.json") }.getOrDefault("") }
                    val teams = async { runCatching { Net.get("${Ergast.BASE}/current/constructorStandings.json") }.getOrDefault("") }
                    val last = async { runCatching { Net.get("${Ergast.BASE}/current/last/results.json") }.getOrDefault("") }
                    mapOf("schedule" to schedule.await(), "drivers" to drivers.await(), "teams" to teams.await(), "last" to last.await())
                }
            }
            val now = System.currentTimeMillis()
            var season = build(raw, now)
            if (season.races.isEmpty()) error("Kein Kalender gefunden")
            // Saison vorbei → Kalender der nächsten Saison dazuholen (sobald veröffentlicht)
            if (season.seasonOver(now)) {
                val year = season.season.toIntOrNull()?.plus(1)
                val next = year?.let { y -> withContext(Dispatchers.IO) { runCatching { Net.get("${Ergast.BASE}/$y.json") }.getOrNull() } }
                if (!next.isNullOrBlank()) { raw = raw + ("next" to next); season = build(raw, now) }
            }
            cache.edit().apply {
                raw.forEach { (k, v) -> if (v.isNotBlank()) putString(k, v) }
                putLong("seasonAt", now)
            }.apply()
            _season.value = season
            _seasonError.value = null
            season
        }.onFailure { e ->
            _seasonError.value = when {
                e is java.net.UnknownHostException -> "Kein Internet"
                e is java.net.SocketTimeoutException -> "Server antwortet nicht"
                e.message?.contains("HTTP") == true -> "Server-Fehler (${e.message})"
                else -> e.message ?: "Unbekannter Fehler"
            }
        }
    }

    // ---------------- Ergebnisse eines Rennens ----------------

    suspend fun results(season: String, round: Int, force: Boolean = false): RaceResults = withContext(Dispatchers.IO) {
        val key = "res_${season}_$round"
        val cached = cache.getString(key, null)
        val cachedAt = cache.getLong(key + "_at", 0L)
        val raw: JSONObject = if (!force && cached != null && System.currentTimeMillis() - cachedAt < 30 * 60_000L) {
            JSONObject(cached)
        } else {
            coroutineScope {
                val race = async { runCatching { Net.get("${Ergast.BASE}/$season/$round/results.json") }.getOrNull() }
                val quali = async { runCatching { Net.get("${Ergast.BASE}/$season/$round/qualifying.json") }.getOrNull() }
                val sprint = async { runCatching { Net.get("${Ergast.BASE}/$season/$round/sprint.json") }.getOrNull() }
                val o = JSONObject().put("race", race.await().orEmpty()).put("qualifying", quali.await().orEmpty()).put("sprint", sprint.await().orEmpty())
                if (o.optString("race").isBlank() && o.optString("qualifying").isBlank() && cached != null) JSONObject(cached)
                else o.also { cache.edit().putString(key, it.toString()).putLong(key + "_at", System.currentTimeMillis()).apply() }
            }
        }
        fun rows(k: String) = raw.optString(k).takeIf { it.isNotBlank() }?.let { runCatching { Ergast.parseResults(it, k).second }.getOrNull() }.orEmpty()
        RaceResults(race = rows("race"), qualifying = rows("qualifying"), sprint = rows("sprint"))
    }

    // ---------------- News ----------------

    private fun loadNews(): List<NewsItem> = runCatching {
        val a = JSONArray(cache.getString("news", "[]"))
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            NewsItem(o.getString("t"), o.getString("l"), o.optString("s"), o.optString("src"), o.optLong("at"), o.optString("img").ifBlank { null }, o.optBoolean("d", true))
        }
    }.getOrDefault(emptyList())

    suspend fun refreshNews(force: Boolean = false): Result<List<NewsItem>> {
        if (!force && System.currentTimeMillis() - cache.getLong("newsAt", 0L) < 10 * 60_000L && _news.value.isNotEmpty()) {
            return Result.success(_news.value)
        }
        return withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val all = coroutineScope {
                News.sources.map { src -> async { runCatching { News.parse(Net.get(src.url), src.name, now) }.getOrNull() } }.map { it.await() }
            }
            val items = all.filterNotNull().flatten()
            if (items.isEmpty()) return@withContext Result.failure(IllegalStateException("Keine News geladen"))
            // Bekannte Artikel behalten ihr erstes Datum (manche Feeds haben keins)
            val seen = _news.value.associate { it.link to it.publishedAt }
            val merged = items.distinctBy { it.link }.map { n -> seen[n.link]?.let { n.copy(publishedAt = minOf(it, n.publishedAt)) } ?: n }
                .sortedByDescending { it.publishedAt }.take(160)
            val arr = JSONArray()
            merged.forEach {
                arr.put(JSONObject().put("t", it.title).put("l", it.link).put("s", it.summary).put("src", it.source).put("at", it.publishedAt).put("img", it.image ?: "").put("d", it.dated))
            }
            cache.edit().putString("news", arr.toString()).putLong("newsAt", now).apply()
            _news.value = merged
            Result.success(merged)
        }
    }

    companion object {
        @Volatile private var instance: F1Store? = null
        fun get(context: Context): F1Store =
            instance ?: synchronized(this) { instance ?: F1Store(context.applicationContext).also { instance = it } }
    }
}
