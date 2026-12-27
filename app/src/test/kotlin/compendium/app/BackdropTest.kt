package compendium.app

import compendium.app.map.Backdrop
import compendium.app.settings.MapLook
import compendium.app.settings.PrefsFile
import compendium.rules.Light
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BackdropTest {
    @Test
    fun `a map's picture is filed under its name and size`() {
        assertEquals("goblin-cave-12x8", Backdrop.key("Goblin Cave", 12, 8))
        assertEquals("the-king-s-road-20x20", Backdrop.key("The King's Road!", 20, 20))
        assertEquals("map-5x5", Backdrop.key("???", 5, 5))
        // Same name, new size: the old picture isn't stretched over a different grid.
        assertTrue(Backdrop.key("Crypt", 10, 10) != Backdrop.key("Crypt", 12, 10))
        assertTrue(Backdrop.key("x".repeat(500), 3, 3).length <= 70)
    }

    @Test
    fun `huge photos are read small and saved no larger than the limit`() {
        assertEquals(1, Backdrop.sampleSize(2000, 1500))
        assertEquals(2, Backdrop.sampleSize(4096, 3000))
        assertEquals(4, Backdrop.sampleSize(12000, 9000))
        assertEquals(1000 to 500, Backdrop.savedSize(1000, 500))
        assertEquals(2048 to 1024, Backdrop.savedSize(6000, 3000))
        assertEquals(1024 to 2048, Backdrop.savedSize(3000, 6000))
        assertEquals(2048 to 1, Backdrop.savedSize(9000, 2))
    }

    @Test
    fun `the picture is cut to the grid's shape from the middle, never stretched`() {
        // A wide picture on a square grid loses its sides.
        assertEquals(Backdrop.Crop(250, 0, 500, 500), Backdrop.crop(1000, 500, 10, 10))
        // A tall picture on a wide grid loses its top and bottom.
        assertEquals(Backdrop.Crop(0, 375, 500, 250), Backdrop.crop(500, 1000, 20, 10))
        // A picture drawn for this grid is used whole.
        assertEquals(Backdrop.Crop(0, 0, 1400, 700), Backdrop.crop(1400, 700, 20, 10))
    }

    @Test
    fun `dim and dark squares are shaded over the picture`() {
        assertEquals(0f, Backdrop.shade(Light.BRIGHT))
        assertTrue(Backdrop.shade(Light.DIM) in 0.1f..0.5f)
        assertTrue(Backdrop.shade(Light.DARK) > Backdrop.shade(Light.DIM))
    }

    @Test
    fun `pictures are on by default and older settings files still load`() {
        assertTrue(MapLook().pictures)
        val dir = Files.createTempDirectory("prefs").toFile()
        dir.resolve("prefs.json").writeText("""{"pace":"FAST","map":{"grid":false}}""")
        val loaded = PrefsFile(dir).load().map
        assertEquals(false, loaded.grid)
        assertTrue(loaded.pictures)
    }
}
