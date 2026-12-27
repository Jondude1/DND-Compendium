package compendium.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpellsTest {
    private fun wizard(x: Int = 0, y: Int = 0) = Content.wizard(Cell(x, y)).copy(id = "wiz")
    private fun cleric(x: Int = 0, y: Int = 0) = Content.cleric(Cell(x, y)).copy(id = "cle")
    private fun target(x: Int = 5, y: Int = 0, hp: Int = 60, ac: Int = 15) = foe("b", x, y, block("b", hp = hp, ac = ac))
    private fun ally(id: String, x: Int, y: Int) = hero(id, x, y)

    @Test fun `only one spell slot can be spent in a turn, but a cantrip still works`() {
        val state = fight(cleric(), ally("a", 1, 0).copy(hp = 5), target())
            .act(Action.Cast(Spell.HEALING_WORD, targets = listOf("a")))
        assertTrue("slot" in state.refuses(Action.Cast(Spell.GUIDING_BOLT, targets = listOf("b"))))
        state.allows(Action.Cast(Spell.SACRED_FLAME, targets = listOf("b")))
    }

    @Test fun `slots run out and a lower spell can use a higher slot`() {
        val state = fight(wizard().copy(slots = listOf(0, 1)), target())
        assertTrue("slot" in state.refuses(Action.Cast(Spell.MAGIC_MISSILE, targets = List(3) { "b" })))
        val after = state.loading(1, 1, 1, 1).act(Action.Cast(Spell.MAGIC_MISSILE, slot = 2, targets = List(4) { "b" }))
        assertEquals(60 - 8, after["b"].hp)
        assertEquals(listOf(0, 0), after["wiz"].slots)
    }

    @Test fun `magic missile always hits and shield stops all of it`() {
        val state = fight(wizard(), target()).loading(4, 4, 4).act(Action.Cast(Spell.MAGIC_MISSILE, targets = List(3) { "b" }))
        assertEquals(60 - 15, state["b"].hp)
        val duel = fight(wizard(), wizard(5, 0).copy(id = "evil", side = Side.ENEMIES)).act(Action.Cast(Spell.MAGIC_MISSILE, targets = List(3) { "evil" }))
        assertIs<Prompt.CastShield>(duel.prompt)
        val blocked = duel.act(Action.React(true))
        assertEquals(20, blocked["evil"].hp)
        assertNull(blocked.prompt)
        assertEquals(20 - 6, duel.loading(1, 1, 1).act(Action.React(false))["evil"].hp)
    }

    @Test fun `shield turns a hit into a miss and lasts until the caster's next turn`() {
        // Mage Armor: AC 15. A 16 hits, but not against 20.
        val state = fight(foe("b", 1, 0), wizard()).loading(11).act(Action.Attack("Club", "wiz"))
        assertIs<Prompt.CastShield>(state.prompt)
        val shielded = state.act(Action.React(true))
        assertEquals(20, shielded["wiz"].hp)
        assertEquals(20, shielded["wiz"].armorClass)
        assertEquals(15, shielded.act(Action.EndTurn)["wiz"].armorClass)
        assertEquals(20 - 7, state.loading(4).act(Action.React(false))["wiz"].hp)
    }

    @Test fun `shield is not offered when it could not help or cannot be cast`() {
        assertNull(fight(foe("b", 1, 0), wizard()).loading(19, 4).act(Action.Attack("Club", "wiz")).prompt)
        assertNull(fight(foe("b", 1, 0), wizard().copy(reactionUsed = true)).loading(11, 4).act(Action.Attack("Club", "wiz")).prompt)
        assertNull(fight(foe("b", 1, 0), wizard().copy(slots = listOf(0, 0))).loading(11, 4).act(Action.Attack("Club", "wiz")).prompt)
    }

    @Test fun `scorching ray makes three separate attacks`() {
        val outcome = fight(wizard(), target()).loading(15, 6, 6, 2, 15, 1, 1).run(Action.Cast(Spell.SCORCHING_RAY, targets = List(3) { "b" }))
        assertEquals(listOf(true, false, true), outcome.events.filterIsInstance<Event.AttackRolled>().map { it.hit })
        assertEquals(60 - 14, outcome.state["b"].hp)
    }

    @Test fun `shatter hurts everyone near the point, friends too, and half on a save`() {
        val state = fight(wizard(), ally("a", 8, 2), target(6, 0), foe("far", 12, 0))
            .loading(4, 4, 4, 5, 13).act(Action.Cast(Spell.SHATTER, at = Cell(7, 0)))
        assertEquals(30 - 12, state["a"].hp)
        assertEquals(60 - 6, state["b"].hp)
        assertEquals(30, state["far"].hp)
    }

    @Test fun `misty step teleports without provoking and needs a free square in sight`() {
        val state = fight(wizard(), target(1, 0))
        val gone = state.act(Action.Cast(Spell.MISTY_STEP, at = Cell(6, 0)))
        assertEquals(Cell(6, 0), gone["wiz"].at)
        assertNull(gone.prompt)
        assertEquals(30, gone.movementLeft)
        state.refuses(Action.Cast(Spell.MISTY_STEP, at = Cell(1, 0)))
        state.refuses(Action.Cast(Spell.MISTY_STEP, at = Cell(7, 0)))
        assertTrue("already" in state.refuses(Action.Cast(Spell.MISTY_STEP, at = Cell(0, 0))))
    }

    @Test fun `an evoker's cantrip deals half damage on a miss`() {
        assertEquals(60 - 4, fight(wizard(), target()).loading(2, 9).act(Action.Cast(Spell.FIRE_BOLT, targets = listOf("b")))["b"].hp)
    }

    @Test fun `ray of frost slows by 10 feet until the caster's next turn`() {
        val state = fight(wizard(), target()).loading(15, 3).act(Action.Cast(Spell.RAY_OF_FROST, targets = listOf("b")))
        assertEquals(20, state["b"].speed)
        assertEquals(30, state.act(Action.EndTurn).act(Action.EndTurn)["b"].speed)
    }

    @Test fun `bless adds a d4 to attacks and saves for up to three allies`() {
        val state = fight(cleric(), ally("a", 1, 0), ally("c", 2, 0), target(3, 0)).act(Action.Cast(Spell.BLESS, targets = listOf("cle", "a", "c"))).act(Action.EndTurn)
        val attack = state.act(Action.Move(Cell(2, 1))).loading(7, 4, 2).run(Action.Attack("Club", "b")).only<Event.AttackRolled>()
        assertEquals(4 to 16, attack.bless to attack.total)
        fight(cleric(), target()).refuses(Action.Cast(Spell.BLESS, targets = listOf("cle", "cle")))
    }

    @Test fun `shield of faith gives 2 armor class`() {
        assertEquals(20, fight(cleric(), target()).act(Action.Cast(Spell.SHIELD_OF_FAITH, targets = listOf("cle")))["cle"].armorClass)
    }

    @Test fun `guiding bolt gives the next attack advantage, once`() {
        val state = fight(cleric(), ally("a", 4, 0), target()).loading(15, 1, 1, 1, 1).act(Action.Cast(Spell.GUIDING_BOLT, targets = listOf("b"))).act(Action.EndTurn)
        assertEquals(RollMode.ADVANTAGE, Forecast.attack(state, "a", "Club", "b").mode)
        assertEquals(RollMode.NORMAL, Forecast.attack(state.loading(2, 3).act(Action.Attack("Club", "b")), "a", "Club", "b").mode)
    }

    @Test fun `life cleric healing adds 2 plus the slot level`() {
        val hurt = ally("a", 1, 0).copy(hp = 1)
        assertEquals(1 + 2 + 3 + 3, fight(cleric(), hurt, target()).loading(1, 1).act(Action.Cast(Spell.HEALING_WORD, targets = listOf("a")))["a"].hp)
        assertEquals(1 + 16 + 3 + 3, fight(cleric(), hurt, target()).loading(8, 8).act(Action.Cast(Spell.CURE_WOUNDS, targets = listOf("a")))["a"].hp)
        assertEquals(1 + 4 + 3 + 4, fight(cleric(), hurt, target()).loading(1, 1, 1, 1).act(Action.Cast(Spell.HEALING_WORD, slot = 2, targets = listOf("a")))["a"].hp)
    }

    @Test fun `healing wakes a dying hero, still prone, with death saves cleared`() {
        val dying = ally("a", 1, 0).copy(hp = 0, conditions = setOf(Condition.UNCONSCIOUS, Condition.PRONE), deathFailures = 2)
        val state = fight(cleric(), dying, target()).loading(1, 1).act(Action.Cast(Spell.HEALING_WORD, targets = listOf("a")))
        assertEquals(setOf(Condition.PRONE), state["a"].conditions)
        assertEquals(0, state["a"].deathFailures)
        val turn = state.act(Action.EndTurn)
        assertEquals("a", turn.current.id)
        turn.allows(Action.StandUp)
    }

    @Test fun `spiritual weapon strikes when cast and again on later turns`() {
        var state = fight(cleric(), target(8, 0)).loading(15, 5).act(Action.Cast(Spell.SPIRITUAL_WEAPON, targets = listOf("b"), at = Cell(7, 0)))
        assertEquals(60 - 8, state["b"].hp)
        state = state.act(Action.EndTurn).act(Action.EndTurn)
        state.refuses(Action.SpiritualStrike(Cell(1, 0), "b"))
        state = state.loading(15, 1).act(Action.SpiritualStrike(Cell(9, 0), "b"))
        assertEquals(60 - 8 - 4, state["b"].hp)
        assertEquals(1, state.turn.actions)
    }

    @Test fun `sacred flame ignores partial cover`() {
        val map = BattleMap.parse(listOf("...H."))
        val outcome = fight(cleric(), target(4, 0), map = map).loading(13).run(Action.Cast(Spell.SACRED_FLAME, targets = listOf("b")))
        val save = outcome.only<Event.Saved>()
        assertEquals(0, save.bonus)
        assertTrue(save.success)
        assertEquals(60, outcome.state["b"].hp)
    }

    @Test fun `concentration needs a save of 10 or half the damage`() {
        val blessed = fight(cleric(), ally("a", 1, 0), foe("b", 0, 1)).act(Action.Cast(Spell.BLESS, targets = listOf("a"))).act(Action.EndTurn).act(Action.EndTurn)
        val held = blessed.loading(18, 1, 9).run(Action.Attack("Club", "cle"))
        assertEquals(10, held.only<Event.Saved>().dc)
        assertNotNull(held.state["cle"].concentration)
        val lost = blessed.loading(18, 1, 8).act(Action.Attack("Club", "cle"))
        assertNull(lost["cle"].concentration)
        assertFalse(lost["a"].has(EffectKind.BLESS))
        val big = fight(cleric().copy(hp = 24), foe("b", 1, 0, block("b", weapons = listOf(club.copy(damage = listOf(DamagePart(DiceExpr(1, 4, 21), DamageType.FORCE)))))))
            .act(Action.Cast(Spell.SHIELD_OF_FAITH, targets = listOf("cle"))).act(Action.EndTurn)
        assertEquals(11, big.loading(18, 2, 20).run(Action.Attack("Club", "cle")).only<Event.Saved>().dc)
    }

    @Test fun `a new concentration spell or falling ends the old one for everyone`() {
        val blessed = fight(cleric(), ally("a", 1, 0), foe("b", 0, 1)).act(Action.Cast(Spell.BLESS, targets = listOf("cle", "a")))
        val swapped = blessed.act(Action.EndTurn).act(Action.EndTurn).act(Action.EndTurn).act(Action.Cast(Spell.SHIELD_OF_FAITH, targets = listOf("a")))
        assertFalse(swapped["a"].has(EffectKind.BLESS))
        assertTrue(swapped["a"].has(EffectKind.SHIELD_OF_FAITH))
        val fallen = blessed.edit("cle") { copy(hp = 1) }.act(Action.EndTurn).act(Action.EndTurn).loading(18, 6).act(Action.Attack("Club", "cle"))
        assertEquals(0, fallen["cle"].hp)
        assertFalse(fallen["a"].has(EffectKind.BLESS))
    }

    @Test fun `bless runs out after a minute`() {
        var state = fight(cleric(), target()).act(Action.Cast(Spell.BLESS, targets = listOf("cle")))
        repeat(9) { state = state.act(Action.EndTurn).act(Action.EndTurn) }
        assertTrue(state["cle"].has(EffectKind.BLESS))
        state = state.act(Action.EndTurn).act(Action.EndTurn)
        assertFalse(state["cle"].has(EffectKind.BLESS))
    }

    @Test fun `spells need a clear path, range and a spell the caster knows`() {
        val wall = BattleMap.parse(listOf("..#..", "..#.."))
        assertTrue("cover" in fight(wizard(), target(4, 0), map = wall).refuses(Action.Cast(Spell.FIRE_BOLT, targets = listOf("b"))))
        assertTrue("range" in fight(cleric(), target(20, 0)).refuses(Action.Cast(Spell.SACRED_FLAME, targets = listOf("b"))))
        assertTrue("know" in fight(cleric(), target()).refuses(Action.Cast(Spell.FIRE_BOLT, targets = listOf("b"))))
        fight(wizard(), target()).refuses(Action.Cast(Spell.SHIELD))
    }
}
