package compendium.rules

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AttackTest {
    private fun duel(a: Combatant = hero("a", 0, 0), b: Combatant = foe("b", 1, 0), vararg more: Combatant) = fight(a, b, *more)
    private fun FightState.mode(weapon: String = "Club", target: String = "b") = Forecast.attack(this, current.id, weapon, target).mode

    @Test fun `an attack hits when the total meets armor class`() {
        val hit = duel().loading(10, 4).run(Action.Attack("Club", "b"))
        assertEquals(30 - 7, hit.state["b"].hp)
        assertEquals(15, hit.only<Event.AttackRolled>().total)
        assertEquals(30, duel().loading(9).act(Action.Attack("Club", "b"))["b"].hp)
    }

    @Test fun `a natural 20 always hits and doubles the dice only`() {
        val b = foe("b", 1, 0, block("b", ac = 40))
        assertEquals(30 - (2 + 5 + 3), duel(b = b).loading(20, 2, 5).act(Action.Attack("Club", "b"))["b"].hp)
    }

    @Test fun `a natural 1 always misses`() {
        assertEquals(30, duel(b = foe("b", 1, 0, block("b", ac = 2))).loading(1).act(Action.Attack("Club", "b"))["b"].hp)
    }

    @Test fun `improved critical scores on a 19`() {
        val champion = hero("a", 0, 0, block("a", traits = setOf(Trait.IMPROVED_CRITICAL)))
        assertTrue(duel(a = champion).loading(19, 1, 1).run(Action.Attack("Club", "b")).only<Event.AttackRolled>().critical)
        assertFalse(duel().loading(19, 1).run(Action.Attack("Club", "b")).only<Event.AttackRolled>().critical)
    }

    @Test fun `one action gives as many attacks as the stat block says, with movement between`() {
        val captain = hero("a", 0, 0, block("a", attacks = 2))
        var state = duel(a = captain).loading(2, 2).act(Action.Attack("Club", "b"))
        state = state.act(Action.Move(Cell(1, 1))).act(Action.Attack("Club", "b"))
        state.refuses(Action.Attack("Club", "b"))
    }

    @Test fun `reach and range are enforced`() {
        val state = duel(b = foe("b", 3, 0))
        assertTrue("reach" in state.refuses(Action.Attack("Club", "b")))
        assertEquals(RollMode.NORMAL, state.mode("Bow"))
        assertEquals(RollMode.DISADVANTAGE, duel(b = foe("b", 20, 0)).mode("Bow"))
    }

    @Test fun `shooting with an enemy beside you has disadvantage unless it is incapacitated`() {
        assertEquals(RollMode.DISADVANTAGE, duel().mode("Bow"))
        val stunned = duel(b = foe("b", 5, 0), more = arrayOf(foe("c", 1, 0).copy(conditions = setOf(Condition.STUNNED))))
        assertEquals(RollMode.NORMAL, stunned.mode("Bow"))
    }

    @Test fun `prone helps attackers up close and hurts them from afar`() {
        val prone = setOf(Condition.PRONE)
        assertEquals(RollMode.ADVANTAGE, duel(b = foe("b", 1, 0).copy(conditions = prone)).mode())
        assertEquals(RollMode.DISADVANTAGE, duel(b = foe("b", 4, 0).copy(conditions = prone)).mode("Bow"))
        assertEquals(RollMode.DISADVANTAGE, duel(a = hero("a", 0, 0).copy(conditions = prone)).mode())
    }

    @Test fun `darkness gives disadvantage to the one who cannot see and advantage to the one who can`() {
        val dark = BattleMap.parse(List(5) { "....." }, light = List(5) { "     " })
        val human = hero("a", 0, 0); val goblin = foe("b", 1, 0, block("b", darkvision = 60))
        assertEquals(RollMode.DISADVANTAGE, Forecast.attack(fight(human, goblin, map = dark), "a", "Club", "b").mode)
        assertEquals(RollMode.ADVANTAGE, Forecast.attack(fight(human, goblin, map = dark), "b", "Club", "a").mode)
    }

    @Test fun `total cover stops an attack and partial cover raises armor class`() {
        val wall = BattleMap.parse(listOf("..#..", "..#.."))
        assertTrue("cover" in fight(hero("a", 0, 0), foe("b", 4, 0), map = wall).refuses(Action.Attack("Bow", "b")))
        val rubble = BattleMap.parse(listOf("..o.."))
        assertEquals(17, Forecast.attack(fight(hero("a", 0, 0), foe("b", 4, 0), map = rubble), "a", "Bow", "b").armorClass)
    }

    @Test fun `pack tactics needs a working ally beside the target`() {
        val wolf = hero("a", 0, 0, block("a", traits = setOf(Trait.PACK_TACTICS)))
        assertEquals(RollMode.NORMAL, duel(a = wolf).mode())
        assertEquals(RollMode.ADVANTAGE, duel(a = wolf, more = arrayOf(hero("c", 2, 0))).mode())
        assertEquals(RollMode.NORMAL, duel(a = wolf, more = arrayOf(hero("c", 2, 0).copy(conditions = setOf(Condition.STUNNED)))).mode())
    }

    @Test fun `aura of authority reaches 10 feet and stops when the captain is incapacitated`() {
        val captain = hero("cap", 2, 0, block("cap", traits = setOf(Trait.AURA_OF_AUTHORITY)))
        assertEquals(RollMode.ADVANTAGE, duel(more = arrayOf(captain.copy(at = Cell(0, 2)))).mode())
        assertEquals(RollMode.NORMAL, duel(more = arrayOf(captain.copy(at = Cell(0, 3)))).mode())
        assertEquals(RollMode.NORMAL, duel(more = arrayOf(captain.copy(at = Cell(0, 2), conditions = setOf(Condition.STUNNED)))).mode())
    }

    @Test fun `sneak attack needs advantage or an ally beside the target, once a turn, with the right weapon`() {
        val knife = club.copy(name = "Knife", finesse = true)
        val rogue = hero("a", 0, 0, block("a", traits = setOf(Trait.SNEAK_ATTACK), weapons = listOf(knife, club), attacks = 2)).let { it.copy(stats = it.stats.copy(sneakAttackDice = 2)) }
        assertEquals(30 - 4, duel(a = rogue).loading(15, 1).act(Action.Attack("Knife", "b"))["b"].hp)
        val flanked = duel(a = rogue, more = arrayOf(hero("c", 2, 0)))
        val once = flanked.loading(15, 1, 6, 6).act(Action.Attack("Knife", "b"))
        assertEquals(30 - 16, once["b"].hp)
        assertEquals(30 - 16 - 4, once.loading(15, 1).act(Action.Attack("Knife", "b"))["b"].hp)
        assertEquals(30 - 4, flanked.loading(15, 1).act(Action.Attack("Club", "b"))["b"].hp)
        // Prone attacker: disadvantage rules out the ally route.
        val prone = duel(a = rogue.copy(conditions = setOf(Condition.PRONE)), more = arrayOf(hero("c", 2, 0)))
        assertEquals(30 - 4, prone.loading(15, 15, 1).act(Action.Attack("Knife", "b"))["b"].hp)
    }

    @Test fun `weapon mastery - graze hurts on a miss, vex sets up the next attack, slow cuts speed`() {
        fun armed(m: Mastery) = hero("a", 0, 0, block("a", weapons = listOf(club.copy(mastery = m)), attacks = 2))
        assertEquals(27, duel(a = armed(Mastery.GRAZE)).loading(2).act(Action.Attack("Club", "b"))["b"].hp)
        val vexed = duel(a = armed(Mastery.VEX)).loading(15, 1).act(Action.Attack("Club", "b"))
        assertEquals(RollMode.ADVANTAGE, vexed.mode())
        assertEquals(RollMode.NORMAL, vexed.loading(2, 2).act(Action.Attack("Club", "b")).mode())
        assertEquals(20, duel(a = armed(Mastery.SLOW)).loading(15, 1).act(Action.Attack("Club", "b"))["b"].speed)
    }

    @Test fun `resistance halves only its own damage type, rounding down`() {
        val venom = club.copy(damage = listOf(DamagePart(DiceExpr(1, 6, 1), DamageType.SLASHING), DamagePart(DiceExpr(1, 4), DamageType.POISON)))
        val dwarf = foe("b", 1, 0, block("b", resistances = setOf(DamageType.POISON)))
        val state = duel(a = hero("a", 0, 0, block("a", weapons = listOf(venom))), b = dwarf).loading(15, 4, 3).act(Action.Attack("Club", "b"))
        assertEquals(30 - 5 - 1, state["b"].hp)
    }

    @Test fun `temporary hit points go first`() {
        val state = duel(b = foe("b", 1, 0).copy(tempHp = 5)).loading(15, 4).act(Action.Attack("Club", "b"))
        assertEquals(0 to 28, state["b"].tempHp to state["b"].hp)
    }

    @Test fun `flanking helps only when the house rules say so`() {
        val more = arrayOf(hero("c", 2, 0))
        assertEquals(RollMode.NORMAL, duel(more = more).mode())
        assertEquals(RollMode.ADVANTAGE, fight(hero("a", 0, 0), foe("b", 1, 0), *more, house = HouseRules(flanking = true)).mode())
        assertEquals(RollMode.NORMAL, fight(hero("a", 0, 0), foe("b", 1, 0), hero("c", 1, 1), house = HouseRules(flanking = true)).mode())
    }

    @Test fun `brutal criticals max out the first set of dice when the house rules say so`() {
        val state = fight(hero("a", 0, 0), foe("b", 1, 0), house = HouseRules(brutalCriticals = true)).loading(20, 2)
        assertEquals(30 - (6 + 2 + 3), state.act(Action.Attack("Club", "b"))["b"].hp)
    }

    @Test fun `the forecast matches what the dice do`() {
        val lucky = setOf(Trait.LUCKY)
        val cases = listOf(
            duel(b = foe("b", 1, 0, block("b", hp = 9999))),
            duel(a = hero("a", 0, 0, block("a", traits = lucky)), b = foe("b", 1, 0, block("b", hp = 9999)).copy(conditions = setOf(Condition.PRONE))),
            duel(a = hero("a", 0, 0, block("a", traits = setOf(Trait.IMPROVED_CRITICAL))).copy(conditions = setOf(Condition.PRONE)), b = foe("b", 1, 0, block("b", hp = 9999))),
        )
        for (case in cases) {
            val forecast = Forecast.attack(case, "a", "Club", "b")
            var hits = 0; var damage = 0L; val n = 20_000
            for (seed in 1L..n) {
                val after = case.copy(diceState = seed * 7919).run(Action.Attack("Club", "b"))
                if (after.only<Event.AttackRolled>().hit) hits++
                damage += 9999 - after.state["b"].hp
            }
            assertTrue(abs(hits * 100.0 / n - forecast.hitChance * 100) < 1.5, "${hits * 100.0 / n} against ${forecast.hitChance * 100}")
            assertTrue(abs(damage.toDouble() / n - forecast.averageDamage) < 0.15, "${damage.toDouble() / n} against ${forecast.averageDamage}")
        }
    }
}
