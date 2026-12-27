package compendium.app

import compendium.app.map.feetBetween
import compendium.app.settings.MapLook
import compendium.app.settings.Prefs
import compendium.app.settings.PrefsFile
import compendium.rules.Cell
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class MapLookTest {
    @Test
    fun `the ruler counts every square as 5 feet, diagonals too`() {
        assertEquals(15, feetBetween(Cell(0, 0), Cell(3, 0)))
        assertEquals(15, feetBetween(Cell(0, 0), Cell(3, 3)))
        assertEquals(25, feetBetween(Cell(2, 5), Cell(0, 0)))
        assertEquals(0, feetBetween(Cell(4, 4), Cell(4, 4)))
    }

    @Test
    fun `map settings save, load, and older settings files still load`() {
        val dir = Files.createTempDirectory("prefs").toFile()
        val file = PrefsFile(dir)
        file.save(Prefs(map = MapLook(grid = false, names = true)))
        assertEquals(MapLook(grid = false, names = true), file.load().map)
        dir.resolve("prefs.json").writeText("""{"pace":"FAST","calm":true}""")
        val old = file.load()
        assertEquals(MapLook(), old.map)
        assertFalse(old.map.contrast)
    }
}
