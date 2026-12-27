package compendium.app

import compendium.app.table.*
import compendium.app.update.*
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class SavesAndUpdatesTest {
    private val dir: File = createTempDirectory("saves").toFile()
    private val some = run { var s: SavedTable? = null; Table.start(Setup(Seat.YOU, emptyMap(), seed = 1)) { s = it }.also { it.saveNow() }; s!! }

    @Test fun `a fight is written and read back`() {
        val saves = Saves(dir)
        assertNull(saves.load())
        saves.save(some)
        assertEquals(some, saves.load())
        saves.clear()
        assertNull(saves.load())
    }

    @Test fun `a damaged save is set aside instead of crashing the app or being lost`() {
        File(dir, "fight.json").writeText("{ not a save")
        assertNull(Saves(dir).load())
        assertTrue(dir.listFiles()!!.any { it.name.startsWith("fight.damaged") })
    }

    @Test fun `a save that stops halfway leaves the old one alone`() {
        val saves = Saves(dir)
        saves.save(some)
        File(dir, "fight.json.new").writeText("half")
        assertEquals(some, saves.load())
    }

    private fun release(tag: String, vararg assets: String) =
        """{"tag_name":"$tag","body":"What changed","assets":[${assets.joinToString { """{"name":"$it","browser_download_url":"https://github.com/x/$it","size":12}""" }}]}"""

    @Test fun `a newer release is offered with its APK`() {
        val update = newerRelease(release("v1.0.12", "notes.txt", "DNDCompendium-v1.0.12.apk"), installed = 11)
        assertEquals(12, update?.build)
        assertEquals("https://github.com/x/DNDCompendium-v1.0.12.apk", update?.url)
    }

    @Test fun `the same, an older or a broken release is not offered`() {
        assertNull(newerRelease(release("v1.0.11", "a.apk"), installed = 11))
        assertNull(newerRelease(release("v1.0.9", "a.apk"), installed = 11))
        assertNull(newerRelease(release("v1.0.12", "notes.txt"), installed = 11))
        assertNull(newerRelease(release("web-3", "a.apk"), installed = 1))
        assertNull(newerRelease("<html>rate limited</html>", installed = 1))
    }

    @Test fun `only github addresses are followed when downloading`() {
        assertTrue(trustedDownload("https://github.com/Jondude1/DND-Compendium/releases/download/v1/a.apk"))
        assertTrue(trustedDownload("https://release-assets.githubusercontent.com/x?sig=1"))
        assertFalse(trustedDownload("http://github.com/a.apk"))
        assertFalse(trustedDownload("https://github.com.evil.example/a.apk"))
    }
}
