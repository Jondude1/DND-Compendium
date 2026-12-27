package compendium.app

import compendium.app.table.*
import compendium.rules.*
import kotlin.test.*

class SightAndStoryTest {
    private val setup = Setup(Seat.COMPUTER, mapOf("fighter" to Seat.YOU, "rogue" to Seat.COMPUTER, "cleric" to Seat.COMPUTER, "wizard" to Seat.COMPUTER), seed = 3)
    private fun behindTheWall(t: Table) = t.fight.copy(combatants = t.fight.combatants.map { if (it.id == "hobgoblin-warrior-2") it.copy(at = Cell(20, 4)) else it })

    @Test fun `a player can't see enemies behind walls but the DM can`() {
        val player = Table.start(setup) {}.also { it.replace(behindTheWall(it)) }
        assertFalse("hobgoblin-warrior-2" in player.shown.map { it.id })
        val dm = Table.start(setup.copy(dm = Seat.YOU)) {}.also { it.replace(behindTheWall(it)) }
        assertTrue("hobgoblin-warrior-2" in dm.shown.map { it.id })
        assertEquals(dm.fight.map.cells().toSet(), dm.visible)
    }

    @Test fun `squares stay remembered after they are out of sight`() {
        val t = Table.start(setup) {}
        val first = t.visible
        assertTrue(first.isNotEmpty() && first.size < t.fight.map.cells().size)
        t.replace(t.fight.copy(combatants = t.fight.combatants.map { if (it.side == Side.HEROES) it.copy(at = Cell(it.at.x, it.at.y + 6)) else it }))
        assertTrue(t.explored.containsAll(first))
    }

    private val hurt = Event.Damaged("hobgoblin-captain", "Greatsword", listOf(DamageDetail("", DamageType.SLASHING, listOf(5, 6), 3)), 14, false, 20)

    @Test fun `players hear how an enemy looks, never its hit points`() {
        val t = Table.start(setup) {}
        val told = t.tell(hurt)!!
        assertFalse("20" in told.text + told.math)
        assertTrue("bloodied" in told.text)
        val dm = Table.start(setup.copy(dm = Seat.YOU)) {}
        assertTrue("20 HP left" in dm.tell(hurt)!!.math!!)
    }

    @Test fun `your own side's hit points are always shown`() {
        val t = Table.start(setup) {}
        assertTrue("9 HP left" in t.tell(hurt.copy(who = "wizard", hpLeft = 9))!!.math!!)
    }

    @Test fun `what an unseen enemy does isn't told to players`() {
        val t = Table.start(setup) {}
        t.replace(behindTheWall(t))
        val move = Event.Moved("hobgoblin-warrior-2", Cell(20, 4), Cell(20, 5), 5)
        assertNull(t.tell(LogEntry(move, seen = t.witnessed(move))))
        assertNotNull(t.tell(LogEntry(Event.Moved("fighter", Cell(4, 8), Cell(5, 8), 5), seen = true)))
    }

    @Test fun `every kind of event has a readable line and no code names`() {
        val t = Table.start(setup.copy(dm = Seat.YOU, seed = 8)) {}
        var n = 0
        while (t.fight.winner == null && n++ < 3000) t.act(Tactics.choose(t.fight))
        for (entry in t.log) {
            val told = t.tell(entry) ?: continue
            assertTrue(told.text.isNotBlank() && "hobgoblin-" !in told.text && "dire-wolf" !in told.text && "null" !in told.text, told.text)
        }
    }

    @Test fun `an attack and its damage become one roll card`() {
        val rolls = rollCards(listOf(Event.AttackRolled("fighter", "dire-wolf", "Greatsword", D20(listOf(15), 15, RollMode.NORMAL), 5, null, 20, 14, true, false, emptyList()), hurt.copy(who = "dire-wolf", total = 9)))
        assertEquals(listOf(9), rolls.map { it.damage })
        assertEquals(15, rolls.single().natural)
    }
}
