package compendium.rules

import kotlinx.serialization.Serializable

@Serializable
data class DamageDetail(val label: String, val type: DamageType, val dice: List<Int>, val bonus: Int)

/** One line of the log. Everything needed to show how a number was reached is in here. */
@Serializable
sealed interface Event {
    @Serializable data class Initiative(val who: String, val roll: D20, val bonus: Int, val total: Int) : Event
    @Serializable data class TurnStarted(val who: String, val round: Int) : Event
    @Serializable data class Moved(val who: String, val from: Cell, val to: Cell, val feet: Int) : Event
    @Serializable data class Did(val who: String, val what: String) : Event
    @Serializable data class CastSpell(val who: String, val spell: Spell, val slot: Int, val targets: List<String>) : Event
    @Serializable data class AttackRolled(
        val attacker: String, val target: String, val name: String, val roll: D20, val bonus: Int, val bless: Int?, val total: Int,
        val armorClass: Int, val hit: Boolean, val critical: Boolean, val reasons: List<String>,
    ) : Event
    @Serializable data class Damaged(val who: String, val source: String, val details: List<DamageDetail>, val total: Int, val halved: Boolean, val hpLeft: Int) : Event
    @Serializable data class Healed(val who: String, val source: String, val dice: List<Int>, val bonus: Int, val amount: Int, val hpNow: Int) : Event
    /** [roll] is null when the save fails without a roll. */
    @Serializable data class Saved(val who: String, val ability: Ability, val against: String, val roll: D20?, val bonus: Int, val bless: Int?, val total: Int, val dc: Int, val success: Boolean, val reasons: List<String>) : Event
    @Serializable data class Checked(val who: String, val skill: Skill, val forWhat: String, val roll: D20, val bonus: Int, val total: Int, val dc: Int, val success: Boolean) : Event
    @Serializable data class DeathSave(val who: String, val roll: Int, val successes: Int, val failures: Int) : Event
    @Serializable data class ConditionChanged(val who: String, val condition: Condition, val on: Boolean) : Event
    @Serializable data class ConcentrationEnded(val who: String, val spell: Spell) : Event
    @Serializable data class Fell(val who: String, val dead: Boolean) : Event
    @Serializable data class Stabilized(val who: String) : Event
    @Serializable data class Spotted(val who: String, val by: String) : Event
    @Serializable data class Overruled(val what: String, val why: String) : Event
    @Serializable data class Ended(val winner: Side) : Event
}

private fun signed(n: Int) = if (n < 0) "- ${-n}" else "+ $n"
private fun D20.text() = when (mode) {
    RollMode.NORMAL -> "$kept"
    RollMode.ADVANTAGE -> "$kept (best of ${dice.joinToString()})"
    RollMode.DISADVANTAGE -> "$kept (worst of ${dice.joinToString()})"
} + if (rerolledOne) " after rerolling a 1" else ""

private fun DamageDetail.text(): String {
    val rolled = when {
        dice.isEmpty() -> "$bonus"
        bonus == 0 -> dice.joinToString("+")
        else -> dice.joinToString("+") + " " + signed(bonus)
    }
    return "$rolled ${type.label}" + if (label.isEmpty()) "" else " from $label"
}

/** The event as a plain sentence, with the math. */
fun Event.sentence(name: (String) -> String): String = when (this) {
    is Event.Initiative -> "${name(who)} rolls initiative: ${roll.text()} ${signed(bonus)} = $total"
    is Event.TurnStarted -> "Round $round: ${name(who)}'s turn"
    is Event.Moved -> "${name(who)} moves $feet ft to $to"
    is Event.Did -> "${name(who)} $what"
    is Event.CastSpell -> "${name(who)} casts ${spell.label}" + (if (slot > spell.level) " with a level $slot slot" else "") +
        if (targets.isEmpty()) "" else " on ${targets.groupingBy { it }.eachCount().map { (t, n) -> name(t) + if (n > 1) " x$n" else "" }.joinToString()}"
    is Event.AttackRolled -> "${name(attacker)} attacks ${name(target)} with ${this.name}: ${roll.text()} ${signed(bonus)}" +
        (bless?.let { " + $it from Bless" } ?: "") + " = $total against AC $armorClass, " +
        (if (critical) "critical hit" else if (hit) "hit" else "miss") + if (reasons.isEmpty()) "" else " [${reasons.joinToString("; ")}]"
    is Event.Damaged -> "${name(who)} takes $total damage from $source (" +
        details.joinToString("; ") { it.text() } +
        (if (halved) ", halved" else "") + "), $hpLeft HP left"
    is Event.Healed -> "${name(who)} regains $amount HP from $source, now $hpNow"
    is Event.Saved -> "${name(who)} makes a ${ability.label} save against $against: " +
        (roll?.let { "${it.text()} ${signed(bonus)}" + (bless?.let { b -> " + $b from Bless" } ?: "") + " = $total against DC $dc, " } ?: "automatic ") +
        if (success) "success" else "failure"
    is Event.Checked -> "${name(who)} rolls ${skill.label} $forWhat: ${roll.text()} ${signed(bonus)} = $total against DC $dc, ${if (success) "success" else "failure"}"
    is Event.DeathSave -> "${name(who)} makes a death save: $roll ($successes of 3 successes, $failures of 3 failures)"
    is Event.ConditionChanged -> "${name(who)} is ${if (on) "" else "no longer "}${condition.label}"
    is Event.ConcentrationEnded -> "${name(who)} stops concentrating on ${spell.label}"
    is Event.Fell -> if (dead) "${name(who)} dies" else "${name(who)} falls unconscious"
    is Event.Stabilized -> "${name(who)} is stable"
    is Event.Spotted -> "${name(by)} spots ${name(who)}"
    is Event.Overruled -> "DM: $what" + if (why.isEmpty()) "" else " ($why)"
    is Event.Ended -> if (winner == Side.HEROES) "The heroes win" else "The heroes are defeated"
}
