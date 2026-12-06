package de.cuzimlion.f1

import android.app.Application
import de.cuzimlion.f1.data.Comp
import de.cuzimlion.f1.data.Ergast
import de.cuzimlion.f1.data.Espn
import de.cuzimlion.f1.data.FootballData
import de.cuzimlion.f1.data.F1Season
import de.cuzimlion.f1.data.LiveHub
import de.cuzimlion.f1.data.LiveState
import de.cuzimlion.f1.data.News
import de.cuzimlion.f1.live.LiveService
import de.cuzimlion.f1.live.MatchService
import de.cuzimlion.f1.ui.Fmt
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LogicTest {

    private fun t(s: String) = Instant.parse(s).toEpochMilli()

    @Test
    fun scheduleIsParsed() {
        val races = Ergast.parseSchedule(Samples.schedule)
        assertEquals(2, races.size)
        val q = races[0]
        assertEquals("GP Katar", q.name)
        assertTrue(q.isSprintWeekend)
        assertEquals(listOf("1. Training", "Sprint-Quali", "Sprint", "Qualifying", "Rennen"), q.sessions.map { it.name })
        assertEquals(t("2026-11-29T16:00:00Z"), q.raceTime)
        assertFalse(races[1].isSprintWeekend)
        assertEquals("GP Abu Dhabi", races[1].name)

        val season = F1Season(season = "2026", races = races)
        val fri = t("2026-11-27T14:00:00Z")
        assertEquals(q, season.nextRace(fri))
        assertEquals("1. Training", season.runningSession(fri)?.second?.name)
        assertEquals("Sprint-Quali", season.nextSession(t("2026-11-27T15:00:00Z"))?.second?.name)
        assertNull(season.runningSession(t("2026-11-27T16:00:00Z")))
        assertEquals(races[1], season.nextRace(t("2026-11-29T20:00:00Z")))
        assertNull(season.nextRace(t("2026-12-07T00:00:00Z")))
    }

    @Test
    fun standingsAndResults() {
        val d = Ergast.parseDrivers(Samples.drivers)
        assertEquals("Lando Norris", d[0].name)
        assertEquals("mclaren", d[0].teamId)
        assertEquals("366.5", d[1].points)
        val (race, rows) = Ergast.parseResults(Samples.raceResults, "race")
        assertEquals("GP Las Vegas", race?.name)
        assertEquals("1:21:08.429", rows[0].time)
        assertTrue(rows[0].fastest)
        assertEquals("Lapped", rows[2].time)
        val (_, q) = Ergast.parseResults(Samples.quali, "qualifying")
        assertEquals("1:32.31", q[0].time)
        assertEquals("1:34.0", q[1].time)
    }

    @Test
    fun newsFeed() {
        val items = News.parse(Samples.rss, "formel1.de", fallbackTime = 1000_000L)
        assertEquals(2, items.size)
        assertEquals("Norris holt Pole in Katar", items[0].title)
        assertEquals("Der Brite war schnell & fehlerfrei.", items[0].summary)
        assertEquals(t("2026-11-27T17:30:00Z"), items[0].publishedAt)
        assertEquals("https://example.com/a.jpg", items[0].image)
        assertTrue(items[1].publishedAt > 0)
        assertTrue(items[0].dated)
        assertFalse(items[1].dated)
    }

    @Test
    fun countdownFormat() {
        val now = t("2026-11-27T12:00:00Z")
        assertEquals("2T 04:00", Fmt.countdown(t("2026-11-29T16:00:00Z"), now))
        assertEquals("1:30 Std", Fmt.countdown(t("2026-11-27T13:30:00Z"), now))
        assertEquals("12 Min", Fmt.countdown(now + 12 * 60_000 + 5_000, now))
        assertEquals("jetzt", Fmt.countdown(now - 1, now))
        assertEquals(listOf("02", "04", "00", "00"), Fmt.countdownParts(t("2026-11-29T16:00:00Z"), now).map { it.first })
        assertEquals("🇶🇦", Fmt.flag("Qatar"))
    }

    @Test
    fun mergeLikeTheFeed() {
        val target = JSONObject("""{"Lines":{"1":{"Stints":[{"Compound":"SOFT","TotalLaps":5}],"Position":"3"}}}""")
        LiveState.merge(target, JSONObject("""{"Lines":{"1":{"Stints":{"0":{"TotalLaps":6},"1":{"Compound":"HARD"}},"Position":"2"}}}"""))
        val line = target.getJSONObject("Lines").getJSONObject("1")
        val stints = line.get("Stints") as JSONArray
        assertEquals(2, stints.length())
        assertEquals("SOFT", stints.getJSONObject(0).getString("Compound"))
        assertEquals(6, stints.getJSONObject(0).getInt("TotalLaps"))
        assertEquals("HARD", stints.getJSONObject(1).getString("Compound"))
        assertEquals("2", line.getString("Position"))
    }

    @Test
    fun liveFeedIsUnderstood() {
        LiveHub.resetForTest()
        LiveHub.handle("{}")
        LiveHub.handle(Samples.subscribeResult)
        var v = LiveHub.view.value
        assertNotNull(v)
        assertEquals("GP Katar", v!!.meeting)
        assertEquals("Rennen", v.session)
        assertTrue(v.isRace && v.isRunning)
        assertEquals(listOf("NOR", "VER", "LEC", "HAM"), v.drivers.map { it.tla })
        assertEquals("Runde 12/57", v.progress)
        assertEquals("Führung", LiveService.gapText(v.drivers[0], v))
        assertEquals("+1.204", LiveService.gapText(v.drivers[1], v))
        assertEquals("Box", LiveService.gapText(v.drivers[3], v))
        assertEquals("MEDIUM", v.drivers[0].tyre)
        assertEquals(0xFFFF8000, v.drivers[0].color)

        Samples.updates.forEach { LiveHub.handle(it) }
        v = LiveHub.view.value!!
        assertEquals(listOf("VER", "NOR", "LEC", "HAM"), v.drivers.map { it.tla })
        assertEquals("+0.512", v.drivers[1].interval)
        assertEquals("HARD", v.drivers.first { it.tla == "HAM" }.tyre)
        assertEquals("Runde 13/57", v.progress)
        assertEquals("Safety Car", v.flagLabel)
        assertEquals("SAFETY CAR DEPLOYED", v.messages.first().message)
        assertEquals(2, v.messages.size)
        assertEquals("VER · NOR +0.512 · LEC +3.676", LiveService.tickerLine(v))
    }

    @Test
    fun footballIsParsed() {
        val ms = Espn.parseScoreboard(FootballSamples.scoreboard, Comp.BL)
        assertEquals(3, ms.size)
        val (done, live, next) = ms
        assertEquals("FC Bayern", done.away.name)
        assertEquals("Bayern", done.away.short)
        assertEquals("FCB", done.away.abbr)
        assertEquals("1:3", done.score)
        assertEquals('S', done.resultFor(Espn.BAYERN))
        assertEquals(listOf("goal", "pen", "own", "red", "goal"), done.events.map { it.kind })
        assertEquals("H. Kane", done.events[0].player)
        assertEquals(t("2026-11-28T14:30:00Z"), done.time)
        assertTrue(live.isLive)
        assertEquals("67'", live.liveLabel)
        assertEquals("2:0", live.score)
        assertFalse(next.hasScore)
        assertEquals("–:–", next.score)
        assertEquals("Signal Iduna Park", next.venue)

        val data = FootballData(ms, mapOf(Comp.BL to Espn.parseStandings(FootballSamples.standings)))
        assertEquals(live, data.nextFor(now = t("2026-12-04T20:30:00Z")))
        assertEquals(next, data.copy(matches = ms.filter { it.id != "2" }).nextFor(now = t("2026-12-06T12:00:00Z")))
        assertEquals(done, data.lastFor().first())
        assertEquals(2, data.rankOf()?.rank)
        assertEquals(29, data.rankOf()?.points)
        assertEquals(21, data.rankOf()?.diff)
        assertEquals("Champions League", data.rankOf()?.note)

        // Live-Ticker wählt das laufende Spiel, kurz vor Anpfiff das kommende
        assertEquals(live, MatchService.pick(ms, t("2026-12-04T20:30:00Z")))
        assertEquals(next, MatchService.pick(ms.filter { it.id != "2" }, t("2026-12-12T17:10:00Z")))
        assertNull(MatchService.pick(ms.filter { it.id != "2" }, t("2026-12-08T12:00:00Z")))
    }

    @Test
    fun footballNewsSources() {
        assertTrue(News.isFootball("kicker · FC Bayern"))
        assertFalse(News.isFootball("formel1.de"))
        assertEquals(listOf("202611", "202612", "202701", "202702"), Espn.months(t("2026-12-04T12:00:00Z")))
        assertTrue(Espn.monthUrl(Comp.CL, "202612").contains("uefa.champions/scoreboard?dates=202612"))
    }

    @Test
    fun matchDetailsAndScorers() {
        val summary = """{"boxscore":{"teams":[
          {"team":{"id":"3307"},"statistics":[{"name":"possessionPct","displayValue":"35.2"},{"name":"totalShots","displayValue":"6"}]},
          {"team":{"id":"132"},"statistics":[{"name":"possessionPct","displayValue":"64.8"},{"name":"totalShots","displayValue":"21"}]}]},
          "rosters":[{"team":{"id":"132"},"formation":"4-2-3-1","roster":[
            {"starter":true,"jersey":"1","athlete":{"displayName":"Manuel Neuer","shortName":"M. Neuer"},"position":{"abbreviation":"G"}},
            {"starter":false,"subbedIn":true,"jersey":"42","athlete":{"displayName":"Lennart Karl"}}]}]}"""
        val d = Espn.parseSummary(summary, "132")
        assertEquals(listOf("Ballbesitz", "Schüsse"), d.stats.map { it.label })
        assertEquals("64.8 %", d.stats[0].home)
        assertEquals("6", d.stats[1].away)
        assertEquals("4-2-3-1", d.lineups[0].formation)
        assertEquals("M. Neuer", d.lineups[0].starters[0].name)
        assertTrue(d.lineups[0].bench[0].subIn)
        // Vor dem Spiel (nur Saisonwerte) keine Statistik
        assertTrue(Espn.parseSummary("""{"boxscore":{"teams":[{"team":{"id":"132"},"statistics":[{"name":"totalGoals","displayValue":"30"}]}]}}""", "132").stats.isEmpty())

        val leaders = """{"stats":[{"name":"goalsLeaders","leaders":[
          {"value":9.0,"shortDisplayValue":"M: 9, G: 9: A: 0","athlete":{"displayName":"Niclas Füllkrug","team":{"id":"137","abbreviation":"SVW"}}},
          {"value":12.0,"shortDisplayValue":"M: 11, G: 12: A: 3","athlete":{"displayName":"Harry Kane","team":{"id":"132","abbreviation":"MUN"},"statistics":[{"name":"appearances","value":11},{"name":"goalAssists","value":3}]}},
          {"value":9.0,"shortDisplayValue":"M: 10, G: 9: A: 2","athlete":{"displayName":"Deniz Undav","team":{"id":"134","abbreviation":"VFB"}}}]}]}"""
        val sc = Espn.parseScorers(leaders)
        assertEquals("Harry Kane", sc[0].name)
        assertEquals("FCB", sc[0].team)
        assertEquals(listOf(1, 2, 2), sc.map { it.rank })
        assertEquals(10, sc[2].games)
        assertEquals(2, sc[2].assists)
    }

    @Test
    fun predictionMakesSense() {
        val ms = Espn.parseScoreboard(FootballSamples.scoreboard, Comp.BL)
        val table = Espn.parseStandings(FootballSamples.standings)
        // Schwacher Gegner dazu
        val weak = table[0].copy(rank = 18, team = table[0].team.copy(id = "999", short = "Schwach"), goalsFor = 8, goalsAgainst = 35, played = 13)
        val data = FootballData(ms, mapOf(Comp.BL to table + weak))
        val game = ms[2].copy(home = ms[2].away, away = weak.team, state = "pre")
        val p = de.cuzimlion.f1.data.Predictor.predict(game, data)
        assertTrue("Bayern klar vorn: ${p.home}", p.home > 0.6)
        assertEquals('H', p.tendency)
        assertTrue(p.homeGoals > p.awayGoals)
        assertEquals(1.0, p.home + p.draw + p.away, 1e-6)

        val odds = de.cuzimlion.f1.data.Predictor.parseOdds(
            """{"pickcenter":[{"homeTeamOdds":{"moneyLine":-750},"awayTeamOdds":{"moneyLine":1200},"drawOdds":{"moneyLine":700}}]}"""
        )!!
        assertTrue(odds.first > 0.8)
        assertEquals(1.0, odds.first + odds.second + odds.third, 1e-6)
        val withOdds = de.cuzimlion.f1.data.Predictor.predict(game, data, odds)
        assertTrue(withOdds.withOdds)
    }

    @Test
    fun suspensionsFromCards() {
        val A = de.cuzimlion.f1.data.Absences
        val ms = Espn.parseScoreboard(FootballSamples.scoreboard, Comp.BL)
        val g = ms[0]
        fun game(i: Long) = g.copy(id = "g$i", time = g.time + i * 86_400_000L)
        // Kimmich: 5 Gelbe → gesperrt; Musiala: 4 Gelbe → gefährdet; Tah: Rot im letzten Spiel
        val hist = (1..5L).map { i ->
            val cards = buildList {
                add(de.cuzimlion.f1.data.Cards("Joshua Kimmich", 1, 0))
                if (i <= 4) add(de.cuzimlion.f1.data.Cards("Jamal Musiala", 1, 0))
                if (i == 5L) add(de.cuzimlion.f1.data.Cards("Jonathan Tah", 0, 1))
            }
            game(i) to cards
        }
        val (sus, risk) = A.compute(ms[2], hist)
        assertEquals(setOf("Joshua Kimmich", "Jonathan Tah"), sus.map { it.player }.toSet())
        assertEquals(listOf("Jamal Musiala"), risk.map { it.player })
        assertTrue(A.banAfter(Comp.CL, 3))
        assertFalse(A.banAfter(Comp.CL, 4))

        val summary = """{"rosters":[{"team":{"id":"132"},"roster":[
            {"athlete":{"displayName":"Joshua Kimmich"},"stats":[{"name":"yellowCards","value":1},{"name":"redCards","value":0}]},
            {"athlete":{"displayName":"Harry Kane"},"stats":[{"name":"yellowCards","value":0}]}]}],
          "keyEvents":[{"type":{"text":"Red Card"},"team":{"id":"132"},"participants":[{"athlete":{"displayName":"Jonathan Tah"}}]}]}"""
        val cards = A.parseCards(summary, "132").associateBy { it.player }
        assertEquals(1, cards["Joshua Kimmich"]?.yellow)
        assertEquals(1, cards["Jonathan Tah"]?.red)
        assertNull(cards["Harry Kane"])
    }

    @Test
    fun chequeredFlagAndFinishers() {
        fun state(l2: Int, l3: Int) = de.cuzimlion.f1.data.LiveState().apply {
            reset(org.json.JSONObject("""{
              "SessionInfo":{"Type":"Race","Name":"Race","Meeting":{"Name":"Abu Dhabi Grand Prix"}},
              "SessionStatus":{"Status":"Started"},
              "LapCount":{"CurrentLap":57,"TotalLaps":58},
              "DriverList":{"1":{"Tla":"VER"},"81":{"Tla":"PIA"},"12":{"Tla":"ANT"}},
              "TimingData":{"Lines":{
                "1":{"Position":"1","NumberOfLaps":58,"GapToLeader":""},
                "81":{"Position":"2","NumberOfLaps":$l2,"GapToLeader":"+1.166"},
                "12":{"Position":"3","NumberOfLaps":$l3,"GapToLeader":"1L"}}},
              "RaceControlMessages":{"Messages":[{"Utc":"2026-12-06T14:30:00","Lap":58,"Category":"Flag","Flag":"CHEQUERED","Message":"CHEQUERED FLAG"}]}
            }"""))
        }
        var v = de.cuzimlion.f1.data.LiveView.from(state(57, 56))
        assertTrue(v.isFinished)
        assertFalse(v.isRunning)
        assertEquals(listOf(true, false, false), v.drivers.map { it.finished })
        assertEquals("Zielflagge – 1 im Ziel", v.statusLabel)
        assertEquals("🏁 Sieger", LiveService.gapText(v.drivers[0], v))
        v = de.cuzimlion.f1.data.LiveView.from(state(58, 57))
        assertTrue(v.allIn)
        assertEquals("Rennen beendet", v.statusLabel)
    }
}
