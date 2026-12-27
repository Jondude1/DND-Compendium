package compendium.rules

/** The front door. Everything a screen, a seat or a host needs to run a fight. */
object Rules {
    /** Rolls initiative and starts the first turn. */
    fun start(map: BattleMap, combatants: List<Combatant>, seed: Long, house: HouseRules = HouseRules(), loaded: List<Int> = emptyList()): Outcome {
        checkSetup(map, combatants)
        val engine = Engine(FightState(map, combatants, combatants.map { it.id }, house = house, diceState = seed, loaded = loaded))
        engine.rollInitiative()
        engine.begin()
        return engine.finish()
    }

    /** Starts a fight whose turn order is already known. */
    fun startInOrder(map: BattleMap, combatants: List<Combatant>, seed: Long, house: HouseRules = HouseRules()): FightState {
        checkSetup(map, combatants)
        val engine = Engine(FightState(map, combatants, combatants.map { it.id }, house = house, diceState = seed))
        engine.begin()
        return engine.finish().state
    }

    private fun checkSetup(map: BattleMap, combatants: List<Combatant>) {
        require(combatants.map { it.id }.toSet().size == combatants.size) { "Two creatures share an id" }
        val taken = HashSet<Cell>()
        for (c in combatants.filter { !it.dead }) for (cell in c.area.cells) {
            require(!map.terrainAt(cell).solid) { "${c.name} would start inside a wall at $cell" }
            require(taken.add(cell)) { "${c.name} would start on top of someone at $cell" }
        }
    }

    /** Does [action], or returns the fight unchanged with the reason it can't be done. */
    fun perform(state: FightState, action: Action, chair: Chair = Chair.PLAYER): Outcome {
        whyNot(state, action, chair)?.let { return Outcome(state, emptyList(), it) }
        val engine = Engine(state)
        engine.act(action)
        engine.settle()
        return engine.finish()
    }

    /** Why [action] isn't allowed right now, or null if it is. */
    fun whyNot(state: FightState, action: Action, chair: Chair = Chair.PLAYER): String? {
        if ((action is Action.Overrule || action is Action.Stunt) && chair != Chair.DM) return "Only the DM can overrule a result or rule on a stunt."
        if (action is Action.Overrule) return whyNotOverrule(state, action.change)
        val c = state.current
        val turn = state.turn
        if (state.winner != null) return "The fight is over."
        val prompt = state.prompt
        if (prompt != null) return if (action is Action.React) null else "${state[prompt.who].name} has to decide on a reaction first."
        if (action is Action.React) return "There is no reaction to decide on."
        if (action == Action.EndTurn) return null
        if (!c.canAct) return "${c.name} can't act right now."

        fun needsAction() = if (turn.actions < 1) "${c.name} has already used their action." else null
        fun needsMagicAction() = needsAction() ?: if (turn.actions <= turn.surgeActions) "Action Surge can't be used for magic." else null
        fun needsBonus() = if (!turn.bonusReady) "${c.name} has already used their bonus action." else null
        fun needsEither(bonus: Boolean) = when {
            !bonus -> needsAction()
            Trait.CUNNING_ACTION !in c -> "${c.name} can't do that as a bonus action."
            else -> needsBonus()
        }
        fun needs(resource: Resource) = if ((c.resources[resource] ?: 0) < 1) "${c.name} has no ${resource.label} left." else null
        return when (action) {
            is Action.Move -> {
                val route = state.reachable()[action.to]
                when {
                    action.to == c.at -> "${c.name} is already there."
                    route == null -> "${c.name} can't reach ${action.to} with ${state.movementLeft} ft of movement left."
                    else -> null
                }
            }
            is Action.Attack -> {
                val weapon = c.stats.weapon(action.weapon)
                val target = state.find(action.target)
                when {
                    weapon == null -> "${c.name} has no ${action.weapon}."
                    target == null -> "There is nobody called ${action.target} here."
                    target.id == c.id -> "${c.name} can't attack themselves."
                    turn.attacksLeft < 1 && turn.actions < 1 -> "${c.name} has no attacks left this turn."
                    else -> state.odds(weapon.strike(c.id, target.id)).problem
                }
            }
            is Action.Dash -> needsEither(action.bonus)
            is Action.Disengage -> needsEither(action.bonus)
            is Action.Hide -> needsEither(action.bonus) ?: when {
                c.hidden != null -> "${c.name} is already hidden."
                else -> state.foesOf(c).find { it.canAct && state.couldSee(it, it.area, c.area) && state.map.cover(it.area, c.area) < Cover.THREE_QUARTERS }
                    ?.let { "${it.name} can see ${c.name}." }
            }
            Action.Dodge, Action.Search -> needsAction()
            is Action.Help -> {
                val enemy = state.find(action.enemy)
                when {
                    enemy == null || enemy.dead || enemy.side == c.side -> "There is no such enemy."
                    enemy.area.distanceTo(c.area) > 5 -> "${enemy.name} is more than 5 ft away."
                    else -> needsAction()
                }
            }
            Action.SteadyAim -> when {
                Trait.STEADY_AIM !in c -> "${c.name} doesn't have Steady Aim."
                turn.moved -> "${c.name} has already moved this turn."
                else -> needsBonus()
            }
            Action.SecondWind -> needs(Resource.SECOND_WIND) ?: needsBonus()
            Action.ActionSurge -> needs(Resource.ACTION_SURGE)
            is Action.Cast -> whyNotCast(state, c, action) ?: if (action.spell.time == CastTime.BONUS) needsBonus() else needsMagicAction()
            is Action.SpiritualStrike -> {
                val weapon = c.effects.find { it.kind == EffectKind.SPIRITUAL_WEAPON && it.source == c.id }
                when {
                    weapon?.at == null -> "${c.name} has no Spiritual Weapon out."
                    Area(weapon.at, 1).distanceTo(action.at) > 20 -> "The Spiritual Weapon can move 20 ft."
                    state.map.terrainAt(action.at).solid -> "${action.at} is blocked."
                    state.find(action.target)?.takeUnless { it.dead } == null -> "There is no such target."
                    else -> state.odds(spiritualStrike(c, action.target, action.at, weapon.slot)).problem ?: needsBonus()
                }
            }
            is Action.PreserveLife -> {
                val pool = c.stats.level * 5
                when {
                    Trait.PRESERVE_LIFE !in c -> "${c.name} doesn't have Preserve Life."
                    action.healing.isEmpty() || action.healing.values.any { it < 1 } -> "Choose who to heal and by how much."
                    action.healing.values.sum() > pool -> "Preserve Life has $pool HP to share."
                    else -> action.healing.firstNotNullOfOrNull { (id, amount) ->
                        val t = state.find(id)
                        when {
                            t == null || t.dead -> "There is no such ally."
                            t.area.distanceTo(c.area) > 30 -> "${t.name} is more than 30 ft away."
                            !t.bloodied -> "${t.name} isn't bloodied."
                            t.hp + amount > t.stats.maxHp / 2 -> "Preserve Life can't take ${t.name} above ${t.stats.maxHp / 2} HP."
                            else -> null
                        }
                    } ?: needs(Resource.CHANNEL_DIVINITY) ?: needsMagicAction()
                }
            }
            is Action.DivineSpark -> {
                val t = state.find(action.target)
                when {
                    Trait.DIVINE_SPARK !in c -> "${c.name} doesn't have Divine Spark."
                    t == null || t.dead -> "There is no such target."
                    t.area.distanceTo(c.area) > 30 -> "${t.name} is more than 30 ft away."
                    state.map.cover(c.area, t.area) == Cover.TOTAL -> "${t.name} is behind total cover."
                    action.type != DamageType.RADIANT && action.type != DamageType.NECROTIC -> "Divine Spark deals radiant or necrotic damage."
                    else -> needs(Resource.CHANNEL_DIVINITY) ?: needsMagicAction()
                }
            }
            is Action.Stunt -> whyNotStunt(state, action.ruling) ?: needsAction()
            is Action.Stabilize -> {
                val ally = state.find(action.ally)
                when {
                    ally == null || ally.dead || ally.hp > 0 -> "${ally?.name ?: action.ally} isn't dying."
                    ally.stable -> "${ally.name} is already stable."
                    ally.area.distanceTo(c.area) > 5 -> "${ally.name} is too far away to help."
                    else -> needsAction()
                }
            }
            Action.StandUp -> when {
                Condition.PRONE !in c.conditions -> "${c.name} is already standing."
                c.speed == 0 || state.movementLeft < c.speed / 2 -> "Standing up takes ${c.speed / 2} ft of movement."
                else -> null
            }
            Action.EndTurn, is Action.React, is Action.Overrule -> null
        }
    }

    private fun whyNotCast(state: FightState, c: Combatant, cast: Action.Cast): String? {
        val spell = cast.spell
        val casting = c.stats.casting
        if (casting == null || spell !in casting.known) return "${c.name} doesn't know ${spell.label}."
        if (spell.time == CastTime.REACTION) return "${spell.label} is cast as a reaction."
        if (spell.level == 0 && cast.slot != 0) return "${spell.label} doesn't use a spell slot."
        if (spell.level > 0) {
            if (cast.slot < spell.level) return "${spell.label} needs a level ${spell.level} slot or higher."
            if ((c.slots.getOrNull(cast.slot - 1) ?: 0) < 1) return "${c.name} has no level ${cast.slot} slot left."
            if (c.id in state.turn.slotCast) return "${c.name} has already used a spell slot this turn."
        }
        val upcast = cast.slot - spell.level
        val wanted = when (spell) {
            Spell.MAGIC_MISSILE, Spell.SCORCHING_RAY -> (3 + upcast)..(3 + upcast)
            Spell.BLESS -> 1..(3 + upcast)
            Spell.SHATTER, Spell.MISTY_STEP -> 0..0
            Spell.SPIRITUAL_WEAPON -> 0..1
            else -> 1..1
        }
        if (cast.targets.size !in wanted) return "${spell.label} needs ${if (wanted.first == wanted.last) "${wanted.first}" else "${wanted.first} to ${wanted.last}"} target${if (wanted.last == 1) "" else "s"}."
        if (spell == Spell.BLESS && cast.targets.toSet().size != cast.targets.size) return "Choose different targets for Bless."
        if (spell == Spell.SHATTER || spell == Spell.MISTY_STEP || spell == Spell.SPIRITUAL_WEAPON) {
            val at = cast.at ?: return "Choose a square for ${spell.label}."
            if (c.area.distanceTo(at) > spell.range) return "$at is out of range: ${spell.label} reaches ${spell.range} ft."
            if (state.map.terrainAt(at).solid) return "$at is blocked."
            if (state.map.cover(c.area, Area(at, 1)) == Cover.TOTAL) return "$at is behind total cover."
            if (spell == Spell.MISTY_STEP) {
                if (at == c.at) return "${c.name} is already there."
                val there = Area(at, c.stats.size.side)
                if (!state.couldSee(c, c.area, there)) return "${c.name} can't see $at."
                if (there.cells.any { state.map.terrainAt(it).solid } || !Paths.canStop(there, state.passageFor(c))) return "$at isn't free."
            }
        }
        for (id in cast.targets) {
            val t = state.find(id)?.takeUnless { it.dead } ?: return "There is no such target."
            when (spell) {
                Spell.FIRE_BOLT, Spell.RAY_OF_FROST, Spell.GUIDING_BOLT, Spell.SCORCHING_RAY -> {
                    if (id == c.id) return "${c.name} can't target themselves with ${spell.label}."
                    state.odds(spellStrike(c, id, spell, cast.slot)).problem?.let { return it }
                }
                Spell.SPIRITUAL_WEAPON -> state.odds(spiritualStrike(c, id, cast.at!!, cast.slot)).problem?.let { return it }
                else -> {
                    val feet = t.area.distanceTo(c.area)
                    if (feet > spell.range) return "${t.name} is out of range: $feet ft away, and ${spell.label} reaches ${spell.range} ft."
                    if (id != c.id && state.map.cover(c.area, t.area) == Cover.TOTAL) return "${t.name} is behind total cover."
                    if (spell.sight && !state.sees(c, t)) return "${c.name} can't see ${t.name}."
                }
            }
        }
        return null
    }

    private fun whyNotStunt(state: FightState, r: Ruling): String? {
        if (r.dc !in 5..30) return "A stunt's DC runs from 5 to 30."
        val target = r.target?.let { id -> state.find(id)?.takeUnless { it.dead } ?: return "There is no such target." }
        return when (r.effect) {
            StuntEffect.ADVANTAGE -> null
            StuntEffect.PRONE, StuntEffect.DISADVANTAGE -> if (target == null) "Choose who the stunt affects." else null
            StuntEffect.DAMAGE -> when {
                target == null || r.damage == null -> "Choose who is hurt and how badly."
                r.damage.dice.average > 11 -> "A stunt can deal up to about 3d6 damage."
                else -> null
            }
            StuntEffect.MOVE -> when {
                target == null || r.cell == null -> "Choose who moves and where."
                target.area.distanceTo(r.cell) > 15 -> "A stunt can move someone up to 15 ft."
                else -> whyNotPlace(state, target, r.cell)
            }
            StuntEffect.TERRAIN -> when {
                r.cell == null || r.terrain == null || r.cell !in state.map -> "Choose a square and what it becomes."
                r.terrain.solid && state.combatants.any { !it.dead && r.cell in it.area } -> "Someone is standing at ${r.cell}."
                else -> null
            }
        }
    }

    private fun whyNotPlace(state: FightState, who: Combatant, at: Cell): String? {
        val there = Area(at, who.stats.size.side)
        return if (there.cells.any { state.map.terrainAt(it).solid } || !Paths.canStop(there, state.passageFor(who))) "${who.name} doesn't fit at $at." else null
    }

    private fun whyNotOverrule(state: FightState, change: Change): String? {
        fun exists(id: String) = if (state.find(id) == null) "There is nobody called $id here." else null
        return when (change) {
            is Change.HitPoints -> exists(change.who) ?: if (change.hp !in 0..state[change.who].stats.maxHp) "HP runs from 0 to ${state[change.who].stats.maxHp}." else null
            is Change.Place -> exists(change.who) ?: whyNotPlace(state, state[change.who], change.at)
            is Change.SetCondition -> exists(change.who) ?: if (state[change.who].dead) "${state[change.who].name} is dead." else null
            is Change.NextRolls -> if (change.dice.isEmpty() || change.dice.any { it < 1 }) "Give at least one roll of 1 or more." else null
            is Change.House -> null
        }
    }
}

internal fun Engine.act(action: Action) {
    val c = s.current
    // The champion's free move only works straight after the critical hit.
    if (action !is Action.Move && action !is Action.React && s.turn.safeFeet > 0) turn { copy(safeFeet = 0) }
    when (action) {
        is Action.Move -> next(Step.Walk(c.id, s.reachable().getValue(action.to).path, Condition.PRONE in c.conditions))
        is Action.Attack -> {
            if (s.turn.attacksLeft > 0) turn { copy(attacksLeft = attacksLeft - 1) }
            else { spendAction(); turn { copy(attacksLeft = c.stats.attacksPerAction - 1) } }
            next(Step.RollAttack(c.stats.weapon(action.weapon)!!.strike(c.id, action.target)))
        }
        is Action.Dash -> { spendMain(action.bonus); turn { copy(dashes = dashes + 1) }; log(Event.Did(c.id, "dashes")) }
        is Action.Disengage -> { spendMain(action.bonus); turn { copy(disengaged = true) }; log(Event.Did(c.id, "disengages")) }
        Action.Dodge -> { spendAction(); effect(c.id, Effect(EffectKind.DODGE, c.id, Until(c.id, TurnEdge.START))); log(Event.Did(c.id, "dodges")) }
        is Action.Stabilize -> { spendAction(); if (check(c.id, Skill.MEDICINE, 10, "to stabilize ${s[action.ally].name}") >= 10) stabilize(action.ally) }
        Action.StandUp -> { turn { copy(feetUsed = feetUsed + c.speed / 2) }; condition(c.id, Condition.PRONE, false) }
        Action.EndTurn -> endTurn()
        is Action.React -> react(action.accept)
        is Action.Hide -> { spendMain(action.bonus); val total = check(c.id, Skill.STEALTH, 15, "to hide"); if (total >= 15) edit(c.id) { copy(hidden = total) } }
        Action.Search -> {
            spendAction()
            val hiding = s.foesOf(c).filter { it.hidden != null }
            val total = check(c.id, Skill.PERCEPTION, hiding.minOfOrNull { it.hidden!! } ?: 15, "to search")
            for (h in hiding) if (total >= h.hidden!!) reveal(h.id, c.id)
        }
        is Action.Help -> { spendAction(); effect(action.enemy, Effect(EffectKind.HELPED, c.id, Until(c.id, TurnEdge.START))); log(Event.Did(c.id, "distracts ${s[action.enemy].name}")) }
        Action.SteadyAim -> {
            turn { copy(bonusReady = false, rooted = true) }
            effect(c.id, Effect(EffectKind.EDGE, c.id, Until(c.id, TurnEdge.END)))
            log(Event.Did(c.id, "takes steady aim"))
        }
        Action.SecondWind -> { turn { copy(bonusReady = false) }; spend(c.id, Resource.SECOND_WIND); heal(c.id, "Second Wind", dice.roll(DiceExpr(1, 10)).dice, c.stats.level) }
        Action.ActionSurge -> { spend(c.id, Resource.ACTION_SURGE); turn { copy(actions = actions + 1, surgeActions = surgeActions + 1) }; log(Event.Did(c.id, "uses Action Surge")) }
        is Action.Cast -> cast(c, action)
        is Action.SpiritualStrike -> {
            turn { copy(bonusReady = false) }
            val slot = c.effects.first { it.kind == EffectKind.SPIRITUAL_WEAPON }.slot
            edit(c.id) { copy(effects = effects.map { if (it.kind == EffectKind.SPIRITUAL_WEAPON) it.copy(at = action.at) else it }) }
            next(Step.RollAttack(spiritualStrike(c, action.target, action.at, slot)))
        }
        is Action.PreserveLife -> { spendAction(magic = true); spend(c.id, Resource.CHANNEL_DIVINITY); for ((id, amount) in action.healing) heal(id, "Preserve Life", emptyList(), amount) }
        is Action.DivineSpark -> {
            spendAction(magic = true); spend(c.id, Resource.CHANNEL_DIVINITY)
            val casting = c.stats.casting!!
            val rolled = roll(DamagePart(DiceExpr(1, 8, casting.bonus), action.type))
            if (action.heal) heal(action.target, "Divine Spark", rolled.dice, rolled.bonus)
            else hurt(action.target, "Divine Spark", listOf(rolled), halve = save(action.target, Ability.CON, casting.dc, "Divine Spark"))
        }
        is Action.Stunt -> stunt(c, action)
        is Action.Overrule -> overrule(action)
    }
}

private fun Engine.spend(id: String, resource: Resource) = edit(id) { copy(resources = resources + (resource to resources.getValue(resource) - 1)) }

private fun Engine.stunt(c: Combatant, stunt: Action.Stunt) {
    spendAction()
    log(Event.Did(c.id, "tries a stunt: ${stunt.words}"))
    val r = stunt.ruling
    if (check(c.id, r.skill, r.dc, "for the stunt") < r.dc) return
    when (r.effect) {
        StuntEffect.MOVE -> { val from = s[r.target!!].at; edit(r.target) { copy(at = r.cell!!) }; log(Event.Moved(r.target, from, r.cell!!, Area(from, 1).distanceTo(r.cell))) }
        StuntEffect.PRONE -> condition(r.target!!, Condition.PRONE, true)
        StuntEffect.ADVANTAGE -> effect(c.id, Effect(EffectKind.EDGE, c.id, Until(c.id, TurnEdge.END, 2)))
        StuntEffect.DISADVANTAGE -> effect(r.target!!, Effect(EffectKind.HINDERED, c.id, Until(r.target, TurnEdge.END)))
        StuntEffect.DAMAGE -> hurt(r.target!!, "the stunt", listOf(roll(r.damage!!)))
        StuntEffect.TERRAIN -> change { copy(map = map.withTerrain(r.cell!!, r.terrain!!)) }
    }
}

private fun Engine.overrule(action: Action.Overrule) {
    val what = when (val change = action.change) {
        is Change.HitPoints -> {
            edit(change.who) {
                if (change.hp > 0) copy(hp = change.hp, dead = false, stable = false, deathSuccesses = 0, deathFailures = 0, conditions = if (hp == 0) conditions - Condition.UNCONSCIOUS else conditions)
                else this
            }
            if (change.hp == 0 && s[change.who].standing) hurt(change.who, "the DM", listOf(DamageDetail("", DamageType.FORCE, emptyList(), s[change.who].hp + s[change.who].tempHp)))
            if (change.hp > 0) makeRoom(change.who)
            "${s[change.who].name} is now at ${change.hp} HP"
        }
        is Change.Place -> { edit(change.who) { copy(at = change.at) }; "${s[change.who].name} is now at ${change.at}" }
        is Change.SetCondition -> { condition(change.who, change.condition, change.on); "${s[change.who].name} is ${if (change.on) "now" else "no longer"} ${change.condition.label}" }
        is Change.NextRolls -> { load(change.dice); "the next dice will show ${change.dice.joinToString()}" }
        is Change.House -> { change { copy(house = change.rules) }; "the house rules have changed" }
    }
    log(Event.Overruled(what, action.why))
    change {
        val asked = prompt?.let { this[it.who] }
        copy(
            winner = if (combatants.any { it.side == Side.HEROES && it.standing } && combatants.any { it.side == Side.ENEMIES && it.standing }) null else winner,
            prompt = if (asked != null && !asked.canAct) null else prompt,
        )
    }
}
