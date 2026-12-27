package compendium.app

import compendium.app.table.*
import compendium.rules.*
import kotlin.test.*

class TableTest {
    private fun table(dm: Seat = Seat.COMPUTER, yours: Set<String> = setOf("fighter"), seed: Long = 11, save: (SavedTable) -> Unit = {}) =
        Table.start(Setup(dm, listOf("fighter", "rogue", "cleric", "wizard").associateWith { if (it in yours && dm == Seat.COMPUTER) Seat.YOU else Seat.COMPUTER }, seed = seed), save = save)

    /** Lets the computer play until you have to choose. */
    private fun Table.untilYours(who: String? = null): Table = apply {
        var steps = 0
        while (fight.winner == null && !(yours && fight.prompt == null && (who == null || fight.deciding.id == who))) {
            check(steps++ < 3000)
            if (yours) act(Tactics.choose(fight)) else computerActs()
        }
    }

    @Test fun `you choose for your own hero and the computer plays the rest`() {
        val t = table().untilYours()
        assertEquals("fighter", t.fight.deciding.id)
        assertFalse(t.controls("rogue")); assertFalse(t.controls("dire-wolf"))
        val before = t.fight
        t.computerActs()
        assertSame(before, t.fight)
    }

    @Test fun `as the DM you play the enemies and the heroes play themselves`() {
        val t = table(dm = Seat.YOU).untilYours()
        assertEquals(Side.ENEMIES, t.fight.deciding.side)
        assertEquals(Chair.DM, t.chair)
        assertFalse(t.controls("fighter"))
    }

    @Test fun `only the DM can undo or overrule`() {
        val player = table().untilYours()
        assertFalse(player.canUndo)
        player.act(Action.Overrule(Change.HitPoints("dire-wolf", 1)))
        assertNotNull(player.notice)
        val dm = table(dm = Seat.YOU).untilYours()
        val before = dm.fight; val lines = dm.log.size
        dm.act(Action.Overrule(Change.HitPoints("dire-wolf", 1)))
        assertEquals(1, dm.fight["dire-wolf"].hp)
        dm.undo()
        assertEquals(before, dm.fight)
        assertEquals(lines, dm.log.size)
    }

    @Test fun `choosing a weapon offers only legal targets and nothing happens until you confirm`() {
        val t = table(yours = setOf("rogue")).untilYours()
        t.choose(Choosing.Strike("Shortbow"))
        assertTrue(t.targets.isNotEmpty() && t.targets.all { t.fight[it].side == Side.ENEMIES && Rules.whyNot(t.fight, Action.Attack("Shortbow", it)) == null })
        val target = t.targets.first(); val before = t.fight
        t.pick(target)
        assertEquals(before, t.fight)
        assertEquals(Action.Attack("Shortbow", target), t.ready)
        t.confirm()
        assertEquals(0, t.fight.turn.actions)
        assertNull(t.choosing)
    }

    @Test fun `magic missile takes three picks, and one tap can finish the list`() {
        val t = table(yours = setOf("wizard")).untilYours()
        t.choose(Choosing.Casting(Spell.MAGIC_MISSILE, 1))
        val target = t.targets.first()
        t.pick(target)
        assertNull(t.ready)
        assertEquals(2, t.picksLeft)
        t.pickRest(target)
        assertEquals(Action.Cast(Spell.MAGIC_MISSILE, 1, List(3) { target }), t.ready)
    }

    @Test fun `harm is offered only against enemies and help only for friends`() {
        val t = table(yours = setOf("cleric")).untilYours()
        t.choose(Choosing.Casting(Spell.BLESS, 1))
        assertTrue(t.targets.isNotEmpty() && t.targets.all { t.fight[it].side == Side.HEROES })
        t.choose(Choosing.Casting(Spell.GUIDING_BOLT, 1))
        assertTrue(t.targets.all { t.fight[it].side == Side.ENEMIES })
    }

    @Test fun `spells aimed at a square offer squares`() {
        val t = table(yours = setOf("wizard")).untilYours()
        t.choose(Choosing.Casting(Spell.MISTY_STEP, 2))
        val square = t.squares.first()
        t.pick(square)
        assertEquals(Action.Cast(Spell.MISTY_STEP, 2, at = square), t.ready)
        assertFalse(t.fight.current.at in t.squares)
    }

    @Test fun `spiritual weapon picks its own square beside the target`() {
        val t = table(yours = setOf("cleric")).untilYours()
        t.act(Action.Move(t.fight.reachable().keys.maxBy { it.x }))
        t.choose(Choosing.Casting(Spell.SPIRITUAL_WEAPON, 2))
        t.targets.firstOrNull()?.let { id ->
            t.pick(id)
            val cast = assertIs<Action.Cast>(t.ready)
            assertEquals(5, t.fight[id].area.distanceTo(cast.at!!))
        }
    }

    @Test fun `a move can be previewed with a warning about opportunity attacks`() {
        val t = table()
        val a = t.fight["fighter"].copy(at = Cell(5, 15)); val wolf = t.fight["dire-wolf"].copy(at = Cell(6, 14))
        t.replace(t.fight.copy(combatants = t.fight.combatants.map { when (it.id) { "fighter" -> a; "dire-wolf" -> wolf; else -> it } }, turnIndex = t.fight.order.indexOf("fighter"), prompt = null, queue = emptyList(), turn = TurnState()))
        t.aim(Cell(1, 15))
        assertEquals("Dire Wolf", t.warning)
        assertEquals(20, t.route?.cost)
        t.aim(Cell(5, 16))
        assertNull(t.warning)
    }

    @Test fun `a saved table opens exactly where it was`() {
        var saved: SavedTable? = null
        val t = table(save = { saved = it }).untilYours()
        t.act(Action.Dodge)
        val again = Table.open(savedFromText(saved!!.toText())!!) {}
        assertEquals(t.fight, again.fight)
        assertEquals(t.log, again.log)
        assertEquals(t.explored, again.explored)
        assertEquals(t.setup, again.setup)
    }

    @Test fun `a whole fight can be played from either chair`() {
        for (seat in Seat.entries) {
            val t = table(dm = seat, yours = setOf("fighter", "wizard")).also { it.untilYours("nobody") }
            assertNotNull(t.fight.winner)
        }
    }

    @Test fun `every button explains why it is off`() {
        val t = table().untilYours()
        val again = t.options.first { it.label == "Dodge" }
        assertNull(again.off)
        t.act(Action.Dodge)
        assertTrue("action" in t.options.first { it.label == "Dodge" }.off!!)
    }
}
