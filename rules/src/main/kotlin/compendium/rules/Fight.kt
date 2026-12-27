package compendium.rules

import kotlinx.serialization.Serializable

/** One creature as it stands right now. */
@Serializable
data class Combatant(
    val id: String,
    val name: String,
    val stats: StatBlock,
    val side: Side,
    val at: Cell,
    val hp: Int = stats.maxHp,
    val tempHp: Int = 0,
    val conditions: Set<Condition> = emptySet(),
    val effects: List<Effect> = emptyList(),
    val slots: List<Int> = stats.casting?.slots.orEmpty(),
    val resources: Map<Resource, Int> = stats.resources,
    val concentration: Concentration? = null,
    val reactionUsed: Boolean = false,
    /** The Stealth total that keeps this creature hidden, or null if it isn't. */
    val hidden: Int? = null,
    val deathSuccesses: Int = 0,
    val deathFailures: Int = 0,
    val stable: Boolean = false,
    val dead: Boolean = false,
) {
    val area get() = Area(at, stats.size.side)
    val standing get() = hp > 0 && !dead
    val canAct get() = standing && conditions.none { it.incapacitates }
    val bloodied get() = hp * 2 <= stats.maxHp
    operator fun contains(t: Trait) = t in stats.traits
    fun has(kind: EffectKind) = effects.any { it.kind == kind }

    val speed: Int
        get() {
            if (conditions.any { it.stopsMovement }) return 0
            return maxOf(0, stats.speed - (if (has(EffectKind.SLOWED)) 10 else 0) - (if (has(EffectKind.CHILLED)) 10 else 0))
        }

    val armorClass: Int
        get() {
            val base = if (has(EffectKind.MAGE_ARMOR)) maxOf(stats.ac, 13 + stats.modifier(Ability.DEX)) else stats.ac
            return base + (if (has(EffectKind.SHIELD)) 5 else 0) + (if (has(EffectKind.SHIELD_OF_FAITH)) 2 else 0)
        }
}

/** What the creature whose turn it is still has to spend. */
@Serializable
data class TurnState(
    val actions: Int = 1,
    /** How many of [actions] came from Action Surge and so can't be used for magic. */
    val surgeActions: Int = 0,
    val bonusReady: Boolean = true,
    val attacksLeft: Int = 0,
    val feetUsed: Int = 0,
    val dashes: Int = 0,
    /** Feet that can be moved without opportunity attacks, right after a champion's critical hit. */
    val safeFeet: Int = 0,
    val moved: Boolean = false,
    /** Steady Aim: no more movement this turn. */
    val rooted: Boolean = false,
    val disengaged: Boolean = false,
    /** Creatures that have used a once-per-turn benefit during this turn, whoever's turn it is. */
    val sneakAttacked: Set<String> = emptySet(),
    val savaged: Set<String> = emptySet(),
    val slotCast: Set<String> = emptySet(),
)

/** An attack roll waiting to be made. Weapons and spells both become one of these. */
@Serializable
data class Strike(
    val attacker: String,
    val target: String,
    val name: String,
    val toHit: Int,
    val damage: List<DamagePart>,
    val melee: Boolean,
    val reach: Int,
    val longRange: Int = reach,
    val weapon: Boolean = false,
    val abilityBonus: Int = 0,
    val finesse: Boolean = false,
    val mastery: Mastery? = null,
    val proneUpTo: Size? = null,
    val spell: Spell? = null,
    /** Where the blow comes from, if not from the attacker's own square. */
    val from: Area? = null,
)

fun Weapon.strike(attacker: String, target: String) = Strike(
    attacker, target, name, toHit, damage, melee, if (melee) reach else range, if (melee) reach else maxOf(range, longRange),
    weapon = true, abilityBonus, finesse, mastery, proneUpTo,
)

/** Work still to do. It is part of the saved fight, so nothing is lost if the app closes halfway. */
@Serializable
sealed interface Step {
    /** [asked] have already passed on an opportunity attack for the next square. */
    @Serializable data class Walk(val who: String, val path: List<Cell>, val wasProne: Boolean, val asked: Set<String> = emptySet()) : Step
    @Serializable data class RollAttack(val strike: Strike) : Step
    @Serializable data class Land(val strike: Strike, val roll: D20, val total: Int, val critical: Boolean, val bless: Int?, val reasons: List<String>) : Step
    @Serializable data class Dart(val caster: String, val target: String, val asked: Boolean = false) : Step
}

/** A question for one seat. The fight waits until it is answered. */
@Serializable
sealed interface Prompt {
    /** The creature that has to decide. */
    val who: String

    @Serializable data class OpportunityAttack(override val who: String, val target: String) : Prompt
    @Serializable data class CastShield(override val who: String, val against: String, val attack: String, val total: Int?) : Prompt
}

@Serializable
data class FightState(
    val map: BattleMap,
    val combatants: List<Combatant>,
    val order: List<String>,
    val turnIndex: Int = 0,
    val round: Int = 1,
    val turn: TurnState = TurnState(),
    val queue: List<Step> = emptyList(),
    val prompt: Prompt? = null,
    val winner: Side? = null,
    val house: HouseRules = HouseRules(),
    val diceState: Long,
    /** Rolls set by the DM. They are used before any real dice. */
    val loaded: List<Int> = emptyList(),
) {
    companion object {}

    operator fun get(id: String): Combatant = combatants.first { it.id == id }
    fun find(id: String) = combatants.find { it.id == id }
    val current get() = this[order[turnIndex]]

    /** Whoever has to choose next: the seat being asked, or the creature whose turn it is. */
    val deciding get() = this[prompt?.who ?: current.id]

    val movementLeft: Int
        get() = if (turn.rooted) 0 else maxOf(0, current.speed * (1 + turn.dashes) - turn.feetUsed)

    fun foesOf(c: Combatant) = combatants.filter { it.side != c.side && !it.dead }
    fun alliesOf(c: Combatant) = combatants.filter { it.side == c.side && it.id != c.id && !it.dead }

    /** How each square's occupant affects [mover]. */
    fun passageFor(mover: Combatant): (Cell) -> Passage {
        val taken = HashMap<Cell, Passage>()
        for (other in combatants) {
            if (other.dead || other.id == mover.id) continue
            val gap = other.stats.size.ordinal - mover.stats.size.ordinal
            val passage = when {
                other.side == mover.side -> Passage.PASS
                !other.canAct || gap >= 2 || gap <= -2 || (Trait.NIMBLE in mover && gap >= 1) -> Passage.SLOW
                else -> Passage.BLOCKED
            }
            for (cell in other.area.cells) taken[cell] = passage
        }
        return { taken[it] ?: Passage.FREE }
    }

    /** Every square the current creature can finish a move on right now. */
    fun reachable(): Map<Cell, Route> {
        val c = current
        if (!c.canAct || prompt != null || winner != null) return emptyMap()
        return Paths.reachable(map, c.area, movementLeft + turn.safeFeet, Condition.PRONE in c.conditions, passageFor(c))
    }

    /** Whether [viewer] can see [target], given walls, light, darkvision and hiding. */
    fun sees(viewer: Combatant, target: Combatant, from: Area = viewer.area, at: Area = target.area): Boolean {
        if (viewer.id == target.id) return true
        if (target.hidden != null && target.side != viewer.side) return false
        return couldSee(viewer, from, at)
    }

    /** The same, ignoring that the target is hidden. */
    fun couldSee(viewer: Combatant, from: Area, at: Area): Boolean {
        if (Condition.BLINDED in viewer.conditions || Condition.UNCONSCIOUS in viewer.conditions) return false
        val lit = viewer.stats.darkvision >= from.distanceTo(at) || at.cells.any { map.lightAt(it) != Light.DARK }
        return lit && map.cover(from, at) != Cover.TOTAL
    }
}

/** What someone in a seat can ask for. */
@Serializable
sealed interface Action {
    @Serializable data class Move(val to: Cell) : Action
    @Serializable data class Attack(val weapon: String, val target: String) : Action
    @Serializable data class Cast(val spell: Spell, val slot: Int = spell.level, val targets: List<String> = emptyList(), val at: Cell? = null) : Action

    /** With [bonus], the rogue's Cunning Action. */
    @Serializable data class Dash(val bonus: Boolean = false) : Action
    @Serializable data class Disengage(val bonus: Boolean = false) : Action
    @Serializable data class Hide(val bonus: Boolean = false) : Action
    @Serializable data object Dodge : Action
    @Serializable data object Search : Action
    @Serializable data class Help(val enemy: String) : Action
    @Serializable data class Stabilize(val ally: String) : Action
    @Serializable data object StandUp : Action
    @Serializable data object SteadyAim : Action
    @Serializable data object SecondWind : Action
    @Serializable data object ActionSurge : Action
    @Serializable data class PreserveLife(val healing: Map<String, Int>) : Action
    @Serializable data class DivineSpark(val target: String, val heal: Boolean, val type: DamageType = DamageType.RADIANT) : Action

    /** Moves the Spiritual Weapon to [at] and strikes [target]. */
    @Serializable data class SpiritualStrike(val at: Cell, val target: String) : Action
    @Serializable data object EndTurn : Action
    @Serializable data class React(val accept: Boolean) : Action

    /** A stunt in the actor's own words, with the DM's ruling on how it works. */
    @Serializable data class Stunt(val words: String, val ruling: Ruling) : Action
    @Serializable data class Overrule(val change: Change, val why: String = "") : Action
}

@Serializable
enum class StuntEffect { MOVE, PRONE, ADVANTAGE, DISADVANTAGE, DAMAGE, TERRAIN }

@Serializable
data class Ruling(
    val skill: Skill,
    val dc: Int,
    val effect: StuntEffect,
    val target: String? = null,
    val cell: Cell? = null,
    val damage: DamagePart? = null,
    val terrain: Terrain? = null,
)

@Serializable
sealed interface Change {
    @Serializable data class HitPoints(val who: String, val hp: Int) : Change
    @Serializable data class Place(val who: String, val at: Cell) : Change
    @Serializable data class SetCondition(val who: String, val condition: Condition, val on: Boolean) : Change
    @Serializable data class NextRolls(val dice: List<Int>) : Change
    @Serializable data class House(val rules: HouseRules) : Change
}

/** The fight after an action, with what happened. [problem] says why nothing did. */
data class Outcome(val state: FightState, val events: List<Event>, val problem: String? = null)
