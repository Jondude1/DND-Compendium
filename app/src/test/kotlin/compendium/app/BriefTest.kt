package compendium.app

import compendium.app.ai.*
import compendium.app.table.*
import compendium.campaign.Change
import compendium.campaign.Fact
import compendium.rules.*
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class BriefTest {
    private val heroes = listOf("fighter", "rogue", "cleric", "wizard")
    private val setup = Setup(Seat.COMPUTER, heroes.associateWith { if (it == "fighter") Seat.YOU else Seat.COMPUTER }, seed = 11, models = mapOf("rogue" to "s1", DM_SEAT to "s1"))
    private val db = newCampaign("Test").apply {
        propose(Change.AddFact(Fact("f1", "Pip owes the thieves' guild 300 gold", setOf("rogue"))))
        propose(Change.AddFact(Fact("f2", "The captain has a sister in the capital", emptySet())))
    }
    private fun moment(who: String): FightState { var s = Content.watchtower(11).state; while (s.prompt != null || s.current.id != who) s = Rules.perform(s, Tactics.choose(s)).state; return s }
    private fun mind(web: Web, now: () -> Long = { 0 }) = AiMind(Models(createTempDirectory("m").toFile(), PlainVault(), web).apply { put(Connection("s1", Kind.SERVER, "Home", "http://10.0.0.2/v1", "m"), null) }, { setup }, { db }, now)

    @Test fun `a hero is told who they are and what they know, and no one else's secrets`() {
        val web = ScriptedWeb(serverSays("""{"choice":1,"say":""}"""), serverSays("""{"choice":1,"say":""}"""))
        val m = mind(web)
        assertNotNull(m.question(moment("rogue"), emptyList()))()
        val rogue = web.asked[0].body!!
        assertTrue("You play Pip" in rogue && "300 gold" in rogue && "Personality" in rogue, rogue)
        assertFalse("sister" in rogue)
        assertNotNull(m.question(moment("hobgoblin-captain"), emptyList()))()
        val dm = web.asked[1].body!!
        assertTrue("You are the DM" in dm && "sister" in dm && "Hobgoblin Captain" in dm, dm)
    }

    @Test fun `seats without a model are left to the tactics`() {
        assertNull(mind(ScriptedWeb()).question(moment("cleric"), emptyList()))
        val removed = AiMind(Models(createTempDirectory("m").toFile(), PlainVault(), ScriptedWeb()), { setup }, { db })
        assertNull(removed.question(moment("rogue"), emptyList()))
    }

    @Test fun `a server that is down is left alone for a while, so turns don't crawl`() {
        var now = 0L
        val web = ScriptedWeb(WebReply(0, "", "It couldn't be reached."), serverSays("""{"choice":1,"say":""}"""))
        val m = mind(web) { now }
        val first = m.question(moment("rogue"), emptyList())!!()
        assertNotNull(first.trouble)
        now = 5_000
        assertEquals(first.trouble, m.question(moment("rogue"), emptyList())!!().trouble)
        assertEquals(1, web.asked.size)
        now = 61_000
        assertNull(m.question(moment("rogue"), emptyList())!!().trouble)
    }

    @Test fun `the DM's model rules on stunts, and only when there is one`() {
        assertNotNull(mind(ScriptedWeb()).ruling(moment("fighter"), "I jump"))
        val none = AiMind(Models(createTempDirectory("m").toFile(), PlainVault(), ScriptedWeb()), { setup.copy(models = emptyMap()) }, { db })
        assertNull(none.ruling(moment("fighter"), "I jump"))
    }

    @Test fun `the seats make a table that Helios's checks accept`() {
        assertNull(setup.roster().problem(db))
        assertNull(setup.copy(dm = Seat.YOU).roster().problem(db))
    }
}
