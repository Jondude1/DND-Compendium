package compendium.rules

import compendium.rules.Ability.*
import compendium.rules.DamageType.*

/** Creatures and places ready to play. Numbers follow SRD 5.2.1. */
object Content {
    private fun scores(str: Int, dex: Int, con: Int, int: Int, wis: Int, cha: Int) = mapOf(STR to str, DEX to dex, CON to con, INT to int, WIS to wis, CHA to cha)
    private fun dice(text: String, type: DamageType) = DamagePart(DiceExpr.parse(text), type)

    private val fighterStats = StatBlock(
        id = "fighter", name = "Tamsin", ac = 17, maxHp = 28, scores = scores(17, 13, 15, 8, 12, 10), saves = setOf(STR, CON), character = true, level = 3,
        skills = mapOf(Skill.ATHLETICS to 5, Skill.PERCEPTION to 3, Skill.INTIMIDATION to 2, Skill.SURVIVAL to 3),
        weapons = listOf(
            Weapon("Greatsword", 5, listOf(dice("2d6+3", SLASHING)), reach = 5, abilityBonus = 3, mastery = Mastery.GRAZE),
            Weapon("Javelin", 5, listOf(dice("1d6+3", PIERCING)), range = 30, longRange = 120, abilityBonus = 3, mastery = Mastery.SLOW),
        ),
        traits = setOf(Trait.IMPROVED_CRITICAL, Trait.REMARKABLE_ATHLETE, Trait.SAVAGE_ATTACKER), noisyArmor = true,
        resources = mapOf(Resource.SECOND_WIND to 2, Resource.ACTION_SURGE to 1),
    )

    private val rogueStats = StatBlock(
        id = "rogue", name = "Pip", size = Size.SMALL, ac = 14, maxHp = 24, scores = scores(8, 17, 14, 12, 13, 10), saves = setOf(DEX, INT), character = true, level = 3,
        skills = mapOf(Skill.STEALTH to 7, Skill.SLEIGHT_OF_HAND to 7, Skill.ACROBATICS to 5, Skill.PERCEPTION to 3, Skill.INVESTIGATION to 3),
        initiative = 5,
        weapons = listOf(
            Weapon("Shortsword", 5, listOf(dice("1d6+3", PIERCING)), reach = 5, abilityBonus = 3, finesse = true, mastery = Mastery.VEX),
            Weapon("Shortbow", 5, listOf(dice("1d6+3", PIERCING)), range = 80, longRange = 320, abilityBonus = 3, mastery = Mastery.VEX),
        ),
        traits = setOf(Trait.SNEAK_ATTACK, Trait.CUNNING_ACTION, Trait.STEADY_AIM, Trait.LUCKY, Trait.NIMBLE), sneakAttackDice = 2,
    )

    private val clericStats = StatBlock(
        id = "cleric", name = "Dorrin", ac = 18, maxHp = 24, scores = scores(14, 10, 13, 8, 17, 12), saves = setOf(WIS, CHA), character = true, level = 3,
        skills = mapOf(Skill.MEDICINE to 5, Skill.INSIGHT to 5, Skill.RELIGION to 1, Skill.PERSUASION to 3), darkvision = 120,
        weapons = listOf(Weapon("Mace", 4, listOf(dice("1d6+2", BLUDGEONING)), reach = 5, abilityBonus = 2)),
        traits = setOf(Trait.DISCIPLE_OF_LIFE, Trait.PRESERVE_LIFE, Trait.DIVINE_SPARK), resistances = setOf(POISON), noisyArmor = true,
        casting = Spellcasting(
            WIS, 5, 13, 3,
            setOf(Spell.SACRED_FLAME, Spell.BLESS, Spell.CURE_WOUNDS, Spell.GUIDING_BOLT, Spell.HEALING_WORD, Spell.SHIELD_OF_FAITH, Spell.SPIRITUAL_WEAPON), listOf(4, 2),
        ),
        resources = mapOf(Resource.CHANNEL_DIVINITY to 2),
    )

    private val wizardStats = StatBlock(
        id = "wizard", name = "Ilyra", ac = 12, maxHp = 20, scores = scores(8, 14, 14, 17, 12, 10), saves = setOf(INT, WIS), character = true, level = 3,
        skills = mapOf(Skill.ARCANA to 7, Skill.HISTORY to 5, Skill.INVESTIGATION to 5, Skill.PERCEPTION to 3), darkvision = 60,
        weapons = listOf(Weapon("Dagger", 4, listOf(dice("1d4+2", PIERCING)), reach = 5, abilityBonus = 2, finesse = true)),
        traits = setOf(Trait.POTENT_CANTRIP),
        casting = Spellcasting(
            INT, 5, 13, 3,
            setOf(Spell.FIRE_BOLT, Spell.RAY_OF_FROST, Spell.MAGIC_MISSILE, Spell.SHIELD, Spell.MAGE_ARMOR, Spell.SCORCHING_RAY, Spell.SHATTER, Spell.MISTY_STEP), listOf(4, 2),
        ),
    )

    private val warriorStats = StatBlock(
        id = "hobgoblin-warrior", name = "Hobgoblin Warrior", ac = 18, maxHp = 11, scores = scores(13, 12, 12, 10, 10, 9), initiative = 3, darkvision = 60,
        weapons = listOf(
            Weapon("Longsword", 3, listOf(dice("2d10+1", SLASHING)), reach = 5, abilityBonus = 1),
            Weapon("Longbow", 3, listOf(dice("1d8+1", PIERCING), dice("3d4", POISON)), range = 150, longRange = 600, abilityBonus = 1),
        ),
        traits = setOf(Trait.PACK_TACTICS),
    )

    private val captainStats = StatBlock(
        id = "hobgoblin-captain", name = "Hobgoblin Captain", ac = 17, maxHp = 58, scores = scores(15, 14, 14, 12, 10, 13), initiative = 4, darkvision = 60, attacksPerAction = 2,
        weapons = listOf(
            Weapon("Greatsword", 4, listOf(dice("2d6+2", SLASHING), dice("1d6", POISON)), reach = 5, abilityBonus = 2),
            Weapon("Longbow", 4, listOf(dice("1d8+2", PIERCING), dice("2d4", POISON)), range = 150, longRange = 600, abilityBonus = 2),
        ),
        traits = setOf(Trait.AURA_OF_AUTHORITY),
    )

    private val wolfStats = StatBlock(
        id = "dire-wolf", name = "Dire Wolf", size = Size.LARGE, ac = 14, maxHp = 22, speed = 50, scores = scores(17, 15, 15, 3, 12, 7),
        skills = mapOf(Skill.PERCEPTION to 5, Skill.STEALTH to 4), darkvision = 60,
        weapons = listOf(Weapon("Bite", 5, listOf(dice("1d10+3", PIERCING)), reach = 5, abilityBonus = 3, proneUpTo = Size.LARGE)),
        traits = setOf(Trait.PACK_TACTICS),
    )

    private fun hero(stats: StatBlock, at: Cell) = Combatant(stats.id, stats.name, stats, Side.HEROES, at)
    private fun enemy(stats: StatBlock, at: Cell, id: String = stats.id, name: String = stats.name) = Combatant(id, name, stats, Side.ENEMIES, at)

    fun fighter(at: Cell) = hero(fighterStats, at)
    fun rogue(at: Cell) = hero(rogueStats, at)
    fun cleric(at: Cell) = hero(clericStats, at)

    /** Mage Armor is already up, and its slot is already spent. */
    fun wizard(at: Cell) = hero(wizardStats, at).copy(slots = listOf(3, 2), effects = listOf(Effect(EffectKind.MAGE_ARMOR, wizardStats.id)))
    fun captain(at: Cell) = enemy(captainStats, at)
    fun warrior(at: Cell, number: Int = 1) = enemy(warriorStats, at, "${warriorStats.id}-$number", "${warriorStats.name} $number")
    fun wolf(at: Cell) = enemy(wolfStats, at)

    /** A roofless tower on a moonlit hill, with a campfire inside. */
    val watchtowerMap: BattleMap = BattleMap.parse(
        listOf(
            "........................",
            "...H........H...........",
            "........,,..............",
            "............######..##..",
            "..,,........#.......o#..",
            "..,,....o...#........#..",
            "........o...#..H.....#..",
            "............#........#..",
            "....................,#..",
            "....................,#..",
            "........o...#..H.....#..",
            "...,....o...#........#..",
            "..,,,.......#o.......#..",
            "............####..####..",
            ".......H......oo........",
            "........................",
            "....H.........,,........",
            "........................",
        ),
        name = "Ruined watchtower",
    ).litBy(listOf(LightSource(Cell(17, 8), 20, 40)), ambient = Light.DIM)

    /** The first fight: four heroes against the hobgoblins holding the watchtower. */
    fun watchtower(seed: Long, house: HouseRules = HouseRules()): Outcome = Rules.start(
        watchtowerMap,
        listOf(
            fighter(Cell(4, 8)), rogue(Cell(3, 10)), cleric(Cell(3, 8)), wizard(Cell(2, 9)),
            captain(Cell(17, 7)), warrior(Cell(14, 9), 1), warrior(Cell(18, 10), 2), wolf(Cell(14, 4)),
        ),
        seed, house,
    )
}
