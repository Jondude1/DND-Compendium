package compendium.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TacticsTest {
    private val fang = Weapon("Bite", 5, listOf(DamagePart(DiceExpr(1, 10, 3), DamageType.PIERCING)), reach = 5)
    private fun beast(x: Int) = foe("wolf", x, 0, block("wolf", weapons = listOf(fang)))

    /** Plays the current creature's whole turn. */
    private fun FightState.playTurn(): FightState {
        val id = current.id
        var state = this
        do state = state.act(Tactics.choose(state)) while (state.winner == null && (state.current.id == id || state.prompt != null) && state.round == round)
        return state
    }

    @Test fun `a creature with only a bite uses its whole dash to close in`() {
        val state = fight(beast(0), hero("a", 25, 0)).playTurn()
        assertEquals(60, state["wolf"].at.x * SQUARE)
    }

    @Test fun `it walks around a wall instead of into it`() {
        val map = BattleMap.parse(listOf("...#....", "...#....", "...#....", "........"))
        val state = fight(beast(0), hero("a", 6, 0), map = map).playTurn()
        assertTrue(state["wolf"].at.x > 3, "${state["wolf"].at}")
    }

    @Test fun `nobody attacks a hero who is already down while others still stand`() {
        val down = hero("a", 1, 0).copy(hp = 0, conditions = setOf(Condition.UNCONSCIOUS, Condition.PRONE))
        val state = fight(beast(0), down, hero("c", 3, 0)).loading(15, 1).playTurn()
        assertEquals(0, state["a"].deathFailures)
        assertTrue(state["c"].hp < 30)
    }

    @Test fun `the cleric picks up a fallen friend before attacking`() {
        val down = hero("a", 3, 0).copy(hp = 0, conditions = setOf(Condition.UNCONSCIOUS, Condition.PRONE))
        assertTrue(fight(Content.cleric(Cell(0, 0)), down, foe("b", 8, 0)).playTurn()["a"].hp > 0)
    }
}
