package compendium.app.table

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import compendium.rules.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
enum class Seat { YOU, COMPUTER }

/** Who sits where, and the DM's house rules. When the computer is DM, its rules bind you. */
@Serializable
data class Setup(val dm: Seat, val heroes: Map<String, Seat>, val house: HouseRules = HouseRules(), val seed: Long)

/** [seen] is false for things the heroes had no way of noticing. */
@Serializable
data class LogEntry(val event: Event, val seen: Boolean)

@Serializable
data class SavedTable(val setup: Setup, val fight: FightState, val log: List<LogEntry>, val explored: Set<Cell>, val version: Int = 1)

private val json = Json { ignoreUnknownKeys = true; classDiscriminator = "is" }
fun SavedTable.toText(): String = json.encodeToString(SavedTable.serializer(), this)
fun savedFromText(text: String): SavedTable? = runCatching { json.decodeFromString(SavedTable.serializer(), text) }.getOrNull()

/** Something you have started to do and still need to aim. */
sealed interface Choosing {
    val label: String

    /** Aimed at the other side, not at friends. */
    val harmful: Boolean
        get() = when (this) {
            is Strike, MoveWeapon, Helping -> true
            is Sparking -> !heal
            is Casting -> spell !in friendly
            is Stabilizing, is Placing -> false
        }

    data class Strike(val weapon: String) : Choosing { override val label get() = weapon }
    data class Casting(val spell: Spell, val slot: Int) : Choosing { override val label get() = spell.label }
    data class Sparking(val heal: Boolean) : Choosing { override val label get() = if (heal) "Divine Spark, healing" else "Divine Spark, harm" }
    data object MoveWeapon : Choosing { override val label get() = "Spiritual Weapon" }
    data object Helping : Choosing { override val label get() = "Help" }
    data object Stabilizing : Choosing { override val label get() = "Stabilize" }

    /** The DM putting someone anywhere. */
    data class Placing(val who: String, val name: String) : Choosing { override val label get() = "Place $name" }
}

private val friendly = setOf(Spell.BLESS, Spell.CURE_WOUNDS, Spell.HEALING_WORD, Spell.SHIELD_OF_FAITH, Spell.MAGE_ARMOR)

/** One button. [off] says why it can't be used right now. */
data class Option(val label: String, val off: String?, val group: Group, val choosing: Choosing? = null, val action: Action? = null) {
    enum class Group { ATTACK, SPELL, FEATURE, BASIC }
}

/**
 * One fight and everyone's seat at it. The screen reads from here and sends taps here.
 * It never decides a rule: that is always [Rules].
 */
class Table private constructor(val setup: Setup, start: SavedTable, private val save: (SavedTable) -> Unit) {
    var fight by mutableStateOf(start.fight)
        private set
    var log by mutableStateOf(start.log)
        private set
    var explored by mutableStateOf(start.explored)
        private set
    var choosing by mutableStateOf<Choosing?>(null)
        private set
    var picks by mutableStateOf<List<String>>(emptyList())
        private set
    var square by mutableStateOf<Cell?>(null)
        private set
    var destination by mutableStateOf<Cell?>(null)
        private set
    var selected by mutableStateOf<String?>(null)
        private set
    var notice by mutableStateOf<String?>(null)
        private set

    /** The rolls from the latest action, for the dice on screen. */
    var rolls by mutableStateOf<List<RollCard>>(emptyList())
        private set
    private class Step(val fight: FightState, val log: List<LogEntry>, val explored: Set<Cell>)
    private val past = ArrayDeque<Step>()
    private var steps by mutableStateOf(0)

    val youAreDm get() = setup.dm == Seat.YOU
    val chair get() = if (youAreDm) Chair.DM else Chair.PLAYER

    fun controls(id: String): Boolean = fight.find(id)?.let {
        if (it.side == Side.ENEMIES) youAreDm else setup.heroes[id] == Seat.YOU
    } ?: false

    /** True when the fight is waiting for you. */
    val yours by derivedStateOf { fight.winner == null && controls(fight.deciding.id) }

    // --- what can be seen ---

    /** Squares you can see now. The DM sees everything; players share what their heroes see. */
    val visible: Set<Cell> by derivedStateOf {
        val f = fight
        if (youAreDm) f.map.cells().toSet()
        else {
            val eyes = f.combatants.filter { it.side == Side.HEROES && it.standing }
            f.map.cells().filterTo(HashSet()) { cell -> eyes.any { f.couldSee(it, it.area, Area(cell, 1)) } }
        }
    }

    /** Creatures you can see now. */
    val shown: List<Combatant> by derivedStateOf {
        val f = fight
        if (youAreDm) f.combatants
        else f.combatants.filter { c -> c.side == Side.HEROES || (if (c.dead) c.at in visible else f.combatants.any { it.side == Side.HEROES && it.standing && f.sees(it, c) }) }
    }

    fun witnessed(event: Event): Boolean = event.actors().all { id -> fight.find(id)?.side != Side.ENEMIES || shown.any { it.id == id } }

    // --- doing things ---

    /** Tries [action] from your chair. If the rules refuse, [notice] says why. */
    fun act(action: Action) = perform(action, chair)

    /** One choice for whichever seat the computer is playing. Does nothing when it's up to you. */
    fun computerActs() {
        if (fight.winner == null && !yours) perform(Tactics.choose(fight), Chair.PLAYER)
    }

    private fun perform(action: Action, chair: Chair) {
        val outcome = Rules.perform(fight, action, chair)
        if (outcome.problem != null) { notice = outcome.problem; return }
        val before = outcome.events.map { witnessed(it) }
        past.addLast(Step(fight, log, explored))
        if (past.size > 100) past.removeFirst()
        steps = past.size
        fight = outcome.state
        val entries = outcome.events.mapIndexed { i, e -> LogEntry(e, before[i] || witnessed(e)) }
        log = log + entries
        rollCards(entries.filter { it.seen || youAreDm }.map { it.event }).let { if (it.isNotEmpty()) rolls = it }
        settle()
    }

    private fun settle() {
        explored = explored + visible
        cancel()
        notice = null
        saveNow()
    }

    val canUndo get() = youAreDm && steps > 0

    fun undo() {
        if (!canUndo) return
        val last = past.removeLast()
        steps = past.size
        fight = last.fight; log = last.log; explored = last.explored; rolls = emptyList()
        cancel(); notice = null
        saveNow()
    }

    fun saveNow() = save(SavedTable(setup, fight, log, explored))

    /** Puts a fight straight on the table. For tests and for opening saves. */
    internal fun replace(state: FightState) { fight = state; explored = explored + visible; cancel() }

    // --- aiming ---

    fun choose(c: Choosing) { cancel(); choosing = c }
    fun cancel() { choosing = null; picks = emptyList(); square = null; destination = null }
    fun select(id: String?) { selected = id; if (id != null) destination = null }
    fun dismissNotice() { notice = null }
    fun explain(why: String) { notice = why }

    /** How many targets the current choice takes. */
    val picksWanted: Int
        get() = when (val c = choosing) {
            null, is Choosing.Placing -> 0
            is Choosing.Casting -> when (c.spell) {
                Spell.MAGIC_MISSILE, Spell.SCORCHING_RAY -> 3 + c.slot - c.spell.level
                Spell.BLESS -> 3 + c.slot - c.spell.level
                Spell.SHATTER, Spell.MISTY_STEP -> 0
                else -> 1
            }
            else -> 1
        }
    val picksLeft get() = picksWanted - picks.size

    /** Creatures that can be picked next. */
    val targets: Set<String> by derivedStateOf {
        val c = choosing
        if (c == null || picksLeft <= 0) emptySet()
        else shown.filter { t -> c.harmful == (t.side != fight.current.side) && legalAlone(c, t.id) && !(c is Choosing.Casting && c.spell == Spell.BLESS && t.id in picks) }.map { it.id }.toSet()
    }

    /** Squares that can be picked. */
    val squares: Set<Cell> by derivedStateOf {
        when (val c = choosing) {
            is Choosing.Casting -> if (c.spell == Spell.SHATTER || c.spell == Spell.MISTY_STEP)
                fight.map.cells().filterTo(HashSet()) { Rules.whyNot(fight, Action.Cast(c.spell, c.slot, at = it)) == null } else emptySet()
            is Choosing.Placing -> fight.map.cells().filterTo(HashSet()) { Rules.whyNot(fight, Action.Overrule(Change.Place(c.who, it)), Chair.DM) == null }
            else -> emptySet()
        }
    }

    private fun legalAlone(c: Choosing, id: String): Boolean = aimed(c, if (c is Choosing.Casting && (c.spell == Spell.MAGIC_MISSILE || c.spell == Spell.SCORCHING_RAY)) List(picksWanted) { id } else listOf(id)) != null

    /** The action for [c] at [ids], if the rules allow it. */
    private fun aimed(c: Choosing, ids: List<String>): Action? {
        val id = ids.firstOrNull() ?: return null
        val action = when (c) {
            is Choosing.Strike -> Action.Attack(c.weapon, id)
            is Choosing.Casting ->
                if (c.spell == Spell.SPIRITUAL_WEAPON) return beside(id) { Action.Cast(c.spell, c.slot, listOf(id), it) }
                else Action.Cast(c.spell, c.slot, ids)
            is Choosing.Sparking -> Action.DivineSpark(id, c.heal)
            Choosing.MoveWeapon -> return beside(id) { Action.SpiritualStrike(it, id) }
            Choosing.Helping -> Action.Help(id)
            Choosing.Stabilizing -> Action.Stabilize(id)
            is Choosing.Placing -> return null
        }
        return action.takeIf { Rules.whyNot(fight, it, chair) == null }
    }

    /** The legal square next to [id] that is closest to the caster. */
    private fun beside(id: String, action: (Cell) -> Action): Action? {
        val target = fight[id]
        return fight.map.cells().filter { target.area.distanceTo(it) == SQUARE }.sortedBy { fight.current.area.distanceTo(it) }
            .map(action).firstOrNull { Rules.whyNot(fight, it, chair) == null }
    }

    fun pick(id: String) { if (id in targets) picks = picks + id }
    fun pickRest(id: String) { while (picksLeft > 0 && id in targets) picks = picks + id }
    fun unpick() { picks = picks.dropLast(1) }
    fun pick(cell: Cell) { if (cell in squares) square = cell }

    /** What confirming will do, once it is aimed. */
    val ready: Action? by derivedStateOf {
        val c = choosing
        val at = square
        when {
            c == null -> destination?.let { Action.Move(it) }
            c is Choosing.Placing -> at?.let { Action.Overrule(Change.Place(c.who, it)) }
            c is Choosing.Casting && picksWanted == 0 -> at?.let { Action.Cast(c.spell, c.slot, at = it) }
            c is Choosing.Casting && c.spell == Spell.BLESS -> if (picks.isNotEmpty()) aimed(c, picks) else null
            picksLeft == 0 -> aimed(c, picks)
            else -> null
        }
    }

    fun confirm() { ready?.let { act(it) } }

    // --- moving ---

    /** Squares you can move to, when it's your turn and you aren't aiming something else. */
    val reach: Map<Cell, Route> by derivedStateOf { if (yours && fight.prompt == null && choosing == null) fight.reachable().filterKeys { it != fight.current.at } else emptyMap() }
    val route: Route? get() = destination?.let { reach[it] }

    fun aim(cell: Cell) { if (cell in reach) { selected = null; destination = cell } }

    /** The visible enemy that would get an opportunity attack from the planned move. */
    val warning: String? by derivedStateOf {
        val to = destination?.takeIf { it in reach } ?: return@derivedStateOf null
        val prompt = Rules.perform(fight, Action.Move(to)).state.prompt as? Prompt.OpportunityAttack
        prompt?.let { p -> shown.find { it.id == p.who }?.name }
    }

    // --- buttons ---

    val options: List<Option> by derivedStateOf { if (fight.winner != null || fight.prompt != null) emptyList() else optionsFor(fight, chair) }

    companion object {
        fun start(setup: Setup, save: (SavedTable) -> Unit): Table {
            val begun = Content.watchtower(setup.seed, setup.house)
            return Table(setup, SavedTable(setup, begun.state, begun.events.map { LogEntry(it, true) }, emptySet()), save).also { it.explored = it.visible }
        }

        fun open(saved: SavedTable, save: (SavedTable) -> Unit) = Table(saved.setup, saved, save)
    }
}

/** Everyone an event is about. */
fun Event.actors(): List<String> = when (this) {
    is Event.Initiative -> listOf(who)
    is Event.TurnStarted -> listOf(who)
    is Event.Moved -> listOf(who)
    is Event.Did -> listOf(who)
    is Event.CastSpell -> listOf(who)
    is Event.Checked -> listOf(who)
    is Event.ConditionChanged -> listOf(who)
    is Event.ConcentrationEnded -> listOf(who)
    is Event.Healed -> listOf(who)
    // Being attacked, hurt or spotted is always noticed.
    else -> emptyList()
}
