package compendium.app.table

import compendium.rules.*

enum class Tone { PLAIN, TURN, GOOD, BAD, DM }

/** One line of the story, with the math behind it. */
data class Told(val text: String, val math: String? = null, val tone: Tone = Tone.PLAIN)

/** One roll as shown on the dice. */
data class RollCard(
    val title: String?, val who: String, val against: String?, val natural: Int, val dice: List<Int>, val bonus: Int, val total: Int,
    val target: Int?, val targetLabel: String, val success: Boolean, val critical: Boolean = false, val damage: Int? = null,
)

/** Gathers an action's rolls, folding damage into the attack that dealt it. */
fun rollCards(events: List<Event>): List<RollCard> {
    val cards = ArrayList<RollCard>()
    for (e in events) when (e) {
        is Event.AttackRolled -> cards += RollCard(e.name, e.attacker, e.target, e.roll.kept, e.roll.dice, e.bonus + (e.bless ?: 0), e.total, e.armorClass, "AC", e.hit, e.critical)
        is Event.Damaged -> cards.indexOfLast { it.against == e.who }.let { i -> if (i >= 0) cards[i] = cards[i].copy(damage = (cards[i].damage ?: 0) + e.total) }
        is Event.Saved -> e.roll?.let { cards += RollCard("${e.ability.label} save", e.who, null, it.kept, it.dice, e.bonus + (e.bless ?: 0), e.total, e.dc, "DC", e.success) }
        is Event.Checked -> cards += RollCard(e.skill.label, e.who, null, e.roll.kept, e.roll.dice, e.bonus, e.total, e.dc, "DC", e.success)
        is Event.DeathSave -> cards += RollCard("Death save", e.who, null, e.roll, listOf(e.roll), 0, e.roll, 10, "DC", e.roll >= 10, critical = e.roll == 20)
        else -> Unit
    }
    return cards
}

/** How a creature looks to someone who can't see its hit points. */
fun Combatant.looks(hpNow: Int = hp): String = when {
    dead || (hpNow == 0 && !stats.character) -> "dead"
    hpNow == 0 -> if (stable) "stable" else "dying"
    hpNow == stats.maxHp -> "unhurt"
    hpNow * 2 > stats.maxHp -> "hurt"
    hpNow * 4 > stats.maxHp -> "bloodied"
    else -> "barely standing"
}

fun Table.tell(entry: LogEntry): Told? = if (entry.seen || youAreDm) tell(entry.event) else null

/** The event as this seat should hear it, or null if it isn't worth a line. */
fun Table.tell(event: Event): Told? {
    fun name(id: String) = fight.find(id)?.name ?: id
    fun side(id: String) = fight.find(id)?.side
    fun secret(id: String) = !youAreDm && side(id) == Side.ENEMIES
    val math = event.sentence(::name)
    return when (event) {
        is Event.Initiative -> Told("${name(event.who)} rolls ${event.total} for initiative", math)
        is Event.TurnStarted -> Told("${name(event.who)}, round ${event.round}", tone = Tone.TURN)
        is Event.Moved -> Told(if (event.feet == 0) "${name(event.who)} appears at ${event.to}" else "${name(event.who)} moves ${event.feet} ft")
        is Event.Did -> Told("${name(event.who)} ${event.what}")
        is Event.CastSpell -> Told("${name(event.who)} casts ${event.spell.label}", if (event.slot > 0) "Level ${event.slot} slot" else null)
        is Event.AttackRolled -> Told(
            when {
                event.critical -> "${name(event.attacker)} lands a critical hit on ${name(event.target)}"
                event.hit -> "${name(event.attacker)} hits ${name(event.target)}"
                else -> "${name(event.attacker)} misses ${name(event.target)}"
            },
            math, if (event.hit) (if (side(event.attacker) == Side.HEROES) Tone.GOOD else Tone.BAD) else Tone.PLAIN,
        )
        is Event.Damaged -> {
            val c = fight.find(event.who)
            val looks = if (secret(event.who) && c != null && event.hpLeft > 0) " and looks ${c.copy(dead = false).looks(event.hpLeft)}" else ""
            Told("${name(event.who)} takes ${event.total} damage$looks", if (secret(event.who)) math.substringBeforeLast(", ") else math, if (side(event.who) == Side.HEROES) Tone.BAD else Tone.GOOD)
        }
        is Event.Healed -> Told("${name(event.who)} regains ${event.amount} HP", if (secret(event.who)) null else math, if (side(event.who) == Side.HEROES) Tone.GOOD else Tone.BAD)
        is Event.Saved -> Told("${name(event.who)} ${if (event.success) "resists" else "fails to resist"} ${event.against}", math)
        is Event.Checked -> Told("${name(event.who)} rolls ${event.skill.label} ${event.forWhat}, ${if (event.success) "and succeeds" else "and fails"}", math)
        is Event.DeathSave -> Told("${name(event.who)} makes a death save: ${event.roll}", math, if (event.roll >= 10) Tone.GOOD else Tone.BAD)
        is Event.ConditionChanged -> Told("${name(event.who)} is ${if (event.on) "" else "no longer "}${event.condition.label}")
        is Event.ConcentrationEnded -> Told("${name(event.who)} stops concentrating on ${event.spell.label}")
        is Event.Fell -> Told("${name(event.who)} ${if (event.dead) "dies" else "falls unconscious"}", tone = if (side(event.who) == Side.HEROES) Tone.BAD else Tone.GOOD)
        is Event.Stabilized -> Told("${name(event.who)} is stable", tone = Tone.GOOD)
        is Event.Spotted -> Told("${name(event.by)} spots ${name(event.who)}")
        is Event.Overruled -> Told("DM: ${event.what}", event.why.ifEmpty { null }, Tone.DM)
        is Event.Ended -> Told(if (event.winner == Side.HEROES) "The heroes win" else "The heroes are defeated", tone = if (event.winner == Side.HEROES) Tone.GOOD else Tone.BAD)
    }
}

/** What happens if a stunt with this ruling works. */
fun Ruling.outcome(name: (String) -> String): String = when (effect) {
    StuntEffect.ADVANTAGE -> "If it works, the next attack has advantage."
    StuntEffect.DISADVANTAGE -> "If it works, ${name(target.orEmpty())} attacks with disadvantage until the end of its next turn."
    StuntEffect.PRONE -> "If it works, ${name(target.orEmpty())} falls prone."
    StuntEffect.DAMAGE -> "If it works, ${name(target.orEmpty())} takes ${damage?.dice} ${damage?.type?.label} damage."
    StuntEffect.MOVE -> "If it works, ${name(target.orEmpty())} moves to $cell."
    StuntEffect.TERRAIN -> "If it works, the square at $cell becomes ${when (terrain) { Terrain.OPEN -> "open ground"; Terrain.DIFFICULT -> "difficult ground"; Terrain.LOW_COVER -> "low cover"; Terrain.HIGH_COVER -> "high cover"; else -> "a wall" }}."
}
