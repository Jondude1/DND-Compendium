package compendium.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TableTest {
    private val base = fight(hero("a", 0, 0), foe("b", 1, 0), foe("d", 9, 9))
    private val trip = Action.Stunt("I yank the rug out from under him", Ruling(Skill.ATHLETICS, 12, StuntEffect.PRONE, target = "b"))

    @Test fun `a player can't overrule or rule on a stunt, whoever the DM is`() {
        assertTrue("Only the DM" in base.refuses(Action.Overrule(Change.HitPoints("b", 1))))
        assertTrue("Only the DM" in base.refuses(Action.Overrule(Change.House(HouseRules(flanking = true)))))
        assertTrue("Only the DM" in base.refuses(trip))
    }

    @Test fun `a stunt takes effect only when the check succeeds, and costs the action`() {
        val good = base.loading(12).act(trip, Chair.DM)
        assertTrue(Condition.PRONE in good["b"].conditions)
        assertEquals(0, good.turn.actions)
        assertEquals(emptySet(), base.loading(11).act(trip, Chair.DM)["b"].conditions)
    }

    @Test fun `stunts can move, help, hinder, hurt or change the ground`() {
        fun ruling(effect: StuntEffect, target: String? = null, cell: Cell? = null, damage: DamagePart? = null, terrain: Terrain? = null) =
            Action.Stunt("trick", Ruling(Skill.ACROBATICS, 10, effect, target, cell, damage, terrain))
        assertEquals(Cell(3, 0), base.loading(10).act(ruling(StuntEffect.MOVE, "b", Cell(3, 0)), Chair.DM)["b"].at)
        assertTrue(base.loading(10).act(ruling(StuntEffect.ADVANTAGE), Chair.DM)["a"].has(EffectKind.EDGE))
        assertTrue(base.loading(10).act(ruling(StuntEffect.DISADVANTAGE, "b"), Chair.DM)["b"].has(EffectKind.HINDERED))
        assertEquals(27, base.loading(10, 3).act(ruling(StuntEffect.DAMAGE, "b", damage = DamagePart(DiceExpr(1, 6), DamageType.FIRE)), Chair.DM)["b"].hp)
        assertEquals(Terrain.DIFFICULT, base.loading(10).act(ruling(StuntEffect.TERRAIN, cell = Cell(4, 4), terrain = Terrain.DIFFICULT), Chair.DM).map.terrainAt(Cell(4, 4)))
    }

    @Test fun `stunt rulings stay within sensible limits`() {
        base.refuses(Action.Stunt("x", Ruling(Skill.ATHLETICS, 40, StuntEffect.PRONE, "b")), Chair.DM)
        base.refuses(Action.Stunt("x", Ruling(Skill.ATHLETICS, 10, StuntEffect.DAMAGE, "b", damage = DamagePart(DiceExpr(10, 10), DamageType.FIRE))), Chair.DM)
        base.refuses(Action.Stunt("x", Ruling(Skill.ATHLETICS, 10, StuntEffect.MOVE, "b", cell = Cell(0, 0))), Chair.DM)
        base.refuses(Action.Stunt("x", Ruling(Skill.ATHLETICS, 10, StuntEffect.PRONE, "nobody")), Chair.DM)
    }

    @Test fun `the DM can change hit points, places, conditions, rolls and house rules, and the log says so`() {
        val outcome = base.run(Action.Overrule(Change.HitPoints("b", 7), "he was already hurt"), Chair.DM)
        assertEquals(7, outcome.state["b"].hp)
        assertEquals("he was already hurt", outcome.only<Event.Overruled>().why)
        assertEquals(Cell(5, 5), base.act(Action.Overrule(Change.Place("b", Cell(5, 5))), Chair.DM)["b"].at)
        base.refuses(Action.Overrule(Change.Place("b", Cell(0, 0))), Chair.DM)
        assertTrue(Condition.STUNNED in base.act(Action.Overrule(Change.SetCondition("b", Condition.STUNNED, true)), Chair.DM)["b"].conditions)
        assertTrue(base.act(Action.Overrule(Change.House(HouseRules(flanking = true))), Chair.DM).house.flanking)
        val fixed = base.act(Action.Overrule(Change.NextRolls(listOf(20, 6, 6))), Chair.DM).act(Action.Attack("Club", "b"))
        assertEquals(30 - 15, fixed["b"].hp)
    }

    @Test fun `the DM can bring back the dead and undo an ending`() {
        val won = fight(hero("a", 0, 0), foe("b", 1, 0).copy(hp = 1)).loading(19, 6).act(Action.Attack("Club", "b"))
        val back = won.act(Action.Overrule(Change.HitPoints("b", 10)), Chair.DM)
        assertNull(back.winner)
        assertEquals(false to 10, back["b"].dead to back["b"].hp)
        back.act(Action.EndTurn)
    }

    @Test fun `someone brought back where another creature now stands wakes beside them`() {
        val body = foe("b", 1, 0).copy(hp = 0, dead = true)
        val state = fight(hero("a", 1, 0), body, foe("d", 9, 9)).act(Action.Overrule(Change.HitPoints("b", 10)), Chair.DM)
        assertEquals(5, state["b"].area.distanceTo(state["a"].area))
    }

    @Test fun `undo returns to exactly the earlier fight`() {
        val history = History(base)
        history.perform(Action.Move(Cell(0, 1)))
        val before = history.state
        history.perform(Action.Attack("Club", "b"))
        history.perform(Action.Attack("Club", "b")).let { assertTrue(it.problem != null) }
        assertEquals(before, history.undo())
        assertEquals(base, history.undo())
        assertNull(history.undo())
        assertEquals(emptyList(), history.events)
    }

    @Test fun `a fight saved in the middle of a move loads and carries on the same`() {
        val asking = base.act(Action.Move(Cell(0, 6)))
        assertIs<Prompt.OpportunityAttack>(asking.prompt)
        val loaded = FightState.fromJson(asking.toJson())
        assertEquals(asking, loaded)
        assertEquals(asking.act(Action.React(true)), loaded.act(Action.React(true)))
    }

    private fun Outcome.lines() = events.map { e -> e.sentence { state[it].name } }

    @Test fun `the log names the weapon and shows the math`() {
        assertEquals(
            listOf("A attacks B with Club: 15 + 5 = 20 against AC 15, hit", "B takes 7 damage from Club (4 + 3 bludgeoning), 23 HP left"),
            base.loading(15, 4).run(Action.Attack("Club", "b")).lines(),
        )
        val grazing = fight(Content.fighter(Cell(0, 0)), foe("b", 1, 0)).loading(2).run(Action.Attack("Greatsword", "b"))
        assertEquals("B takes 3 damage from Graze (3 slashing), 27 HP left", grazing.lines().last())
        val sneaky = fight(Content.rogue(Cell(0, 0)), hero("c", 2, 0), foe("b", 1, 0)).loading(15, 4, 2, 5).run(Action.Attack("Shortsword", "b"))
        assertEquals("B takes 14 damage from Shortsword (4 + 3 piercing; 2+5 piercing from Sneak Attack), 16 HP left", sneaky.lines()[1])
    }

    @Test fun `every kind of log line reads as a sentence and survives saving`() {
        val history = History(Content.watchtower(seed = 5).state)
        while (history.state.winner == null) history.perform(Tactics.choose(history.state))
        val lines = history.events.map { e -> e.sentence { history.state[it].name } }
        assertTrue(lines.none { it.isBlank() || "null" in it || "Lambda" in it || "compendium." in it })
        assertEquals(history.events, eventsFromJson(eventsToJson(history.events)))
    }
}
