package compendium.rules

import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.fail

val club = Weapon("Club", toHit = 5, damage = listOf(DamagePart(DiceExpr(1, 6, 3), DamageType.BLUDGEONING)), reach = 5, abilityBonus = 3)
val bow = Weapon("Bow", toHit = 5, damage = listOf(DamagePart(DiceExpr(1, 6, 3), DamageType.PIERCING)), range = 80, longRange = 320, abilityBonus = 3)

fun block(
    id: String = "test", hp: Int = 30, ac: Int = 15, speed: Int = 30, size: Size = Size.MEDIUM,
    character: Boolean = false, weapons: List<Weapon> = listOf(club, bow), attacks: Int = 1,
    traits: Set<Trait> = emptySet(), dex: Int = 10, con: Int = 10, darkvision: Int = 0,
    resistances: Set<DamageType> = emptySet(),
) = StatBlock(
    id = id, name = id.replaceFirstChar { it.uppercase() }, size = size, ac = ac, maxHp = hp, speed = speed,
    scores = Ability.entries.associateWith { 10 } + mapOf(Ability.DEX to dex, Ability.CON to con),
    character = character, weapons = weapons, attacksPerAction = attacks, traits = traits, darkvision = darkvision,
    resistances = resistances,
)

fun hero(id: String, x: Int, y: Int, stats: StatBlock = block(id, character = true)) = Combatant(id, stats.name, stats, Side.HEROES, Cell(x, y))
fun foe(id: String, x: Int, y: Int, stats: StatBlock = block(id)) = Combatant(id, stats.name, stats, Side.ENEMIES, Cell(x, y))

val field = BattleMap.parse(List(12) { ".".repeat(30) }, name = "Field")

/** A fight where the turn order is simply the order given. */
fun fight(vararg who: Combatant, map: BattleMap = field, house: HouseRules = HouseRules()): FightState =
    Rules.startInOrder(map, who.toList(), seed = 1, house = house)

fun FightState.loading(vararg dice: Int) = copy(loaded = dice.toList())

/** Performs a legal action and fails the test if the rules refuse it. */
fun FightState.act(action: Action, chair: Chair = Chair.PLAYER): FightState = run(action, chair).state

fun FightState.run(action: Action, chair: Chair = Chair.PLAYER): Outcome {
    val outcome = Rules.perform(this, action, chair)
    if (outcome.problem != null) fail("$action was refused: ${outcome.problem}")
    return outcome
}

fun FightState.refuses(action: Action, chair: Chair = Chair.PLAYER): String {
    val outcome = Rules.perform(this, action, chair)
    val problem = assertNotNull(outcome.problem, "$action should have been refused")
    if (outcome.state != this) fail("a refused action changed the fight")
    return problem
}

fun FightState.allows(action: Action) = assertNull(Rules.whyNot(this, action))
inline fun <reified T : Event> Outcome.only(): T = events.filterIsInstance<T>().single()
fun FightState.edit(id: String, change: Combatant.() -> Combatant) = copy(combatants = combatants.map { if (it.id == id) it.change() else it })
