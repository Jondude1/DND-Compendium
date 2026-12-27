package compendium.app.settings

import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
enum class Pace(val label: String, val millis: Long) { SLOW("Slow", 1800), NORMAL("Normal", 1000), FAST("Fast", 350) }

/** How the battle map looks. Only the look: none of these change a rule. */
@Serializable
data class MapLook(
    val grid: Boolean = true,
    val names: Boolean = false,
    /** Bolder token colours and outlines. */
    val contrast: Boolean = false,
    /** Show places you've seen before, dimmed, instead of hiding them again. */
    val remembered: Boolean = true,
    /** Pulsing turn ring and flickering flames. */
    val motion: Boolean = true,
    /** Draw a map's picture under the grid, when one has been chosen. */
    val pictures: Boolean = true,
)

@Serializable
data class Prefs(val pace: Pace = Pace.NORMAL, val calm: Boolean = false, val map: MapLook = MapLook())

class PrefsFile(dir: File) {
    private val file = File(dir, "prefs.json")
    fun load(): Prefs = runCatching { Json.decodeFromString(Prefs.serializer(), file.readText()) }.getOrDefault(Prefs())
    fun save(prefs: Prefs) { file.parentFile?.mkdirs(); file.writeText(Json.encodeToString(Prefs.serializer(), prefs)) }
}
