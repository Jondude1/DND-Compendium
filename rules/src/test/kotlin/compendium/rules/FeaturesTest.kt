package compendium.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FeaturesTest {
    private fun fighter(x: Int = 0, y: Int = 0) = Content.fighter(Cell(x, y)).copy(id = "fig")
    private fun rogue(x: Int = 0, y: Int = 0) = Content.rogue(Cell(x, y)).copy(id = "rog")
    private fun cleric(x: Int = 0, y: Int = 0) = Content.cleric(Cell(x, y)).copy(id = "cle")
    private fun target(x: Int = 1, y: Int = 0) = foe("b", x, y, block("b", hp = 60))

    @Test fun `second wind heals 1d10 plus level as a bonus action, twice`() {
        var state = fight(fighter().copy(hp = 5), target(9)).loading(4).act(Action.SecondWind)
        assertEquals(12, state["fig"].hp)
        assertEquals(1, state.turn.actions)
        state.refuses(Action.SecondWind)
        state = state.act(Action.EndTurn).act(Action.EndTurn).act(Action.SecondWind)
        assertTrue("left" in state.act(Action.EndTurn).act(Action.EndTurn).refuses(Action.SecondWind))
    }

    @Test fun `action surge gives one more action, but not for magic`() {
        val state = fight(fighter(), target()).loading(2).act(Action.Attack("Greatsword", "b"))
        state.refuses(Action.Attack("Greatsword", "b"))
        val surged = state.act(Action.ActionSurge)
        surged.allows(Action.Attack("Greatsword", "b"))
        surged.refuses(Action.ActionSurge)
        val caster = Content.cleric(Cell(0, 0)).copy(id = "fig", resources = mapOf(Resource.ACTION_SURGE to 1))
        val spent = fight(caster, target()).act(Action.Cast(Spell.SACRED_FLAME, targets = listOf("b"))).act(Action.ActionSurge)
        assertTrue("magic" in spent.refuses(Action.Cast(Spell.SACRED_FLAME, targets = listOf("b"))))
        spent.allows(Action.Dodge)
    }

    @Test fun `a champion's critical hit allows half speed without opportunity attacks`() {
        val state = fight(fighter(), target()).act(Action.Move(Cell(0, 1))).loading(20, 1, 1, 1, 1, 1, 1, 1, 1).act(Action.Attack("Greatsword", "b"))
        assertEquals(15, state.turn.safeFeet)
        val away = state.act(Action.Move(Cell(0, 4)))
        assertNull(away.prompt)
        assertEquals(25, away.movementLeft)
        assertEquals(0, state.act(Action.ActionSurge).turn.safeFeet)
    }

    @Test fun `savage attacker rolls weapon dice twice once per turn and keeps the better`() {
        assertEquals(60 - 13, fight(fighter(), target()).loading(15, 1, 2, 4, 6).act(Action.Attack("Greatsword", "b"))["b"].hp)
    }

    @Test fun `cunning action dashes, disengages or hides as a bonus action`() {
        val state = fight(rogue(), target(9)).act(Action.Dash(bonus = true))
        assertEquals(60 to 1, state.movementLeft to state.turn.actions)
        fight(fighter(), target(9)).refuses(Action.Dash(bonus = true))
    }

    @Test fun `steady aim gives advantage and costs all movement`() {
        val state = fight(rogue(), target(9)).act(Action.SteadyAim)
        assertEquals(RollMode.ADVANTAGE, Forecast.attack(state, "rog", "Shortbow", "b").mode)
        assertEquals(0, state.movementLeft)
        assertTrue("moved" in fight(rogue(), target(9)).act(Action.Move(Cell(1, 0))).refuses(Action.SteadyAim))
    }

    @Test fun `hiding needs good cover from every enemy and a 15`() {
        val map = BattleMap.parse(listOf(".#...", ".#...", "....."))
        assertTrue("see" in fight(rogue(0, 2), target(4, 2), map = map).refuses(Action.Hide(bonus = true)))
        val behind = fight(rogue(), target(4, 0), map = map)
        assertEquals(15, behind.loading(8).act(Action.Hide(bonus = true))["rog"].hidden)
        assertNull(behind.loading(7).act(Action.Hide(bonus = true))["rog"].hidden)
    }

    @Test fun `attacking from hiding has advantage and gives you away`() {
        val map = BattleMap.parse(listOf(".#...", ".#...", "....."))
        val hidden = fight(rogue(), target(4, 0), map = map).loading(20).act(Action.Hide(bonus = true)).act(Action.Move(Cell(2, 2)))
        assertNotNull(hidden["rog"].hidden)
        assertEquals(RollMode.ADVANTAGE, Forecast.attack(hidden, "rog", "Shortbow", "b").mode)
        assertNull(hidden.loading(2, 2).act(Action.Attack("Shortbow", "b"))["rog"].hidden)
        assertNull(hidden.act(Action.EndTurn)["rog"].hidden)
    }

    @Test fun `a hidden creature can't be targeted until it is found by searching`() {
        val map = BattleMap.parse(listOf(".#...", ".#...", "....."))
        val state = fight(rogue(), target(4, 0), map = map).loading(10).act(Action.Hide(bonus = true)).act(Action.EndTurn)
        assertTrue("knows where" in state.act(Action.Move(Cell(2, 2))).edit("rog") { copy(at = Cell(0, 2)) }.refuses(Action.Attack("Bow", "rog")))
        assertNotNull(state.loading(16).act(Action.Search)["rog"].hidden)
        assertNull(state.loading(17).act(Action.Search)["rog"].hidden)
    }

    @Test fun `help gives the next ally advantage`() {
        val state = fight(fighter(), hero("a", 2, 0), target()).act(Action.Help("b")).act(Action.EndTurn)
        assertEquals(RollMode.ADVANTAGE, Forecast.attack(state, "a", "Club", "b").mode)
        assertEquals(RollMode.NORMAL, Forecast.attack(state.act(Action.EndTurn).act(Action.EndTurn), "a", "Club", "b").mode)
    }

    @Test fun `dodge gives attackers disadvantage and helps dexterity saves`() {
        val state = fight(fighter(), target()).act(Action.Dodge).act(Action.EndTurn)
        assertEquals(RollMode.DISADVANTAGE, Forecast.attack(state, "b", "Club", "fig").mode)
    }

    @Test fun `preserve life shares 15 points among bloodied allies, up to half their hit points`() {
        val state = fight(cleric(), hero("a", 1, 0).copy(hp = 5), hero("c", 2, 0).copy(hp = 12), hero("d", 3, 0).copy(hp = 20), target(9))
        val healed = state.act(Action.PreserveLife(mapOf("a" to 10, "c" to 3)))
        assertEquals(15 to 15, healed["a"].hp to healed["c"].hp)
        assertEquals(1, healed["cle"].resources[Resource.CHANNEL_DIVINITY])
        state.refuses(Action.PreserveLife(mapOf("a" to 11)))
        state.refuses(Action.PreserveLife(mapOf("d" to 1)))
        state.refuses(Action.PreserveLife(mapOf("a" to 10, "c" to 6)))
    }

    @Test fun `divine spark heals or harms`() {
        val state = fight(cleric(), hero("a", 1, 0).copy(hp = 5), target(4))
        assertEquals(5 + 9, state.loading(6).act(Action.DivineSpark("a", heal = true))["a"].hp)
        assertEquals(60 - 9, state.loading(6, 5).act(Action.DivineSpark("b", heal = false))["b"].hp)
        assertEquals(60 - 4, state.loading(6, 13).act(Action.DivineSpark("b", heal = false))["b"].hp)
    }

    @Test fun `the four heroes and three enemies match the rules text`() {
        val f = Content.fighter(Cell(0, 0)).stats; val w = Content.wolf(Cell(0, 0)).stats; val cap = Content.captain(Cell(0, 0)).stats
        assertEquals(listOf(17, 28, 30), listOf(f.ac, f.maxHp, f.speed))
        assertEquals(listOf(14, 22, 50, 2), listOf(w.ac, w.maxHp, w.speed, w.size.side))
        assertEquals(listOf(17, 58, 2, 4), listOf(cap.ac, cap.maxHp, cap.attacksPerAction, cap.initiativeBonus))
        assertEquals(listOf(18, 11, 3), Content.warrior(Cell(0, 0)).stats.let { listOf(it.ac, it.maxHp, it.initiativeBonus) })
        assertEquals(15, Content.wizard(Cell(0, 0)).armorClass)
    }

    @Test fun `campfire light falls off with distance and stops at walls`() {
        val map = BattleMap.parse(listOf("......#...", "......#...")).litBy(listOf(LightSource(Cell(0, 0), 10, 20)), Light.DARK)
        assertEquals(listOf(Light.BRIGHT, Light.DIM, Light.DARK), listOf(2, 4, 5).map { map.lightAt(Cell(it, 0)) })
        assertFalse(map.lightAt(Cell(7, 0)) != Light.DARK)
    }
}
