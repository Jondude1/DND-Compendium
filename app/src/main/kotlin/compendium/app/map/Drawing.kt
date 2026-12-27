package compendium.app.map

import kotlin.math.hypot

/** A point on the map, in squares: (0.5, 0.5) is the middle of the top-left square. */
data class MapPoint(val x: Float, val y: Float) {
    fun distanceTo(o: MapPoint) = hypot(x - o.x, y - o.y)
}

/** What a finger does on the map. */
enum class MapTool(val label: String, val tip: String) {
    MOVE("✋", "Move and select"),
    MEASURE("📏", "Measure"),
    PEN("✏", "Draw freehand"),
    LINE("╱", "Draw a line"),
    BOX("▭", "Draw a box"),
    CIRCLE("◯", "Draw a circle");

    val draws get() = this == PEN || this == LINE || this == BOX || this == CIRCLE
}

/** One drawing on the map. Drawings are only marks: they never change a rule. */
data class Mark(val tool: MapTool, val points: List<MapPoint>, val colour: Long) {
    init { require(tool.draws && points.isNotEmpty()) }
    val start get() = points.first()
    val end get() = points.last()
}

/** The marks on one map, with undo. Kept while the table is open. */
class Sketch {
    var marks: List<Mark> = emptyList(); private set
    var shown = true

    /** The mark being drawn right now, if any. */
    var drawing: Mark? = null; private set

    fun begin(tool: MapTool, at: MapPoint, colour: Long) {
        drawing = if (tool.draws) Mark(tool, listOf(at), colour) else null
    }

    /** Adds a point; freehand lines skip points closer than a tenth of a square, shapes keep only their two ends. */
    fun extend(at: MapPoint) {
        val d = drawing ?: return
        drawing = when (d.tool) {
            MapTool.PEN -> if (d.end.distanceTo(at) < MIN_STEP) d else d.copy(points = d.points + at)
            else -> d.copy(points = listOf(d.start, at))
        }
    }

    /** Keeps the mark if it's more than a speck. */
    fun finish() {
        val d = drawing ?: return
        drawing = null
        if (d.points.size > 1 && d.start.distanceTo(d.end) + (if (d.tool == MapTool.PEN) d.points.size * MIN_STEP else 0f) >= MIN_STEP) marks = marks + d
    }

    fun cancel() { drawing = null }
    fun undo() { marks = marks.dropLast(1) }
    fun clear() { marks = emptyList() }

    companion object {
        const val MIN_STEP = 0.1f
        /** Ember, sky, leaf and bone, from the app's palette. */
        val colours = listOf(0xFFF0A63CL, 0xFF7FC0E0L, 0xFF8CCB8AL, 0xFFEDE8DAL)
    }
}
