package compendium.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GridTest {
    private fun at(x: Int, y: Int, side: Int = 1) = Area(Cell(x, y), side)

    @Test fun `diagonal squares count as 5 feet`() {
        assertEquals(15, at(0, 0).distanceTo(at(3, 3)))
        assertEquals(5, at(0, 0).distanceTo(at(1, 1)))
    }

    @Test fun `distance to a large creature is measured to its nearest square`() {
        assertEquals(5, at(0, 0).distanceTo(at(1, 0, side = 2)))
        assertEquals(10, at(4, 0).distanceTo(at(1, 0, side = 2)))
    }

    @Test fun `a full wall gives total cover both ways`() {
        val map = BattleMap.parse(listOf("..#..", "..#..", "..#.."))
        assertEquals(Cover.TOTAL, map.cover(at(0, 1), at(4, 1)))
        assertEquals(Cover.TOTAL, map.cover(at(4, 1), at(0, 1)))
    }

    @Test fun `open ground gives no cover in any direction`() {
        val map = BattleMap.parse(List(9) { "........." })
        for (y in 0..8) for (x in 0..8) assertEquals(Cover.NONE, map.cover(at(4, 4), at(x, y)), "$x,$y")
    }

    @Test fun `low cover gives half and high cover gives three quarters`() {
        val map = BattleMap.parse(listOf(".o.", ".H."))
        assertEquals(Cover.HALF, map.cover(at(0, 0), at(2, 0)))
        assertEquals(Cover.THREE_QUARTERS, map.cover(at(0, 1), at(2, 1)))
        assertEquals(listOf(0, 2, 5), listOf(Cover.NONE, Cover.HALF, Cover.THREE_QUARTERS).map { it.bonus })
    }

    @Test fun `standing in low cover does not cover you from the square you stand in`() {
        val map = BattleMap.parse(listOf("o.o"))
        assertEquals(Cover.NONE, map.cover(at(0, 0), at(2, 0)))
    }

    @Test fun `a creature in the way gives half cover`() {
        val map = BattleMap.parse(listOf("....."))
        assertEquals(Cover.HALF, map.cover(at(0, 0), at(4, 0), bodies = setOf(Cell(2, 0))))
    }

    @Test fun `peeking around a wall corner gives partial cover, the same both ways for sight`() {
        val map = BattleMap.parse(listOf("....", ".##.", "...."))
        val there = map.cover(at(0, 0), at(3, 2))
        assertEquals(Cover.TOTAL, there)
        assertTrue(map.cover(at(0, 0), at(3, 0)) == Cover.NONE)
        for (a in map.cells()) for (b in map.cells())
            assertEquals(map.cover(Area(a, 1), Area(b, 1)) == Cover.TOTAL, map.cover(Area(b, 1), Area(a, 1)) == Cover.TOTAL, "$a $b")
    }

    @Test fun `light is read from its own layer`() {
        val map = BattleMap.parse(listOf("..."), light = listOf("bd "))
        assertEquals(listOf(Light.BRIGHT, Light.DIM, Light.DARK), map.cells().map { map.lightAt(it) })
    }

    // --- paths ---

    private val open: (Cell) -> Passage = { Passage.FREE }

    @Test fun `difficult terrain costs double`() {
        val map = BattleMap.parse(listOf(".,."))
        val routes = Paths.reachable(map, at(0, 0), 30, crawl = false, open)
        assertEquals(10, routes.getValue(Cell(1, 0)).cost)
        assertEquals(15, routes.getValue(Cell(2, 0)).cost)
    }

    @Test fun `crawling costs 5 extra feet a square`() {
        val map = BattleMap.parse(listOf(".,."))
        assertEquals(25, Paths.reachable(map, at(0, 0), 30, crawl = true, open).getValue(Cell(2, 0)).cost)
    }

    @Test fun `nobody squeezes diagonally past a wall corner`() {
        val map = BattleMap.parse(listOf(".#", ".."))
        assertEquals(10, Paths.reachable(map, at(0, 0), 30, crawl = false, open).getValue(Cell(1, 1)).cost)
    }

    @Test fun `a large creature cannot use a one square gap`() {
        val map = BattleMap.parse(listOf("..#..", "..#..", ".....", "..#..", "..#.."))
        val wolf = Paths.reachable(map, at(0, 0, side = 2), 100, crawl = false, open)
        assertNull(wolf[Cell(3, 0)])
        assertTrue(Paths.reachable(map, at(0, 0), 100, crawl = false, open).containsKey(Cell(3, 0)))
    }

    @Test fun `you can pass through an ally but not stop there or cross an enemy`() {
        val map = BattleMap.parse(listOf("....."))
        val ally = Paths.reachable(map, at(0, 0), 30, crawl = false) { if (it == Cell(2, 0)) Passage.PASS else Passage.FREE }
        assertFalse(ally.containsKey(Cell(2, 0)))
        assertEquals(15, ally.getValue(Cell(3, 0)).cost)
        val foe = Paths.reachable(map, at(0, 0), 30, crawl = false) { if (it == Cell(2, 0)) Passage.BLOCKED else Passage.FREE }
        assertEquals(setOf(Cell(0, 0), Cell(1, 0)), foe.keys)
    }

    @Test fun `a route lists each square in order`() {
        val map = BattleMap.parse(listOf("..."))
        assertEquals(listOf(Cell(1, 0), Cell(2, 0)), Paths.reachable(map, at(0, 0), 30, crawl = false, open).getValue(Cell(2, 0)).path)
    }
}
