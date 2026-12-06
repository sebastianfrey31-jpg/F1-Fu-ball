package de.cuzimlion.f1.data

import android.content.Context
import org.json.JSONObject
import java.io.File
import kotlin.math.exp
import kotlin.math.roundToInt

/** Prognose für ein Spiel: Chancen (0..1) und wahrscheinlichstes Ergebnis. */
data class Prediction(
    val home: Double,
    val draw: Double,
    val away: Double,
    val homeGoals: Int,
    val awayGoals: Int,
    val xgHome: Double,
    val xgAway: Double,
    val reasons: List<String> = emptyList(),
    val withOdds: Boolean = false,
) {
    val tip get() = "$homeGoals:$awayGoals"
    /** 'H', 'D' oder 'A' */
    val tendency get() = when { homeGoals > awayGoals -> 'H'; homeGoals < awayGoals -> 'A'; else -> 'D' }
    fun pct(p: Double) = (p * 100).roundToInt()
}

/** Gespeicherter Tipp vor Anpfiff und – nach dem Spiel – ob er gestimmt hat. */
data class SavedTip(val id: String, val bayern: Boolean, val tip: String, val tendency: Char, val result: String? = null) {
    val done get() = result != null
    val tendencyHit get() = result?.let { r -> tendencyOf(r) == tendency } ?: false
    val exactHit get() = result == tip

    companion object {
        fun tendencyOf(score: String): Char {
            val (h, a) = score.split(":").map { it.toInt() }
            return when { h > a -> 'H'; h < a -> 'A'; else -> 'D' }
        }
    }
}

data class TipStats(val count: Int, val tendency: Int, val exact: Int) {
    val tendencyPct get() = if (count == 0) 0 else tendency * 100 / count
    val exactPct get() = if (count == 0) 0 else exact * 100 / count
}

object Predictor {
    private const val HOME_ADV = 1.12
    private const val AWAY_ADV = 0.90

    private data class Strength(val att: Double, val def: Double, val known: Boolean)

    /**
     * Poisson-Modell aus Toren/Gegentoren der Tabelle, Heimvorteil und Form der letzten 5 Spiele.
     * Mit [odds] (Heim/Remis/Gast in Prozent) wird halb-halb gemischt.
     */
    fun predict(m: Match, data: FootballData, odds: Triple<Double, Double, Double>? = null): Prediction {
        val table = data.tables[m.comp]?.takeIf { m.comp.hasTable && it.any { r -> r.team.id == m.home.id } }
            ?: data.tables[Comp.BL].orEmpty()
        val all = data.tables.values.flatten()
        val rows = table.ifEmpty { all }
        val avg = rows.sumOf { it.goalsFor }.toDouble() / rows.sumOf { it.played }.coerceAtLeast(1)
        val base = if (avg.isFinite() && avg > 0.3) avg else 1.45

        fun strength(t: Team): Strength {
            val r = table.firstOrNull { it.team.id == t.id } ?: all.firstOrNull { it.team.id == t.id }
            if (r == null || r.played == 0) {
                // Unbekannt: im Pokal meist ein unterklassiger Verein
                return if (m.comp == Comp.POKAL) Strength(0.6, 1.5, false) else Strength(1.0, 1.0, false)
            }
            val k = 3.0 // bei wenigen Spielen zur Mitte ziehen
            val att = ((r.goalsFor.toDouble() / r.played / base) * r.played + k) / (r.played + k)
            val def = ((r.goalsAgainst.toDouble() / r.played / base) * r.played + k) / (r.played + k)
            return Strength(att, def, true)
        }

        fun form(t: Team): List<Char> = data.lastFor(t.id).take(5).mapNotNull { it.resultFor(t.id) }
        fun formFactor(f: List<Char>): Double {
            if (f.isEmpty()) return 1.0
            val ppg = f.sumOf { when (it) { 'S' -> 3.0; 'U' -> 1.0; else -> 0.0 } } / f.size
            return 1.0 + (ppg - 1.5) * 0.06
        }

        val sh = strength(m.home); val sa = strength(m.away)
        val fh = form(m.home); val fa = form(m.away)
        val lh = (base * sh.att * sa.def * HOME_ADV * formFactor(fh)).coerceIn(0.15, 5.0)
        val la = (base * sa.att * sh.def * AWAY_ADV * formFactor(fa)).coerceIn(0.15, 5.0)

        // Wahrscheinlichkeiten über alle Ergebnisse bis 8:8
        val ph = poisson(lh); val pa = poisson(la)
        var home = 0.0; var draw = 0.0; var away = 0.0
        val cells = ArrayList<Triple<Int, Int, Double>>()
        for (i in 0..8) for (j in 0..8) {
            val p = ph[i] * pa[j]
            cells += Triple(i, j, p)
            when { i > j -> home += p; i < j -> away += p; else -> draw += p }
        }
        val sum = home + draw + away
        home /= sum; draw /= sum; away /= sum

        var withOdds = false
        odds?.let { (oh, od, oa) ->
            home = (home + oh) / 2; draw = (draw + od) / 2; away = (away + oa) / 2
            withOdds = true
        }

        // Tipp: wahrscheinlichstes Ergebnis innerhalb der wahrscheinlichsten Tendenz
        val tendency = when { home >= draw && home >= away -> 'H'; away >= draw -> 'A'; else -> 'D' }
        val best = cells.filter { (i, j, _) -> when (tendency) { 'H' -> i > j; 'A' -> i < j; else -> i == j } }.maxBy { it.third }

        val reasons = ArrayList<String>()
        fun streak(f: List<Char>): Pair<Char, Int>? = f.firstOrNull()?.let { c -> c to f.takeWhile { it == c }.size }
        listOf(m.home to fh, m.away to fa).forEach { (t, f) ->
            streak(f)?.takeIf { it.second >= 3 }?.let { (c, n) ->
                reasons += "${t.short}: $n ${when (c) { 'S' -> "Siege"; 'N' -> "Niederlagen"; else -> "Remis" }} in Folge"
            }
        }
        val rh = table.firstOrNull { it.team.id == m.home.id }; val ra = table.firstOrNull { it.team.id == m.away.id }
        if (rh != null && ra != null) reasons += "${if (table === data.tables[Comp.CL]) "CL-Ligaphase" else "Bundesliga"}: ${m.home.short} Platz ${rh.rank}, ${m.away.short} Platz ${ra.rank}"
        listOf(m.home to rh, m.away to ra).forEach { (t, r) ->
            if (r != null && r.played > 0) reasons += "${t.short}: %.1f Tore und %.1f Gegentore pro Spiel".format(java.util.Locale.GERMAN,
                r.goalsFor.toDouble() / r.played, r.goalsAgainst.toDouble() / r.played)
        }
        if (!sh.known && m.comp == Comp.POKAL) reasons += "${m.home.short} spielt in einer tieferen Liga"
        if (!sa.known && m.comp == Comp.POKAL) reasons += "${m.away.short} spielt in einer tieferen Liga"
        reasons += "Heimvorteil für ${m.home.short}"
        if (withOdds) reasons += "Buchmacher-Quoten eingerechnet"

        return Prediction(home, draw, away, best.first, best.second, lh, la, reasons, withOdds)
    }

    private fun poisson(l: Double): DoubleArray {
        val out = DoubleArray(9)
        var p = exp(-l)
        for (k in 0..8) { out[k] = p; p = p * l / (k + 1) }
        return out
    }

    /** Quoten aus der ESPN-Spielseite (amerikanische Moneyline) in Prozent umrechnen. */
    fun parseOdds(json: String): Triple<Double, Double, Double>? = runCatching {
        val root = JSONObject(json)
        val item = (root.optJSONArray("pickcenter") ?: root.optJSONArray("odds"))?.optJSONObject(0) ?: return null
        fun ml(o: JSONObject?): Double? {
            if (o == null) return null
            o.opt("moneyLine")?.let { v -> (v as? Number)?.toDouble() ?: v.toString().replace("+", "").toDoubleOrNull() }?.let { return it }
            o.optJSONObject("current")?.optJSONObject("moneyLine")?.let { c ->
                c.optString("american").replace("+", "").toDoubleOrNull()?.let { return it }
            }
            o.optJSONObject("close")?.optJSONObject("moneyLine")?.optString("american")?.replace("+", "")?.toDoubleOrNull()?.let { return it }
            return null
        }
        fun prob(ml: Double) = if (ml < 0) -ml / (-ml + 100) else 100 / (ml + 100)
        val h = ml(item.optJSONObject("homeTeamOdds")) ?: return null
        val a = ml(item.optJSONObject("awayTeamOdds")) ?: return null
        val d = ml(item.optJSONObject("drawOdds")) ?: return null
        val ph = prob(h); val pd = prob(d); val pa = prob(a)
        val s = ph + pd + pa
        Triple(ph / s, pd / s, pa / s)
    }.getOrNull()
}

/** Merkt sich Tipps vor Anpfiff und wertet sie nach dem Spiel aus. */
class TipBook(context: Context) {
    private val file = File(File(context.filesDir, "football").apply { mkdirs() }, "tips.json")

    fun all(): Map<String, SavedTip> = runCatching {
        val o = JSONObject(file.readText())
        o.keys().asSequence().associateWith { k ->
            val t = o.getJSONObject(k)
            SavedTip(k, t.optBoolean("b"), t.getString("tip"), t.getString("t")[0], t.optString("r").ifBlank { null })
        }
    }.getOrDefault(emptyMap())

    private fun save(map: Map<String, SavedTip>) {
        val o = JSONObject()
        map.values.forEach { t ->
            o.put(t.id, JSONObject().put("b", t.bayern).put("tip", t.tip).put("t", t.tendency.toString()).apply { t.result?.let { put("r", it) } })
        }
        runCatching { file.writeText(o.toString()) }
    }

    /** Kommende Spiele: Tipp (neu) merken. Beendete Spiele: Ergebnis eintragen. */
    fun update(data: FootballData) {
        val map = all().toMutableMap()
        var changed = false
        val now = System.currentTimeMillis()
        data.matches.forEach { m ->
            val old = map[m.id]
            if (m.state == "pre" && !m.isCancelled && m.time - now < 4 * 86_400_000L) {
                val p = Predictor.predict(m, data)
                val t = SavedTip(m.id, m.involves(Espn.BAYERN), p.tip, p.tendency)
                if (old == null || old.tip != t.tip) { map[m.id] = t; changed = true }
            } else if (m.isOver && m.hasScore && old != null && !old.done) {
                map[m.id] = old.copy(result = m.score); changed = true
            }
        }
        // Alte Einträge begrenzen
        if (map.size > 600) map.keys.toList().take(map.size - 600).forEach { map.remove(it) }
        if (changed) save(map)
    }

    fun stats(bayernOnly: Boolean): TipStats {
        val done = all().values.filter { it.done && (!bayernOnly || it.bayern) }
        return TipStats(done.size, done.count { it.tendencyHit }, done.count { it.exactHit })
    }
}
