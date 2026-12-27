package compendium.rules

/** Carries out one action. It works on its own copy, so a caller's [FightState] never changes underneath it. */
internal class Engine(start: FightState) {
    var s = start
        private set
    val events = ArrayList<Event>()
    val dice = Dice(start.diceState, start.loaded)

    fun finish(): Outcome = Outcome(s.copy(diceState = dice.state, loaded = dice.loaded), events)

    // --- small helpers ---

    fun edit(id: String, change: Combatant.() -> Combatant) {
        s = s.copy(combatants = s.combatants.map { if (it.id == id) it.change() else it })
    }

    fun turn(change: TurnState.() -> TurnState) { s = s.copy(turn = s.turn.change()) }
    fun next(vararg steps: Step) { s = s.copy(queue = steps.toList() + s.queue) }
    fun log(e: Event) { events += e }

    fun spendAction(magic: Boolean = false) = turn {
        copy(actions = actions - 1, surgeActions = if (magic) surgeActions else maxOf(0, surgeActions - 1), attacksLeft = 0)
    }

    fun spendMain(bonus: Boolean) = if (bonus) turn { copy(bonusReady = false) } else spendAction()

    // --- starting and turns ---

    fun rollInitiative() {
        val totals = s.combatants.associate { c ->
            val roll = dice.d20(RollMode.of(Trait.REMARKABLE_ATHLETE in c, false), Trait.LUCKY in c)
            val total = roll.kept + c.stats.initiativeBonus
            log(Event.Initiative(c.id, roll, c.stats.initiativeBonus, total))
            c.id to total
        }
        s = s.copy(order = s.combatants.sortedWith(compareByDescending<Combatant> { totals.getValue(it.id) }.thenByDescending { it.stats.scores.getValue(Ability.DEX) }).map { it.id })
    }

    fun begin() { startTurn(); settle() }

    private fun startTurn() {
        val id = s.current.id
        s = s.copy(turn = TurnState())
        expire(id, TurnEdge.START)
        edit(id) { copy(reactionUsed = false, concentration = concentration?.let { it.copy(rounds = it.rounds - 1) }) }
        if (s[id].concentration?.rounds == 0) dropConcentration(id)
        log(Event.TurnStarted(id, s.round))
        val c = s[id]
        if (!c.standing && !c.stable && !c.dead && c.stats.character) deathSave(id)
    }

    fun endTurn() {
        val id = s.current.id
        expire(id, TurnEdge.END)
        spotHidden()
        var index = s.turnIndex
        var round = s.round
        do {
            index++
            if (index == s.order.size) { index = 0; round++ }
        } while (s[s.order[index]].dead && index != s.turnIndex)
        s = s.copy(turnIndex = index, round = round)
        startTurn()
    }

    private fun expire(whose: String, edge: TurnEdge) {
        s = s.copy(combatants = s.combatants.map { c ->
            if (c.effects.none { it.until?.whose == whose && it.until.edge == edge }) c
            else c.copy(effects = c.effects.mapNotNull { e ->
                val until = e.until
                when {
                    until == null || until.whose != whose || until.edge != edge -> e
                    until.turns <= 1 -> null
                    else -> e.copy(until = until.copy(turns = until.turns - 1))
                }
            })
        })
    }

    /** Hiding ends once an enemy has a clear look, checked as each turn ends. */
    private fun spotHidden() {
        for (c in s.combatants) if (c.hidden != null) {
            val by = s.foesOf(c).find { it.canAct && s.couldSee(it, it.area, c.area) && s.map.cover(it.area, c.area) < Cover.THREE_QUARTERS } ?: continue
            reveal(c.id, by.id)
        }
    }

    fun reveal(id: String, by: String? = null) {
        if (s[id].hidden == null) return
        edit(id) { copy(hidden = null) }
        if (by != null) log(Event.Spotted(id, by))
    }

    /** Runs waiting steps until the fight ends, a seat has to answer, or a creature that can act is up. */
    fun settle() {
        var passes = 0
        while (true) {
            checkWinner()
            if (s.winner != null || s.prompt != null) return
            val step = s.queue.firstOrNull()
            if (step != null) {
                s = s.copy(queue = s.queue.drop(1))
                run(step)
            } else if (!s.current.canAct && passes++ <= s.order.size) endTurn()
            else return
        }
    }

    private fun checkWinner() {
        if (s.winner != null) return
        val heroes = s.combatants.any { it.side == Side.HEROES && it.standing }
        val enemies = s.combatants.any { it.side == Side.ENEMIES && it.standing }
        if (heroes && enemies) return
        val winner = if (heroes) Side.HEROES else Side.ENEMIES
        s.queue.filterIsInstance<Step.Walk>().forEach { makeRoom(it.who) }
        s = s.copy(winner = winner, queue = emptyList(), prompt = null)
        log(Event.Ended(winner))
    }

    private fun run(step: Step) = when (step) {
        is Step.Walk -> walk(step)
        is Step.RollAttack -> rollAttack(step.strike)
        is Step.Land -> land(step)
        is Step.Dart -> dart(step)
    }

    // --- movement ---

    private fun walk(step: Step.Walk) {
        val mover = s[step.who]
        val next = step.path.firstOrNull() ?: return
        val prone = Condition.PRONE in mover.conditions
        if (!mover.canAct || (prone && !step.wasProne)) return makeRoom(mover.id)
        val cost = Paths.stepCost(s.map, mover.stats.size.side, mover.at, next, prone, s.passageFor(mover)) ?: return makeRoom(mover.id)
        val safe = s.turn.safeFeet > 0
        if (cost > s.movementLeft + s.turn.safeFeet) return makeRoom(mover.id)
        val there = Area(next, mover.stats.size.side)
        if (!safe && !s.turn.disengaged) {
            val striker = s.foesOf(mover).find { it.id !in step.asked && opportunity(it, mover, there) != null }
            if (striker != null) {
                s = s.copy(prompt = Prompt.OpportunityAttack(striker.id, mover.id))
                next(step.copy(asked = step.asked + striker.id))
                return
            }
        }
        val fromSafe = minOf(cost, s.turn.safeFeet)
        turn { copy(feetUsed = feetUsed + cost - fromSafe, safeFeet = safeFeet - fromSafe, moved = true) }
        edit(mover.id) { copy(at = next) }
        val last = events.lastOrNull()
        if (last is Event.Moved && last.who == mover.id) events[events.lastIndex] = last.copy(to = next, feet = last.feet + cost)
        else log(Event.Moved(mover.id, mover.at, next, cost))
        next(Step.Walk(step.who, step.path.drop(1), step.wasProne))
    }

    /** Someone stopped while passing through another creature's space ends in the nearest free one. */
    fun makeRoom(id: String) {
        val c = s[id]
        val passage = s.passageFor(c)
        if (c.dead || Paths.canStop(c.area, passage)) return
        val side = c.stats.size.side
        val free = s.map.cells().filter { cell -> Area(cell, side).let { a -> a.cells.none { s.map.terrainAt(it).solid } && Paths.canStop(a, passage) } }
        val at = free.minWithOrNull(compareBy<Cell> { c.area.distanceTo(Area(it, side)) }.thenBy { s.map.cover(c.area, Area(it, side)) }.thenBy { it.y }.thenBy { it.x }) ?: return
        edit(id) { copy(at = at) }
        log(Event.Moved(id, c.at, at, 0))
    }

    /** The weapon [striker] would use if [mover] leaves its reach by stepping to [there], or null. */
    private fun opportunity(striker: Combatant, mover: Combatant, there: Area): Weapon? {
        if (!striker.canAct || striker.reactionUsed || !s.sees(striker, mover)) return null
        val now = striker.area.distanceTo(mover.area)
        return striker.stats.weapons
            .filter { it.melee && now <= it.reach && striker.area.distanceTo(there) > it.reach }
            .maxByOrNull { w -> w.damage.sumOf { it.dice.average } }
    }

    fun react(accept: Boolean) {
        val prompt = s.prompt ?: return
        s = s.copy(prompt = null)
        if (!accept) return
        edit(prompt.who) { copy(reactionUsed = true) }
        when (prompt) {
            is Prompt.OpportunityAttack -> {
                val walk = s.queue.first() as Step.Walk
                val weapon = opportunity(s[prompt.who].copy(reactionUsed = false), s[prompt.target], Area(walk.path.first(), s[prompt.target].stats.size.side))
                if (weapon != null) next(Step.RollAttack(weapon.strike(prompt.who, prompt.target)))
            }
            is Prompt.CastShield -> castShield(prompt.who)
        }
    }

    // --- attacks ---

    private fun rollAttack(strike: Strike) {
        val attacker = s[strike.attacker]
        if (!attacker.canAct || s[strike.target].dead) return
        val odds = s.odds(strike)
        val roll = dice.d20(odds.mode, Trait.LUCKY in attacker)
        val bless = if (attacker.has(EffectKind.BLESS)) dice.die(4) else null
        val total = roll.kept + strike.toHit + (bless ?: 0)
        // One-use benefits are spent on this roll whether or not it hits.
        edit(strike.target) {
            copy(effects = effects.filterNot { e ->
                e.kind == EffectKind.GUIDED || (e.kind == EffectKind.VEXED && e.source == attacker.id) ||
                    (e.kind == EffectKind.HELPED && e.source != attacker.id && s[e.source].side == attacker.side)
            })
        }
        edit(attacker.id) { copy(hidden = null, effects = effects.filterNot { it.kind == EffectKind.EDGE || it.kind == EffectKind.HINDERED }) }
        val target = s[strike.target]
        val beside = (strike.from ?: attacker.area).distanceTo(target.area) <= 5
        val critical = roll.kept >= attacker.criticalOn(strike) || (beside && target.conditions.any { it.helpless })
        val step = Step.Land(strike, roll, total, critical, bless, odds.reasons)
        next(step)
        if (hits(step) && roll.kept != 20 && !hits(step, extraArmor = 5) && canShield(target)) {
            s = s.copy(prompt = Prompt.CastShield(target.id, attacker.id, strike.name, total))
        }
    }

    private fun armorAgainst(strike: Strike) = s.odds(strike).armorClass
    private fun hits(step: Step.Land, extraArmor: Int = 0) =
        step.roll.kept == 20 || (step.roll.kept != 1 && step.total >= armorAgainst(step.strike) + extraArmor)

    private fun land(step: Step.Land) {
        val strike = step.strike
        val attacker = s[strike.attacker]
        val hit = hits(step)
        val critical = hit && step.critical
        log(Event.AttackRolled(attacker.id, strike.target, strike.name, step.roll, strike.toHit, step.bless, step.total, armorAgainst(strike), hit, critical, step.reasons))
        if (!hit) {
            if (strike.mastery == Mastery.GRAZE && strike.abilityBonus > 0)
                hurt(strike.target, "Graze", listOf(DamageDetail("", strike.damage[0].type, emptyList(), strike.abilityBonus)))
            if (strike.spell?.level == 0 && Trait.POTENT_CANTRIP in attacker)
                hurt(strike.target, strike.name, strike.damage.map { detail(it, false) }, halve = true)
            return
        }
        val details = strike.damage.mapIndexed { i, part ->
            if (i == 0 && strike.weapon && Trait.SAVAGE_ATTACKER in attacker && attacker.id !in s.turn.savaged) {
                turn { copy(savaged = savaged + attacker.id) }
                val a = detail(part, critical); val b = detail(part, critical)
                (if (a.dice.sum() >= b.dice.sum()) a else b).copy(label = "${strike.name}, best of two rolls")
            } else detail(part, critical)
        }.toMutableList()
        if (s.sneakAttackApplies(strike, step.roll.mode)) {
            turn { copy(sneakAttacked = sneakAttacked + attacker.id) }
            details += detail(DamagePart(DiceExpr(attacker.stats.sneakAttackDice, 6), strike.damage[0].type), critical).copy(label = "Sneak Attack")
        }
        val dealt = hurt(strike.target, strike.name, details, critical)
        val target = s[strike.target]
        if (!target.dead) {
            if (strike.proneUpTo != null && target.stats.size <= strike.proneUpTo) condition(target.id, Condition.PRONE, true)
            // "Until the end of your next turn" is the second end of turn if this one is still yours.
            val nextEnd = Until(attacker.id, TurnEdge.END, if (s.current.id == attacker.id) 2 else 1)
            if (dealt > 0 && strike.mastery == Mastery.VEX) effect(target.id, Effect(EffectKind.VEXED, attacker.id, nextEnd))
            if (dealt > 0 && strike.mastery == Mastery.SLOW) effect(target.id, Effect(EffectKind.SLOWED, attacker.id, Until(attacker.id, TurnEdge.START)))
            if (strike.spell == Spell.GUIDING_BOLT) effect(target.id, Effect(EffectKind.GUIDED, attacker.id, nextEnd))
            if (strike.spell == Spell.RAY_OF_FROST) effect(target.id, Effect(EffectKind.CHILLED, attacker.id, Until(attacker.id, TurnEdge.START)))
        }
        if (critical && Trait.REMARKABLE_ATHLETE in attacker && s.current.id == attacker.id) turn { copy(safeFeet = s[attacker.id].speed / 2) }
    }

    private fun detail(part: DamagePart, critical: Boolean): DamageDetail {
        val brutal = critical && s.house.brutalCriticals
        val rolled = dice.roll(part.dice, critical && !brutal).dice
        return DamageDetail("", part.type, if (brutal) List(part.dice.count) { part.dice.sides } + rolled else rolled, part.dice.bonus)
    }

    // --- damage, dying and healing ---

    /** Returns the damage dealt after resistance. */
    fun hurt(id: String, source: String, details: List<DamageDetail>, critical: Boolean = false, halve: Boolean = false): Int {
        val before = s[id]
        if (before.dead) return 0
        val total = details.groupBy { it.type }.entries.sumOf { (type, parts) ->
            var n = maxOf(0, parts.sumOf { it.dice.sum() + it.bonus })
            if (halve) n /= 2
            if (type in before.stats.resistances) n / 2 else n
        }
        val fromTemp = minOf(before.tempHp, total)
        val left = maxOf(0, before.hp - (total - fromTemp))
        edit(id) { copy(tempHp = tempHp - fromTemp, hp = left) }
        log(Event.Damaged(id, source, details, total, halve || details.any { it.type in before.stats.resistances }, left))
        if (total == 0) return 0
        val overflow = total - fromTemp - before.hp
        when {
            before.hp == 0 -> {
                if (total >= before.stats.maxHp) die(id) else failDeathSaves(id, if (critical) 2 else 1)
            }
            left == 0 -> if (!before.stats.character || overflow >= before.stats.maxHp) die(id) else fall(id)
            before.concentration != null -> {
                val dc = (total / 2).coerceIn(10, 30)
                if (!save(id, Ability.CON, dc, "losing concentration")) dropConcentration(id)
            }
        }
        return total
    }

    private fun fall(id: String) {
        dropConcentration(id)
        edit(id) { copy(conditions = conditions + Condition.UNCONSCIOUS + Condition.PRONE, hidden = null, deathSuccesses = 0, deathFailures = 0, stable = false) }
        log(Event.Fell(id, dead = false))
    }

    private fun die(id: String) {
        dropConcentration(id)
        edit(id) { copy(hp = 0, dead = true, stable = false, hidden = null, conditions = emptySet(), effects = emptyList()) }
        log(Event.Fell(id, dead = true))
    }

    private fun failDeathSaves(id: String, count: Int) {
        edit(id) { copy(deathFailures = minOf(3, deathFailures + count), deathSuccesses = if (stable) 0 else deathSuccesses, stable = false) }
        if (s[id].deathFailures >= 3) die(id)
    }

    private fun deathSave(id: String) {
        val roll = dice.d20(RollMode.NORMAL, Trait.LUCKY in s[id]).kept
        when {
            roll == 20 -> { log(Event.DeathSave(id, roll, s[id].deathSuccesses, s[id].deathFailures)); heal(id, "a natural 20", emptyList(), 1) }
            roll >= 10 -> {
                edit(id) { copy(deathSuccesses = deathSuccesses + 1) }
                log(Event.DeathSave(id, roll, s[id].deathSuccesses, s[id].deathFailures))
                if (s[id].deathSuccesses >= 3) stabilize(id)
            }
            else -> {
                val count = if (roll == 1) 2 else 1
                log(Event.DeathSave(id, roll, s[id].deathSuccesses, minOf(3, s[id].deathFailures + count)))
                failDeathSaves(id, count)
            }
        }
    }

    fun stabilize(id: String) {
        edit(id) { copy(stable = true, deathSuccesses = 0, deathFailures = 0) }
        log(Event.Stabilized(id))
    }

    fun heal(id: String, source: String, rolled: List<Int>, bonus: Int) {
        val before = s[id]
        if (before.dead) return
        val now = minOf(before.stats.maxHp, before.hp + rolled.sum() + bonus)
        edit(id) {
            copy(hp = now, conditions = if (before.hp == 0) conditions - Condition.UNCONSCIOUS else conditions, stable = false, deathSuccesses = 0, deathFailures = 0)
        }
        log(Event.Healed(id, source, rolled, bonus, now - before.hp, now))
    }

    // --- rolls against a DC ---

    /** [from] is where the danger comes from, for cover. */
    fun save(id: String, ability: Ability, dc: Int, against: String, from: Area? = null, ignoreCover: Boolean = false): Boolean {
        val c = s[id]
        val strDex = ability == Ability.STR || ability == Ability.DEX
        val bonus = c.stats.save(ability) + if (ability == Ability.DEX && from != null && !ignoreCover) s.map.cover(from, c.area).bonus else 0
        if (strDex && c.conditions.any { it.failsStrDexSaves }) {
            log(Event.Saved(id, ability, against, null, bonus, null, 0, dc, false, emptyList()))
            return false
        }
        val helps = ArrayList<String>(); val hurts = ArrayList<String>()
        if ((s.alliesOf(c) + c).any { Trait.AURA_OF_AUTHORITY in it && it.canAct && it.area.distanceTo(c.area) <= 10 }) helps += "Aura of Authority"
        if (ability == Ability.DEX && c.has(EffectKind.DODGE) && c.canAct && c.speed > 0) helps += "dodging"
        if (ability == Ability.DEX && Condition.RESTRAINED in c.conditions) hurts += "restrained"
        val roll = dice.d20(RollMode.of(helps.isNotEmpty(), hurts.isNotEmpty()), Trait.LUCKY in c)
        val bless = if (c.has(EffectKind.BLESS)) dice.die(4) else null
        val total = roll.kept + bonus + (bless ?: 0)
        log(Event.Saved(id, ability, against, roll, bonus, bless, total, dc, total >= dc, helps + hurts))
        return total >= dc
    }

    /** Returns the total, which may be compared with more than one DC. */
    fun check(id: String, skill: Skill, dc: Int, forWhat: String): Int {
        val c = s[id]
        val hampered = Condition.POISONED in c.conditions || Condition.FRIGHTENED in c.conditions || (skill == Skill.STEALTH && c.stats.noisyArmor)
        val athletic = skill == Skill.ATHLETICS && Trait.REMARKABLE_ATHLETE in c
        val roll = dice.d20(RollMode.of(athletic, hampered), Trait.LUCKY in c)
        val total = roll.kept + c.stats.skill(skill)
        log(Event.Checked(id, skill, forWhat, roll, c.stats.skill(skill), total, dc, total >= dc))
        return total
    }

    // --- conditions, effects and concentration ---

    fun condition(id: String, condition: Condition, on: Boolean) {
        if ((condition in s[id].conditions) == on) return
        edit(id) { copy(conditions = if (on) conditions + condition else conditions - condition) }
        log(Event.ConditionChanged(id, condition, on))
        if (on && condition.incapacitates) { dropConcentration(id); reveal(id) }
    }

    fun effect(id: String, effect: Effect) =
        edit(id) { copy(effects = effects.filterNot { it.kind == effect.kind && (it.source == effect.source || effect.kind != EffectKind.VEXED) } + effect) }

    fun dropConcentration(id: String) {
        val spell = s[id].concentration?.spell ?: return
        edit(id) { copy(concentration = null) }
        s = s.copy(combatants = s.combatants.map { c -> c.copy(effects = c.effects.filterNot { it.concentration && it.source == id }) })
        log(Event.ConcentrationEnded(id, spell))
    }

    // --- reactions with spells ---

    private fun canShield(target: Combatant): Boolean {
        val casting = target.stats.casting ?: return false
        return Spell.SHIELD in casting.known && target.canAct && !target.reactionUsed && target.slots.any { it > 0 } && target.id !in s.turn.slotCast
    }

    private fun castShield(id: String) {
        spendSlot(id, s[id].slots.indexOfFirst { it > 0 } + 1, Spell.SHIELD, emptyList())
        effect(id, Effect(EffectKind.SHIELD, id, Until(id, TurnEdge.START)))
    }

    /** Pays for a spell of any level and gives the caster away, since every spell here is spoken aloud. */
    fun spendSlot(id: String, slot: Int, spell: Spell, targets: List<String>) {
        if (slot > 0) {
            edit(id) { copy(slots = slots.mapIndexed { i, n -> if (i == slot - 1) n - 1 else n }) }
            turn { copy(slotCast = slotCast + id) }
        }
        edit(id) { copy(hidden = null) }
        log(Event.CastSpell(id, spell, slot, targets))
    }

    private fun dart(step: Step.Dart) {
        val target = s[step.target]
        if (target.dead) return
        if (!step.asked && !target.has(EffectKind.SHIELD) && canShield(target)) {
            // One question covers every dart aimed at the same creature.
            s = s.copy(queue = s.queue.map { if (it is Step.Dart && it.target == step.target) it.copy(asked = true) else it })
            next(step.copy(asked = true))
            s = s.copy(prompt = Prompt.CastShield(target.id, step.caster, Spell.MAGIC_MISSILE.label, null))
            return
        }
        if (target.has(EffectKind.SHIELD)) log(Event.Did(target.id, "stops a Magic Missile dart with Shield"))
        else hurt(target.id, Spell.MAGIC_MISSILE.label, listOf(roll(DamagePart(DiceExpr(1, 4, 1), DamageType.FORCE))))
    }

    fun roll(part: DamagePart) = detail(part, critical = false)

    fun load(rolls: List<Int>) = dice.load(rolls)
    fun change(edit: FightState.() -> FightState) { s = s.edit() }
}
