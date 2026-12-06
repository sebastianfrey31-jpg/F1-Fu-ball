package de.cuzimlion.f1.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

// =====================================================================
// Kalender, Ergebnisse und WM-Stand (Jolpica-F1 – kostenlos, ohne Konto)
// =====================================================================

data class Session(val key: String, val name: String, val time: Long) {
    /** Grobe Dauer für „läuft gerade“. */
    val durationMin: Int get() = when (key) {
        "Race" -> 120
        "Sprint" -> 45
        "FirstPractice", "SecondPractice", "ThirdPractice" -> 60
        else -> 60
    }
    val end: Long get() = time + durationMin * 60_000L
}

data class Race(
    val season: String,
    val round: Int,
    val name: String,
    val officialName: String,
    val circuit: String,
    val locality: String,
    val country: String,
    val sessions: List<Session>,
) {
    val raceTime: Long get() = sessions.lastOrNull { it.key == "Race" }?.time ?: sessions.lastOrNull()?.time ?: 0L
    val start: Long get() = sessions.firstOrNull()?.time ?: raceTime
    val isSprintWeekend: Boolean get() = sessions.any { it.key == "Sprint" }
}

data class DriverStanding(
    val position: Int, val points: String, val wins: Int,
    val name: String, val code: String, val number: String, val team: String, val teamId: String,
)

data class TeamStanding(val position: Int, val points: String, val wins: Int, val name: String, val teamId: String)

data class ResultRow(
    val position: String,
    val driver: String,
    val code: String,
    val number: String,
    val team: String,
    val teamId: String,
    val time: String,
    val points: String,
    val grid: Int,
    val fastest: Boolean = false,
)

data class RaceResults(
    val race: List<ResultRow> = emptyList(),
    val qualifying: List<ResultRow> = emptyList(),
    val sprint: List<ResultRow> = emptyList(),
)

data class F1Season(
    val season: String = "",
    val races: List<Race> = emptyList(),
    val drivers: List<DriverStanding> = emptyList(),
    val teams: List<TeamStanding> = emptyList(),
    val lastRace: Race? = null,
    val lastResults: List<ResultRow> = emptyList(),
    val fetchedAt: Long = 0,
    /** Kalender der nächsten Saison (wird geladen, sobald die aktuelle vorbei ist). */
    val nextSeason: List<Race> = emptyList(),
) {
    val allRaces: List<Race> get() = races + nextSeason

    /** Alle Rennen der aktuellen Saison sind gefahren. */
    fun seasonOver(now: Long = System.currentTimeMillis()) = races.isNotEmpty() && races.last().raceTime + 3 * 3_600_000L < now

    /** Nächstes Wochenende: das erste, dessen Rennen noch nicht (seit 3 Std.) vorbei ist – auch in der nächsten Saison. */
    fun nextRace(now: Long = System.currentTimeMillis()): Race? =
        allRaces.firstOrNull { it.raceTime + 3 * 3_600_000L > now }

    /** Nächste Session (läuft gerade oder kommt als nächstes). */
    fun nextSession(now: Long = System.currentTimeMillis()): Pair<Race, Session>? =
        allRaces.asSequence().flatMap { r -> r.sessions.asSequence().map { r to it } }
            .firstOrNull { it.second.end > now }

    /** Session, die laut Kalender gerade läuft (mit Puffer). */
    fun runningSession(now: Long = System.currentTimeMillis()): Pair<Race, Session>? =
        allRaces.asSequence().flatMap { r -> r.sessions.asSequence().map { r to it } }
            .firstOrNull { now in (it.second.time - 10 * 60_000L)..(it.second.end + 30 * 60_000L) }
}

object Ergast {
    const val BASE = "https://api.jolpi.ca/ergast/f1"

    private val sessionKeys = listOf(
        "FirstPractice" to "1. Training",
        "SecondPractice" to "2. Training",
        "ThirdPractice" to "3. Training",
        "SprintQualifying" to "Sprint-Quali",
        "SprintShootout" to "Sprint-Quali",
        "Sprint" to "Sprint",
        "Qualifying" to "Qualifying",
    )

    fun label(key: String) = sessionKeys.firstOrNull { it.first == key }?.second ?: if (key == "Race") "Rennen" else key

    fun parseSchedule(json: String): List<Race> {
        val races = JSONObject(json).optJSONObject("MRData")?.optJSONObject("RaceTable")?.optJSONArray("Races") ?: return emptyList()
        return races.objects().map { parseRace(it) }
    }

    fun parseRace(r: JSONObject): Race {
        val sessions = sessionKeys.mapNotNull { (key, label) ->
            r.optJSONObject(key)?.let { s -> time(s.optString("date"), s.optString("time"))?.let { Session(key, label, it) } }
        }.distinctBy { it.name } + listOfNotNull(time(r.optString("date"), r.optString("time"))?.let { Session("Race", "Rennen", it) })
        val circuit = r.optJSONObject("Circuit")
        val loc = circuit?.optJSONObject("Location")
        return Race(
            season = r.optString("season"),
            round = r.optString("round").toIntOrNull() ?: 0,
            name = germanRaceName(r.optString("raceName")),
            officialName = r.optString("raceName"),
            circuit = circuit?.optString("circuitName").orEmpty(),
            locality = loc?.optString("locality").orEmpty(),
            country = loc?.optString("country").orEmpty(),
            sessions = sessions.sortedBy { it.time },
        )
    }

    fun parseDrivers(json: String): List<DriverStanding> {
        val list = JSONObject(json).optJSONObject("MRData")?.optJSONObject("StandingsTable")?.optJSONArray("StandingsLists")
            ?.optJSONObject(0)?.optJSONArray("DriverStandings") ?: return emptyList()
        return list.objects().map { d ->
            val driver = d.optJSONObject("Driver")
            val team = d.optJSONArray("Constructors")?.let { a -> a.optJSONObject(a.length() - 1) }
            DriverStanding(
                position = d.optString("position").toIntOrNull() ?: 0,
                points = d.optString("points"),
                wins = d.optString("wins").toIntOrNull() ?: 0,
                name = fullName(driver),
                code = driver?.optString("code").orEmpty(),
                number = driver?.optString("permanentNumber").orEmpty(),
                team = team?.optString("name").orEmpty(),
                teamId = team?.optString("constructorId").orEmpty(),
            )
        }
    }

    fun parseTeams(json: String): List<TeamStanding> {
        val list = JSONObject(json).optJSONObject("MRData")?.optJSONObject("StandingsTable")?.optJSONArray("StandingsLists")
            ?.optJSONObject(0)?.optJSONArray("ConstructorStandings") ?: return emptyList()
        return list.objects().map { t ->
            val c = t.optJSONObject("Constructor")
            TeamStanding(
                position = t.optString("position").toIntOrNull() ?: 0,
                points = t.optString("points"),
                wins = t.optString("wins").toIntOrNull() ?: 0,
                name = c?.optString("name").orEmpty(),
                teamId = c?.optString("constructorId").orEmpty(),
            )
        }
    }

    /** Ergebnisliste (Rennen/Sprint: „Results“/„SprintResults“, Quali: „QualifyingResults“). */
    fun parseResults(json: String, kind: String): Pair<Race?, List<ResultRow>> {
        val r = JSONObject(json).optJSONObject("MRData")?.optJSONObject("RaceTable")?.optJSONArray("Races")?.optJSONObject(0)
            ?: return null to emptyList()
        val key = when (kind) {
            "qualifying" -> "QualifyingResults"
            "sprint" -> "SprintResults"
            else -> "Results"
        }
        val rows = r.optJSONArray(key)?.objects().orEmpty().map { x ->
            val driver = x.optJSONObject("Driver")
            val c = x.optJSONObject("Constructor")
            val time = if (kind == "qualifying") {
                listOf("Q3", "Q2", "Q1").firstNotNullOfOrNull { q -> x.optString(q).takeIf { it.isNotBlank() } } ?: "–"
            } else {
                x.optJSONObject("Time")?.optString("time")?.takeIf { it.isNotBlank() } ?: x.optString("status")
            }
            ResultRow(
                position = x.optString("position"),
                driver = fullName(driver),
                code = driver?.optString("code").orEmpty(),
                number = x.optString("number"),
                team = c?.optString("name").orEmpty(),
                teamId = c?.optString("constructorId").orEmpty(),
                time = time,
                points = x.optString("points"),
                grid = x.optString("grid").toIntOrNull() ?: 0,
                fastest = x.optJSONObject("FastestLap")?.optString("rank") == "1",
            )
        }
        return parseRace(r) to rows
    }

    private fun fullName(d: JSONObject?) =
        listOfNotNull(d?.optString("givenName"), d?.optString("familyName")).filter { it.isNotBlank() }.joinToString(" ")

    fun time(date: String, time: String): Long? {
        if (date.isBlank()) return null
        val t = time.ifBlank { "12:00:00Z" }.let { if (it.endsWith("Z")) it else it + "Z" }
        return runCatching { Instant.parse("${date}T$t").toEpochMilli() }.getOrNull()
    }

    private val countryNames = mapOf(
        "Australian" to "Australien", "Chinese" to "China", "Japanese" to "Japan", "Bahrain" to "Bahrain",
        "Saudi Arabian" to "Saudi-Arabien", "Miami" to "Miami", "Emilia Romagna" to "Emilia-Romagna",
        "Monaco" to "Monaco", "Spanish" to "Spanien", "Barcelona-Catalunya" to "Barcelona", "Canadian" to "Kanada",
        "Austrian" to "Österreich", "British" to "Großbritannien", "Belgian" to "Belgien", "Hungarian" to "Ungarn",
        "Dutch" to "Niederlande", "Italian" to "Italien", "Azerbaijan" to "Aserbaidschan", "Singapore" to "Singapur",
        "United States" to "USA", "Mexico City" to "Mexiko", "São Paulo" to "Brasilien", "Brazilian" to "Brasilien",
        "Las Vegas" to "Las Vegas", "Qatar" to "Katar", "Abu Dhabi" to "Abu Dhabi", "Madrid" to "Madrid",
        "Spanish (Madrid)" to "Madrid", "Malaysian" to "Malaysia", "Malaysia" to "Malaysia", "Portuguese" to "Portugal",
        "Turkish" to "Türkei", "Russian" to "Russland", "Korean" to "Korea", "Indian" to "Indien", "Vietnamese" to "Vietnam",
        "South African" to "Südafrika", "Argentine" to "Argentinien", "German" to "Deutschland", "French" to "Frankreich",
        "Styrian" to "Steiermark", "Tuscan" to "Toskana", "Eifel" to "Eifel", "Sakhir" to "Sakhir", "70th Anniversary" to "70 Jahre",
        "Thai" to "Thailand", "Rwandan" to "Ruanda", "Moroccan" to "Marokko",
    )

    /** „Brazilian Grand Prix“ → „GP Brasilien“ */
    fun germanRaceName(name: String): String {
        // auch „Bahrain Grand Prix in Malaysia“ (Ersatzrennen an anderem Ort)
        Regex("^(.+?) Grand Prix(?: in (.+))?$").find(name.trim())?.let { m ->
            val base = m.groupValues[1].trim()
            val place = m.groupValues[2].trim()
            val gp = "GP " + (countryNames[base] ?: base)
            return if (place.isBlank()) gp else "$gp (in ${countryNames[place] ?: germanCountry(place)})"
        }
        return name
    }

    private fun germanCountry(c: String) = mapOf(
        "Malaysia" to "Malaysia", "Portugal" to "Portugal", "Turkey" to "Türkei", "Germany" to "Deutschland", "France" to "Frankreich",
        "Bahrain" to "Bahrain", "Saudi Arabia" to "Saudi-Arabien", "Italy" to "Italien", "Spain" to "Spanien",
    )[c] ?: c
}

/** Teamfarben (Ergast-IDs und Live-Teamnamen). */
fun teamArgb(teamIdOrName: String): Long {
    val t = teamIdOrName.lowercase()
    return when {
        "red_bull" in t || "red bull" in t -> 0xFF3671C6
        "ferrari" in t -> 0xFFE8002D
        "mercedes" in t -> 0xFF27F4D2
        "mclaren" in t -> 0xFFFF8000
        "aston" in t -> 0xFF229971
        "alpine" in t -> 0xFFFF87BC
        "williams" in t -> 0xFF64C4FF
        "rb" == t || "racing bulls" in t || "rb f1" in t || "visa" in t || "alphatauri" in t -> 0xFF6692FF
        "sauber" in t || "kick" in t || "audi" in t -> 0xFF52E252
        "haas" in t -> 0xFFB6BABD
        "cadillac" in t -> 0xFFC0A062
        else -> 0xFF949BA4
    }
}

internal fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }
