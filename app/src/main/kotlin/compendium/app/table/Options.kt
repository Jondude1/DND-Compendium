package compendium.app.table

import compendium.rules.*

/** Every button the current creature could have, with the reason for any that are off. */
fun optionsFor(fight: FightState, chair: Chair): List<Option> = buildList {
    val c = fight.current
    fun why(action: Action) = Rules.whyNot(fight, action, chair)
    val busy = if (!c.canAct) "${c.name} can't act right now." else null

    for (w in c.stats.weapons) {
        val off = busy ?: if (fight.turn.attacksLeft < 1 && fight.turn.actions < 1) "${c.name} has no attacks left this turn."
        else fight.combatants.filter { it.side != c.side && !it.dead }.map { why(Action.Attack(w.name, it.id)) }.let { reasons -> if (reasons.any { it == null }) null else "Nobody is in range of the ${w.name}." }
        add(Option(w.name, off, Option.Group.ATTACK, Choosing.Strike(w.name)))
    }
    if (c.effects.any { it.kind == EffectKind.SPIRITUAL_WEAPON }) add(Option("Spiritual Weapon", busy ?: bonus(fight, c), Option.Group.ATTACK, Choosing.MoveWeapon))

    for (spell in c.stats.casting?.known.orEmpty().sortedWith(compareBy({ it.level }, { it.label }))) {
        if (spell.time == CastTime.REACTION) continue
        val slot = lowestSlot(c, spell)
        val off = busy ?: when {
            slot == null -> "${c.name} has no slot for ${spell.label}."
            spell.level > 0 && c.id in fight.turn.slotCast -> "${c.name} has already used a spell slot this turn."
            spell.time == CastTime.BONUS -> bonus(fight, c)
            fight.turn.actions < 1 -> "${c.name} has already used their action."
            fight.turn.actions <= fight.turn.surgeActions -> "Action Surge can't be used for magic."
            else -> null
        }
        add(Option(spell.label, off, Option.Group.SPELL, Choosing.Casting(spell, slot ?: spell.level)))
    }

    if (Resource.SECOND_WIND in c.stats.resources) add(Option("Second Wind", why(Action.SecondWind), Option.Group.FEATURE, action = Action.SecondWind))
    if (Resource.ACTION_SURGE in c.stats.resources) add(Option("Action Surge", why(Action.ActionSurge), Option.Group.FEATURE, action = Action.ActionSurge))
    if (Trait.STEADY_AIM in c) add(Option("Steady Aim", why(Action.SteadyAim), Option.Group.FEATURE, action = Action.SteadyAim))
    if (Trait.CUNNING_ACTION in c) {
        add(Option("Hide (bonus)", why(Action.Hide(true)), Option.Group.FEATURE, action = Action.Hide(true)))
        add(Option("Dash (bonus)", why(Action.Dash(true)), Option.Group.FEATURE, action = Action.Dash(true)))
        add(Option("Disengage (bonus)", why(Action.Disengage(true)), Option.Group.FEATURE, action = Action.Disengage(true)))
    }
    if (Trait.DIVINE_SPARK in c) {
        val off = busy ?: channel(fight, c)
        add(Option("Divine Spark, healing", off, Option.Group.FEATURE, Choosing.Sparking(true)))
        add(Option("Divine Spark, harm", off, Option.Group.FEATURE, Choosing.Sparking(false)))
    }
    if (Trait.PRESERVE_LIFE in c) {
        val shares = preserveLife(fight, c)
        add(Option("Preserve Life", busy ?: channel(fight, c) ?: if (shares.isEmpty()) "Nobody within 30 ft is bloodied." else null, Option.Group.FEATURE, action = Action.PreserveLife(shares)))
    }

    if (Condition.PRONE in c.conditions) add(Option("Stand up", why(Action.StandUp), Option.Group.BASIC, action = Action.StandUp))
    for ((label, action) in listOf("Dash" to Action.Dash(), "Dodge" to Action.Dodge, "Disengage" to Action.Disengage(), "Hide" to Action.Hide(), "Search" to Action.Search))
        add(Option(label, why(action), Option.Group.BASIC, action = action))
    val spent = busy ?: if (fight.turn.actions < 1) "${c.name} has already used their action." else null
    add(Option("Help", spent ?: if (fight.foesOf(c).none { it.area.distanceTo(c.area) <= 5 }) "Nobody to distract within 5 ft." else null, Option.Group.BASIC, Choosing.Helping))
    if (c.stats.character) add(Option("Stabilize", spent ?: if (fight.alliesOf(c).none { it.hp == 0 && !it.stable && it.area.distanceTo(c.area) <= 5 }) "Nobody is dying within 5 ft." else null, Option.Group.BASIC, Choosing.Stabilizing))
}

private fun bonus(fight: FightState, c: Combatant) = if (fight.turn.bonusReady) null else "${c.name} has already used their bonus action."

private fun channel(fight: FightState, c: Combatant) = when {
    (c.resources[Resource.CHANNEL_DIVINITY] ?: 0) < 1 -> "${c.name} has no Channel Divinity left."
    fight.turn.actions <= fight.turn.surgeActions -> "${c.name} has already used their action."
    else -> null
}

fun lowestSlot(c: Combatant, spell: Spell): Int? =
    if (spell.level == 0) 0 else (spell.level..c.slots.size).firstOrNull { c.slots[it - 1] > 0 }

/** Shares the healing out to whoever is worst off. */
private fun preserveLife(fight: FightState, c: Combatant): Map<String, Int> {
    var left = c.stats.level * 5
    return (fight.alliesOf(c) + c).filter { it.bloodied && it.area.distanceTo(c.area) <= 30 }.sortedBy { it.hp }
        .associate { t -> t.id to minOf(left, t.stats.maxHp / 2 - t.hp).also { left -= it } }.filterValues { it > 0 }
}
