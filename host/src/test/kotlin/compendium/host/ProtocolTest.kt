package compendium.host

import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ProtocolTest {
    @Test
    fun `frames carry their type in t and leave out empty optionals`() {
        val text = TableJson.encodeToString(HostFrame.serializer(), HostFrame.Denied("bad_pin"))
        assertEquals("""{"t":"denied","reason":"bad_pin"}""", text)
        val view = TableJson.encodeToJsonElement(HostFrame.serializer(), HostFrame.View(1, SceneInfo("Tower"))).jsonObject
        assertEquals("view", view["t"]!!.jsonPrimitive.content)
        assertFalse("map" in view)
        assertEquals("[]", view["tokens"].toString())
    }

    @Test
    fun `player frames are read and checked like the website checks them`() {
        assertNotNull(parsePlayerFrame(hello("Jess")))
        assertNotNull(parsePlayerFrame(hello("Jess", pin = null, resume = "abc")))
        assertNull(parsePlayerFrame(hello("Jess", pin = null)))
        assertNull(parsePlayerFrame(hello("Jess", pin = "12")))
        assertNull(parsePlayerFrame(hello("<b>Jess</b>")))
        assertNull(parsePlayerFrame(hello("x".repeat(33))))
        assertNull(parsePlayerFrame(json(PlayerFrame.Hello(2, "Jess", "1234"))))
        assertNull(parsePlayerFrame(json(PlayerFrame.Answer("q 1", "c1"))))
        assertNull(parsePlayerFrame(json(PlayerFrame.Answer("q1", "c1", listOf(1)))))
        assertNull(parsePlayerFrame(json(PlayerFrame.Chat(""))))
        assertNull(parsePlayerFrame(TableJson.parseToJsonElement("""{"t":"overrule","hp":99}""")))
        assertEquals(PlayerFrame.Answer("q1", "c2", listOf(3, 4)), parsePlayerFrame(TableJson.parseToJsonElement("""{"t":"answer","promptId":"q1","choice":"c2","cell":[3,4]}""")))
    }

    @Test
    fun `relay frames match the relay`() {
        assertEquals("""{"t":"open","v":1,"key":"k"}""", TableJson.encodeToString(ToRelay.serializer(), ToRelay.Open(key = "k")))
        assertEquals("""{"t":"close"}""", TableJson.encodeToString(ToRelay.serializer(), ToRelay.Close))
        val opened = TableJson.decodeFromString(FromRelay.serializer(), """{"t":"opened","room":"ABC234","secret":"s","conns":["c1"]}""")
        assertEquals(FromRelay.Opened("ABC234", "s", listOf("c1")), opened)
    }
}
