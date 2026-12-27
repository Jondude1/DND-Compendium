package compendium.rules

import kotlinx.serialization.Serializable

@Serializable
enum class CastTime { ACTION, BONUS, REACTION }

/** [sight] spells need a target the caster can see. */
@Serializable
enum class Spell(val label: String, val level: Int, val time: CastTime, val range: Int, val concentrationRounds: Int = 0, val sight: Boolean = false) {
    FIRE_BOLT("Fire Bolt", 0, CastTime.ACTION, 120),
    RAY_OF_FROST("Ray of Frost", 0, CastTime.ACTION, 60),
    SACRED_FLAME("Sacred Flame", 0, CastTime.ACTION, 60, sight = true),
    MAGIC_MISSILE("Magic Missile", 1, CastTime.ACTION, 120, sight = true),
    SHIELD("Shield", 1, CastTime.REACTION, 0),
    MAGE_ARMOR("Mage Armor", 1, CastTime.ACTION, 5),
    GUIDING_BOLT("Guiding Bolt", 1, CastTime.ACTION, 120),
    BLESS("Bless", 1, CastTime.ACTION, 30, concentrationRounds = 10),
    CURE_WOUNDS("Cure Wounds", 1, CastTime.ACTION, 5),
    HEALING_WORD("Healing Word", 1, CastTime.BONUS, 60, sight = true),
    SHIELD_OF_FAITH("Shield of Faith", 1, CastTime.BONUS, 60, concentrationRounds = 100),
    SCORCHING_RAY("Scorching Ray", 2, CastTime.ACTION, 120),
    SHATTER("Shatter", 2, CastTime.ACTION, 60),
    MISTY_STEP("Misty Step", 2, CastTime.BONUS, 30),
    SPIRITUAL_WEAPON("Spiritual Weapon", 2, CastTime.BONUS, 60, concentrationRounds = 10);

    val concentration get() = concentrationRounds > 0
}
