package compendium.app.settings

import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
enum class Pace(val label: String, val millis: Long) { SLOW("Slow", 1800), NORMAL("Normal", 1000), FAST("Fast", 350) }

@Serializable
data class Prefs(val pace: Pace = Pace.NORMAL, val calm: Boolean = false)

class PrefsFile(dir: File) {
    private val file = File(dir, "prefs.json")
    fun load(): Prefs = runCatching { Json.decodeFromString(Prefs.serializer(), file.readText()) }.getOrDefault(Prefs())
    fun save(prefs: Prefs) { file.parentFile?.mkdirs(); file.writeText(Json.encodeToString(Prefs.serializer(), prefs)) }
}
