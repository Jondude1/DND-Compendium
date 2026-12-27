package compendium.app.ai

import compendium.app.table.looks
import compendium.rules.*
import kotlin.math.roundToInt

/** One thing whoever is deciding could do, in words, with the actions it takes. The first is always legal now. */
data class Choice(val words: String, val actions: List<Action>)

/** Living creatures on the other side that [c]'s side can see. */
fun FightState.knownFoes(c: Combatant): List<Combatant> {
    val eyes = combatants.filter { it.side == c.side && it.standing }
    return foesOf(c).filter { foe -> eyes.any { sees(it, foe) } }
}

/** The choices worth making right now, checked against the rules. Attacks come first and ending the turn last. */
fun choicesFor(s: FightState): List<Choice> {
    s.prompt?.let { p ->
        return when (p) {
            is Prompt.OpportunityAttack -> listOf(
                Choice("Use your reaction to strike ${s[p.target].name}, who is leaving your reach", listOf(Action.React(true))),
                Choice("Let ${s[p.target].name} go and keep your reaction", listOf(Action.React(false))),
            )
            is Prompt.CastShield -> listOf(
                Choice("Cast Shield against ${s[p.against].name}'s ${p.attack}: +5 AC until your next turn, for a spell slot and your reaction" + (p.total?.let { ". It rolled $it against your AC ${s[p.who].armorClass}" } ?: ""), listOf(Action.React(true))),
                Choice("Take the hit and keep the spell slot", listOf(Action.React(false))),
            )
        }
    }
    val c = s.current
    if (c.canAct && s.winner == null) return Chooser(s, c).all()
    return listOf(Choice("End your turn", listOf(Action.EndTurn)))
}

private class Chooser(val s: FightState, val c: Combatant) {
    private val out = LinkedHashMap<List<Action>, String>()
    private val foes = s.knownFoes(c).filter { it.standing }
    private val friends = s.alliesOf(c)
    private val routes = s.reachable().filterKeys { it != c.at }

    private fun offer(words: String, vararg actions: Action) {
        if (Rules.whyNot(s, actions.first()) == null) out.putIfAbsent(actions.toList(), words)
    }

    fun all(): List<Choice> {
        weapons(); spells(); features(); moves(); basics()
        // With nobody in sight there is still a way forward, without saying who is there.
        if (foes.isEmpty()) (Tactics.choose(s) as? Action.Move)?.let { offer("Press on ${routes[it.to]?.cost ?: 0} ft, looking for the enemy", it) }
        val seen = HashSet<String>()
        return out.map { (actions, words) -> Choice(if (seen.add(words)) words else "$words (another way)".also { seen += it }, actions) }.distinctBy { it.words } + Choice("End your turn", listOf(Action.EndTurn))
    }

    private fun provokes(cell: Cell): String {
        val p = Rules.perform(s, Action.Move(cell)).state.prompt as? Prompt.OpportunityAttack ?: return ""
        return ", though ${foes.find { it.id == p.who }?.name ?: "someone"} gets to strike as you leave"
    }

    private fun AttackForecast.odds() = "${(hitChance * 100).roundToInt()}% to hit, about ${averageDamage.roundToInt()} damage" + if (reasons.isEmpty()) "" else " (${reasons.joinToString()})"

    private fun weapons() {
        if (s.turn.actions == 0 && s.turn.attacksLeft == 0) return
        val spots = listOf(c.at to 0) + routes.values.map { it.cell to it.cost }
        class Found(val worth: Double, val f: AttackForecast, val cell: Cell, val feet: Int, val w: Weapon, val foe: Combatant)
        val found = ArrayList<Found>()
        for (w in c.stats.weapons) for (foe in foes) {
            var best: Found? = null
            for ((cell, feet) in spots) {
                val area = Area(cell, c.stats.size.side)
                if (area.distanceTo(foe.area) > (if (w.melee) w.reach else maxOf(w.range, w.longRange))) continue
                val f = Forecast.attack(s, c.id, w.name, foe.id, area)
                if (f.problem != null) continue
                val crowd = if (w.melee) 0 else foes.count { it.area.distanceTo(area) <= 5 }
                val worth = f.averageDamage - feet * 0.03 - crowd
                if (best == null || worth > best.worth) best = Found(worth, f, cell, feet, w, foe)
            }
            best?.let { found += it }
        }
        for (b in found.sortedByDescending { it.worth }) {
            val attack = Action.Attack(b.w.name, b.foe.id)
            if (b.feet == 0) offer("Attack ${b.foe.name} with ${b.w.name}: ${b.f.odds()}", attack)
            else offer("Move ${b.feet} ft and attack ${b.foe.name} with ${b.w.name}: ${b.f.odds()}${provokes(b.cell)}", Action.Move(b.cell), attack)
        }
    }

    private fun spells() {
        val known = c.stats.casting?.known ?: return
        for (spell in known.sortedByDescending { it.level }) {
            val slot = if (spell.level == 0) 0 else c.slots.indices.firstOrNull { it + 1 >= spell.level && c.slots[it] > 0 }?.plus(1) ?: continue
            val cost = (if (spell.time == CastTime.BONUS) " (bonus action" else " (action") + (if (slot > 0) ", level $slot slot" else "") + (if (spell.concentration && c.concentration != null) ", ends ${c.concentration!!.spell.label}" else "") + ")"
            fun cast(words: String, targets: List<String> = emptyList(), at: Cell? = null) = offer("$words$cost", Action.Cast(spell, slot, targets, at))
            when (spell) {
                Spell.SHIELD -> Unit
                Spell.FIRE_BOLT, Spell.RAY_OF_FROST, Spell.GUIDING_BOLT, Spell.SCORCHING_RAY -> for (f in foes) {
                    val odds = Forecast.strike(s, spellStrike(c, f.id, spell, slot))
                    if (odds.problem == null) cast("Cast ${spell.label} at ${f.name}: ${odds.odds()}" + if (spell == Spell.SCORCHING_RAY) " for each of 3 rays" else "", if (spell == Spell.SCORCHING_RAY) List(1 + slot) { f.id } else listOf(f.id))
                }
                Spell.MAGIC_MISSILE -> for (f in foes) cast("Cast Magic Missile at ${f.name}: never misses, about ${(2 + slot) * 7 / 2} damage", List(2 + slot) { f.id })
                Spell.SACRED_FLAME -> for (f in foes) cast("Cast Sacred Flame at ${f.name}: a Dexterity save or 1d8 radiant damage", listOf(f.id))
                Spell.BLESS -> {
                    val group = (friends + c).filter { it.standing && it.area.distanceTo(c.area) <= 30 && !it.has(EffectKind.BLESS) }.sortedByDescending { it.stats.weapons.size }.take(2 + slot)
                    if (group.isNotEmpty()) cast("Cast Bless on ${group.joinToString(" and ") { it.name }}: +1d4 to their attacks and saves", group.map { it.id })
                }
                Spell.CURE_WOUNDS, Spell.HEALING_WORD -> for (a in friends + c) if (a.hp < a.stats.maxHp && !a.dead) cast("Cast ${spell.label} on ${mine(a)}, who has ${a.hp} of ${a.stats.maxHp} HP", listOf(a.id))
                Spell.SHIELD_OF_FAITH -> for (a in friends + c) if (a.standing && !a.has(EffectKind.SHIELD_OF_FAITH)) cast("Cast Shield of Faith on ${mine(a)}: +2 AC", listOf(a.id))
                Spell.MAGE_ARMOR -> for (a in friends + c) if (a.standing && !a.has(EffectKind.MAGE_ARMOR) && a.stats.ac < 13 + a.stats.modifier(Ability.DEX)) cast("Cast Mage Armor on ${mine(a)}", listOf(a.id))
                Spell.SHATTER -> foes.flatMap { f -> (-2..2).flatMap { dy -> (-2..2).map { dx -> Cell(f.at.x + dx, f.at.y + dy) } } }.distinct()
                    .map { it to s.inShatter(it) }.filter { (_, hit) -> hit.any { it in foes } }
                    .groupBy { (_, hit) -> hit.map { it.id }.toSet() }.values.map { it.first() }
                    .sortedByDescending { (_, hit) -> hit.sumOf { (if (it.side == c.side) -2 else if (it in foes) 1 else 0).toInt() } }.take(3)
                    // Unseen creatures in the blast are not given away.
                    .forEach { (at, hit) -> cast("Cast Shatter on ${hit.filter { it.side == c.side || it in foes }.joinToString(" and ") { mine(it) }}: 3d8 thunder, Constitution save for half", at = at) }
                Spell.MISTY_STEP -> if (foes.isNotEmpty()) {
                    val spots = s.map.cells().filter { Rules.whyNot(s, Action.Cast(spell, slot, at = it)) == null }
                    spots.maxByOrNull { at -> foes.minOf { it.area.distanceTo(at) } }?.let { cast("Cast Misty Step away from danger, ending ${foes.minOf { f -> f.area.distanceTo(it) }} ft from the nearest enemy", at = it) }
                }
                Spell.SPIRITUAL_WEAPON -> if (!c.has(EffectKind.SPIRITUAL_WEAPON)) for (f in foes) beside(f) { Action.Cast(spell, slot, listOf(f.id), it) }?.let { offer("Cast Spiritual Weapon beside ${f.name}: it strikes now and every turn, 1d8 + ${c.stats.casting?.bonus ?: 0}$cost", it) }
            }
        }
    }

    private fun mine(a: Combatant) = if (a.id == c.id) "yourself" else a.name

    private fun beside(f: Combatant, action: (Cell) -> Action) =
        s.map.cells().filter { f.area.distanceTo(it) == SQUARE }.sortedBy { c.area.distanceTo(it) }.map(action).firstOrNull { Rules.whyNot(s, it) == null }

    private fun features() {
        for (f in foes) beside(f) { Action.SpiritualStrike(it, f.id) }?.let { offer("Send your Spiritual Weapon at ${f.name} (bonus action)", it) }
        if (Trait.DIVINE_SPARK in c) {
            for (f in foes) offer("Divine Spark at ${f.name}: 1d8 + ${c.stats.casting?.bonus ?: 0} radiant, Constitution save for half (action)", Action.DivineSpark(f.id, heal = false))
            for (a in friends + c) if (a.hp < a.stats.maxHp && !a.dead) offer("Divine Spark to heal ${mine(a)}, who has ${a.hp} of ${a.stats.maxHp} HP (action)", Action.DivineSpark(a.id, heal = true))
        }
        if (Trait.PRESERVE_LIFE in c) {
            var left = c.stats.level * 5
            val shares = (friends + c).filter { it.bloodied && !it.dead && it.area.distanceTo(c.area) <= 30 }.sortedBy { it.hp }
                .associateWith { t -> minOf(left, t.stats.maxHp / 2 - t.hp).also { left -= it } }.filterValues { it > 0 }
            if (shares.isNotEmpty()) offer("Preserve Life: ${shares.entries.joinToString { (t, n) -> "$n HP to ${mine(t)}" }} (action)", Action.PreserveLife(shares.entries.associate { it.key.id to it.value }))
        }
        if (c.hp < c.stats.maxHp) offer("Second Wind: heal yourself 1d10 + ${c.stats.level} (bonus action)", Action.SecondWind)
        if (s.turn.actions == 0) offer("Action Surge: take one more action this turn", Action.ActionSurge)
        offer("Steady Aim: stay put this turn for advantage on your next attack (bonus action)", Action.SteadyAim)
    }

    private fun moves() {
        fun move(cell: Cell, why: String) { offer("Move ${routes[cell]?.cost ?: return} ft $why${provokes(cell)}", Action.Move(cell)) }
        fun area(cell: Cell) = Area(cell, c.stats.size.side)
        val cheap = routes.values.sortedBy { it.cost }.map { it.cell }
        for (f in foes) {
            val now = c.area.distanceTo(f.area)
            if (now > 5) (cheap.firstOrNull { area(it).distanceTo(f.area) <= 5 }?.let { move(it, "to stand next to ${f.name}") })
                ?: cheap.minByOrNull { area(it).distanceTo(f.area) }?.takeIf { area(it).distanceTo(f.area) < now }?.let { move(it, "toward ${f.name}, ending ${area(it).distanceTo(f.area)} ft away") }
            if (!s.sees(c, f)) cheap.firstOrNull { s.sees(c, f, from = area(it)) }?.let { move(it, "to where you can see ${f.name}") }
        }
        for (a in friends) if (!a.standing && a.area.distanceTo(c.area) > 5) cheap.firstOrNull { area(it).distanceTo(a.area) <= 5 }?.let { move(it, "to reach ${a.name}, who is down") }
        if (foes.isNotEmpty()) {
            cheap.firstOrNull { cell -> foes.all { s.map.cover(it.area, area(cell)) == Cover.TOTAL } }?.let { move(it, "to where no enemy you know of can hit you") }
            fun gap(cell: Cell) = foes.minOf { it.area.distanceTo(area(cell)) }
            cheap.maxByOrNull { gap(it) }?.takeIf { gap(it) > gap(c.at) }?.let { move(it, "back, ending ${gap(it)} ft from the nearest enemy") }
        }
    }

    private fun basics() {
        offer("Stand up, for half your movement", Action.StandUp)
        for (a in friends) if (!a.standing) offer("Stabilize ${a.name}, who is dying (action)", Action.Stabilize(a.id))
        for (f in foes) if (friends.any { it.standing }) offer("Help: distract ${f.name} so an ally's next attack has advantage (action)", Action.Help(f.id))
        for (bonus in listOf(true, false)) {
            val cost = if (bonus) "(bonus action)" else "(action)"
            offer("Hide $cost", Action.Hide(bonus)); offer("Dash: ${c.speed} more feet of movement $cost", Action.Dash(bonus)); offer("Disengage: move without being struck as you leave $cost", Action.Disengage(bonus))
        }
        offer("Dodge: attacks against you have disadvantage until your next turn (action)", Action.Dodge)
        offer("Search for anyone hiding (action)", Action.Search)
    }
}

/** What the deciding creature's side knows about the fight, in words. */
fun battlefield(s: FightState, recent: List<String>): String = buildString {
    val c = s.deciding
    val eyes = s.combatants.filter { it.side == c.side && it.standing }
    fun marks(x: Combatant) = (x.conditions.map { it.label } + x.effects.map { it.kind.label }.distinct() + listOfNotNull(x.concentration?.let { "concentrating on ${it.spell.label}" }, "hidden".takeIf { x.hidden != null })).joinToString()
    fun line(x: Combatant, health: String) = appendLine("- ${x.name}${if (x.id == c.id) " (you)" else ""}: $health, " + (if (x.id == c.id) "" else "${c.area.distanceTo(x.area)} ft from you, ") + "at ${x.at}" + marks(x).let { if (it.isEmpty()) "" else ", $it" })
    appendLine("${s.map.name}. Round ${s.round}.")
    if (s.prompt == null) {
        val left = listOfNotNull(if (s.turn.actions > 0) "${s.turn.actions} action" else null, if (s.turn.attacksLeft > 0) "${s.turn.attacksLeft} more attack" else null, "a bonus action".takeIf { s.turn.bonusReady }, "${s.movementLeft} ft of movement")
        appendLine("It is ${c.name}'s turn. Left to spend: ${left.joinToString()}.")
    } else appendLine("It is ${s.current.takeIf { cur -> cur.side == c.side || eyes.any { s.sees(it, cur) } }?.name ?: "someone unseen"}'s turn, and ${c.name} can react.")
    if (c.stats.casting != null) appendLine("Spell slots left: " + c.slots.withIndex().joinToString { (i, n) -> "$n of level ${i + 1}" } + ".")
    appendLine(); appendLine("Your side:")
    for (x in s.combatants) if (x.side == c.side) line(x, if (x.dead) "dead" else "${x.hp} of ${x.stats.maxHp} HP, AC ${x.armorClass}")
    appendLine(); appendLine("Enemies you know of:")
    val known = s.knownFoes(c)
    for (x in known) line(x, x.looks())
    if (known.isEmpty()) appendLine("- none in sight")
    if (recent.isNotEmpty()) { appendLine(); appendLine("What just happened:"); for (r in recent) appendLine("- $r") }
}.trimEnd()
