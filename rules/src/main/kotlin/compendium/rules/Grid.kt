package compendium.rules

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlin.math.abs
import kotlin.math.max

const val SQUARE = 5

/** One 5-foot square. */
@Serializable
data class Cell(val x: Int, val y: Int) {
    override fun toString() = "($x,$y)"
}

/** The squares a creature fills: [side] by [side], with [origin] at the top left. */
@Serializable
data class Area(val origin: Cell, val side: Int) {
    val cells: List<Cell>
        get() = if (side == 1) listOf(origin)
        else (0 until side).flatMap { dy -> (0 until side).map { dx -> Cell(origin.x + dx, origin.y + dy) } }

    operator fun contains(c: Cell) = c.x in origin.x until origin.x + side && c.y in origin.y until origin.y + side

    /** Feet between the nearest squares. Diagonals count as 5 feet. */
    fun distanceTo(other: Area): Int {
        val dx = gap(origin.x, side, other.origin.x, other.side)
        val dy = gap(origin.y, side, other.origin.y, other.side)
        return max(dx, dy) * SQUARE
    }

    fun distanceTo(cell: Cell) = distanceTo(Area(cell, 1))

    private fun gap(a: Int, aSide: Int, b: Int, bSide: Int) = when {
        b >= a + aSide -> b - (a + aSide - 1)
        a >= b + bSide -> a - (b + bSide - 1)
        else -> 0
    }
}

@Serializable
enum class Terrain(val symbol: Char) {
    OPEN('.'), DIFFICULT(','),

    /** Rubble or a low wall: half cover, difficult to cross. */
    LOW_COVER('o'),

    /** A pillar or arrow slit: three-quarters cover, and it fills its square. */
    HIGH_COVER('H'),
    WALL('#');

    val solid get() = this == WALL || this == HIGH_COVER
    val slow get() = this == DIFFICULT || this == LOW_COVER
}

@Serializable
enum class Light { BRIGHT, DIM, DARK }

/** Bright light out to [bright] feet, then dim light out to [dim] feet. */
@Serializable
data class LightSource(val at: Cell, val bright: Int, val dim: Int)

@Serializable
enum class Cover(val bonus: Int, val label: String) {
    NONE(0, "no cover"), HALF(2, "half cover"), THREE_QUARTERS(5, "three-quarters cover"), TOTAL(0, "total cover")
}

@Serializable
data class BattleMap(
    val name: String,
    val width: Int,
    val height: Int,
    private val terrain: List<Terrain>,
    private val light: List<Light>,
    /** Kept so a screen can draw the flames. The light itself is already worked out in [light]. */
    val sources: List<LightSource> = emptyList(),
) {
    init {
        require(terrain.size == width * height && light.size == width * height) { "Map $name is not $width by $height" }
    }

    fun cells(): List<Cell> = (0 until height).flatMap { y -> (0 until width).map { x -> Cell(x, y) } }
    operator fun contains(c: Cell) = c.x in 0 until width && c.y in 0 until height
    fun terrainAt(c: Cell): Terrain = if (c in this) terrain[c.y * width + c.x] else Terrain.WALL
    fun lightAt(c: Cell): Light = if (c in this) light[c.y * width + c.x] else Light.DARK
    fun withTerrain(c: Cell, t: Terrain) = copy(terrain = terrain.toMutableList().also { it[c.y * width + c.x] = t })

    /** Works out the light in every square from [sources]. Walls cast shadows. */
    fun litBy(sources: List<LightSource>, ambient: Light) = copy(sources = sources, light = cells().map { c ->
        sources.minOfOrNull { source ->
            val feet = Area(source.at, 1).distanceTo(c)
            when {
                feet > source.dim || cover(Area(source.at, 1), Area(c, 1)) == Cover.TOTAL -> ambient
                feet <= source.bright -> Light.BRIGHT
                else -> minOf(ambient, Light.DIM)
            }
        } ?: ambient
    })

    /**
     * The cover [to] has from [from]. Five lines run from the attacker's square to the target's centre and
     * corners. Walls that stop some of them give partial cover; low walls, pillars and [bodies] on the
     * centre line give theirs. A larger creature uses whichever of its squares sees best.
     */
    fun cover(from: Area, to: Area, bodies: Set<Cell> = emptySet()): Cover {
        var best = Cover.TOTAL
        for (a in from.cells) for (b in to.cells) {
            var cover = terrainCover(a, b)
            if (cover < Cover.HALF && bodies.isNotEmpty() && !centreLine(a, b) { it !in bodies || it in from || it in to }) cover = Cover.HALF
            if (cover < best) best = cover
            if (best == Cover.NONE) return best
        }
        return best
    }

    @Transient
    private val coverCache: ByteArray = ByteArray(width * height * width * height)

    private fun terrainCover(a: Cell, b: Cell): Cover {
        if (a !in this || b !in this) return Cover.TOTAL
        if (a == b) return Cover.NONE
        val key = (a.y * width + a.x) * width * height + b.y * width + b.x
        val cached = coverCache[key].toInt()
        if (cached > 0) return Cover.entries[cached - 1]
        return computeCover(a, b).also { coverCache[key] = (it.ordinal + 1).toByte() }
    }

    private fun computeCover(a: Cell, b: Cell): Cover {
        val blocked = blockedLines(a, b)
        val walls = when {
            blocked == 0 -> Cover.NONE
            blocked <= 2 -> Cover.HALF
            blocked <= 4 || blockedLines(b, a) < 5 -> Cover.THREE_QUARTERS
            else -> return Cover.TOTAL
        }
        var props = Cover.NONE
        centreLine(a, b) { c ->
            when (terrainAt(c)) {
                Terrain.LOW_COVER -> props = maxOf(props, Cover.HALF)
                Terrain.HIGH_COVER -> props = Cover.THREE_QUARTERS
                else -> Unit
            }
            true
        }
        return maxOf(walls, props)
    }

    private fun blockedLines(a: Cell, b: Cell) =
        targets.count { (tx, ty) -> !line(a, a.x * 10 + 5, a.y * 10 + 5, b, b.x * 10 + tx, b.y * 10 + ty) { terrainAt(it) != Terrain.WALL } }

    /** Visits the squares strictly between [a] and [b] on the centre line until [open] says stop. */
    private fun centreLine(a: Cell, b: Cell, open: (Cell) -> Boolean) =
        line(a, a.x * 10 + 5, a.y * 10 + 5, b, b.x * 10 + 5, b.y * 10 + 5, open)

    /** Walks a line square by square, in tenths of a square so that no rounding is involved. */
    private inline fun line(a: Cell, x0: Int, y0: Int, b: Cell, x1: Int, y1: Int, open: (Cell) -> Boolean): Boolean {
        val dx = abs(x1 - x0); val dy = abs(y1 - y0)
        val sx = if (x1 > x0) 1 else -1; val sy = if (y1 > y0) 1 else -1
        var cx = a.x; var cy = a.y
        while (cx != b.x || cy != b.y) {
            val toX = abs((if (sx > 0) (cx + 1) * 10 else cx * 10) - x0) * dy
            val toY = abs((if (sy > 0) (cy + 1) * 10 else cy * 10) - y0) * dx
            when {
                dy == 0 || (dx != 0 && toX < toY) -> cx += sx
                dx == 0 || toY < toX -> cy += sy
                else -> {
                    // Exactly through a corner: stopped only if both squares beside it are closed.
                    if (!open(Cell(cx + sx, cy)) && !open(Cell(cx, cy + sy))) return false
                    cx += sx; cy += sy
                }
            }
            if ((cx != b.x || cy != b.y) && !open(Cell(cx, cy))) return false
        }
        return true
    }

    companion object {
        private val targets = listOf(5 to 5, 1 to 1, 9 to 1, 1 to 9, 9 to 9)

        /** [light] uses b for bright, d for dim and a space for dark; without it the map is bright. */
        fun parse(rows: List<String>, light: List<String>? = null, name: String = "Map"): BattleMap {
            val width = rows.maxOf { it.length }
            val terrain = rows.flatMap { row ->
                row.padEnd(width, '.').map { c -> requireNotNull(Terrain.entries.find { it.symbol == c }) { "Unknown terrain '$c'" } }
            }
            val lights = List(rows.size) { y ->
                List(width) { x ->
                    if (light == null) Light.BRIGHT else when (light.getOrNull(y)?.getOrNull(x)) {
                        'b' -> Light.BRIGHT
                        'd' -> Light.DIM
                        else -> Light.DARK
                    }
                }
            }.flatten()
            return BattleMap(name, width, rows.size, terrain, lights)
        }
    }
}
