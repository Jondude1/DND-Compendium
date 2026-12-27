package compendium.app

import compendium.app.ai.*
import compendium.app.table.*
import compendium.rules.*
import kotlin.test.*

class StuntTest {
    private val setup = Setup(Seat.COMPUTER, mapOf("fighter" to Seat.YOU, "rogue" to Seat.COMPUTER, "cleric" to Seat.COMPUTER, "wizard" to Seat.COMPUTER), seed = 11)
    private fun yourTurn(mind: TableMind? = null, near: Boolean = true) = Table.start(setup, mind) {}.also { t ->
        var n = 0
        while (!(t.yours && t.fight.prompt == null)) { check(n++ < 500); if (t.yours) t.act(Tactics.choose(t.fight)) else t.computerActs() }
        // Puts the wolf in plain sight beside the fighter.
        if (near) t.replace(t.fight.copy(combatants = t.fight.combatants.map { c ->
            if (c.id != "dire-wolf") c else t.fight.map.cells().map { c.copy(at = it, hp = 22, dead = false, conditions = emptySet()) }.first { w -> w.area.distanceTo(t.fight.current.area) == 5 && w.area.cells.all { !t.fight.map.terrainAt(it).solid } && t.fight.combatants.none { o -> o.id != "dire-wolf" && !o.dead && w.area.cells.any { it in o.area } } }
        }))
    }
    private fun ruling(allowed: Boolean = true, skill: String = "Athletics", dc: Int = 15, effect: String = "prone", target: String = "Dire Wolf", x: Int = 0, y: Int = 0, damage: String = "", type: String = "", terrain: String = "", because: String = "It's heavy, but off balance.") =
        Answer.Words("""{"allowed":$allowed,"skill":"$skill","dc":$dc,"effect":"$effect","target":"$target","x":$x,"y":$y,"damage":"$damage","type":"$type","terrain":"$terrain","because":"$because"}""")
    private fun judge(vararg answers: Answer, heard: MutableList<String> = ArrayList()): StuntJudge { val left = ArrayDeque(answers.toList()); return StuntJudge { _, p, _ -> heard += p; left.removeFirst() } }
    private val fight = yourTurn().fight

    @Test fun `the DM's ruling becomes one the rules accept`() {
        val v = assertIs<Verdict.Allowed>(judge(ruling()).judge(fight, "You are the DM.", "I shove the wolf over"))
        assertEquals(Ruling(Skill.ATHLETICS, 15, StuntEffect.PRONE, "dire-wolf"), v.ruling)
        assertEquals("It's heavy, but off balance.", v.because)
        assertNull(Rules.whyNot(fight, Action.Stunt("I shove the wolf over", v.ruling), Chair.DM))
    }

    @Test fun `every kind of effect can be ruled`() {
        assertEquals(StuntEffect.ADVANTAGE, assertIs<Verdict.Allowed>(judge(ruling(effect = "advantage", target = "")).judge(fight, "", "x")).ruling.effect)
        assertEquals(DamagePart(DiceExpr.parse("2d6"), DamageType.FIRE), assertIs<Verdict.Allowed>(judge(ruling(effect = "damage", damage = "2d6", type = "fire")).judge(fight, "", "x")).ruling.damage)
        val free = fight.map.cells().first { c -> !fight.map.terrainAt(c).solid && fight.combatants.none { c in it.area } }
        assertEquals(Terrain.DIFFICULT, assertIs<Verdict.Allowed>(judge(ruling(effect = "terrain", target = "", x = free.x, y = free.y, terrain = "difficult")).judge(fight, "", "x")).ruling.terrain)
        // A square that won't do is moved to the closest one that will.
        val moved = assertIs<Verdict.Allowed>(judge(ruling(effect = "move", target = "Tamsin", x = fight["dire-wolf"].at.x, y = fight["dire-wolf"].at.y)).judge(fight, "", "x")).ruling
        assertNotEquals(fight["dire-wolf"].at, moved.cell)
        assertNull(Rules.whyNot(fight, Action.Stunt("x", moved), Chair.DM))
    }

    @Test fun `a no comes with its reason`() {
        assertEquals("There's no chandelier here.", assertIs<Verdict.No>(judge(ruling(allowed = false, because = "There's no chandelier here.")).judge(fight, "", "x")).why)
    }

    @Test fun `a ruling that breaks the rules goes back, then the DM gives up`() {
        val heard = ArrayList<String>()
        assertIs<Verdict.Allowed>(judge(ruling(effect = "damage", damage = "20d10", type = "fire"), ruling(), heard = heard).judge(fight, "", "x"))
        assertTrue("3d6" in heard[1], heard[1])
        assertIs<Verdict.Trouble>(judge(ruling(skill = "Juggling"), Answer.Words("hm")).judge(fight, "", "x"))
        assertIs<Verdict.Trouble>(judge(ruling(target = "The Dragon King"), ruling(dc = 99)).judge(fight, "", "x"))
        assertEquals("down", assertIs<Verdict.Trouble>(judge(Answer.Failed("down")).judge(fight, "", "x")).why)
    }

    @Test fun `the DM isn't told about enemies the hero can't see`() {
        val hidden = fight.copy(combatants = fight.combatants.map { if (it.side == Side.ENEMIES) it.copy(hidden = 30) else it })
        val heard = ArrayList<String>()
        judge(ruling(effect = "advantage", target = ""), heard = heard).judge(hidden, "", "I look around")
        assertFalse("Hobgoblin" in heard[0] || "Dire Wolf" in heard[0])
        assertIs<Verdict.Trouble>(judge(ruling(), ruling()).judge(hidden, "", "I shove the wolf"))
    }

    private class Judge(var verdict: Verdict) : TableMind {
        var asked = 0
        override fun question(fight: FightState, recent: List<String>): (() -> Thought)? = null
        override fun ruling(fight: FightState, words: String): (() -> Verdict) = { asked++; verdict }
    }
    private fun Table.settled() { var n = 0; while (stunt?.verdict == null) { check(n++ < 500); Thread.sleep(10) } }

    @Test fun `you hear the ruling first and nothing is spent until you go for it`() {
        val mind = Judge(Verdict.Allowed(Ruling(Skill.ATHLETICS, 5, StuntEffect.PRONE, "dire-wolf"), "It's off balance."))
        val t = yourTurn(mind)
        val before = t.fight
        t.explain("Nobody is in range.")
        t.askStunt("I shove the wolf over"); t.settled()
        assertNull(t.notice, "an old message doesn't hang around")
        assertSame(before, t.fight)
        t.tryStunt()
        assertEquals(0, t.fight.turn.actions)
        assertNull(t.stunt)
        val told = t.log.mapNotNull { t.tell(it) }
        assertTrue(told.any { it.tone == Tone.DM && "Athletics, DC 5" in it.text }, "$told")
        assertTrue(told.any { "tries a stunt: I shove the wolf over" in it.text })
    }

    @Test fun `asking the same thing again in the same turn gets the same ruling`() {
        val mind = Judge(Verdict.Allowed(Ruling(Skill.ATHLETICS, 20, StuntEffect.PRONE, "dire-wolf"), "Hard."))
        val t = yourTurn(mind)
        t.askStunt("Shove it!"); t.settled(); t.dropStunt()
        mind.verdict = Verdict.Allowed(Ruling(Skill.ATHLETICS, 5, StuntEffect.PRONE, "dire-wolf"), "Easy.")
        t.askStunt("  shove IT! "); t.settled()
        assertEquals(20, (t.stunt!!.verdict as Verdict.Allowed).ruling.dc)
        assertEquals(1, mind.asked)
    }

    @Test fun `a no costs nothing, and without an AI DM it says how to get one`() {
        val t = yourTurn(Judge(Verdict.No("There's nothing to swing on.")))
        val before = t.fight
        t.askStunt("I swing"); t.settled(); t.tryStunt()
        assertSame(before, t.fight)
        val alone = yourTurn(null)
        assertNotNull(alone.stuntOff)
        assertNull(yourTurn(Judge(Verdict.No(""))).stuntOff)
    }
}
