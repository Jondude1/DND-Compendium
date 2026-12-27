package compendium.campaign

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RewindStoreTest {

    private fun playedDb(): CampaignDb {
        val db = CampaignDb("Watchtower")
        db.propose(Change.AddPlace(Place("tower", "Ruined watchtower")))
        db.propose(Change.AddHero(Hero("spool", "Spool", "Artificer", 3, 25, gold = 50)))
        db.propose(Change.AddItem(Item("deck", "Deck of Convenient Mysteries", holderId = "spool")))
        db.propose(Change.AdjustGold("spool", 25))
        db.propose(Change.NoteScene("Night falls", "The party camps below the tower"))
        return db
    }

    @Test
    fun rewindReplaysOnlyTheFirstEntries() {
        val db = playedDb()
        val early = db.rewind(2)
        assertEquals(2, early.entries.size)
        assertEquals(50, early.state.heroes.getValue("spool").gold)
        assertTrue("deck" !in early.state.items)
        // The original database is untouched.
        assertEquals(5, db.entries.size)
        assertEquals(75, db.state.heroes.getValue("spool").gold)
    }

    @Test
    fun rewindToZeroIsAnEmptyCampaign() {
        val db = playedDb().rewind(0)
        assertEquals(0, db.entries.size)
        assertEquals(CampaignState(), db.state)
    }

    @Test
    fun jsonRoundTripRebuildsTheSameCampaign() {
        val db = playedDb()
        val loaded = CampaignDb.fromJson(db.toJson())
        assertEquals(db.name, loaded.name)
        assertEquals(db.entries, loaded.entries)
        assertEquals(db.state, loaded.state)
    }

    @Test
    fun saveLoadRoundTripAndBackupKeepsThePreviousFile() {
        val dir = Files.createTempDirectory("campaign-test")
        val path = dir.resolve("watchtower.json")
        val db = playedDb()
        CampaignStore.save(db, path)
        assertEquals(db.state, CampaignStore.load(path).state)
        assertTrue(!Files.exists(CampaignStore.backupPath(path)))

        db.propose(Change.AdjustGold("spool", 10))
        CampaignStore.save(db, path)
        // The backup holds the campaign as it was before this save.
        assertEquals(75, CampaignStore.load(CampaignStore.backupPath(path)).state.heroes.getValue("spool").gold)
        assertEquals(85, CampaignStore.load(path).state.heroes.getValue("spool").gold)
    }
}
