package de.cuzimlion.f1.data

import org.json.JSONObject

/** Karten eines Spielers in einem Spiel. */
data class Cards(val player: String, val yellow: Int, val red: Int)

/** Ein Ausfall oder eine Warnung für das nächste Spiel. */
data class Absence(val player: String, val reason: String, val comp: Comp?, val kind: Kind) {
    enum class Kind { SUSPENDED, AT_RISK }
}

data class Availability(
    val suspended: List<Absence> = emptyList(),
    val atRisk: List<Absence> = emptyList(),
    val injuryNews: List<NewsItem> = emptyList(),
    val checkedGames: Int = 0,
)

object Absences {
    /** Gelbsperre: Bundesliga nach 5/10/15 Gelben, Champions League nach 3/5/7, Pokal nur Rot. */
    fun banAfter(comp: Comp, yellows: Int): Boolean = when (comp) {
        Comp.BL -> yellows > 0 && yellows % 5 == 0
        Comp.CL -> yellows >= 3 && yellows % 2 == 1
        Comp.POKAL -> false
    }

    fun atRisk(comp: Comp, yellows: Int): Boolean = when (comp) {
        Comp.BL -> yellows % 5 == 4
        Comp.CL -> yellows >= 2 && yellows % 2 == 0
        Comp.POKAL -> false
    }

    /** Karten der Spieler von [teamId] aus einer ESPN-Spielseite (Kader-Statistik und Ereignisse). */
    fun parseCards(json: String, teamId: String): List<Cards> {
        val root = JSONObject(json)
        val byPlayer = HashMap<String, IntArray>()
        // 1) Kader mit Statistik pro Spieler
        root.optJSONArray("rosters")?.objects().orEmpty()
            .filter { it.optJSONObject("team")?.optString("id") == teamId }
            .flatMap { it.optJSONArray("roster")?.objects().orEmpty() }
            .forEach { p ->
                val a = p.optJSONObject("athlete") ?: return@forEach
                val name = a.optString("displayName").ifBlank { a.optString("shortName") }
                val stats = p.optJSONArray("stats")?.objects().orEmpty().associate { it.optString("name") to (it.optString("value").toDoubleOrNull()?.toInt() ?: 0) }
                val y = stats["yellowCards"] ?: 0; val r = stats["redCards"] ?: 0
                if (y > 0 || r > 0) byPlayer[name] = intArrayOf(y, r)
            }
        // 2) Ereignisse (falls die Statistik fehlt)
        val events = (root.optJSONObject("header")?.optJSONArray("competitions")?.optJSONObject(0)?.optJSONArray("details")?.objects().orEmpty()) +
            root.optJSONArray("keyEvents")?.objects().orEmpty()
        val fromEvents = HashMap<String, IntArray>()
        events.forEach { d ->
            val team = d.optJSONObject("team")?.optString("id")
            if (team != teamId) return@forEach
            val text = d.optJSONObject("type")?.optString("text").orEmpty().lowercase()
            val yellow = d.optBoolean("yellowCard") || "yellow card" in text
            val red = d.optBoolean("redCard") || "red card" in text
            if (!yellow && !red) return@forEach
            val name = (d.optJSONArray("athletesInvolved") ?: d.optJSONArray("participants"))?.optJSONObject(0)?.let {
                (it.optJSONObject("athlete") ?: it).optString("displayName")
            }.orEmpty()
            if (name.isBlank()) return@forEach
            val arr = fromEvents.getOrPut(name) { intArrayOf(0, 0) }
            if (red) arr[1]++ else arr[0]++
        }
        // keyEvents und details können dasselbe doppelt enthalten → je Spieler höchstens 2 Gelbe / 1 Rot
        fromEvents.forEach { (n, a) ->
            val y = a[0].coerceAtMost(2); val r = a[1].coerceAtMost(1)
            val cur = byPlayer[n]
            if (cur == null) byPlayer[n] = intArrayOf(y, r) else { cur[0] = maxOf(cur[0], y); cur[1] = maxOf(cur[1], r) }
        }
        return byPlayer.map { (n, a) -> Cards(n, a[0], a[1]) }
    }

    /**
     * Wer fehlt im nächsten Spiel [next]? [history] sind die beendeten Spiele (alt → neu) mit Karten.
     * Rot bzw. Gelb-Rot im letzten Spiel des Wettbewerbs = gesperrt (mind. 1 Spiel).
     */
    fun compute(next: Match, history: List<Pair<Match, List<Cards>>>): Pair<List<Absence>, List<Absence>> {
        val comp = next.comp
        val games = history.filter { it.first.comp == comp }
        val last = games.lastOrNull() ?: return emptyList<Absence>() to emptyList()
        val yellows = HashMap<String, Int>()
        games.forEach { (_, cards) -> cards.forEach { c -> if (c.red == 0 && c.yellow == 1) yellows[c.player] = (yellows[c.player] ?: 0) + 1 } }
        val suspended = ArrayList<Absence>()
        last.second.forEach { c ->
            when {
                c.red > 0 && c.yellow >= 1 -> suspended += Absence(c.player, "Gelb-Rot im letzten Spiel", comp, Absence.Kind.SUSPENDED)
                c.red > 0 -> suspended += Absence(c.player, "Rote Karte im letzten Spiel", comp, Absence.Kind.SUSPENDED)
                c.yellow == 1 && banAfter(comp, yellows[c.player] ?: 0) ->
                    suspended += Absence(c.player, "${yellows[c.player]}. Gelbe Karte", comp, Absence.Kind.SUSPENDED)
            }
        }
        val risk = yellows.filter { (p, y) -> atRisk(comp, y) && suspended.none { it.player == p } }
            .map { (p, y) -> Absence(p, "$y Gelbe – bei der nächsten gesperrt", comp, Absence.Kind.AT_RISK) }
            .sortedBy { it.player }
        return suspended to risk
    }

    // Nur eindeutige Begriffe, damit keine allgemeinen Artikel auftauchen
    private val injuryWords = listOf(
        "verletz", "fällt aus", "fallen aus", "fällt länger", "ausfall", "muskel", "kreuzband", "zerrung", "faserriss",
        "bänderriss", "innenband", "außenband", "sprunggelenk", "oberschenkel", "adduktoren", "reha", "comeback",
        "gesperrt", "gelbsperre", "rotsperre", "angeschlagen", "fraglich",
    )

    /** kicker-Meldungen zum FC Bayern, die nach Verletzung/Ausfall klingen. */
    fun injuryNews(news: List<NewsItem>, now: Long = System.currentTimeMillis()): List<NewsItem> =
        news.filter { it.source == "kicker · FC Bayern" && now - it.publishedAt < 10L * 86_400_000L }
            .filter { n -> val t = n.title.lowercase(); injuryWords.any { it in t } }
            .take(5)
}
