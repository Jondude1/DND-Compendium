package compendium.rules

/**
 * Plays any seat without an AI. It is what a fight falls back on when a model is slow, offline or keeps
 * choosing something illegal. Every choice it returns has been checked against the rules.
 */
object Tactics {
    fun choose(s: FightState): Action {
        s.prompt?.let { return Action.React(wantsReaction(s, it)) }
        val c = s.current
        if (!c.canAct || s.winner != null) return Action.EndTurn
        return ideas(s, c).firstOrNull { Rules.whyNot(s, it) == null } ?: Action.EndTurn
    }

    private fun wantsReaction(s: FightState, prompt: Prompt) = when (prompt) {
        is Prompt.OpportunityAttack -> true
        is Prompt.CastShield -> prompt.total != null || s[prompt.who].bloodied || s.queue.count { it is Step.Dart } >= 2
    }

    /** Things worth trying, best first. Only what is needed gets worked out. */
    private fun ideas(s: FightState, c: Combatant) = sequence {
        val foes = s.foesOf(c).filter { it.standing }
        if (foes.isEmpty()) return@sequence
        if (Condition.PRONE in c.conditions) yield(Action.StandUp)
        rescue(s, c)?.let { yield(it) }
        if (s.turn.bonusReady && c.hp <= c.stats.maxHp - 10) yield(Action.SecondWind)
        if (Trait.STEADY_AIM in c && !s.turn.moved && s.turn.actions > 0 && !c.has(EffectKind.EDGE)) {
            val shot = bestAttack(s, c, foes, listOf(c.at to 0))
            if (shot != null && shot.mode != RollMode.ADVANTAGE) yield(Action.SteadyAim)
        }
        if (s.turn.actions > 0 || s.turn.attacksLeft > 0) {
            if (s.turn.actions > s.turn.surgeActions) magic(s, c, foes)?.let { yield(it) }
            val plan = bestAttack(s, c, foes, squares(s, c))
            if (plan != null) {
                if (plan.at != c.at) yield(Action.Move(plan.at))
                yield(plan.action)
            }
        }
        bonusMagic(s, c, foes)?.let { yield(it) }
        if (s.turn.actions == 0 && s.round <= 3 && foes.any { it.area.distanceTo(c.area) <= 5 }) yield(Action.ActionSurge)
        if (Trait.CUNNING_ACTION in c && s.turn.actions == 0) yield(Action.Hide(bonus = true))
        if (s.turn.dashes > 0) approach(s, c, foes)?.let { yield(it) }
        if (s.turn.actions > 0) {
            approach(s, c, foes)?.let { yield(it) }
            if (foes.none { it.area.distanceTo(c.area) <= s.movementLeft + 5 }) yield(Action.Dash())
            yield(Action.Dodge)
        }
    }

    private fun rescue(s: FightState, c: Combatant): Action? {
        val allies = s.alliesOf(c) + c
        val fallen = allies.filter { it.hp == 0 && !it.dead }.minByOrNull { it.area.distanceTo(c.area) }
        val slot = c.slots.indexOfFirst { it > 0 } + 1
        val pool = c.stats.level * 5
        val bloodied = allies.filter { it.bloodied && it.area.distanceTo(c.area) <= 30 }.sortedBy { it.hp }
        if (Trait.PRESERVE_LIFE in c && bloodied.sumOf { it.stats.maxHp / 2 - it.hp } >= pool * 2 / 3) {
            var left = pool
            val shares = bloodied.associate { t -> t.id to minOf(left, t.stats.maxHp / 2 - t.hp).also { left -= it } }.filterValues { it > 0 }
            Action.PreserveLife(shares).takeIf { Rules.whyNot(s, it) == null }?.let { return it }
        }
        val patient = fallen ?: allies.filter { it.hp * 3 <= it.stats.maxHp }.minByOrNull { it.hp } ?: return null
        if (slot > 0) Action.Cast(Spell.HEALING_WORD, slot, listOf(patient.id)).takeIf { Rules.whyNot(s, it) == null }?.let { return it }
        if (fallen != null && !fallen.stable && c.stats.casting == null) return null
        return null
    }

    private fun magic(s: FightState, c: Combatant, foes: List<Combatant>): Action? {
        val known = c.stats.casting?.known ?: return null
        val options = ArrayList<Pair<Double, Action>>()
        fun offer(worth: Double, action: Action) { if (Rules.whyNot(s, action) == null) options += worth to action }
        if (Spell.BLESS in known && c.concentration == null && s.round <= 2) {
            val near = (s.alliesOf(c) + c).filter { it.standing && it.area.distanceTo(c.area) <= 30 }.sortedByDescending { it.stats.weapons.size }.take(3)
            if (near.size >= 2) offer(4.0 * near.size, Action.Cast(Spell.BLESS, targets = near.map { it.id }))
        }
        if (Spell.SHATTER in known) for (f in foes) for (dy in -2..2) for (dx in -2..2) {
            val at = Cell(f.at.x + dx, f.at.y + dy)
            val hit = s.inShatter(at)
            if (hit.count { it.side != c.side } >= 2 && hit.none { it.side == c.side }) offer(hit.sumOf { minOf(10.0, it.hp.toDouble()) }, Action.Cast(Spell.SHATTER, at = at))
        }
        for (f in foes) {
            if (Spell.SCORCHING_RAY in known) {
                val each = Forecast.strike(s, spellStrike(c, f.id, Spell.SCORCHING_RAY, 2))
                if (each.problem == null) offer(minOf(each.averageDamage * 3, f.hp + 2.0), Action.Cast(Spell.SCORCHING_RAY, targets = List(3) { f.id }))
            }
            if (Spell.MAGIC_MISSILE in known) offer(minOf(10.5, f.hp.toDouble()) + if (f.hp <= 9) 5 else 0, Action.Cast(Spell.MAGIC_MISSILE, targets = List(3) { f.id }))
            for (spell in listOf(Spell.GUIDING_BOLT, Spell.FIRE_BOLT)) if (spell in known) {
                val f1 = Forecast.strike(s, spellStrike(c, f.id, spell, spell.level))
                if (f1.problem == null) offer(minOf(f1.averageDamage, f.hp + 1.0), Action.Cast(spell, targets = listOf(f.id)))
            }
            if (Spell.SACRED_FLAME in known) offer(2.5, Action.Cast(Spell.SACRED_FLAME, targets = listOf(f.id)))
        }
        return options.maxByOrNull { it.first }?.second
    }

    private fun bonusMagic(s: FightState, c: Combatant, foes: List<Combatant>): Action? {
        if (!s.turn.bonusReady || c.stats.casting == null) return null
        val out = c.effects.find { it.kind == EffectKind.SPIRITUAL_WEAPON }
        val start = out?.at ?: c.at.takeIf { c.concentration == null && Spell.SPIRITUAL_WEAPON in c.stats.casting.known } ?: return null
        val reach = if (out != null) 20 else 60
        for (f in foes.sortedBy { it.hp }) for (at in s.map.cells()) {
            if (Area(at, 1).distanceTo(f.area) != 5 || Area(at, 1).distanceTo(start) > reach) continue
            val action = if (out != null) Action.SpiritualStrike(at, f.id) else Action.Cast(Spell.SPIRITUAL_WEAPON, targets = listOf(f.id), at = at)
            if (Rules.whyNot(s, action) == null) return action
        }
        return null
    }

    private class Plan(val worth: Double, val at: Cell, val mode: RollMode, val action: Action)

    /** Where to consider standing: here, plus everywhere else in reach with its cost in feet. */
    private fun squares(s: FightState, c: Combatant) = listOf(c.at to 0) + s.reachable().values.filter { it.cell != c.at }.map { it.cell to it.cost }

    private fun bestAttack(s: FightState, c: Combatant, foes: List<Combatant>, squares: List<Pair<Cell, Int>>): Plan? {
        val threatened = foes.any { it.canAct && !it.reactionUsed && it.area.distanceTo(c.area) <= 5 } && !s.turn.disengaged
        var best: Plan? = null
        for (w in c.stats.weapons) for (f in foes) {
            val strike = w.strike(c.id, f.id)
            // Archers with a fair shot from where they stand don't need to look further.
            val here = if (w.melee) null else Forecast.strike(s, strike).takeIf { it.problem == null && it.mode != RollMode.DISADVANTAGE }
            for ((cell, feet) in squares) {
                if (here != null && feet > 0) break
                if (!w.melee && feet > 15) continue
                val area = Area(cell, c.stats.size.side)
                val distance = area.distanceTo(f.area)
                if (distance > (if (w.melee) w.reach else w.longRange)) continue
                val forecast = Forecast.strike(s, strike, area)
                if (forecast.problem != null) continue
                val crowd = if (w.melee) 0 else foes.count { it.area.distanceTo(area) <= 5 }
                val worth = minOf(forecast.averageDamage, f.hp.toDouble()) + (if (forecast.averageDamage >= f.hp) 3 else 0) +
                    (if (f.concentration != null) 1.5 else 0.0) - feet * 0.02 - crowd * 2 - (if (threatened && feet > 0) 3 else 0)
                if (best == null || worth > best.worth) best = Plan(worth, cell, forecast.mode, Action.Attack(w.name, f.id))
            }
        }
        return best
    }

    /** Heads for the nearest enemy along a real path, even one that takes several turns. */
    private fun approach(s: FightState, c: Combatant, foes: List<Combatant>): Action? {
        val now = s.reachable()
        if (now.size <= 1) return null
        val everywhere = Paths.reachable(s.map, c.area, 600, crawl = false) { cell -> if (s.combatants.any { !it.dead && it.side != c.side && cell in it.area }) Passage.BLOCKED else Passage.FREE }
        val goal = everywhere.values.filter { r -> foes.any { it.area.distanceTo(Area(r.cell, c.stats.size.side)) <= 5 } }.minByOrNull { it.cost } ?: return null
        val step = goal.path.lastOrNull { it in now && it != c.at } ?: return null
        return Action.Move(step)
    }
}
