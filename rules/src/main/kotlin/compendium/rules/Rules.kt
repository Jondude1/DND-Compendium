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
        for (c in combatants) for (cell in c.area.cells) {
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
        val c = state.current
        val turn = state.turn
        if (state.winner != null) return "The fight is over."
        val prompt = state.prompt
        if (prompt != null) return if (action is Action.React) null else "${state[prompt.who].name} has to decide on a reaction first."
        if (action is Action.React) return "There is no reaction to decide on."
        if (action == Action.EndTurn) return null
        if (!c.canAct) return "${c.name} can't act right now."

        fun needsAction() = if (turn.actions < 1) "${c.name} has already used their action." else null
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
            is Action.Dash, is Action.Disengage -> needsAction()
            Action.Dodge -> needsAction()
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
            else -> "Not possible yet."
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
        else -> error("$action got past the rules")
    }
}
