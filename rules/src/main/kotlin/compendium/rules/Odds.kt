package compendium.rules

/** How an attack roll would be made right now, and why. */
class Odds(val helps: List<String>, val hurts: List<String>, val cover: Cover, val armorClass: Int, val problem: String?) {
    val mode = RollMode.of(helps.isNotEmpty(), hurts.isNotEmpty())
    val reasons
        get() = helps.map { "advantage: $it" } + hurts.map { "disadvantage: $it" } +
            if (cover == Cover.HALF || cover == Cover.THREE_QUARTERS) listOf("${cover.label} +${cover.bonus} AC") else emptyList()
}

fun FightState.odds(strike: Strike, standingAt: Area? = null): Odds {
    val attacker = this[strike.attacker]
    val target = this[strike.target]
    val body = standingAt ?: attacker.area
    val from = strike.from ?: body
    val distance = from.distanceTo(target.area)
    val bodies = HashSet<Cell>()
    for (c in combatants) if (c.standing && c.id != attacker.id && c.id != target.id && Condition.PRONE !in c.conditions) bodies.addAll(c.area.cells)
    val cover = map.cover(from, target.area, bodies)
    val visible = sees(attacker, target, from = body)
    val problem = when {
        target.dead -> "${target.name} is already dead."
        strike.melee && distance > strike.reach -> "${target.name} is out of reach: $distance ft away, and ${strike.name} reaches ${strike.reach} ft."
        distance > strike.longRange -> "${target.name} is out of range: $distance ft away, and ${strike.name} reaches ${strike.longRange} ft."
        cover == Cover.TOTAL -> "${target.name} is behind total cover."
        target.hidden != null && target.side != attacker.side -> "Nobody on ${attacker.name}'s side knows where ${target.name} is."
        else -> null
    }

    val helps = ArrayList<String>(4)
    val hurts = ArrayList<String>(4)
    if (!sees(target, attacker, at = body) || attacker.hidden != null) helps += "${target.name} can't see the attacker"
    if (!visible) hurts += "can't see ${target.name}"
    if (Condition.PRONE in target.conditions) if (distance <= 5) helps += "${target.name} is prone" else hurts += "${target.name} is prone and far off"
    target.conditions.find { it.exposed }?.let { helps += "${target.name} is ${it.label}" }
    attacker.conditions.filter { it.hampersAttacks }.forEach { hurts += "${attacker.name} is ${it.label}" }

    val friends = alliesOf(attacker)
    if (Trait.PACK_TACTICS in attacker && friends.any { it.canAct && it.area.distanceTo(target.area) <= 5 }) helps += "Pack Tactics"
    if ((Trait.AURA_OF_AUTHORITY in attacker && attacker.canAct) || friends.any { Trait.AURA_OF_AUTHORITY in it && it.canAct && it.area.distanceTo(body) <= 10 }) helps += "Aura of Authority"
    if (house.flanking && strike.melee && strike.from == null && friends.any { it.canAct && it.area.distanceTo(target.area) <= 5 && opposite(body, it.area, target.area) }) helps += "flanking"

    if (!strike.melee) {
        if (distance > strike.reach) hurts += "long range"
        if (foesOf(attacker).any { it.canAct && it.area.distanceTo(body) <= 5 && sees(it, attacker, at = body) }) hurts += "an enemy is within 5 ft"
    }
    for (e in target.effects) when (e.kind) {
        EffectKind.HELPED -> if (this[e.source].side == attacker.side && e.source != attacker.id) helps += "help from ${this[e.source].name}"
        EffectKind.GUIDED -> helps += "Guiding Bolt"
        EffectKind.VEXED -> if (e.source == attacker.id) helps += "Vex"
        EffectKind.DODGE -> if (target.canAct && target.speed > 0 && sees(target, attacker, at = body)) hurts += "${target.name} is dodging"
        else -> Unit
    }
    for (e in attacker.effects) when (e.kind) {
        EffectKind.EDGE -> helps += "a good opening"
        EffectKind.HINDERED -> hurts += "off balance"
        else -> Unit
    }
    return Odds(helps, hurts, cover, target.armorClass + cover.bonus, problem)
}

/** True when a line between the two crosses opposite sides or corners of the target. */
private fun opposite(a: Area, b: Area, target: Area): Boolean {
    fun zone(p: Int, side: Int, q: Int, width: Int) = if (p + side <= q) -1 else if (p >= q + width) 1 else 0
    val ax = zone(a.origin.x, a.side, target.origin.x, target.side); val ay = zone(a.origin.y, a.side, target.origin.y, target.side)
    val bx = zone(b.origin.x, b.side, target.origin.x, target.side); val by = zone(b.origin.y, b.side, target.origin.y, target.side)
    return (ax != 0 || ay != 0) && ax == -bx && ay == -by
}

/** Whether a rogue's Sneak Attack applies to this hit. */
fun FightState.sneakAttackApplies(strike: Strike, mode: RollMode): Boolean {
    val attacker = this[strike.attacker]
    if (Trait.SNEAK_ATTACK !in attacker || !strike.weapon || attacker.id in turn.sneakAttacked) return false
    if (!strike.finesse && strike.melee) return false
    if (mode == RollMode.ADVANTAGE) return true
    return mode != RollMode.DISADVANTAGE && alliesOf(attacker).any { it.canAct && it.area.distanceTo(this[strike.target].area) <= 5 }
}

fun Combatant.criticalOn(strike: Strike) = if (strike.weapon && Trait.IMPROVED_CRITICAL in this) 19 else 20

data class AttackForecast(val mode: RollMode, val armorClass: Int, val hitChance: Double, val averageDamage: Double, val reasons: List<String>, val problem: String?)

/** What an attack is likely to do, for the screen and for choosing moves. */
object Forecast {
    fun attack(state: FightState, attacker: String, weapon: String, target: String, from: Area? = null): AttackForecast {
        val w = requireNotNull(state[attacker].stats.weapon(weapon)) { "${state[attacker].name} has no $weapon" }
        return strike(state, w.strike(attacker, target), from)
    }

    fun strike(state: FightState, strike: Strike, from: Area? = null): AttackForecast {
        val odds = state.odds(strike, from)
        val attacker = state[strike.attacker]; val target = state[strike.target]
        val natural = naturals.getValue(odds.mode to (Trait.LUCKY in attacker))
        val bless = if (attacker.has(EffectKind.BLESS)) 1..4 else 0..0
        val helpless = target.conditions.any { it.helpless } && (from ?: strike.from ?: attacker.area).distanceTo(target.area) <= 5
        val critOn = attacker.criticalOn(strike)
        var hit = 0.0; var crit = 0.0
        for (extra in bless) for (n in 2..20) {
            if (n != 20 && n + strike.toHit + extra < odds.armorClass) continue
            val p = natural[n] / bless.count()
            hit += p
            if (helpless || n >= critOn) crit += p
        }
        fun part(p: DamagePart, crit: Boolean, savage: Boolean = false) =
            averages.getOrPut(Shape(p.dice, crit, state.house.brutalCriticals, savage, p.type in target.stats.resistances)) { average(p.dice, crit, state.house.brutalCriticals, savage, p.type in target.stats.resistances) }
        val savage = strike.weapon && Trait.SAVAGE_ATTACKER in attacker && attacker.id !in state.turn.savaged
        val parts = strike.damage.toMutableList()
        fun total(crit: Boolean) = parts.withIndex().sumOf { (i, p) -> part(p, crit, savage && i == 0) } +
            if (state.sneakAttackApplies(strike, odds.mode)) part(DamagePart(DiceExpr(attacker.stats.sneakAttackDice, 6), strike.damage[0].type), crit) else 0.0
        val onMiss = when {
            strike.mastery == Mastery.GRAZE -> strike.abilityBonus.toDouble()
            strike.spell?.level == 0 && Trait.POTENT_CANTRIP in attacker -> total(false) / 2
            else -> 0.0
        }
        return AttackForecast(odds.mode, odds.armorClass, hit, (hit - crit) * total(false) + crit * total(true) + (1 - hit) * onMiss, odds.reasons, odds.problem)
    }

    private data class Shape(val dice: DiceExpr, val crit: Boolean, val brutal: Boolean, val savage: Boolean, val resisted: Boolean)

    private val averages = java.util.concurrent.ConcurrentHashMap<Shape, Double>()

    private fun average(dice: DiceExpr, crit: Boolean, brutal: Boolean, savage: Boolean, resisted: Boolean): Double {
        val rolled = if (crit && !brutal) dice.count * 2 else dice.count
        val flat = dice.bonus + if (crit && brutal) dice.count * dice.sides else 0
        var spread = DoubleArray(1) { 1.0 }
        repeat(rolled) {
            val next = DoubleArray(spread.size + dice.sides)
            for (i in spread.indices) for (face in 1..dice.sides) next[i + face] += spread[i] / dice.sides
            spread = next
        }
        if (savage) {
            var below = 0.0
            spread = DoubleArray(spread.size) { i -> val p = spread[i]; val best = p * p + 2 * p * below; below += p; best }
        }
        return spread.indices.sumOf { i -> val n = maxOf(0, i + flat); spread[i] * if (resisted) n / 2 else n }
    }

    /** The chance of each natural roll, by mode and by whether a 1 is rerolled. */
    private val naturals: Map<Pair<RollMode, Boolean>, DoubleArray> = buildMap {
        for (lucky in listOf(false, true)) {
            val one = DoubleArray(21).also { d -> for (n in 1..20) d[n] = 0.05 }
            if (lucky) { for (n in 1..20) one[n] += 0.05 * 0.05; one[1] -= 0.05 }
            put(RollMode.NORMAL to lucky, one)
            val high = DoubleArray(21); val low = DoubleArray(21)
            for (a in 1..20) for (b in 1..20) {
                if (lucky && (a == 1 || b == 1)) {
                    val other = if (a == 1) b else a
                    for (r in 1..20) { high[maxOf(r, other)] += 0.0025 / 20; low[minOf(r, other)] += 0.0025 / 20 }
                } else { high[maxOf(a, b)] += 0.0025; low[minOf(a, b)] += 0.0025 }
            }
            put(RollMode.ADVANTAGE to lucky, high); put(RollMode.DISADVANTAGE to lucky, low)
        }
    }
}
