package compendium.host

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class PlayerBookTest {
    private val book = PlayerBook(rounds = 1000, maxPlayers = 2)
    private fun hi(name: String, pin: String? = "4321", resume: String? = null) = PlayerFrame.Hello(1, name, pin, resume)

    @Test
    fun `a new name joins and keeps only hashes`() {
        val a = assertIs<Admission.Admitted>(book.admit(hi("Jess"), 0))
        assertTrue(a.isNew)
        assertTrue("4321" !in a.player.pinHash && a.resume !in a.player.resumeHash)
    }

    @Test
    fun `a known name needs the right PIN or resume token, in any case`() {
        val first = assertIs<Admission.Admitted>(book.admit(hi("Jess"), 0))
        assertEquals("bad_pin", assertIs<Admission.Refused>(book.admit(hi("jess", "0000"), 1)).reason)
        val byPin = assertIs<Admission.Admitted>(book.admit(hi("JESS"), 2))
        assertEquals(first.player.id, byPin.player.id)
        assertNotEquals(first.resume, byPin.resume)
        // The old token stops working once a new one is issued.
        assertIs<Admission.Refused>(book.admit(hi("Jess", null, first.resume), 3))
        assertIs<Admission.Admitted>(book.admit(hi("Jess", null, byPin.resume), 4))
    }

    @Test
    fun `five wrong PINs lock the name for ten minutes`() {
        book.admit(hi("Jess"), 0)
        repeat(5) { book.admit(hi("Jess", "000$it"), 1000L + it) }
        val locked = assertIs<Admission.Refused>(book.admit(hi("Jess"), 2000))
        assertTrue("10 minutes" in locked.text)
        assertIs<Admission.Admitted>(book.admit(hi("Jess"), 2000 + PlayerBook.LOCKOUT_MS))
    }

    @Test
    fun `the table fills up and kicked players stay out`() {
        val a = assertIs<Admission.Admitted>(book.admit(hi("A"), 0))
        book.admit(hi("B"), 0)
        assertEquals("full", assertIs<Admission.Refused>(book.admit(hi("C"), 0)).reason)
        book.kick(a.player.id)
        assertEquals("kicked", assertIs<Admission.Refused>(book.admit(hi("A"), 0)).reason)
        assertIs<Admission.Admitted>(book.admit(hi("C"), 0))
    }

    @Test
    fun `one seat holds one player`() {
        val a = assertIs<Admission.Admitted>(book.admit(hi("A"), 0)).player
        val b = assertIs<Admission.Admitted>(book.admit(hi("B"), 0)).player
        book.seat(a.id, "seat-1")
        book.seat(b.id, "seat-1")
        assertEquals(null, book[a.id]!!.seat)
        assertEquals(b.id, book.bySeat("seat-1")!!.id)
    }
}
