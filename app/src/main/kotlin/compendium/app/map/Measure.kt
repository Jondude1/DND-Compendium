package compendium.app.map

import compendium.rules.Cell
import kotlin.math.abs
import kotlin.math.max

/** Feet between two squares the way the rules count them: every square is 5 feet, diagonals too. */
fun feetBetween(a: Cell, b: Cell): Int = max(abs(a.x - b.x), abs(a.y - b.y)) * 5
