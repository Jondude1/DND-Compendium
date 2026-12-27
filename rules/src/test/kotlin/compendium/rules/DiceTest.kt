package compendium.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DiceTest {
    @Test fun `the same seed gives the same rolls`() {
        val a = Dice(42); val b = Dice(42)
        assertEquals(List(100) { a.die(20) }, List(100) { b.die(20) })
    }

    @Test fun `every face of a d6 comes up about as often`() {
        val dice = Dice(7)
        val counts = List(60_000) { dice.die(6) }.groupingBy { it }.eachCount()
        assertEquals((1..6).toSet(), counts.keys)
        assertTrue(counts.values.all { it in 9_500..10_500 }, "$counts")
    }

    @Test fun `dice notation is read correctly`() {
        assertEquals(DiceExpr(2, 6, 3), DiceExpr.parse("2d6+3"))
        assertEquals(DiceExpr(1, 8, 0), DiceExpr.parse("1d8"))
        assertEquals(DiceExpr(1, 4, -1), DiceExpr.parse("1d4-1"))
        assertEquals(10.0, DiceExpr.parse("2d6+3").average)
    }

    @Test fun `advantage keeps the high die and disadvantage the low`() {
        assertEquals(17, Dice(1, listOf(4, 17)).d20(RollMode.ADVANTAGE).kept)
        assertEquals(4, Dice(1, listOf(4, 17)).d20(RollMode.DISADVANTAGE).kept)
    }

    @Test fun `advantage and disadvantage together cancel out`() {
        assertEquals(RollMode.NORMAL, RollMode.of(advantage = true, disadvantage = true))
        assertEquals(listOf(9), Dice(1, listOf(9, 17)).d20(RollMode.NORMAL).dice)
    }

    @Test fun `a critical hit doubles the dice and not the bonus`() {
        val hit = Dice(1, listOf(3, 4, 5, 6)).roll(DiceExpr(2, 6, 3), crit = true)
        assertEquals(listOf(3, 4, 5, 6), hit.dice)
        assertEquals(21, hit.total)
    }

    @Test fun `a lucky creature rerolls a 1 once and must keep the new roll`() {
        assertEquals(12, Dice(1, listOf(1, 12)).d20(RollMode.NORMAL, lucky = true).kept)
        assertEquals(1, Dice(1, listOf(1, 1, 20)).d20(RollMode.NORMAL, lucky = true).kept)
        assertEquals(1, Dice(1, listOf(1, 12)).d20(RollMode.NORMAL).kept)
    }
}
