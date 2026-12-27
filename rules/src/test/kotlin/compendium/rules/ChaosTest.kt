package compendium.rules

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Everyone does random things and the DM meddles. Nothing may break, and nothing may be lost by saving. */
class ChaosTest {
    private fun Random.action(s: FightState): Action {
        s.prompt?.let { return Action.React(nextBoolean()) }
        val everyone = s.combatants.map { it.id }
        val cells = s.map.cells()
        fun someone() = everyone.random(this)
        return when (nextInt(20)) {
            in 0..4 -> Action.Move(s.reachable().keys.random(this))
            in 5..8 -> Action.Attack(s.current.stats.weapons.random(this).name, someone())
            in 9..12 -> {
                val spell = Spell.entries.random(this)
                val slot = if (spell.level == 0) 0 else nextInt(spell.level, 3)
                Action.Cast(spell, slot, List(nextInt(0, 5)) { someone() }, cells.random(this).takeIf { nextBoolean() } ?: s[someone()].at)
            }
            13 -> listOf(Action.Dash(nextBoolean()), Action.Disengage(nextBoolean()), Action.Hide(nextBoolean()), Action.Dodge, Action.Search).random(this)
            14 -> listOf(Action.StandUp, Action.SteadyAim, Action.SecondWind, Action.ActionSurge, Action.Help(someone()), Action.Stabilize(someone())).random(this)
            15 -> listOf(Action.PreserveLife(mapOf(someone() to nextInt(1, 16))), Action.DivineSpark(someone(), nextBoolean()), Action.SpiritualStrike(s[someone()].at.let { Cell(it.x + 1, it.y) }, someone())).random(this)
            else -> Action.EndTurn
        }
    }

    private fun Random.meddling(s: FightState): Action {
        val who = s.combatants.random(this)
        val cell = s.map.cells().random(this)
        return when (nextInt(6)) {
            0 -> Action.Overrule(Change.HitPoints(who.id, nextInt(0, who.stats.maxHp + 1)))
            1 -> Action.Overrule(Change.Place(who.id, cell))
            2 -> Action.Overrule(Change.SetCondition(who.id, Condition.entries.filter { it != Condition.UNCONSCIOUS }.random(this), nextBoolean()))
            3 -> Action.Overrule(Change.NextRolls(List(nextInt(1, 4)) { nextInt(1, 21) }))
            4 -> Action.Overrule(Change.House(HouseRules(nextBoolean(), nextBoolean())))
            else -> Action.Stunt("chaos", Ruling(Skill.entries.random(this), nextInt(5, 20), StuntEffect.entries.random(this), who.id, cell, DamagePart(DiceExpr(2, 6), DamageType.FIRE), Terrain.entries.random(this)))
        }
    }

    @Test fun `random play and a meddling DM never break a fight`() {
        var done = 0
        for (seed in 1..400) {
            val random = Random(seed)
            var state = Content.watchtower(seed.toLong()).state
            repeat(250) {
                val dm = random.nextInt(12) == 0
                if (state.winner != null && !dm) return@repeat
                val action = if (dm) random.meddling(state) else random.action(state)
                val chair = if (dm) Chair.DM else Chair.PLAYER
                val outcome = Rules.perform(state, action, chair)
                if (outcome.problem != null) { assertEquals(state, outcome.state); return@repeat }
                done++
                if (done % 25 == 0) assertEquals(outcome.state, Rules.perform(FightState.fromJson(state.toJson()), action, chair).state, "seed $seed: $action after a reload")
                outcome.events.forEach { e -> e.sentence { id -> outcome.state[id].name } }
                state = outcome.state
                val broken = Invariants.check(state)
                assertTrue(broken.isEmpty(), "seed $seed after $action: $broken")
            }
        }
        println("$done random actions")
        assertTrue(done > 10_000, "only $done legal actions were tried")
    }
}
