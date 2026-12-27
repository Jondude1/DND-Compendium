package compendium.app.map

import compendium.rules.BattleMap
import compendium.rules.Light
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The maths behind a map picture: a picture drawn under the grid that changes nothing in the rules.
 * Plain Kotlin, so it can be tested without a phone.
 */
object Backdrop {
    /** The longest side a picture is kept at. 2048 pixels is sharp on a tablet and safe for a phone's memory. */
    const val LONGEST = 2048

    /** The file name a map's picture is kept under: the map's name and size, so a reshaped map doesn't wear the old picture. */
    fun key(map: BattleMap): String = key(map.name, map.width, map.height)

    fun key(name: String, width: Int, height: Int): String {
        val slug = name.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }.joinToString("-").take(60).ifEmpty { "map" }
        return "$slug-${width}x$height"
    }

    /** The power of two to shrink a picture by while reading it, so a huge photo never loads at full size. */
    fun sampleSize(width: Int, height: Int, longest: Int = LONGEST): Int {
        var s = 1
        while (max(width, height) / (s * 2) >= longest) s *= 2
        return s
    }

    /** The size a picture is saved at: no larger than [longest] on its longest side, the same shape. */
    fun savedSize(width: Int, height: Int, longest: Int = LONGEST): Pair<Int, Int> {
        val big = max(width, height)
        if (big <= longest) return width to height
        val k = longest.toDouble() / big
        return max(1, (width * k).roundToInt()) to max(1, (height * k).roundToInt())
    }

    /** The part of the picture to show: the middle of it, cut to the grid's shape so nothing is stretched. */
    data class Crop(val x: Int, val y: Int, val width: Int, val height: Int)

    fun crop(pictureWidth: Int, pictureHeight: Int, columns: Int, rows: Int): Crop {
        val grid = columns.toDouble() / rows
        val picture = pictureWidth.toDouble() / pictureHeight
        return if (picture > grid) {
            val w = (pictureHeight * grid).roundToInt().coerceIn(1, pictureWidth)
            Crop((pictureWidth - w) / 2, 0, w, pictureHeight)
        } else {
            val h = (pictureWidth / grid).roundToInt().coerceIn(1, pictureHeight)
            Crop(0, (pictureHeight - h) / 2, pictureWidth, h)
        }
    }

    /** How dark to lay over the picture in each light, so dim and dark squares still read as dim and dark. */
    fun shade(light: Light): Float = when (light) {
        Light.BRIGHT -> 0f
        Light.DIM -> 0.32f
        Light.DARK -> 0.62f
    }
}
