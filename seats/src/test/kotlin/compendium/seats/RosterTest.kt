package compendium.seats

import compendium.campaign.CampaignDb
import compendium.campaign.Change
import compendium.campaign.Hero
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RosterTest {

    private fun db(): CampaignDb {
        val db = CampaignDb("Watchtower")
        db.propose(Change.AddHero(Hero("spool", "Spool", "Artificer", 3, 25)))
        db.propose(Change.AddHero(Hero("helen", "Helen", "Fighter", 3, 28)))
        return db
    }

    private val persona = Persona("Dry wit, loves machines", "Prove a gnome can out-build a guild", "Trusts gadgets over people")

    private fun goodRoster() = Roster(
        listOf(
            Seat(null, SeatRole.DM, Controller.Human),
            Seat("spool", SeatRole.PLAYER, Controller.Human),
            Seat("helen", SeatRole.PLAYER, Controller.Ai(persona, "claude")),
        ),
    )

    @Test
    fun aSoundRosterHasNoProblem() {
        assertNull(goodRoster().problem(db()))
        assertEquals(SeatRole.DM, goodRoster().dm?.role)
        assertEquals("helen", goodRoster().seatFor("helen")?.heroId)
    }

    @Test
    fun theTableNeedsExactlyOneDmWhoPlaysTheWorld() {
        val db = db()
        assertTrue(Roster(listOf(Seat("spool", SeatRole.PLAYER, Controller.Human))).problem(db)!!.contains("no DM"))
        val twoDms = Roster(
            listOf(
                Seat(null, SeatRole.DM, Controller.Human),
                Seat(null, SeatRole.DM, Controller.Ai(persona, "claude")),
            ),
        )
        assertTrue(twoDms.problem(db)!!.contains("exactly one"))
        val dmHero = Roster(listOf(Seat("spool", SeatRole.DM, Controller.Human)))
        assertTrue(dmHero.problem(db)!!.contains("plays the world"))
    }

    @Test
    fun playerSeatsMustNameRealHeroesOnceEach() {
        val db = db()
        val noHero = Roster(
            listOf(Seat(null, SeatRole.DM, Controller.Human), Seat(null, SeatRole.PLAYER, Controller.Human)),
        )
        assertTrue(noHero.problem(db)!!.contains("must name its hero"))
        val unknown = Roster(
            listOf(Seat(null, SeatRole.DM, Controller.Human), Seat("ghost", SeatRole.PLAYER, Controller.Human)),
        )
        assertTrue(unknown.problem(db)!!.contains("unknown hero"))
        val doubled = Roster(
            listOf(
                Seat(null, SeatRole.DM, Controller.Human),
                Seat("spool", SeatRole.PLAYER, Controller.Human),
                Seat("spool", SeatRole.PLAYER, Controller.Ai(persona, "local")),
            ),
        )
        assertTrue(doubled.problem(db)!!.contains("Two seats"))
    }

    @Test
    fun anAiSeatNeedsACompletePersonaAndAModelLabel() {
        val db = db()
        val noFlaw = Roster(
            listOf(
                Seat(null, SeatRole.DM, Controller.Human),
                Seat("spool", SeatRole.PLAYER, Controller.Ai(Persona("Bold", "Win", " "), "claude")),
            ),
        )
        assertTrue(noFlaw.problem(db)!!.contains("flaw"))
        val noModel = Roster(
            listOf(
                Seat(null, SeatRole.DM, Controller.Human),
                Seat("spool", SeatRole.PLAYER, Controller.Ai(persona, "")),
            ),
        )
        assertTrue(noModel.problem(db)!!.contains("model"))
    }
}
