package compendium.app.ui

import compendium.rules.Resource
import compendium.rules.Spell
import compendium.rules.Trait

/** Who a hero is, apart from the numbers. */
class HeroText(val kind: String, val manner: String, val flaw: String, val goal: String)

val heroTexts = mapOf(
    "fighter" to HeroText("Human fighter, Champion", "Steady, dry, protective", "Won't leave anyone behind, even when it's foolish", "Bring everyone home alive"),
    "rogue" to HeroText("Halfling rogue, Thief", "Quick, joking, curious", "Goes for the shiny thing", "Walk out richer than before"),
    "cleric" to HeroText("Dwarf cleric, Life Domain", "Warm, stubborn", "Heals a friend before finishing the fight", "Keep the others on their feet"),
    "wizard" to HeroText("Elf wizard, Evoker", "Brilliant, impatient", "Reaches for the biggest spell", "Show what real magic can do"),
)

fun Trait.text(): Pair<String, String>? = when (this) {
    Trait.IMPROVED_CRITICAL -> "Improved Critical" to "Weapon attacks are critical hits on a 19 or 20."
    Trait.REMARKABLE_ATHLETE -> "Remarkable Athlete" to "Advantage on initiative. After a critical hit, move half your speed safely."
    Trait.SAVAGE_ATTACKER -> "Savage Attacker" to "Once a turn, weapon damage is rolled twice and the better roll counts."
    Trait.SNEAK_ATTACK -> "Sneak Attack" to "Once a turn, extra damage with advantage or with an ally next to the target."
    Trait.CUNNING_ACTION -> "Cunning Action" to "Dash, Disengage or Hide as a bonus action."
    Trait.STEADY_AIM -> "Steady Aim" to "Stay put this turn to get advantage on your next attack."
    Trait.LUCKY -> "Luck" to "A 1 on a d20 is rolled again."
    Trait.NIMBLE -> "Nimbleness" to "Move through the space of anyone bigger than you."
    Trait.POTENT_CANTRIP -> "Potent Cantrip" to "Damaging cantrips still do half damage when they miss."
    Trait.DISCIPLE_OF_LIFE -> "Disciple of Life" to "Healing spells restore 2 more HP, plus the slot's level."
    Trait.PRESERVE_LIFE -> "Preserve Life" to "Share 15 HP among bloodied creatures within 30 ft, up to half their HP."
    Trait.DIVINE_SPARK -> "Divine Spark" to "Heal or harm someone within 30 ft for 1d8 + 3."
    Trait.PACK_TACTICS -> "Pack Tactics" to "Advantage when an ally is next to the target."
    Trait.AURA_OF_AUTHORITY -> "Aura of Authority" to "Allies within 10 ft have advantage on attacks and saves."
}

fun Resource.recharge() = when (this) {
    Resource.SECOND_WIND -> "Heal 1d10 + 3 as a bonus action"
    Resource.ACTION_SURGE -> "Take one more action this turn"
    Resource.CHANNEL_DIVINITY -> "Fuels Divine Spark and Preserve Life"
}

/** What a spell does, in a line. */
fun Spell.text(): String = when (this) {
    Spell.FIRE_BOLT -> "1d10 fire at one target within 120 ft"
    Spell.RAY_OF_FROST -> "1d8 cold within 60 ft, and slows the target"
    Spell.SACRED_FLAME -> "1d8 radiant within 60 ft; Dexterity save avoids it"
    Spell.MAGIC_MISSILE -> "Three darts that never miss, 1d4 + 1 force each"
    Spell.SHIELD -> "Reaction: +5 AC until your next turn"
    Spell.MAGE_ARMOR -> "AC becomes 13 + Dexterity for someone unarmored"
    Spell.GUIDING_BOLT -> "4d6 radiant, and the next attack on them has advantage"
    Spell.BLESS -> "Up to three friends add 1d4 to attacks and saves"
    Spell.CURE_WOUNDS -> "Touch a friend to heal 2d8 + 3"
    Spell.HEALING_WORD -> "Bonus action: heal a friend within 60 ft for 2d4 + 3"
    Spell.SHIELD_OF_FAITH -> "Bonus action: +2 AC for one friend"
    Spell.SCORCHING_RAY -> "Three rays, 2d6 fire each"
    Spell.SHATTER -> "3d8 thunder to everyone within 10 ft of a point"
    Spell.MISTY_STEP -> "Bonus action: teleport 30 ft"
    Spell.SPIRITUAL_WEAPON -> "Bonus action: a weapon that strikes every turn, 1d8 + 3"
}
