package compendium.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TurnsTest {
    @Test fun `initiative runs high to low and ties go to the higher dexterity`() {
        val slow = hero("slow", 0, 0, block("slow", dex = 10))
        val quick = hero("quick", 1, 0, block("quick", dex = 14))
        val last = foe("last", 9, 9)
        // Totals: slow 12 + 0, quick 10 + 2, last 3 + 0.
        val state = Rules.start(field, listOf(slow, quick, last), seed = 1, loaded = listOf(12, 10, 3)).state
        assertEquals(listOf("quick", "slow", "last"), state.order)
        assertEquals("quick", state.current.id)
    }

    @Test fun `the round advances when everyone has gone`() {
        val state = fight(hero("a", 0, 0), foe("b", 9, 9))
        assertEquals(1, state.act(Action.EndTurn).round)
        assertEquals(2, state.act(Action.EndTurn).act(Action.EndTurn).round)
    }

    @Test fun `movement is spent by the square and cannot exceed speed`() {
        val state = fight(hero("a", 0, 0), foe("b", 20, 9)).act(Action.Move(Cell(4, 0)))
        assertEquals(10, state.movementLeft)
        assertTrue("10" in state.refuses(Action.Move(Cell(7, 0))))
    }

    @Test fun `dash adds speed and uses the action`() {
        val state = fight(hero("a", 0, 0), foe("b", 20, 9)).act(Action.Dash())
        assertEquals(60, state.movementLeft)
        state.refuses(Action.Dodge)
    }

    @Test fun `leaving an enemy's reach lets it choose an opportunity attack`() {
        val state = fight(hero("a", 0, 0), foe("b", 1, 0)).act(Action.Move(Cell(0, 5)))
        val prompt = assertIs<Prompt.OpportunityAttack>(state.prompt)
        assertEquals("b", prompt.who)
        assertEquals("a", prompt.target)
        assertEquals(Cell(0, 1), state["a"].at)
        val passed = state.act(Action.React(false))
        assertEquals(Cell(0, 5), passed["a"].at)
        assertFalse(passed["b"].reactionUsed)
        val struck = state.loading(15, 4).act(Action.React(true))
        assertEquals(Cell(0, 5), struck["a"].at)
        assertEquals(30 - 7, struck["a"].hp)
        assertTrue(struck["b"].reactionUsed)
    }

    @Test fun `moving around inside an enemy's reach does not provoke`() {
        assertNull(fight(hero("a", 0, 0), foe("b", 1, 1)).act(Action.Move(Cell(2, 0))).prompt)
    }

    @Test fun `disengage prevents opportunity attacks`() {
        val state = fight(hero("a", 0, 0), foe("b", 1, 0)).act(Action.Disengage()).act(Action.Move(Cell(0, 5)))
        assertNull(state.prompt)
        assertEquals(Cell(0, 5), state["a"].at)
    }

    @Test fun `each creature gets one reaction until its next turn`() {
        var state = fight(hero("a", 0, 0), hero("c", 0, 1), foe("b", 1, 0))
        state = state.act(Action.Move(Cell(0, 6))).loading(2).act(Action.React(true)).act(Action.EndTurn)
        assertNull(state.act(Action.Move(Cell(0, 5))).prompt)
        state = state.act(Action.EndTurn)
        assertFalse(state["b"].reactionUsed)
    }

    @Test fun `a creature dropped by an opportunity attack stops where it fell and its turn ends`() {
        val state = fight(hero("a", 0, 0).copy(hp = 3), hero("c", 9, 9), foe("b", 1, 0))
            .act(Action.Move(Cell(0, 5))).loading(18, 6).act(Action.React(true))
        assertEquals(Cell(0, 1), state["a"].at)
        assertEquals(0, state["a"].hp)
        assertEquals("c", state.current.id)
    }

    @Test fun `a creature knocked prone by an opportunity attack stops there`() {
        val bite = Weapon("Bite", 5, listOf(DamagePart(DiceExpr(1, 10, 3), DamageType.PIERCING)), reach = 5, proneUpTo = Size.LARGE)
        val state = fight(hero("a", 0, 0), foe("wolf", 1, 0, block("wolf", size = Size.LARGE, weapons = listOf(bite))))
            .act(Action.Move(Cell(0, 5))).loading(18, 2).act(Action.React(true))
        assertEquals("a", state.current.id)
        assertTrue(Condition.PRONE in state["a"].conditions)
        assertEquals(Cell(0, 2), state["a"].at)
    }

    @Test fun `a creature stopped while passing through an ally ends beside them, not on top of them`() {
        val bite = Weapon("Bite", 5, listOf(DamagePart(DiceExpr(1, 4), DamageType.PIERCING)), reach = 5, proneUpTo = Size.LARGE)
        val map = BattleMap.parse(listOf("....", "#.##"))
        val asking = fight(hero("a", 0, 0), hero("c", 2, 0), foe("b", 1, 1, block("b", weapons = listOf(bite))), map = map).act(Action.Move(Cell(3, 0)))
        assertEquals(Cell(2, 0), asking["a"].at)
        val stopped = asking.loading(18, 1).act(Action.React(true))
        assertTrue(Condition.PRONE in stopped["a"].conditions)
        assertEquals(Cell(1, 0), stopped["a"].at)
        assertEquals(Cell(3, 0), asking.act(Action.React(false))["a"].at)
    }

    @Test fun `standing up costs half your speed and crawling costs double`() {
        val prone = fight(hero("a", 0, 0).copy(conditions = setOf(Condition.PRONE)), foe("b", 20, 9))
        val stood = prone.act(Action.StandUp)
        assertEquals(15, stood.movementLeft)
        assertFalse(Condition.PRONE in stood["a"].conditions)
        assertEquals(10, prone.act(Action.Move(Cell(2, 0))).movementLeft)
        prone.act(Action.Move(Cell(2, 0))).refuses(Action.StandUp)
    }

    @Test fun `you cannot end a move on another creature or in a wall`() {
        val map = BattleMap.parse(listOf("...#", "...."))
        val state = fight(hero("a", 0, 0), hero("c", 1, 0), foe("b", 3, 1), map = map)
        state.refuses(Action.Move(Cell(1, 0)))
        state.refuses(Action.Move(Cell(3, 0)))
        assertEquals(Cell(2, 0), state.act(Action.Move(Cell(2, 0)))["a"].at)
    }

    @Test fun `a large creature never overlaps a wall or another creature`() {
        val wolf = foe("wolf", 0, 0, block("wolf", size = Size.LARGE, speed = 50))
        val map = BattleMap.parse(listOf("......", "......", "...#..", "......"))
        val state = fight(wolf, hero("a", 4, 0), map = map)
        state.refuses(Action.Move(Cell(3, 0)))
        state.refuses(Action.Move(Cell(2, 1)))
        state.allows(Action.Move(Cell(1, 1)))
    }

    @Test fun `the fight ends when one side has nobody standing`() {
        val state = fight(hero("a", 0, 0), foe("b", 1, 0).copy(hp = 1)).loading(19, 6).act(Action.Attack("Club", "b"))
        assertEquals(Side.HEROES, state.winner)
        state.refuses(Action.EndTurn)
    }
}
