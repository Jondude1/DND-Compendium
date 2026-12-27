package compendium.campaign

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FightRecordTest {

    private fun db(): CampaignDb {
        val db = CampaignDb("Watchtower")
        db.propose(Change.AddHero(Hero("spool", "Spool", "Artificer", 3, 25)))
        return db
    }

    @Test
    fun aFightIsRecordedWithItsSavedStateUntouched() {
        val db = db()
        val json = """{"round":3,"turn":"spool","hp":{"spool":17}}"""
        val result = db.propose(
            Change.RecordFight(FightRecord("watchtower-1", "The watchtower", "Victory; Spool at 17 HP", json)),
        )
        assertIs<ApplyResult.Accepted>(result)
        val saved = db.state.latestFight("watchtower-1")
        assertEquals(json, saved?.fightJson)
        assertEquals("Victory; Spool at 17 HP", saved?.summary)
        assertNull(db.state.latestFight("never-fought"))
    }

    @Test
    fun theNewestRecordOfAFightIsTheOneToResume() {
        val db = db()
        db.propose(Change.RecordFight(FightRecord("f", "Tower", "Mid-fight, round 2", """{"round":2}""")))
        db.propose(Change.RecordFight(FightRecord("f", "Tower", "Victory", """{"round":5}""")))
        assertEquals(2, db.state.fights.size)
        assertEquals("""{"round":5}""", db.state.latestFight("f")?.fightJson)
    }

    @Test
    fun brokenOrOversizedFightStatesAreRefused() {
        val db = db()
        assertIs<ApplyResult.Rejected>(
            db.propose(Change.RecordFight(FightRecord("f", "Tower", "x", "not json"))),
        )
        assertIs<ApplyResult.Rejected>(
            db.propose(Change.RecordFight(FightRecord("f", "Tower", "x", ""))),
        )
        assertIs<ApplyResult.Rejected>(
            db.propose(Change.RecordFight(FightRecord("f", "Tower", "x", " ".repeat(1_000_001)))),
        )
        assertIs<ApplyResult.Rejected>(
            db.propose(Change.RecordFight(FightRecord("", "Tower", "x", "{}"))),
        )
        assertTrue(db.state.fights.isEmpty())
        assertEquals(1, db.entries.size)
    }

    @Test
    fun fightRecordsSurviveJsonRoundTripAndRewind() {
        val db = db()
        db.propose(Change.RecordFight(FightRecord("f", "Tower", "Victory", """{"round":5}""")))
        val loaded = CampaignDb.fromJson(db.toJson())
        assertEquals(db.state, loaded.state)
        assertEquals("""{"round":5}""", loaded.state.latestFight("f")?.fightJson)

        val early = db.rewind(1)
        assertTrue(early.state.fights.isEmpty())
    }

    @Test
    fun recapMentionsTheFight() {
        val db = db()
        db.propose(Change.RecordFight(FightRecord("f", "The watchtower", "Victory", """{"round":5}""")))
        assertEquals("Fight: The watchtower — Victory", db.recap(1).single())
    }
}
