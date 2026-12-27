package compendium.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ThousandFightsTest {
    @Test fun `a thousand fights end, stay legal and can go either way`() {
        val wins = HashMap<Side, Int>()
        var rounds = 0
        val started = System.nanoTime()
        for (seed in 1L..1000L) {
            var state = Content.watchtower(seed).state
            var actions = 0
            while (state.winner == null) {
                val action = Tactics.choose(state)
                val outcome = Rules.perform(state, action)
                assertEquals(null, outcome.problem, "seed $seed: $action")
                state = outcome.state
                val broken = Invariants.check(state)
                assertTrue(broken.isEmpty(), "seed $seed after $action: $broken")
                assertTrue(state.round <= 30 && ++actions < 2000, "seed $seed never ends")
            }
            rounds += state.round
            wins.merge(state.winner!!, 1, Int::plus)
        }
        val seconds = (System.nanoTime() - started) / 1e9
        println("1000 fights in %.1f s, %.1f rounds on average, %s".format(seconds, rounds / 1000.0, wins))
        assertTrue(wins.getOrDefault(Side.HEROES, 0) > 0 && wins.getOrDefault(Side.ENEMIES, 0) > 0, "$wins")
        assertTrue(seconds < 60, "too slow: $seconds s")
    }
}
