package compendium.rules

/** What a square's occupant means to someone moving. */
enum class Passage {
    FREE,

    /** An ally: pass, but don't stop. */
    PASS,

    /** Someone passable who isn't an ally: difficult terrain, and don't stop. */
    SLOW,
    BLOCKED,
}

class Route(val cell: Cell, val cost: Int, private val previous: Route?) {
    /** Every square entered, in order. Empty for staying put. */
    val path: List<Cell>
        get() = generateSequence(this) { it.previous }.map { it.cell }.toList().dropLast(1).reversed()
}

object Paths {
    private val steps = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1, 1 to 1, 1 to -1, -1 to 1, -1 to -1)

    /** Feet to step from [from] to [to], or null if the step isn't possible. */
    fun stepCost(map: BattleMap, side: Int, from: Cell, to: Cell, crawl: Boolean, occupancy: (Cell) -> Passage): Int? {
        val dx = to.x - from.x; val dy = to.y - from.y
        if (dx !in -1..1 || dy !in -1..1 || (dx == 0 && dy == 0)) return null
        var slow = false
        for (oy in 0 until side) for (ox in 0 until side) {
            val c = Cell(to.x + ox, to.y + oy)
            val terrain = map.terrainAt(c)
            if (terrain.solid) return null
            if (dx != 0 && dy != 0) {
                val here = Cell(from.x + ox, from.y + oy)
                if (map.terrainAt(Cell(here.x + dx, here.y)).solid || map.terrainAt(Cell(here.x, here.y + dy)).solid) return null
            }
            when (occupancy(c)) {
                Passage.BLOCKED -> return null
                Passage.SLOW -> slow = true
                else -> Unit
            }
            if (terrain.slow) slow = true
        }
        return SQUARE + (if (slow) SQUARE else 0) + (if (crawl) SQUARE else 0)
    }

    fun canStop(area: Area, occupancy: (Cell) -> Passage) = area.cells.all { occupancy(it) == Passage.FREE }

    /** Every square [mover] can end on for at most [budget] feet, with the cheapest route to each. */
    fun reachable(map: BattleMap, mover: Area, budget: Int, crawl: Boolean, occupancy: (Cell) -> Passage): Map<Cell, Route> {
        val start = Route(mover.origin, 0, null)
        val best = HashMap<Cell, Route>()
        val levels = Array(maxOf(budget, 0) / SQUARE + 1) { ArrayList<Route>() }
        levels[0].add(start)
        for (level in levels) for (route in level) {
            if (best.containsKey(route.cell)) continue
            best[route.cell] = route
            for ((dx, dy) in steps) {
                val next = Cell(route.cell.x + dx, route.cell.y + dy)
                if (best.containsKey(next)) continue
                val cost = route.cost + (stepCost(map, mover.side, route.cell, next, crawl, occupancy) ?: continue)
                if (cost <= budget) levels[cost / SQUARE].add(Route(next, cost, route))
            }
        }
        return best.filterKeys { it == mover.origin || canStop(Area(it, mover.side), occupancy) }
    }
}
