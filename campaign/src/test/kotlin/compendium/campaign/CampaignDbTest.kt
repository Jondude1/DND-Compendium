package compendium.campaign

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CampaignDbTest {

    private fun dbWithBasics(): CampaignDb {
        val db = CampaignDb("Watchtower")
        assertIs<ApplyResult.Accepted>(db.propose(Change.AddPlace(Place("harbor", "Port Haven harbor"))))
        assertIs<ApplyResult.Accepted>(
            db.propose(Change.AddPerson(Person("laya", "Laya Flats", placeId = "harbor"))),
        )
        assertIs<ApplyResult.Accepted>(
            db.propose(Change.AddHero(Hero("spool", "Barnaby \"Spool\" Copperknot", "Artificer", 3, 25, gold = 170))),
        )
        return db
    }

    @Test
    fun acceptedChangesLandInStateAndTimeline() {
        val db = dbWithBasics()
        assertEquals(3, db.entries.size)
        assertEquals("Port Haven harbor", db.state.places.getValue("harbor").name)
        assertEquals("harbor", db.state.people.getValue("laya").placeId)
        assertEquals(170, db.state.heroes.getValue("spool").gold)
        assertEquals(0, db.entries.first().index)
        assertEquals(2, db.entries.last().index)
    }

    @Test
    fun duplicateIdsAreRefusedAndChangeNothing() {
        val db = dbWithBasics()
        val before = db.state
        val result = db.propose(Change.AddPlace(Place("harbor", "Another harbor")))
        assertIs<ApplyResult.Rejected>(result)
        assertTrue(result.problem.contains("already exists"))
        assertEquals(before, db.state)
        assertEquals(3, db.entries.size)
    }

    @Test
    fun referencesMustExist() {
        val db = dbWithBasics()
        assertIs<ApplyResult.Rejected>(
            db.propose(Change.AddPerson(Person("ghost", "Ghost", placeId = "nowhere"))),
        )
        assertIs<ApplyResult.Rejected>(
            db.propose(Change.AddQuest(Quest("q1", "Fetch", giverId = "nobody"))),
        )
        assertIs<ApplyResult.Rejected>(
            db.propose(Change.AddItem(Item("i1", "Shard", holderId = "nobody"))),
        )
        assertIs<ApplyResult.Rejected>(
            db.propose(Change.AddFact(Fact("f1", "The tide is cursed", knownBy = setOf("nobody")))),
        )
        assertEquals(3, db.entries.size)
    }

    @Test
    fun itemMovesBetweenHolders() {
        val db = dbWithBasics()
        assertIs<ApplyResult.Accepted>(
            db.propose(Change.AddItem(Item("shard", "Green Crystal Shard", holderId = "spool"))),
        )
        assertIs<ApplyResult.Accepted>(db.propose(Change.MoveItem("shard", Item.PARTY)))
        assertEquals(Item.PARTY, db.state.items.getValue("shard").holderId)
        assertIs<ApplyResult.Rejected>(db.propose(Change.MoveItem("shard", "nowhere")))
        assertIs<ApplyResult.Rejected>(db.propose(Change.MoveItem("missing", "spool")))
    }

    @Test
    fun questLifecycleIsEnforced() {
        val db = dbWithBasics()
        assertIs<ApplyResult.Accepted>(
            db.propose(Change.AddQuest(Quest("q1", "Clear the watchtower", giverId = "laya"))),
        )
        assertIs<ApplyResult.Accepted>(db.propose(Change.AdvanceQuest("q1", "Gate reached")))
        assertEquals("Gate reached", db.state.quests.getValue("q1").stage)
        assertIs<ApplyResult.Rejected>(db.propose(Change.FinishQuest("q1", QuestStatus.ACTIVE)))
        assertIs<ApplyResult.Accepted>(db.propose(Change.FinishQuest("q1", QuestStatus.DONE)))
        assertIs<ApplyResult.Rejected>(db.propose(Change.AdvanceQuest("q1", "Too late")))
        assertIs<ApplyResult.Rejected>(db.propose(Change.FinishQuest("q1", QuestStatus.FAILED)))
    }

    @Test
    fun factsCanBeTaughtAndSuperseded() {
        val db = dbWithBasics()
        assertIs<ApplyResult.Accepted>(
            db.propose(Change.AddFact(Fact("f1", "The captain fears fire", knownBy = setOf("laya")))),
        )
        assertIs<ApplyResult.Accepted>(db.propose(Change.TeachFact("f1", "spool")))
        assertEquals(setOf("laya", "spool"), db.state.facts.getValue("f1").knownBy)
        assertIs<ApplyResult.Accepted>(
            db.propose(
                Change.SupersedeFact("f1", Fact("f2", "The captain fears cold iron", knownBy = setOf("spool"))),
            ),
        )
        assertTrue(db.state.facts.getValue("f1").superseded)
        assertEquals("The captain fears cold iron", db.state.facts.getValue("f2").text)
        assertIs<ApplyResult.Rejected>(
            db.propose(Change.SupersedeFact("f1", Fact("f3", "Again"))),
        )
    }

    @Test
    fun goldAndLevelsStayInRange() {
        val db = dbWithBasics()
        assertIs<ApplyResult.Accepted>(db.propose(Change.AdjustGold("spool", -70)))
        assertEquals(100, db.state.heroes.getValue("spool").gold)
        assertIs<ApplyResult.Rejected>(db.propose(Change.AdjustGold("spool", -101)))
        assertIs<ApplyResult.Accepted>(db.propose(Change.SetHeroLevel("spool", 4)))
        assertEquals(4, db.state.heroes.getValue("spool").level)
        assertIs<ApplyResult.Rejected>(db.propose(Change.SetHeroLevel("spool", 21)))
        assertIs<ApplyResult.Rejected>(db.propose(Change.SetHeroLevel("missing", 4)))
    }
}
