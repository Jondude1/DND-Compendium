package compendium.app

import compendium.app.ai.*
import compendium.app.table.*
import compendium.app.ui.AppState
import compendium.app.ui.Screen
import compendium.campaign.QuestStatus
import compendium.rules.*
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class CampaignsTest {
    private val dir: File = createTempDirectory("campaigns").toFile()
    private val heroes = listOf("fighter", "rogue", "cleric", "wizard")
    private fun setup(dm: Seat = Seat.COMPUTER, models: Map<String, String> = emptyMap()) = Setup(dm, heroes.associateWith { if (it == "fighter" && dm == Seat.COMPUTER) Seat.YOU else Seat.COMPUTER }, seed = 11, models = models)
    private fun app() = AppState(dir, PlainVault(), ScriptedWeb()) { it() }
    private fun Table.finish() { var n = 0; while (fight.winner == null) { check(n++ < 5000); if (yours) act(Tactics.choose(fight)) else computerActs() } }

    @Test fun `a new campaign has the heroes, a place and a job to do`() {
        val a = app()
        a.newCampaign("  The Long Road ", setup())
        assertEquals(Screen.CAMPAIGN, a.screen)
        val c = a.campaign!!
        assertEquals("The Long Road", c.name)
        assertEquals(heroes.toSet(), c.db.state.heroes.keys)
        assertEquals(QuestStatus.ACTIVE, c.db.state.quests.values.single().status)
        assertEquals(listOf("The Long Road"), app().campaigns.map { it.name })
    }

    @Test fun `a fight comes back after the app is closed`() {
        val a = app()
        a.newCampaign("One", setup()); a.startFight()
        repeat(20) { if (a.table!!.yours) a.table!!.act(Tactics.choose(a.table!!.fight)) else a.table!!.computerActs() }
        val was = a.table!!.fight
        val b = app()
        assertTrue(b.campaigns.single().fighting)
        b.open(b.campaigns.single().id)
        assertEquals(was, b.table!!.fight)
    }

    @Test fun `a finished fight goes into the campaign once, with who won`() {
        val a = app()
        a.newCampaign("One", setup()); a.startFight()
        a.table!!.finish()
        // Killed before leaving the table.
        val b = app(); b.open(b.campaigns.single().id)
        assertNotNull(b.table!!.fight.winner)
        val won = b.table!!.fight.winner == Side.HEROES
        val rounds = b.table!!.fight.round
        b.screen = Screen.TABLE; b.leaveTable()
        assertNull(b.table); assertEquals(Screen.CAMPAIGN, b.screen)
        val again = app().also { it.open(it.campaigns.single().id) }
        assertNull(again.table)
        val record = again.campaign!!.db.state.fights.single()
        assertTrue("$rounds rounds" in record.summary, record.summary)
        assertNotNull(FightState.fromJson(record.fightJson).winner)
        assertEquals(if (won) QuestStatus.DONE else QuestStatus.ACTIVE, again.campaign!!.db.state.quests.values.single().status)
        assertTrue(again.campaign!!.story().any { "watchtower" in it && "$rounds rounds" in it })
    }

    @Test fun `closing the app between writing a fight down and clearing it doesn't write it twice`() {
        val a = app()
        a.newCampaign("One", setup()); a.startFight(); a.table!!.finish()
        val fight = a.table!!.fight
        a.leaveTable()
        val lines = a.campaign!!.db.entries.size
        a.campaign!!.record(fight)
        assertEquals(1, a.campaign!!.db.state.fights.size)
        assertEquals(lines, a.campaign!!.db.entries.size)
    }

    @Test fun `leaving a fight that isn't over records nothing`() {
        val a = app()
        a.newCampaign("One", setup()); a.startFight(); a.leaveTable()
        assertNotNull(a.table)
        assertTrue(a.campaign!!.db.state.fights.isEmpty())
    }

    @Test fun `the DM's house rules stay with the campaign`() {
        val a = app()
        a.newCampaign("One", setup(Seat.YOU)); a.startFight()
        a.table!!.act(Action.Overrule(Change.House(HouseRules(flanking = true))))
        a.table!!.finish(); a.leaveTable()
        val b = app().also { it.open(it.campaigns.single().id) }
        assertTrue(b.campaign!!.setup.house.flanking)
        b.startFight()
        assertTrue(b.table!!.fight.house.flanking)
    }

    @Test fun `each fight rolls new dice`() {
        val a = app()
        a.newCampaign("One", setup()); a.startFight(); val first = a.table!!.setup.seed
        a.table!!.finish(); a.leaveTable(); a.startFight()
        assertNotEquals(first, a.table!!.setup.seed)
        a.table!!.finish(); a.leaveTable()
        assertEquals(2, a.campaign!!.db.state.fights.size)
    }

    @Test fun `who plays each seat can change and is remembered`() {
        val a = app()
        a.newCampaign("One", setup())
        a.seat("rogue", "s1"); a.seat(DM_SEAT, "s1"); a.seat("rogue", null)
        assertEquals(mapOf(DM_SEAT to "s1"), app().also { it.open(it.campaigns.single().id) }.campaign!!.setup.models)
    }

    @Test fun `the fight saved by an older version becomes a campaign`() {
        var old: SavedTable? = null
        Table.start(setup()) { old = it }.saveNow()
        File(dir, "fight.json").writeText(old!!.toText())
        val a = app()
        a.open(a.campaigns.single().id)
        assertEquals(old!!.fight, a.table!!.fight)
        assertFalse(File(dir, "fight.json").exists())
        assertEquals(1, app().campaigns.size)
    }

    @Test fun `a damaged campaign comes back from its backup, and never hides the others`() {
        val a = app()
        a.newCampaign("One", setup()); a.startFight(); a.table!!.finish(); a.leaveTable(); a.screen = Screen.HOME
        a.newCampaign("Two", setup())
        val one = a.campaigns.first { it.name == "One" }
        File(dir, "campaigns/${one.id}/campaign.json").writeText("{ half a fi")
        val b = app()
        assertEquals(setOf("One", "Two"), b.campaigns.map { it.name }.toSet())
        b.open(one.id)
        assertEquals("One", b.campaign!!.name)
        File(dir, "campaigns/${one.id}/campaign.json").writeText("x"); File(dir, "campaigns/${one.id}/campaign.json.bak").writeText("y")
        val c = app()
        assertEquals(listOf("Two"), c.campaigns.filter { !it.damaged }.map { it.name })
        c.open(one.id)
        assertNotNull(c.problem); assertEquals(Screen.HOME, c.screen)
    }

    @Test fun `campaigns are listed latest first and can be deleted`() {
        val a = app()
        a.newCampaign("One", setup()); Thread.sleep(15); a.newCampaign("Two", setup())
        assertEquals(listOf("Two", "One"), app().campaigns.map { it.name })
        a.deleteCampaign()
        assertEquals(Screen.HOME, a.screen)
        assertEquals(listOf("One"), app().campaigns.map { it.name })
        assertEquals(listOf("One"), a.campaigns.map { it.name })
    }

    @Test fun `going back walks from the table to the campaign to home`() {
        val a = app()
        a.newCampaign("One", setup()); a.startFight()
        assertEquals(Screen.TABLE, a.screen)
        assertTrue(a.back()); assertEquals(Screen.CAMPAIGN, a.screen)
        a.show(Screen.AI); assertTrue(a.back()); assertEquals(Screen.CAMPAIGN, a.screen)
        assertTrue(a.back()); assertEquals(Screen.HOME, a.screen)
        assertFalse(a.back())
    }
}
