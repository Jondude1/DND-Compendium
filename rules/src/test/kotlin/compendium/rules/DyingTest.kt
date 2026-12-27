package compendium.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DyingTest {
    private val down = setOf(Condition.UNCONSCIOUS, Condition.PRONE)
    private fun dying(successes: Int = 0, failures: Int = 0) =
        fight(foe("b", 1, 0), hero("a", 0, 0).copy(hp = 0, conditions = down, deathSuccesses = successes, deathFailures = failures), hero("c", 9, 9))

    @Test fun `monsters die at 0 hit points`() {
        val state = fight(hero("a", 0, 0), foe("b", 1, 0).copy(hp = 2), foe("d", 9, 9)).loading(15, 6).act(Action.Attack("Club", "b"))
        assertTrue(state["b"].dead)
    }

    @Test fun `heroes fall unconscious and prone at 0 hit points`() {
        val state = fight(foe("b", 1, 0), hero("a", 0, 0).copy(hp = 2), hero("c", 9, 9)).loading(15, 6).act(Action.Attack("Club", "a"))
        assertFalse(state["a"].dead)
        assertEquals(down, state["a"].conditions)
    }

    @Test fun `damage left over equal to the hit point maximum kills outright`() {
        val frail = hero("a", 0, 0, block("a", hp = 6, character = true)).copy(hp = 1)
        assertTrue(fight(foe("b", 1, 0), frail, hero("c", 9, 9)).loading(15, 4).act(Action.Attack("Club", "a"))["a"].dead)
        assertFalse(fight(foe("b", 1, 0), frail, hero("c", 9, 9)).loading(15, 3).act(Action.Attack("Club", "a"))["a"].dead)
    }

    @Test fun `10 or more is a success and three make you stable`() {
        val state = dying(successes = 2).loading(10).act(Action.EndTurn)
        assertTrue(state["a"].stable)
        assertEquals("c", state.current.id)
        val later = state.act(Action.EndTurn).act(Action.EndTurn)
        assertEquals(0, later["a"].deathSuccesses)
        assertEquals("c", later.current.id)
    }

    @Test fun `9 or less is a failure and three kill`() {
        assertEquals(1, dying().loading(9).act(Action.EndTurn)["a"].deathFailures)
        assertTrue(dying(failures = 2).loading(9).act(Action.EndTurn)["a"].dead)
    }

    @Test fun `a natural 1 is two failures and a natural 20 puts you back up`() {
        assertEquals(2, dying().loading(1).act(Action.EndTurn)["a"].deathFailures)
        val up = dying(failures = 2).loading(20).act(Action.EndTurn)
        assertEquals("a", up.current.id)
        assertEquals(1, up["a"].hp)
        assertEquals(setOf(Condition.PRONE), up["a"].conditions)
        assertEquals(0, up["a"].deathFailures)
    }

    @Test fun `a hit from beside a dying hero is a critical and costs two death saves`() {
        val state = dying().loading(15, 15, 1, 1).act(Action.Attack("Club", "a"))
        assertEquals(2, state["a"].deathFailures)
    }

    @Test fun `a stable hero who is hurt starts dying again`() {
        val state = fight(foe("b", 5, 0), hero("a", 0, 0).copy(hp = 0, conditions = down, stable = true), hero("c", 9, 9))
        // Prone at range against unconscious: the two cancel, one die.
        val hurt = state.loading(15, 1).act(Action.Attack("Bow", "a"))["a"]
        assertFalse(hurt.stable)
        assertEquals(1, hurt.deathFailures)
    }

    @Test fun `help can stabilize with a DC 10 medicine check`() {
        val state = fight(hero("c", 1, 0), hero("a", 0, 0).copy(hp = 0, conditions = down, deathFailures = 2), foe("b", 9, 9))
        assertTrue(state.loading(10).act(Action.Stabilize("a"))["a"].stable)
        assertFalse(state.loading(9).act(Action.Stabilize("a"))["a"].stable)
    }

    @Test fun `the heroes lose when nobody is standing`() {
        val state = fight(foe("b", 1, 0), hero("a", 0, 0).copy(hp = 1)).loading(15, 6).act(Action.Attack("Club", "a"))
        assertEquals(Side.ENEMIES, state.winner)
    }
}
