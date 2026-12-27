package compendium.campaign

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LookupTest {

    private fun db(): CampaignDb {
        val db = CampaignDb("Watchtower")
        db.propose(Change.AddPlace(Place("harbor", "Harbor")))
        db.propose(Change.AddPlace(Place("tower", "Watchtower")))
        db.propose(Change.AddPerson(Person("laya", "Laya Flats", placeId = "harbor")))
        db.propose(Change.AddPerson(Person("captain", "Hobgoblin Captain", placeId = "tower")))
        db.propose(Change.AddHero(Hero("spool", "Spool", "Artificer", 3, 25)))
        db.propose(Change.AddHero(Hero("helen", "Helen", "Fighter", 3, 28)))
        db.propose(Change.AddFact(Fact("public", "The tower is haunted", knownBy = setOf("spool", "helen"))))
        db.propose(Change.AddFact(Fact("secret", "Laya works for the resistance", knownBy = setOf("spool"))))
        db.propose(Change.AddQuest(Quest("q1", "Clear the tower", giverId = "laya")))
        db.propose(Change.AddQuest(Quest("q2", "Old business", status = QuestStatus.DONE)))
        db.propose(Change.AddItem(Item("mallet", "Calibration Mallet", holderId = "spool")))
        db.propose(Change.AddItem(Item("map", "Crude map", holderId = Item.PARTY)))
        db.propose(Change.AddItem(Item("rose", "Rose mace (planned)", holderId = "helen")))
        return db
    }

    @Test
    fun contextShowsOnlyWhatTheHeroKnows() {
        val db = db()
        val spool = db.contextFor("spool")
        assertEquals(setOf("public", "secret"), spool.knownFacts.map { it.id }.toSet())
        val helen = db.contextFor("helen")
        assertEquals(listOf("public"), helen.knownFacts.map { it.id })
    }

    @Test
    fun supersededFactsDropOutOfContext() {
        val db = db()
        db.propose(Change.SupersedeFact("public", Fact("public2", "The tower is a smugglers' den", knownBy = setOf("spool"))))
        val helen = db.contextFor("helen")
        assertTrue(helen.knownFacts.isEmpty())
        assertEquals(listOf("public2", "secret"), db.contextFor("spool").knownFacts.map { it.id }.sorted())
    }

    @Test
    fun contextScopesPeopleQuestsAndCarriedItems() {
        val db = db()
        val atHarbor = db.contextFor("spool", placeId = "harbor")
        assertEquals(listOf("laya"), atHarbor.people.map { it.id })
        assertEquals(listOf("q1"), atHarbor.activeQuests.map { it.id })
        assertEquals(setOf("mallet", "map"), atHarbor.carriedItems.map { it.id }.toSet())
        assertEquals(setOf("rose", "map"), db.contextFor("helen").carriedItems.map { it.id }.toSet())
    }

    @Test
    fun contextForUnknownHeroOrPlaceFails() {
        val db = db()
        assertFailsWith<NoSuchElementException> { db.contextFor("nobody") }
        assertFailsWith<IllegalArgumentException> { db.contextFor("spool", placeId = "nowhere") }
    }

    @Test
    fun recapHidesFactWordsFromThoseWhoNeverLearnedThem() {
        val db = db()
        val forHelen = db.recap(20, viewerId = "helen").joinToString("\n")
        assertTrue("The tower is haunted" in forHelen)
        assertTrue("resistance" !in forHelen)
        val forSpool = db.recap(20, viewerId = "spool").joinToString("\n")
        assertTrue("resistance" in forSpool)
        // The DM's unfiltered recap tells everything.
        assertTrue("resistance" in db.recap(20).joinToString("\n"))
    }

    @Test
    fun recapTellsTheRecentStoryInPlainWords() {
        val db = db()
        val lines = db.recap(2)
        assertEquals(2, lines.size)
        assertTrue(lines.first().startsWith("Gained"))
        db.propose(Change.NoteScene("Dawn", "The tower still stands"))
        assertEquals("Dawn: The tower still stands", db.recap(1).single())
    }
}
