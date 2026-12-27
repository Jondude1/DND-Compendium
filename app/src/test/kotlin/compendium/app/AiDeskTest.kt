package compendium.app

import compendium.app.ai.*
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class AiDeskTest {
    private val vault = PlainVault()
    private var changed = 0
    private fun desk(vararg replies: WebReply) = AiDesk(Models(createTempDirectory("d").toFile(), vault, ScriptedWeb(*replies))) { changed++ }
    private fun AiDesk.settled() = apply { var n = 0; while (busy != null) { check(n++ < 500); Thread.sleep(10) } }
    private val list = WebReply(200, """{"data":[{"id":"claude-haiku-5-5","display_name":"Claude Haiku 5.5"}]}""")

    @Test fun `a key finds its models, and choosing one connects and tests it`() {
        val d = desk(list, claudeSays("""{"choice":2,"say":"Ready"}"""))
        d.add(Kind.CLAUDE); d.edit { it.copy(key = " sk-1 ") }
        d.find(); d.settled()
        assertEquals(listOf("claude-haiku-5-5" to "Claude Haiku 5.5"), d.draft!!.offered)
        d.choose("claude-haiku-5-5"); d.settled()
        assertNull(d.draft)
        val c = d.models.connections.single()
        assertEquals("sk-1", vault.keys[c.id])
        assertTrue(d.checks.getValue(c.id).startsWith("Works"), d.checks.toString())
        assertTrue(changed > 0)
        d.remove(c.id)
        assertTrue(d.models.connections.isEmpty() && vault.keys.isEmpty())
    }

    @Test fun `it says what's missing before asking anyone`() {
        val d = desk()
        d.add(Kind.CLAUDE); d.find(); d.settled()
        assertNotNull(d.problem)
        d.add(Kind.SERVER); assertNull(d.problem)
        d.edit { it.copy(address = "http://example.com") }; d.find(); d.settled()
        assertTrue("https" in d.problem!!)
    }

    @Test fun `a wrong key keeps the form open with the reason`() {
        val d = desk(WebReply(401, "{}"))
        d.add(Kind.CLAUDE); d.edit { it.copy(key = "bad") }; d.find(); d.settled()
        assertTrue("key" in d.problem!!); assertNotNull(d.draft)
        assertTrue(d.models.connections.isEmpty() && vault.keys.isEmpty())
    }

    @Test fun `changing a model keeps the key`() {
        val d = desk(list, claudeSays("""{"choice":2,"say":""}"""))
        d.models.put(Connection("c1", Kind.CLAUDE, "Claude", model = "old"), "sk-1")
        d.change("c1"); d.settled()
        d.choose("claude-haiku-5-5"); d.settled()
        assertEquals("claude-haiku-5-5", d.models["c1"]!!.model); assertEquals("sk-1", vault.keys["c1"])
        assertEquals(1, d.models.connections.size)
    }

    @Test fun `a model that can't follow the form is said to be a poor fit`() {
        val d = desk(serverSays("I would love to help!"))
        d.models.put(Connection("s1", Kind.SERVER, "Home", "http://10.0.0.2/v1", "tiny"), null)
        d.check("s1"); d.settled()
        assertTrue("Another model" in d.checks.getValue("s1"))
    }
}
