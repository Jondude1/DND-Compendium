package compendium.app

import compendium.app.ai.*
import compendium.rules.*
import kotlin.random.Random
import kotlin.test.*

class MindTest {
    private fun fight(seed: Long = 11) = Content.watchtower(seed).state

    /** Plays with the built-in tactics until [stop]. */
    private fun FightState.until(stop: (FightState) -> Boolean): FightState {
        var s = this; var n = 0
        while (!stop(s)) { check(n++ < 3000 && s.winner == null) { "never got there" }; s = Rules.perform(s, Tactics.choose(s)).state }
        return s
    }

    @Test fun `every choice offered is legal, all through many fights`() {
        val random = Random(5)
        var asked = 0; var finished = 0
        repeat(40) { seed ->
            var s = fight(seed.toLong())
            for (n in 0 until 400) {
                if (s.winner != null) { finished++; break }
                val choices = choicesFor(s)
                assertTrue(choices.isNotEmpty() && choices.size <= 60, "${choices.size} choices")
                assertEquals(choices.size, choices.map { it.words }.toSet().size, "each choice reads differently: ${choices.map { it.words }}")
                for (c in choices) assertNull(Rules.whyNot(s, c.actions.first()), c.words)
                asked++
                // Mostly sensible, so that fights also get to their late stages.
                val pick = choices[if (random.nextInt(3) == 0) random.nextInt(choices.size) else 0]
                for (a in pick.actions) { if (s.prompt != null && a !is Action.React) break; val o = Rules.perform(s, a); if (o.problem != null) break; s = o.state }
            }
        }
        assertTrue(asked > 1500 && finished >= 20, "asked $asked, finished $finished")
    }

    @Test fun `a swordsman can walk up and strike in one choice`() {
        val s = fight().until { it.prompt == null && it.current.id == "fighter" && it.turn == TurnState() }
        val strike = choicesFor(s).first { it.actions.last() is Action.Attack && it.actions.size == 2 || it.actions.first() is Action.Attack }
        assertTrue("%" in strike.words && "damage" in strike.words, strike.words)
        assertEquals("End your turn", choicesFor(s).last().words)
    }

    @Test fun `a question about a reaction is a yes or a no`() {
        val s = fight().until { it.prompt != null }
        assertEquals(listOf(Action.React(true), Action.React(false)), choicesFor(s).map { it.actions.single() })
    }

    @Test fun `the enemy is told nothing about a hero it can't see`() {
        val s = fight().until { it.prompt == null && it.current.side == Side.ENEMIES && it.combatants.count { c -> c.side == Side.HEROES && c.standing } == 4 }
        val hidden = s.copy(combatants = s.combatants.map { if (it.id == "rogue") it.copy(hidden = 25) else it })
        val name = s["rogue"].name
        assertTrue(name in battlefield(s, emptyList()) || s.combatants.none { it.side == Side.ENEMIES && s.sees(it, s["rogue"]) })
        assertFalse(name in battlefield(hidden, emptyList()))
        assertTrue(choicesFor(hidden).none { name in it.words })
    }

    @Test fun `with nobody in sight it can press on without learning who is there`() {
        val s = fight().until { it.prompt == null && it.current.side == Side.ENEMIES && it.turn == TurnState() }
        val gone = s.copy(combatants = s.combatants.map { if (it.side == Side.HEROES) it.copy(hidden = 25) else it })
        val words = choicesFor(gone).map { it.words }
        assertTrue(words.any { it.startsWith("Press on") }, "$words")
        assertTrue(words.none { w -> s.combatants.any { it.side == Side.HEROES && it.name in w } })
    }

    @Test fun `each side knows its own hit points and only sees how hurt the other is`() {
        val s = fight().until { it.prompt == null && it.current.id == "fighter" && it.round >= 2 }
        val text = battlefield(s, listOf("The wolf howls"))
        assertTrue("${s["cleric"].hp} of ${s["cleric"].stats.maxHp} HP" in text)
        val seen = s.combatants.filter { it.side == Side.ENEMIES && !it.dead && s.combatants.any { h -> h.side == Side.HEROES && h.standing && s.sees(h, it) } }
        assertTrue(seen.isNotEmpty())
        for (e in seen) { assertTrue(e.name in text); assertFalse("of ${e.stats.maxHp} HP" in text.lines().first { l -> e.name in l }) }
        assertTrue("The wolf howls" in text)
    }

    private val mine = fight().until { it.prompt == null && it.current.id == "fighter" }
    private fun mind(vararg answers: Answer, heard: MutableList<String> = ArrayList()): Mind {
        val left = ArrayDeque(answers.toList())
        return Mind { _, prompt, _ -> heard += prompt; left.removeFirst() }
    }

    @Test fun `the model's pick becomes the action and its line is kept`() {
        val t = mind(Answer.Words("""{"choice": 1, "say": "Hold the door!"}""")).think(mine, "You are Tamsin.", emptyList())
        assertEquals(choicesFor(mine)[0].actions, t.actions)
        assertEquals("Hold the door!", t.says)
        assertNull(t.trouble)
    }

    @Test fun `an answer wrapped in chatter still counts`() {
        val messy = "<think>{maybe 7?}</think>Sure! ```json\n{\"choice\": \"2\", \"say\": \"\"}\n``` Good luck!"
        val t = mind(Answer.Words(messy)).think(mine, "", emptyList())
        assertEquals(choicesFor(mine)[1].actions, t.actions)
        assertNull(t.says)
    }

    @Test fun `a pick that isn't on the list is sent back once, then the tactics take over`() {
        val heard = ArrayList<String>()
        val second = mind(Answer.Words("""{"choice": 999, "say": "x"}"""), Answer.Words("""{"choice": 1, "say": "y"}"""), heard = heard).think(mine, "", emptyList())
        assertEquals(choicesFor(mine)[0].actions, second.actions)
        assertTrue("999" in heard[1] && heard[1].length > heard[0].length)
        val never = mind(Answer.Words("no idea"), Answer.Words("still no idea")).think(mine, "", emptyList())
        assertTrue(never.actions.isEmpty()); assertNotNull(never.trouble)
    }

    @Test fun `a model that can't be reached isn't asked twice`() {
        val t = mind(Answer.Failed("Home: It couldn't be reached.")).think(mine, "", emptyList())
        assertTrue(t.actions.isEmpty())
        assertEquals("Home: It couldn't be reached.", t.trouble)
    }

    @Test fun `a wolf doesn't talk, whatever the model says`() {
        val wolf = fight().until { it.prompt == null && it.current.id == "dire-wolf" }
        val t = mind(Answer.Words("""{"choice":1,"say":"Good evening"}""")).think(wolf, "", emptyList())
        assertTrue(t.actions.isNotEmpty()); assertNull(t.says)
    }

    @Test fun `spoken lines stay short and on one line`() {
        val t = mind(Answer.Words("""{"choice":1,"say":"\"For the\n  crown!\" ${"ha ".repeat(200)}"}""")).think(mine, "", emptyList())
        assertTrue(t.says!!.length <= 161 && '\n' !in t.says!! && !t.says!!.startsWith("\""), t.says)
    }
}
