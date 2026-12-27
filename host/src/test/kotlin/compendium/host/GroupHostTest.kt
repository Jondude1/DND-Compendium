package compendium.host

import compendium.rules.Action
import compendium.rules.Chair
import compendium.rules.Content
import compendium.rules.Rules
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GroupHostTest {
    @Test
    fun `a player joins, waits, is seated and gets their hero's view and sheet`() {
        val t = Table()
        t.host.showFight(Content.watchtower(7).state)
        t.join("c1", "Jess")
        val welcome = assertNotNull(t.link.last<HostFrame.Welcome>("c1"))
        assertNull(welcome.you.seat)
        assertNotNull(t.link.last<HostFrame.Waiting>("c1"))

        t.host.seat(welcome.you.playerId, "seat-1")
        assertEquals(SeatRef("seat-1", "Tamsin"), t.link.last<HostFrame.Seated>("c1")!!.you.seat)
        val view = assertNotNull(t.link.last<HostFrame.View>("c1"))
        assertEquals(24, view.map!!.width)
        assertTrue(view.tokens.any { it.id == "fighter" && it.hp != null })
        assertEquals("Tamsin", t.link.last<HostFrame.Sheet>("c1")!!.hero.name)
    }

    @Test
    fun `players see only what their heroes see, and never a foe's exact HP`() {
        val t = Table()
        val state = Content.watchtower(7).state
        t.join("c1", "Jess", "seat-1")
        t.host.showFight(state)
        val view = t.link.last<HostFrame.View>("c1")!!
        assertTrue(view.map!!.terrain.any { '?' in it }, "some of the tower should be unexplored")
        val foes = view.tokens.filter { it.side == "foe" }
        assertTrue(foes.size < state.combatants.count { it.side != state["fighter"].side }, "foes behind walls stay hidden")
        assertTrue(foes.all { it.hp == null && it.health != null })
    }

    @Test
    fun `the hero choosing is asked with legal choices, and a pick goes to the app`() {
        val t = Table()
        t.join("c1", "Jess", "seat-1")
        val state = fightUntilTurnOf("fighter")
        t.host.showFight(state)
        val prompt = assertNotNull(t.link.last<HostFrame.Prompt>("c1"))
        assertEquals("Tamsin's turn", prompt.title)
        val move = prompt.choices.first { it.label == "Move" }
        assertTrue(move.cells!!.isNotEmpty())
        assertEquals("End turn", prompt.choices.last().label)
        assertNotNull(prompt.freeText)

        val square = move.cells!!.first()
        t.host.onFrame("c1", json(PlayerFrame.Answer(prompt.id, move.id, square)))
        val (seat, action, byTactics) = t.listener.actions.single()
        assertEquals("seat-1", seat.id)
        assertEquals(Action.Move(compendium.rules.Cell(square[0], square[1])), action)
        assertTrue(!byTactics)
        assertNull(Rules.whyNot(state, action, Chair.PLAYER))
        assertEquals(prompt.id, t.link.last<HostFrame.PromptDone>("c1")!!.id)
    }

    @Test
    fun `every choice offered is legal`() {
        val t = Table()
        for ((i, seat) in SEATS.withIndex()) t.join("c$i", "P$i", seat.id)
        for (hero in listOf("fighter", "rogue", "cleric", "wizard")) {
            val state = fightUntilTurnOf(hero, seed = 3)
            for (o in Choices.forHero(state, hero, FightViews())) {
                val action = o.build(o.cells?.first())
                assertNotNull(action, o.label)
                assertNull(Rules.whyNot(state, action, Chair.PLAYER), "${o.label} for $hero")
            }
        }
    }

    @Test
    fun `answers from another seat, stale prompts and squares not offered are refused`() {
        val t = Table()
        t.join("c1", "Jess", "seat-1")
        t.join("c2", "Sam", "seat-2")
        val state = fightUntilTurnOf("fighter")
        t.host.showFight(state)
        val prompt = t.link.last<HostFrame.Prompt>("c1")!!
        t.host.onFrame("c2", json(PlayerFrame.Answer(prompt.id, "c1")))
        t.host.onFrame("c1", json(PlayerFrame.Answer("q-old", "c1")))
        assertTrue(t.listener.actions.isEmpty())

        val move = prompt.choices.first { it.label == "Move" }
        t.host.onFrame("c1", json(PlayerFrame.Answer(prompt.id, move.id, listOf(0, 0))))
        assertTrue(t.listener.actions.isEmpty())
        assertEquals("Pick one of the highlighted squares.", t.link.last<HostFrame.Notice>("c1")!!.text)
    }

    @Test
    fun `a second wrong pick lets built-in tactics choose`() {
        val t = Table()
        t.join("c1", "Jess", "seat-1")
        val state = fightUntilTurnOf("fighter")
        t.host.showFight(state)
        val prompt = t.link.last<HostFrame.Prompt>("c1")!!
        t.host.onFrame("c1", json(PlayerFrame.Answer(prompt.id, "c999")))
        t.host.onFrame("c1", json(PlayerFrame.Answer(prompt.id, "c999")))
        val (_, action, byTactics) = t.listener.actions.single()
        assertTrue(byTactics)
        assertNull(Rules.whyNot(state, action, Chair.PLAYER))
    }

    @Test
    fun `when time runs out the hero acts on instinct`() {
        val t = Table(HostSettings(turnSeconds = 30))
        t.join("c1", "Jess", "seat-1")
        t.host.showFight(fightUntilTurnOf("fighter"))
        assertNotNull(t.link.last<HostFrame.Prompt>("c1")!!.deadline)
        t.clock.advance(29_000)
        assertTrue(t.listener.actions.isEmpty())
        t.clock.advance(1_000)
        assertTrue(t.listener.actions.single().third)
    }

    @Test
    fun `free text goes to the DM to rule on as a stunt`() {
        val t = Table()
        t.join("c1", "Jess", "seat-1")
        t.host.showFight(fightUntilTurnOf("fighter"))
        val prompt = t.link.last<HostFrame.Prompt>("c1")!!
        t.host.onFrame("c1", json(PlayerFrame.Answer(prompt.id, text = "Kick the brazier into the wolf")))
        assertEquals("Kick the brazier into the wolf", t.listener.stunts.single().second)
        assertEquals("The DM is ruling on it.", t.link.last<HostFrame.PromptDone>("c1")!!.result)
    }

    @Test
    fun `a player who joins mid-turn is asked straight away`() {
        val t = Table()
        val p = t.join("c1", "Jess", "seat-1")
        t.host.showFight(fightUntilTurnOf("fighter"))
        t.host.onConn("c1", false)
        t.host.onConn("c9", true)
        t.host.onFrame("c9", hello("Jess"))
        assertEquals(p.id, t.link.last<HostFrame.Welcome>("c9")!!.you.playerId)
        assertNotNull(t.link.last<HostFrame.Prompt>("c9"))
    }

    @Test
    fun `signing in somewhere else moves the player off their old connection`() {
        val t = Table()
        t.join("c1", "Jess", "seat-1")
        t.host.onConn("c2", true)
        t.host.onFrame("c2", hello("Jess"))
        assertEquals(listOf("c1"), t.link.dropped)
    }

    @Test
    fun `wrong PINs are refused and kicked players are dropped`() {
        val t = Table()
        val p = t.join("c1", "Jess", "seat-1")
        t.host.onConn("c2", true)
        t.host.onFrame("c2", hello("Jess", "0000"))
        assertEquals("bad_pin", t.link.last<HostFrame.Denied>("c2")!!.reason)
        t.host.kick(p.id)
        assertEquals("kicked", t.link.last<HostFrame.Denied>("c1")!!.reason)
        assertTrue("c1" in t.link.dropped)
        assertNull(t.host.players.bySeat("seat-1"))
    }

    @Test
    fun `chat goes to everyone who has joined, and pings get pongs`() {
        val t = Table()
        t.join("c1", "Jess")
        t.join("c2", "Sam")
        t.host.onConn("c3", true) // never said hello
        t.host.onFrame("c2", json(PlayerFrame.Chat("hi all", ooc = true)))
        assertEquals("hi all", t.link.last<HostFrame.Chat>("c1")!!.text)
        assertNull(t.link.last<HostFrame.Chat>("c3"))
        assertEquals(listOf("Sam: hi all"), t.listener.chats)
        t.host.onFrame("c3", json(PlayerFrame.Ping(5)))
        assertEquals(5, t.link.last<HostFrame.Pong>("c3")!!.n)
    }

    @Test
    fun `nothing happens before hello`() {
        val t = Table()
        t.host.onConn("c1", true)
        t.host.onFrame("c1", json(PlayerFrame.Chat("hi")))
        t.host.onFrame("c1", json(PlayerFrame.Answer("q1", "c1")))
        assertTrue(t.link.sent.isEmpty())
    }

    @Test
    fun `scene questions outside a fight come back to the caller`() {
        val t = Table()
        t.join("c1", "Jess", "seat-1")
        t.host.showScene("The gate", "Rain. A guard waves you over.")
        var got: PlayerFrame.Answer? = null
        val id = t.host.ask("seat-1", "What does Tamsin do?", listOf("talk" to "Talk to the guard", "wait" to "Wait")) { got = it }
        t.host.onFrame("c1", json(PlayerFrame.Answer(id, "talk")))
        assertEquals("talk", got!!.choice)
        assertEquals("The gate", t.link.last<HostFrame.View>("c1")!!.scene.title)
    }
}
