package compendium.rules

import kotlinx.serialization.Serializable

@Serializable
enum class Ability(val label: String) {
    STR("Strength"), DEX("Dexterity"), CON("Constitution"), INT("Intelligence"), WIS("Wisdom"), CHA("Charisma")
}

@Serializable
enum class Skill(val ability: Ability, val label: String) {
    ATHLETICS(Ability.STR, "Athletics"),
    ACROBATICS(Ability.DEX, "Acrobatics"), SLEIGHT_OF_HAND(Ability.DEX, "Sleight of Hand"), STEALTH(Ability.DEX, "Stealth"),
    ARCANA(Ability.INT, "Arcana"), HISTORY(Ability.INT, "History"), INVESTIGATION(Ability.INT, "Investigation"),
    NATURE(Ability.INT, "Nature"), RELIGION(Ability.INT, "Religion"),
    ANIMAL_HANDLING(Ability.WIS, "Animal Handling"), INSIGHT(Ability.WIS, "Insight"), MEDICINE(Ability.WIS, "Medicine"),
    PERCEPTION(Ability.WIS, "Perception"), SURVIVAL(Ability.WIS, "Survival"),
    DECEPTION(Ability.CHA, "Deception"), INTIMIDATION(Ability.CHA, "Intimidation"),
    PERFORMANCE(Ability.CHA, "Performance"), PERSUASION(Ability.CHA, "Persuasion"),
}

@Serializable
enum class DamageType {
    ACID, BLUDGEONING, COLD, FIRE, FORCE, LIGHTNING, NECROTIC, PIERCING, POISON, PSYCHIC, RADIANT, SLASHING, THUNDER;

    val label get() = name.lowercase()
}

@Serializable
enum class Size(val side: Int) { TINY(1), SMALL(1), MEDIUM(1), LARGE(2), HUGE(3), GARGANTUAN(4) }

@Serializable
enum class Side { HEROES, ENEMIES;
    val other get() = if (this == HEROES) ENEMIES else HEROES
}

/** Who is giving the order. Only the DM's chair can bend or make rules. */
enum class Chair { DM, PLAYER }

/** Rules the DM can switch on for everyone in the campaign. */
@Serializable
data class HouseRules(
    /** Two allies on opposite sides of a target give each other advantage in melee. */
    val flanking: Boolean = false,
    /** The first set of dice on a critical hit counts as its maximum. */
    val brutalCriticals: Boolean = false,
)

@Serializable
enum class Trait {
    PACK_TACTICS, AURA_OF_AUTHORITY,
    IMPROVED_CRITICAL, REMARKABLE_ATHLETE, SAVAGE_ATTACKER,
    SNEAK_ATTACK, CUNNING_ACTION, STEADY_AIM, LUCKY, NIMBLE,
    POTENT_CANTRIP, DISCIPLE_OF_LIFE, PRESERVE_LIFE, DIVINE_SPARK,
}

/** Things that run out and come back with rest. */
@Serializable
enum class Resource(val label: String) { SECOND_WIND("Second Wind"), ACTION_SURGE("Action Surge"), CHANNEL_DIVINITY("Channel Divinity") }

@Serializable
enum class Mastery { GRAZE, VEX, SLOW }

@Serializable
data class DamagePart(val dice: DiceExpr, val type: DamageType)

/** [reach] above 0 makes it a melee weapon; [range] above 0 makes it a ranged one. */
@Serializable
data class Weapon(
    val name: String,
    val toHit: Int,
    val damage: List<DamagePart>,
    val reach: Int = 0,
    val range: Int = 0,
    val longRange: Int = 0,
    val abilityBonus: Int = 0,
    val finesse: Boolean = false,
    val mastery: Mastery? = null,
    /** Knocks targets up to this size prone on a hit. */
    val proneUpTo: Size? = null,
) {
    val melee get() = reach > 0
}

@Serializable
data class Spellcasting(val ability: Ability, val toHit: Int, val dc: Int, val bonus: Int, val known: Set<Spell>, val slots: List<Int>)

/** Everything about a creature that a fight doesn't change. */
@Serializable
data class StatBlock(
    val id: String,
    val name: String,
    val size: Size = Size.MEDIUM,
    val ac: Int,
    val maxHp: Int,
    val speed: Int = 30,
    val scores: Map<Ability, Int>,
    val proficiency: Int = 2,
    val saves: Set<Ability> = emptySet(),
    /** Full bonuses for skills the creature is trained in. The rest use the plain ability modifier. */
    val skills: Map<Skill, Int> = emptyMap(),
    val initiative: Int? = null,
    val darkvision: Int = 0,
    /** Characters fall unconscious at 0 HP. Everyone else dies. */
    val character: Boolean = false,
    val level: Int = 0,
    val weapons: List<Weapon> = emptyList(),
    val attacksPerAction: Int = 1,
    val traits: Set<Trait> = emptySet(),
    val sneakAttackDice: Int = 0,
    val resistances: Set<DamageType> = emptySet(),
    val noisyArmor: Boolean = false,
    val casting: Spellcasting? = null,
    val resources: Map<Resource, Int> = emptyMap(),
) {
    fun modifier(a: Ability) = Math.floorDiv(scores.getValue(a) - 10, 2)
    fun save(a: Ability) = modifier(a) + if (a in saves) proficiency else 0
    fun skill(s: Skill) = skills[s] ?: modifier(s.ability)
    val initiativeBonus get() = initiative ?: modifier(Ability.DEX)
    fun weapon(name: String) = weapons.find { it.name == name }
}

@Serializable
enum class Condition(
    val label: String,
    val incapacitates: Boolean = false,
    val stopsMovement: Boolean = false,
    /** Attack rolls against the creature have advantage. */
    val exposed: Boolean = false,
    /** The creature's own attack rolls have disadvantage. */
    val hampersAttacks: Boolean = false,
    val failsStrDexSaves: Boolean = false,
    /** Hits from within 5 feet are critical. */
    val helpless: Boolean = false,
) {
    BLINDED("blinded"),
    FRIGHTENED("frightened", hampersAttacks = true),
    PARALYZED("paralyzed", incapacitates = true, stopsMovement = true, exposed = true, failsStrDexSaves = true, helpless = true),
    POISONED("poisoned", hampersAttacks = true),
    PRONE("prone", hampersAttacks = true),
    RESTRAINED("restrained", stopsMovement = true, exposed = true, hampersAttacks = true),
    STUNNED("stunned", incapacitates = true, exposed = true, failsStrDexSaves = true),
    UNCONSCIOUS("unconscious", incapacitates = true, stopsMovement = true, exposed = true, failsStrDexSaves = true, helpless = true),
}

@Serializable
enum class EffectKind(val label: String) {
    BLESS("Bless"), SHIELD_OF_FAITH("Shield of Faith"), SHIELD("Shield"), MAGE_ARMOR("Mage Armor"), SPIRITUAL_WEAPON("Spiritual Weapon"),
    DODGE("dodging"), HELPED("distracted by an enemy"), GUIDED("lit by Guiding Bolt"), VEXED("vexed"),
    SLOWED("slowed"), CHILLED("chilled"), EDGE("has an opening"), HINDERED("off balance"),
}

@Serializable
enum class TurnEdge { START, END }

/** Ends at the [turns]th coming [edge] of [whose] turn. */
@Serializable
data class Until(val whose: String, val edge: TurnEdge, val turns: Int = 1)

@Serializable
data class Effect(
    val kind: EffectKind,
    val source: String,
    val until: Until? = null,
    /** Ends with its source's concentration. */
    val concentration: Boolean = false,
    val at: Cell? = null,
    /** The slot level it was cast with, where that matters. */
    val slot: Int = 0,
)

@Serializable
data class Concentration(val spell: Spell, val rounds: Int)
