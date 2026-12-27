package compendium.app

import compendium.app.ai.Thought
import compendium.app.ai.choicesFor
import compendium.app.table.*
import compendium.rules.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*
import kotlinx.coroutines.*

class AiTableTest {
    private val setup = Setup(Seat.COMPUTER, mapOf("fighter" to Seat.YOU, "rogue" to Seat.COMPUTER, "cleric" to Seat.COMPUTER, "wizard" to Seat.COMPUTER), seed = 11)

    private fun Table.play(stop: Table.() -> Boolean) = runBlocking {
        var n = 0
        while (!stop()) { check(n++ < 2000 && fight.winner == null) { "never got there" }; if (yours) act(Tactics.choose(fight)) else computerTurn(0) }
    }

    @Test fun `a model plays its seat, says its line, and undo takes back both`() {
        val asked = ArrayList<String>()
        val mind = TableMind { fight, recent -> { asked += fight.deciding.id; Thought(choicesFor(fight).first().actions, says = "For the tower!") } }
        val t = Table.start(setup.copy(dm = Seat.YOU, heroes = setup.heroes.mapValues { Seat.COMPUTER }), mind) {}
        t.play { asked.isNotEmpty() }
        val words = t.log.mapNotNull { t.tell(it)?.text }
        assertTrue(words.any { it.endsWith("says, “For the tower!”") }, words.toString())
        assertFalse(t.thinking)
        t.undo()
        assertTrue(t.log.none { "For the tower" in (t.tell(it)?.text ?: "") })
    }

    @Test fun `a choice of two steps is asked for once and played as two`() {
        val asks = AtomicInteger()
        val mind = TableMind { fight, _ ->
            { asks.incrementAndGet(); Thought((choicesFor(fight).firstOrNull { it.actions.size == 2 } ?: choicesFor(fight).last()).actions) }
        }
        val t = Table.start(setup.copy(heroes = setup.heroes.mapValues { Seat.COMPUTER }), mind) {}
        runBlocking {
            var n = 0
            while (true) {
                check(n++ < 500)
                val before = t.fight; val count = asks.get()
                t.computerTurn(0)
                if (asks.get() > count && before.prompt == null && t.fight.prompt == null && t.fight.current.id == before.current.id && t.fight.current.at != before.current.at) {
                    val moved = t.fight; val now = asks.get()
                    t.computerTurn(0)
                    assertEquals(now, asks.get(), "the second step needs no new question")
                    assertTrue(t.fight.turn.actions < moved.turn.actions || t.fight.turn.attacksLeft != moved.turn.attacksLeft || t.fight.prompt != null)
                    return@runBlocking
                }
            }
        }
    }

    @Test fun `when a model fails the tactics finish that turn, and it is asked again on the next`() {
        val turns = ArrayList<Pair<Int, String>>()
        val mind = TableMind { fight, _ -> { turns += fight.round to fight.deciding.id; Thought(emptyList(), trouble = "Home: It couldn't be reached.") } }
        val t = Table.start(setup, mind) {}
        t.play { fight.round == 3 }
        assertEquals("Home: It couldn't be reached.", t.trouble)
        val own = turns.filter { it.second != "fighter" }
        assertEquals(own.toSet().size, own.size, "asked once each turn: $own")
        assertTrue(own.map { it.first }.toSet().size >= 2)
    }

    @Test fun `trouble is forgotten once a model answers again`() {
        var down = true
        val mind = TableMind { fight, _ -> { if (down) Thought(emptyList(), trouble = "down") else Thought(choicesFor(fight).last().actions) } }
        val t = Table.start(setup, mind) {}
        t.play { trouble != null }
        down = false
        t.play { trouble == null }
    }

    @Test fun `an answer that comes after the DM has changed things is dropped`() {
        val ready = CountDownLatch(1); val go = CountDownLatch(1); val asks = AtomicInteger()
        val mind = TableMind { fight, _ ->
            { if (asks.getAndIncrement() == 0) { ready.countDown(); go.await(10, TimeUnit.SECONDS); Thought(choicesFor(fight).first().actions, says = "Too late") } else Thought(choicesFor(fight).last().actions) }
        }
        val t = Table.start(setup.copy(dm = Seat.YOU, heroes = setup.heroes.mapValues { Seat.COMPUTER }), mind) {}
        while (t.yours) t.act(Tactics.choose(t.fight))
        runBlocking {
            val turn = launch(Dispatchers.Default) { t.computerTurn(0) }
            assertTrue(ready.await(10, TimeUnit.SECONDS))
            assertTrue(t.thinking)
            t.act(Action.Overrule(Change.HitPoints("dire-wolf", 3)))
            val changed = t.fight
            go.countDown(); turn.join()
            assertSame(changed, t.fight)
        }
        assertTrue(t.log.none { "Too late" in (t.tell(it)?.text ?: "") })
        assertFalse(t.thinking)
    }

    @Test fun `turning the phone while a model is thinking doesn't ask twice`() {
        val go = CountDownLatch(1); val ready = CountDownLatch(1); val asks = AtomicInteger()
        val mind = TableMind { fight, _ -> { asks.incrementAndGet(); ready.countDown(); go.await(10, TimeUnit.SECONDS); Thought(choicesFor(fight).last().actions) } }
        val t = Table.start(setup.copy(heroes = setup.heroes.mapValues { Seat.COMPUTER }), mind) {}
        runBlocking {
            val first = launch(Dispatchers.Default) { t.computerTurn(0) }
            assertTrue(ready.await(10, TimeUnit.SECONDS))
            first.cancelAndJoin()
            val before = t.fight
            val second = launch(Dispatchers.Default) { t.computerTurn(0) }
            delay(100); go.countDown(); second.join()
            assertNotSame(before, t.fight)
            assertEquals(1, asks.get())
        }
    }

    @Test fun `one turn can't ask forever`() {
        val asks = HashMap<Pair<Int, String>, Int>()
        val mind = TableMind { fight, _ -> { asks.merge(fight.round to fight.deciding.id, 1, Int::plus); Thought(choicesFor(fight).filter { it.actions.first() is Action.Move }.maxByOrNull { it.words }?.actions ?: emptyList(), trouble = null) } }
        val t = Table.start(setup.copy(heroes = setup.heroes.mapValues { Seat.COMPUTER }), mind) {}
        t.play { fight.round == 3 }
        assertTrue(asks.values.max() <= 8, asks.toString())
    }

    @Test fun `a seat without a model is played by the tactics straight away`() {
        val t = Table.start(setup, { _, _ -> null }) {}
        t.play { yours }
        assertNull(t.trouble)
    }
}
