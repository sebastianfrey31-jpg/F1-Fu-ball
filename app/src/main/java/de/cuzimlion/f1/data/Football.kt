package de.cuzimlion.f1.data

import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

// =====================================================================
// Fußball: Bundesliga, Champions League, DFB-Pokal (ESPN – frei, ohne Konto)
// =====================================================================

enum class Comp(val slug: String, val label: String, val short: String, val argb: Long, val hasTable: Boolean) {
    BL("ger.1", "Bundesliga", "BL", 0xFFD20515, true),
    CL("uefa.champions", "Champions League", "CL", 0xFF3D6BFF, true),
    POKAL("ger.dfb_pokal", "DFB-Pokal", "Pokal", 0xFF22A35A, false);

    companion object {
        fun of(name: String?) = entries.firstOrNull { it.name == name }
    }
}

data class Team(
    val id: String,
    val name: String,
    val short: String,
    val abbr: String,
    val logo: String,
    val argb: Long,
)

data class MatchEvent(
    val minute: String,
    val teamId: String,
    val player: String,
    /** goal, own, pen, red */
    val kind: String,
)

data class Match(
    val id: String,
    val comp: Comp,
    val time: Long,
    val home: Team,
    val away: Team,
    val homeScore: Int?,
    val awayScore: Int?,
    /** pre, in, post */
    val state: String,
    val clock: String,
    val detail: String,
    val statusName: String,
    val venue: String,
    val events: List<MatchEvent> = emptyList(),
    /** Sieger laut ESPN (wichtig bei Elfmeterschießen). */
    val winnerId: String? = null,
) {
    val isLive get() = state == "in"
    val isOver get() = state == "post"
    val isCancelled get() = statusName.contains("POSTPONED") || statusName.contains("CANCELED") || statusName.contains("CANCELLED")
    val hasScore get() = homeScore != null && awayScore != null && state != "pre"
    fun involves(teamId: String) = home.id == teamId || away.id == teamId

    /** „2:1“ oder „–:–“ */
    val score get() = if (hasScore) "$homeScore:$awayScore" else "–:–"

    /** Minute bzw. Status während des Spiels: „67'“, „HZ“ */
    val liveLabel: String get() = when {
        statusName.contains("HALFTIME") -> "HZ"
        statusName.contains("PENALT") || statusName.contains("SHOOTOUT") -> "Elfm."
        statusName.contains("EXTRA") || statusName.contains("OVERTIME") -> clock.ifBlank { "Verl." }
        else -> clock.ifBlank { "live" }
    }

    /** Ergebnis aus Sicht von [teamId]: S, U, N (null wenn nicht vorbei). */
    fun resultFor(teamId: String): Char? {
        if (!isOver || !hasScore || isCancelled) return null
        val mine = if (home.id == teamId) homeScore!! else awayScore!!
        val other = if (home.id == teamId) awayScore!! else homeScore!!
        return when {
            mine > other -> 'S'
            mine < other -> 'N'
            // Pokal: Elfmeterschießen – ESPN markiert den Sieger
            winnerId != null -> if (winnerId == teamId) 'S' else 'N'
            else -> 'U'
        }
    }
}

data class TableRow(
    val rank: Int,
    val team: Team,
    val played: Int,
    val won: Int,
    val draw: Int,
    val lost: Int,
    val goalsFor: Int,
    val goalsAgainst: Int,
    val diff: Int,
    val points: Int,
    val noteArgb: Long?,
    val note: String,
)

data class FootballData(
    val matches: List<Match> = emptyList(),
    val tables: Map<Comp, List<TableRow>> = emptyMap(),
    val fetchedAt: Long = 0,
) {
    fun team(teamId: String = Espn.BAYERN) = matches.filter { it.involves(teamId) && !it.isCancelled }

    /** Läuft gerade oder kommt als nächstes. */
    fun nextFor(teamId: String = Espn.BAYERN, now: Long = System.currentTimeMillis()): Match? =
        team(teamId).firstOrNull { it.isLive } ?: team(teamId).firstOrNull { !it.isOver && it.time + 3 * 3_600_000L > now }

    fun lastFor(teamId: String = Espn.BAYERN): List<Match> = team(teamId).filter { it.isOver }.reversed()

    fun liveFor(teamId: String = Espn.BAYERN) = team(teamId).firstOrNull { it.isLive }

    fun anyLive() = matches.any { it.isLive }

    fun match(id: String) = matches.firstOrNull { it.id == id }

    /** Platz von [teamId] in der Bundesliga. */
    fun rankOf(teamId: String = Espn.BAYERN, comp: Comp = Comp.BL) = tables[comp]?.firstOrNull { it.team.id == teamId }
}

data class StatLine(val label: String, val home: String, val away: String)

data class Player(val name: String, val jersey: String, val pos: String, val subIn: Boolean, val subOut: Boolean)

data class Lineup(val teamId: String, val formation: String, val starters: List<Player>, val bench: List<Player>)

data class MatchDetails(val stats: List<StatLine>, val lineups: List<Lineup>, val odds: Triple<Double, Double, Double>? = null)

data class Scorer(val rank: Int, val name: String, val teamId: String, val team: String, val goals: Int, val games: Int, val assists: Int)

object Espn {
    const val BAYERN = "132"
    private const val SITE = "https://site.api.espn.com/apis/site/v2/sports/soccer"
    private const val V2 = "https://site.api.espn.com/apis/v2/sports/soccer"
    private val day = DateTimeFormatter.ofPattern("yyyyMMdd")

    private val monthFmt = DateTimeFormatter.ofPattern("yyyyMM")

    /** Monate, die geladen werden: von vor 3 Wochen bis in 11 Wochen (reicht über die Winterpause). */
    fun months(now: Long = System.currentTimeMillis(), back: Long = 21, ahead: Long = 77): List<String> {
        val today = Instant.ofEpochMilli(now).atZone(ZoneOffset.UTC).toLocalDate()
        var m = today.minusDays(back).withDayOfMonth(1)
        val end = today.plusDays(ahead)
        val out = ArrayList<String>()
        while (!m.isAfter(end)) { out += m.format(monthFmt); m = m.plusMonths(1) }
        return out
    }

    fun currentMonth(now: Long = System.currentTimeMillis()): String =
        Instant.ofEpochMilli(now).atZone(ZoneOffset.UTC).toLocalDate().format(monthFmt)

    /** ESPN nimmt keine Datumsbereiche mehr, aber ganze Monate (yyyyMM) oder einzelne Tage. */
    fun monthUrl(comp: Comp, month: String) = "$SITE/${comp.slug}/scoreboard?dates=$month&limit=500"

    /** Nur heute – für den schnellen Live-Abruf. */
    fun todayUrl(comp: Comp, now: Long = System.currentTimeMillis()): String {
        val today: LocalDate = Instant.ofEpochMilli(now).atZone(ZoneOffset.UTC).toLocalDate()
        return "$SITE/${comp.slug}/scoreboard?dates=${today.format(day)}"
    }

    fun teamScheduleUrl(comp: Comp, teamId: String, fixture: Boolean) =
        "$SITE/${comp.slug}/teams/$teamId/schedule" + if (fixture) "?fixture=true" else ""

    fun summaryUrl(comp: Comp, id: String) = "$SITE/${comp.slug}/summary?event=$id"

    fun leadersUrl(comp: Comp) = "$SITE/${comp.slug}/statistics"

    // ---------------- Spiel-Details ----------------

    private val statOrder = listOf(
        "possessionPct" to "Ballbesitz", "totalShots" to "Schüsse", "shotsOnTarget" to "Aufs Tor",
        "wonCorners" to "Ecken", "accuratePasses" to "Angekommene Pässe", "foulsCommitted" to "Fouls",
        "yellowCards" to "Gelbe Karten", "redCards" to "Rote Karten", "offsides" to "Abseits", "saves" to "Paraden",
    )

    fun parseSummary(json: String, homeId: String): MatchDetails {
        val root = JSONObject(json)
        val teams = root.optJSONObject("boxscore")?.optJSONArray("teams")?.objects().orEmpty()
        fun statsOf(t: JSONObject?) = t?.optJSONArray("statistics")?.objects().orEmpty().associate { it.optString("name") to it.optString("displayValue") }
        val home = statsOf(teams.firstOrNull { it.optJSONObject("team")?.optString("id") == homeId } ?: teams.getOrNull(0))
        val away = statsOf(teams.firstOrNull { it.optJSONObject("team")?.optString("id") != homeId } ?: teams.getOrNull(1))
        // Vor dem Spiel liefert ESPN Saisonwerte – die zeigen wir nicht als Spielstatistik
        val stats = if ("possessionPct" !in home && "totalShots" !in home) emptyList() else statOrder.mapNotNull { (k, l) ->
            val h = home[k]; val a = away[k]
            if (h == null || a == null) null else StatLine(l, if (k == "possessionPct") "$h %" else h, if (k == "possessionPct") "$a %" else a)
        }
        val lineups = root.optJSONArray("rosters")?.objects().orEmpty().mapNotNull { r ->
            val players = r.optJSONArray("roster")?.objects().orEmpty().map { p ->
                val a = p.optJSONObject("athlete")
                Player(
                    name = a?.optString("shortName").orEmpty().ifBlank { a?.optString("displayName").orEmpty() },
                    jersey = p.optString("jersey").ifBlank { a?.optString("jersey").orEmpty() },
                    pos = p.optJSONObject("position")?.optString("abbreviation").orEmpty(),
                    subIn = p.optBoolean("subbedIn"),
                    subOut = p.optBoolean("subbedOut"),
                ) to p.optBoolean("starter")
            }
            if (players.isEmpty()) null else Lineup(
                teamId = r.optJSONObject("team")?.optString("id").orEmpty(),
                formation = r.optString("formation"),
                starters = players.filter { it.second }.map { it.first },
                bench = players.filter { !it.second }.map { it.first },
            )
        }.sortedBy { if (it.teamId == homeId) 0 else 1 }
        return MatchDetails(stats, lineups, Predictor.parseOdds(json))
    }

    // ---------------- Torjäger ----------------

    fun parseScorers(json: String): List<Scorer> {
        val cats = JSONObject(json).optJSONArray("stats")?.objects().orEmpty()
        val goals = cats.firstOrNull { it.optString("name") == "goalsLeaders" } ?: return emptyList()
        val list = goals.optJSONArray("leaders")?.objects().orEmpty().mapNotNull { l ->
            val a = l.optJSONObject("athlete") ?: return@mapNotNull null
            val team = a.optJSONObject("team")
            val short = l.optString("shortDisplayValue")
            fun grab(key: String) = Regex("$key: ?(\\d+)").find(short)?.groupValues?.get(1)?.toIntOrNull()
            val stats = a.optJSONArray("statistics")?.objects().orEmpty().associate { it.optString("name") to it.optString("value").toDoubleOrNull()?.toInt() }
            Scorer(
                rank = 0,
                name = a.optString("displayName"),
                teamId = team?.optString("id").orEmpty(),
                team = team?.optString("abbreviation").orEmpty().let { if (team?.optString("id") == BAYERN) "FCB" else it },
                goals = l.optString("value").toDoubleOrNull()?.toInt() ?: grab("G") ?: 0,
                games = stats["appearances"] ?: grab("M") ?: 0,
                assists = stats["goalAssists"] ?: grab("A") ?: 0,
            )
        }.sortedByDescending { it.goals }
        // Gleiche Toranzahl = gleicher Platz
        return list.mapIndexed { i, s -> s.copy(rank = if (i > 0 && list[i - 1].goals == s.goals) -1 else i + 1) }
            .let { l -> var last = 1; l.map { if (it.rank == -1) it.copy(rank = last) else { last = it.rank; it } } }
    }

    fun standingsUrl(comp: Comp) = "$V2/${comp.slug}/standings"

    fun logoUrl(teamId: String, px: Int = 96) =
        "https://a.espncdn.com/combiner/i?img=/i/teamlogos/soccer/500/$teamId.png&h=$px&w=$px"

    // ---------------- Spiele ----------------

    fun parseScoreboard(json: String, comp: Comp): List<Match> {
        val events = JSONObject(json).optJSONArray("events") ?: return emptyList()
        return events.objects().mapNotNull { runCatching { parseEvent(it, comp) }.getOrNull() }
    }

    fun parseEvent(e: JSONObject, comp: Comp): Match? {
        val c = e.optJSONArray("competitions")?.optJSONObject(0) ?: return null
        val competitors = c.optJSONArray("competitors")?.objects().orEmpty()
        val homeC = competitors.firstOrNull { it.optString("homeAway") == "home" } ?: competitors.getOrNull(0) ?: return null
        val awayC = competitors.firstOrNull { it.optString("homeAway") == "away" } ?: competitors.getOrNull(1) ?: return null
        val status = e.optJSONObject("status") ?: c.optJSONObject("status")
        val type = status?.optJSONObject("type")
        val state = type?.optString("state").orEmpty().ifBlank { "pre" }
        val home = parseTeam(homeC.optJSONObject("team"))
        val away = parseTeam(awayC.optJSONObject("team"))
        val events = c.optJSONArray("details")?.objects().orEmpty().mapNotNull { d -> parseDetail(d) }
        return Match(
            id = e.optString("id"),
            comp = comp,
            time = parseTime(e.optString("date")) ?: return null,
            home = home,
            away = away,
            homeScore = score(homeC),
            awayScore = score(awayC),
            state = state,
            clock = status?.optString("displayClock").orEmpty().let { if (state == "in") it else "" },
            detail = type?.optString("shortDetail").orEmpty(),
            statusName = type?.optString("name").orEmpty(),
            venue = c.optJSONObject("venue")?.optString("fullName").orEmpty()
                .ifBlank { e.optJSONObject("venue")?.optString("displayName").orEmpty() },
            events = events,
            winnerId = competitors.firstOrNull { it.optBoolean("winner") }?.optJSONObject("team")?.optString("id"),
        )
    }

    private fun parseDetail(d: JSONObject): MatchEvent? {
        val text = d.optJSONObject("type")?.optString("text").orEmpty().lowercase()
        val kind = when {
            d.optBoolean("ownGoal") || "own goal" in text || "eigentor" in text -> "own"
            d.optBoolean("redCard") || "red card" in text || "rote karte" in text -> "red"
            d.optBoolean("penaltyKick") && d.optBoolean("scoringPlay") -> "pen"
            d.optBoolean("scoringPlay") || text.startsWith("goal") || text.startsWith("tor") -> "goal"
            else -> return null
        }
        if ("missed" in text || "saved" in text || "shootout" in text) return null
        val player = d.optJSONArray("athletesInvolved")?.optJSONObject(0)?.let {
            it.optString("shortName").ifBlank { it.optString("displayName") }
        }.orEmpty()
        return MatchEvent(
            minute = d.optJSONObject("clock")?.optString("displayValue").orEmpty(),
            teamId = d.optJSONObject("team")?.optString("id").orEmpty(),
            player = player,
            kind = kind,
        )
    }

    private fun score(c: JSONObject): Int? {
        val s = c.opt("score") ?: return null
        val txt = if (s is JSONObject) s.optString("displayValue") else s.toString()
        return txt.trim().toIntOrNull() ?: txt.toDoubleOrNull()?.toInt()
    }

    fun parseTeam(t: JSONObject?): Team {
        val id = t?.optString("id").orEmpty()
        val display = t?.optString("displayName").orEmpty()
        val logo = t?.optString("logo").orEmpty().ifBlank {
            t?.optJSONArray("logos")?.optJSONObject(0)?.optString("href").orEmpty()
        }
        val name = germanTeam(display)
        return Team(
            id = id,
            name = name,
            short = germanShort(t?.optString("shortDisplayName").orEmpty().ifBlank { display }, name),
            abbr = germanAbbr(t?.optString("abbreviation").orEmpty(), id),
            logo = logo,
            argb = t?.optString("color")?.let { hex -> hex.toLongOrNull(16)?.let { 0xFF000000 or it } } ?: 0xFF949BA4,
        )
    }

    // ---------------- Tabellen ----------------

    fun parseStandings(json: String): List<TableRow> {
        val root = JSONObject(json)
        val groups = root.optJSONArray("children")?.objects().orEmpty().ifEmpty { listOf(root) }
        val entries = groups.flatMap { g -> g.optJSONObject("standings")?.optJSONArray("entries")?.objects().orEmpty() }
        return entries.map { e ->
            val stats = e.optJSONArray("stats")?.objects().orEmpty().associate { it.optString("name") to it }
            fun n(vararg keys: String) = keys.firstNotNullOfOrNull { k -> stats[k]?.let { it.optString("value").toDoubleOrNull()?.toInt() } } ?: 0
            val note = e.optJSONObject("note")
            TableRow(
                rank = n("rank"),
                team = parseTeam(e.optJSONObject("team")),
                played = n("gamesPlayed"),
                won = n("wins"),
                draw = n("ties", "draws"),
                lost = n("losses"),
                goalsFor = n("pointsFor", "goalsFor"),
                goalsAgainst = n("pointsAgainst", "goalsAgainst"),
                diff = n("pointDifferential", "goalDifference"),
                points = n("points"),
                noteArgb = note?.optString("color")?.removePrefix("#")?.toLongOrNull(16)?.let { 0xFF000000 or it },
                note = germanNote(note?.optString("description").orEmpty()),
            )
        }.sortedBy { if (it.rank == 0) 999 else it.rank }
    }

    // ---------------- Hilfen ----------------

    fun parseTime(s: String): Long? {
        if (s.isBlank()) return null
        val t = if (s.length == 17 && s.endsWith("Z")) s.dropLast(1) + ":00Z" else s // „2026-12-04T19:30Z“
        return runCatching { Instant.parse(t).toEpochMilli() }.getOrNull()
    }

    private val teamNames = mapOf(
        "Bayern Munich" to "FC Bayern", "Bayern München" to "FC Bayern",
        "Cologne" to "1. FC Köln", "FC Cologne" to "1. FC Köln", "1. FC Cologne" to "1. FC Köln",
        "Borussia Monchengladbach" to "Borussia Mönchengladbach",
        "Mainz" to "Mainz 05", "FSV Mainz 05" to "Mainz 05", "1. FSV Mainz 05" to "Mainz 05",
        "TSG Hoffenheim" to "TSG Hoffenheim", "1899 Hoffenheim" to "TSG Hoffenheim",
        "Hamburg SV" to "Hamburger SV", "Nuremberg" to "1. FC Nürnberg",
        "Internazionale" to "Inter Mailand", "AC Milan" to "AC Mailand", "Napoli" to "SSC Neapel",
        "Juventus" to "Juventus Turin", "Sporting CP" to "Sporting Lissabon", "Benfica" to "Benfica Lissabon",
        "Atletico Madrid" to "Atlético Madrid", "Barcelona" to "FC Barcelona", "Copenhagen" to "FC Kopenhagen",
        "Club Brugge" to "FC Brügge", "Red Bull Salzburg" to "RB Salzburg", "Slavia Prague" to "Slavia Prag",
        "Sparta Prague" to "Sparta Prag", "Bodo/Glimt" to "Bodø/Glimt", "Galatasaray" to "Galatasaray",
        "Olympiacos" to "Olympiakos Piräus", "Paris Saint-Germain" to "Paris Saint-Germain",
    )

    fun germanTeam(name: String) = teamNames[name] ?: name

    private val shortNames = mapOf(
        "Slavia Prague" to "Slavia Prag", "Sparta Prague" to "Sparta Prag", "AEK Athens" to "AEK Athen", "Sporting CP" to "Sporting",
        "Napoli" to "Neapel", "Bodo/Glimt" to "Bodø/Glimt", "Copenhagen" to "Kopenhagen", "FC Copenhagen" to "Kopenhagen",
        "Club Brugge" to "Brügge", "Red Bull Salzburg" to "Salzburg", "Olympiacos" to "Olympiakos", "Atletico Madrid" to "Atlético",
        "Atlético Madrid" to "Atlético", "PSV Eindhoven" to "PSV", "Juventus" to "Juventus", "Union St.-Gilloise" to "Union SG",
        "Bayer Leverkusen" to "Leverkusen", "Eintracht Frankfurt" to "Frankfurt", "Borussia Dortmund" to "Dortmund",
        "Paris Saint-Germain" to "Paris SG", "Hamburg SV" to "Hamburg", "Hamburger SV" to "Hamburg", "Nuremberg" to "Nürnberg",
    )

    private fun germanShort(short: String, german: String) = shortNames[short] ?: when {
        german == "FC Bayern" -> "Bayern"
        short == "Cologne" -> "Köln"
        short == "M'gladbach" || short == "Monchengladbach" -> "Gladbach"
        short == "Inter" || short == "Internazionale" -> "Inter"
        short == "AC Milan" -> "Milan"
        else -> short
    }

    private fun germanAbbr(abbr: String, id: String) = if (id == BAYERN) "FCB" else abbr

    private fun germanNote(s: String): String {
        val l = s.lowercase()
        return when {
            l.isBlank() -> ""
            "champions league" in l && "qualif" in l -> "CL-Quali"
            "champions league" in l -> "Champions League"
            "europa league" in l -> "Europa League"
            "conference" in l -> "Conference League"
            "relegation" in l && "playoff" in l -> "Relegation"
            "relegation" in l -> "Abstieg"
            "round of 16" in l || "last 16" in l -> "Achtelfinale"
            "knockout" in l || "play-off" in l || "playoff" in l -> "Play-offs"
            "eliminat" in l -> "Ausgeschieden"
            else -> s
        }
    }
}
