package compendium.app.table

import java.io.File

/**
 * Keeps the fight under way in one file. When it is over, it moves into the campaign database.
 * A save is written beside the old one and then swapped in, so a crash can't leave half a file.
 */
class Saves(private val dir: File) {
    private val file = File(dir, "fight.json")

    @Synchronized
    fun save(table: SavedTable) {
        dir.mkdirs()
        val new = File(dir, "fight.json.new")
        new.writeText(table.toText())
        if (!new.renameTo(file)) { file.delete(); check(new.renameTo(file)) { "Couldn't save the fight" } }
    }

    @Synchronized
    fun load(): SavedTable? {
        if (!file.exists()) return null
        savedFromText(file.readText())?.let { return it }
        file.renameTo(File(dir, "fight.damaged-${System.currentTimeMillis()}.json"))
        return null
    }

    @Synchronized
    fun clear() { file.delete() }
}
