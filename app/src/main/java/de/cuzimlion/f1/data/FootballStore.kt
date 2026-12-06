package de.cuzimlion.f1.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File

/** Lädt Spiele und Tabellen und speichert sie als Dateien (offline sofort da). */
class FootballStore private constructor(private val context: Context) {
    private val dir = File(context.filesDir, "football").apply { mkdirs() }
    private val mutex = Mutex()

    private val _data = MutableStateFlow(load())
    val data: StateFlow<FootballData> = _data.asStateFlow()

    private fun file(key: String) = File(dir, "$key.json")

    private fun monthFiles(c: Comp) = dir.listFiles { f -> f.name.startsWith("games_${c.name}_") }.orEmpty().toList()

    private fun load(): FootballData = runCatching {
        val keep = Espn.months().toSet()
        val matches = Comp.entries.flatMap { c ->
            monthFiles(c).filter { it.name.removePrefix("games_${c.name}_").removeSuffix(".json") in keep }
                .flatMap { f -> runCatching { Espn.parseScoreboard(f.readText(), c) }.getOrNull().orEmpty() }
        }
        val tables = Comp.entries.filter { it.hasTable }.mapNotNull { c ->
            file("table_${c.name}").takeIf { it.exists() }?.readText()?.let { raw ->
                runCatching { Espn.parseStandings(raw) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { c to it }
            }
        }.toMap()
        FootballData(sort(matches), tables, file("fetched").takeIf { it.exists() }?.lastModified() ?: 0L)
    }.getOrDefault(FootballData())

    private fun sort(list: List<Match>) = list.distinctBy { it.id }.sortedWith(compareBy({ it.time }, { it.comp.ordinal }))

    /** Muss dieser Monat neu geladen werden? Aktueller Monat immer, andere seltener. */
    private fun stale(c: Comp, month: String, now: Long, force: Boolean): Boolean {
        val f = file("games_${c.name}_$month")
        if (!f.exists()) return true
        val age = now - f.lastModified()
        val cur = Espn.currentMonth(now)
        return when {
            month == cur -> true
            month < cur -> age > 12 * 3_600_000L
            else -> age > (if (force) 30 * 60_000L else 3 * 3_600_000L)
        }
    }

    /**
     * Alles neu laden. Normal höchstens alle 5 Minuten, während ein Spiel läuft alle 30 Sekunden.
     * [quick] lädt nur die heutigen Spiele (für den Live-Ticker).
     */
    suspend fun refresh(force: Boolean = false, quick: Boolean = false): Result<FootballData> = mutex.withLock {
        val cur = _data.value
        val age = System.currentTimeMillis() - cur.fetchedAt
        val limit = if (cur.anyLive()) 30_000L else 5 * 60_000L
        if (!force && cur.matches.isNotEmpty() && age < limit) return@withLock Result.success(cur)
        if (quick && cur.matches.isNotEmpty()) return@withLock refreshToday(cur)
        runCatching {
            val now = System.currentTimeMillis()
            val months = Espn.months(now)
            val ok = withContext(Dispatchers.IO) {
                coroutineScope {
                    val games = Comp.entries.flatMap { c -> months.filter { stale(c, it, now, force) }.map { m -> Triple(c, m, async {
                        runCatching { Net.get(Espn.monthUrl(c, m)) }.getOrNull()
                    }) } }
                    val tables = Comp.entries.filter { it.hasTable }.associateWith { c -> async { runCatching { Net.get(Espn.standingsUrl(c)) }.getOrNull() } }
                    var any = games.isEmpty()
                    games.forEach { (c, m, d) ->
                        val txt = d.await() ?: return@forEach
                        if (runCatching { Espn.parseScoreboard(txt, c) }.isSuccess) { file("games_${c.name}_$m").writeText(txt); any = true }
                    }
                    tables.forEach { (c, d) ->
                        val txt = d.await() ?: return@forEach
                        if (runCatching { Espn.parseStandings(txt) }.getOrNull().orEmpty().isNotEmpty()) { file("table_${c.name}").writeText(txt); any = true }
                    }
                    // Alte Monate aufräumen
                    Comp.entries.forEach { c -> monthFiles(c).filter { it.name.removePrefix("games_${c.name}_").removeSuffix(".json") !in months }.forEach { it.delete() } }
                    any
                }
            }
            if (!ok) error("Keine Verbindung")
            file("fetched").writeText(now.toString())
            load().copy(fetchedAt = now).also { _data.value = it; withContext(Dispatchers.IO) { runCatching { TipBook(context).update(it) } } }
        }
    }

    /** Nur heutige Spiele neu holen und in den Bestand einsetzen. */
    private suspend fun refreshToday(cur: FootballData): Result<FootballData> = runCatching {
        val now = System.currentTimeMillis()
        val comps = cur.matches.filter { kotlin.math.abs(it.time - now) < 36 * 3_600_000L }.map { it.comp }.distinct()
            .ifEmpty { return@runCatching cur }
        val fresh = withContext(Dispatchers.IO) {
            coroutineScope {
                comps.map { c -> async { runCatching { Espn.parseScoreboard(Net.get(Espn.todayUrl(c, now)), c) }.getOrNull() } }.map { it.await() }
            }
        }.filterNotNull().flatten()
        if (fresh.isEmpty()) error("Keine Verbindung")
        val byId = fresh.associateBy { it.id }
        val merged = cur.matches.map { byId[it.id] ?: it } + fresh.filter { f -> cur.matches.none { it.id == f.id } }
        FootballData(sort(merged), cur.tables, now).also { _data.value = it; withContext(Dispatchers.IO) { runCatching { TipBook(context).update(it) } } }
    }

    private val details = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, MatchDetails>>()

    /** Statistik und Aufstellung eines Spiels (live: alle 40 Sek. neu). */
    suspend fun details(m: Match, force: Boolean = false): MatchDetails? {
        val cached = details[m.id]
        val maxAge = if (m.isLive) 40_000L else if (m.isOver) 6 * 3_600_000L else 15 * 60_000L
        if (!force && cached != null && System.currentTimeMillis() - cached.first < maxAge) return cached.second
        val d = withContext(Dispatchers.IO) {
            runCatching { Espn.parseSummary(Net.get(Espn.summaryUrl(m.comp, m.id)), m.home.id) }.getOrNull()
        } ?: return cached?.second
        details[m.id] = System.currentTimeMillis() to d
        return d
    }

    /** Torjäger-Liste (alle 6 Stunden neu, sonst aus der Datei). */
    suspend fun scorers(comp: Comp, force: Boolean = false): List<Scorer> = withContext(Dispatchers.IO) {
        val f = file("scorers_${comp.name}")
        val fresh = f.exists() && System.currentTimeMillis() - f.lastModified() < 6 * 3_600_000L
        if (!force && fresh) runCatching { Espn.parseScorers(f.readText()) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { return@withContext it }
        val txt = runCatching { Net.get(Espn.leadersUrl(comp)) }.getOrNull()
        val parsed = txt?.let { runCatching { Espn.parseScorers(it) }.getOrNull() }.orEmpty()
        if (parsed.isNotEmpty()) { f.writeText(txt!!); parsed }
        else runCatching { Espn.parseScorers(f.readText()) }.getOrNull().orEmpty()
    }

    /**
     * Alle Bayern-Spiele der Saison (Ergebnisse + kommende) über den Team-Spielplan von ESPN.
     * Wird alle 6 Stunden neu geladen; laufende/aktuelle Spiele kommen aus dem normalen Bestand.
     */
    suspend fun season(force: Boolean = false): List<Match> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val all = Comp.entries.flatMap { c ->
            listOf(false, true).flatMap { fixture ->
                val f = file("season_${c.name}_${if (fixture) "next" else "past"}")
                val fresh = f.exists() && now - f.lastModified() < 6 * 3_600_000L
                val txt = if (!force && fresh) f.readText() else runCatching { Net.get(Espn.teamScheduleUrl(c, Espn.BAYERN, fixture)) }.getOrNull()
                    ?.also { runCatching { f.writeText(it) } } ?: (if (f.exists()) f.readText() else null)
                txt?.let { runCatching { Espn.parseScoreboard(it, c) }.getOrNull() }.orEmpty()
            }
        }
        val current = _data.value.matches.associateBy { it.id }
        sort((all.map { current[it.id] ?: it } + _data.value.team().filter { m -> all.none { it.id == m.id } })
            .filter { it.involves(Espn.BAYERN) && !it.isCancelled })
    }

    /**
     * Ausfälle für Bayerns nächstes Spiel [next]: Sperren aus den Karten aller beendeten Saisonspiele
     * (Spielseiten werden einmal geladen und dauerhaft gespeichert), dazu Verletzungs-Meldungen von kicker.
     */
    suspend fun availability(next: Match, news: List<NewsItem>): Availability = withContext(Dispatchers.IO) {
        val past = season().filter { it.isOver && it.hasScore && it.time < next.time }
        val history = coroutineScope {
            past.map { m ->
                async {
                    val f = file("sum_${m.id}")
                    val txt = if (f.exists()) f.readText() else runCatching { Net.get(Espn.summaryUrl(m.comp, m.id)) }.getOrNull()?.also { runCatching { f.writeText(it) } }
                    txt?.let { m to runCatching { Absences.parseCards(it, Espn.BAYERN) }.getOrDefault(emptyList()) }
                }
            }.mapNotNull { it.await() }
        }.sortedBy { it.first.time }
        val (sus, risk) = Absences.compute(next, history)
        Availability(sus, risk, Absences.injuryNews(news), history.size)
    }

    /** Nur für Tests: Daten direkt setzen. */
    fun setForTest(d: FootballData) { _data.value = d }

    companion object {
        @Volatile private var instance: FootballStore? = null
        fun get(context: Context): FootballStore =
            instance ?: synchronized(this) { instance ?: FootballStore(context.applicationContext).also { instance = it } }
    }
}

/** Vereinslogos: klein geladen, im Speicher und auf der Platte zwischengespeichert. */
object Logos {
    private val mem = LruCache<String, Bitmap>(80)

    fun cached(teamId: String): Bitmap? = mem.get(teamId)

    suspend fun get(context: Context, teamId: String): Bitmap? {
        if (teamId.isBlank()) return null
        mem.get(teamId)?.let { return it }
        return withContext(Dispatchers.IO) {
            val f = File(File(context.cacheDir, "logos").apply { mkdirs() }, "$teamId.png")
            val bytes = if (f.exists() && f.length() > 0 && System.currentTimeMillis() - f.lastModified() < 30L * 86_400_000L) f.readBytes()
            else runCatching {
                val req = Request.Builder().url(Espn.logoUrl(teamId)).header("User-Agent", "Mozilla/5.0 (Linux; Android 14) F1-App").build()
                Net.http.newCall(req).execute().use { r -> if (r.isSuccessful) r.body?.bytes() else null }
            }.getOrNull()?.also { runCatching { f.writeBytes(it) } } ?: (if (f.exists()) f.readBytes() else null)
            bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }?.also { mem.put(teamId, it) }
        }
    }
}
