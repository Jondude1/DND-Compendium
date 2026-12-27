package compendium.seats

import compendium.campaign.CampaignDb
import compendium.campaign.Change
import compendium.campaign.Fact
import compendium.campaign.Hero
import compendium.campaign.Item
import compendium.campaign.Person
import compendium.campaign.Place
import compendium.campaign.Quest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BriefingTest {

    private fun db(): CampaignDb {
        val db = CampaignDb("Watchtower")
        db.propose(Change.AddPlace(Place("harbor", "Harbor")))
        db.propose(Change.AddPerson(Person("laya", "Laya Flats", placeId = "harbor")))
        db.propose(Change.AddHero(Hero("spool", "Spool", "Artificer", 3, 25)))
        db.propose(Change.AddHero(Hero("helen", "Helen", "Fighter", 3, 28)))
        db.propose(Change.AddFact(Fact("public", "The tower is haunted", knownBy = setOf("spool", "helen"))))
        db.propose(Change.AddFact(Fact("secret", "Laya works for the resistance", knownBy = setOf("spool"))))
        db.propose(Change.AddQuest(Quest("q1", "Clear the tower", giverId = "laya")))
        db.propose(Change.AddItem(Item("mallet", "Calibration Mallet", holderId = "spool")))
        return db
    }

    private val persona = Persona("Dry wit, loves machines", "Out-build the guild", "Trusts gadgets over people")
    private val spoolSeat = Seat("spool", SeatRole.PLAYER, Controller.Ai(persona, "claude"))
    private val helenSeat = Seat("helen", SeatRole.PLAYER, Controller.Human)
    private val dmSeat = Seat(null, SeatRole.DM, Controller.Ai(persona, "claude"))

    @Test
    fun aPlayerBriefingHoldsOnlyWhatThatHeroKnows() {
        val db = db()
        val helen = Briefings.forPlayer(db, helenSeat)
        assertEquals(listOf("public"), helen.facts.map { it.id })
        assertFalse(helen.text().contains("resistance"))
        val spool = Briefings.forPlayer(db, spoolSeat)
        assertEquals(setOf("public", "secret"), spool.facts.map { it.id }.toSet())
        assertTrue(spool.text().contains("Laya works for the resistance"))
    }

    @Test
    fun theDmBriefingHoldsEverything() {
        val db = db()
        val dm = Briefings.forDm(db, dmSeat)
        assertEquals(setOf("public", "secret"), dm.facts.map { it.id }.toSet())
        assertTrue(dm.text().contains("rulings bind every seat"))
        db.propose(Change.SupersedeFact("public", Fact("public2", "The tower is a smugglers' den", knownBy = setOf("spool"))))
        val after = Briefings.forDm(db, dmSeat)
        assertTrue(after.text().contains("(turned out wrong)"))
        // And the player who never learned the correction is not quietly told it.
        assertFalse(Briefings.forPlayer(db, helenSeat).text().contains("smugglers"))
    }

    @Test
    fun briefingsCarryThePersonaQuestsAndBindings() {
        val db = db()
        val text = Briefings.forPlayer(db, spoolSeat).text()
        assertTrue(text.contains("You play Spool, Artificer level 3"))
        assertTrue(text.contains("Personality: Dry wit, loves machines"))
        assertTrue(text.contains("Goal: Out-build the guild"))
        assertTrue(text.contains("Flaw: Trusts gadgets over people"))
        assertTrue(text.contains("The DM's rulings bind you"))
        assertTrue(text.contains("Clear the tower"))
        assertTrue(text.contains("Calibration Mallet"))
    }

    @Test
    fun theWrongBriefingForASeatIsRefused() {
        val db = db()
        assertFailsWith<IllegalArgumentException> { Briefings.forPlayer(db, dmSeat) }
        assertFailsWith<IllegalArgumentException> { Briefings.forDm(db, helenSeat) }
    }
}
