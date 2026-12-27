package compendium.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import compendium.app.ai.Verdict
import compendium.app.table.*
import compendium.rules.*
import kotlin.math.roundToInt

/** Everything under the map: a question to answer, something to aim, someone you tapped, or your buttons. */
@Composable
fun Tray(table: Table, modifier: Modifier = Modifier, onLeave: () -> Unit, scrolls: Boolean = true) {
    val fight = table.fight
    Column(modifier.fillMaxWidth().background(Ink.Moss).then(if (scrolls) Modifier.verticalScroll(rememberScrollState()) else Modifier).padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        table.notice?.let { Text(it, Modifier.clickable { table.dismissNotice() }, style = Type.body.copy(color = Ink.Ember)) }
        if (fight.winner == null) table.trouble?.let { Text("$it The built-in tactics are playing for now.", style = Type.small.copy(color = Ink.Ember)) }
        val prompt = fight.prompt
        val selected = table.selected?.let { id -> table.shown.find { it.id == id } }
        when {
            fight.winner != null -> Ending(table, onLeave)
            prompt != null && table.yours -> Question(table, prompt)
            table.stunt != null -> StuntCard(table)
            table.choosing != null -> Aiming(table)
            table.route != null -> MoveCard(table)
            selected != null -> CreatureCard(table, selected)
            table.yours -> Buttons(table)
            else -> Text("${table.shown.find { it.id == fight.deciding.id }?.name ?: "Someone out of sight"} is ${if (table.thinking) "thinking" else "acting"}", style = Type.body.copy(color = Ink.Ash))
        }
    }
}

@Composable
private fun Ending(table: Table, onLeave: () -> Unit) {
    val won = table.fight.winner == Side.HEROES
    Text(if (won) "The watchtower is yours" else "The watchtower holds", style = Type.heading)
    val up = table.fight.combatants.filter { it.side == Side.HEROES && it.standing }
    Text(if (won) "The heroes won in ${table.fight.round} rounds. Still standing: ${up.joinToString { it.name }}." else "The last hero fell in round ${table.fight.round}.")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        MainButton("Back to the campaign", onClick = onLeave)
        if (table.canUndo) QuietButton("Undo") { table.undo() }
    }
}

@Composable
private fun Question(table: Table, prompt: Prompt) {
    val fight = table.fight
    val who = fight[prompt.who]
    when (prompt) {
        is Prompt.OpportunityAttack -> {
            Text("${fight[prompt.target].name} is leaving ${who.name}'s reach", style = Type.heading)
            Text("Use ${who.name}'s reaction to strike first?")
            Pair("Strike", "Let them go").Answer(table)
        }
        is Prompt.CastShield -> {
            Text("${fight[prompt.against].name}'s ${prompt.attack} is about to hit ${who.name}", style = Type.heading)
            Text(prompt.total?.let { "It rolled $it against AC ${who.armorClass}. Shield makes that ${who.armorClass + 5} and uses a level ${who.slots.indexOfFirst { n -> n > 0 } + 1} slot." } ?: "Shield stops every dart and uses a spell slot.")
            Pair("Cast Shield", "Take the hit").Answer(table)
        }
    }
}

@Composable
private fun Pair<String, String>.Answer(table: Table) = FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    MainButton(first) { table.act(Action.React(true)) }
    QuietButton(second) { table.act(Action.React(false)) }
}

@Composable
private fun Aiming(table: Table) {
    val c = table.choosing ?: return
    val fight = table.fight
    Text(c.label, style = Type.heading)
    if (c is Choosing.Casting) {
        Text(c.spell.text(), style = Type.small)
        val slots = fight.current.slots.withIndex().filter { (i, n) -> i + 1 >= c.spell.level && n > 0 && c.spell.level > 0 }
        if (slots.size > 1) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((i, n) in slots) ChoiceButton("Level ${i + 1} slot", detail = "$n left", chosen = c.slot == i + 1) { table.choose(c.copy(slot = i + 1)) }
        }
    }
    val last = table.picks.lastOrNull()
    val many = table.picksWanted > 1
    val hint = when {
        table.ready != null && !many -> null
        table.picksWanted == 0 -> if (table.square == null) "Tap a square on the map" else null
        table.targets.isEmpty() && table.picks.isEmpty() -> "Nobody can be reached from here. Move first, or choose something else."
        many && table.picksLeft > 0 -> "Choose ${table.picksLeft} more" + if (table.picks.isEmpty()) "" else ". So far: " + table.picks.groupingBy { it }.eachCount().entries.joinToString { (id, n) -> fight[id].name + if (n > 1) " x$n" else "" }
        many -> table.picks.groupingBy { it }.eachCount().entries.joinToString { (id, n) -> fight[id].name + if (n > 1) " x$n" else "" }
        else -> "Tap a glowing target"
    }
    if (hint != null) Text(hint, style = Type.body)
    if (table.picks.isEmpty() && table.targets.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (id in table.targets) ChoiceButton(fight[id].name, detail = chance(table, c, id)?.let { "${(it.hitChance * 100).roundToInt()}% to hit" }) { table.pick(id) }
    }
    if (last != null) chance(table, c, last)?.let { Chance(it, fight[last].name) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (table.ready != null) MainButton(verb(c)) { table.confirm() }
        if (many && last != null && table.picksLeft > 0 && last in table.targets) MainButton("All on ${fight[last].name}") { table.pickRest(last) }
        QuietButton("Cancel") { table.cancel() }
    }
}

private fun verb(c: Choosing) = when (c) {
    is Choosing.Strike, Choosing.MoveWeapon -> "Attack"
    is Choosing.Casting -> "Cast ${c.spell.label}"
    is Choosing.Sparking -> if (c.heal) "Heal" else "Harm"
    Choosing.Helping -> "Help"
    Choosing.Stabilizing -> "Stabilize"
    is Choosing.Placing -> "Put them here"
}

private fun chance(table: Table, c: Choosing, id: String): AttackForecast? {
    val me = table.fight.current
    return when (c) {
        is Choosing.Strike -> Forecast.attack(table.fight, me.id, c.weapon, id)
        is Choosing.Casting -> if (c.spell in listOf(Spell.FIRE_BOLT, Spell.RAY_OF_FROST, Spell.GUIDING_BOLT, Spell.SCORCHING_RAY)) Forecast.strike(table.fight, spellStrike(me, id, c.spell, c.slot)) else null
        else -> null
    }
}

@Composable
private fun Chance(f: AttackForecast, name: String) {
    Text("${(f.hitChance * 100).roundToInt()}% to hit $name, about ${f.averageDamage.roundToInt()} damage", style = Type.strong)
    if (f.reasons.isNotEmpty()) Text(f.reasons.joinToString(". ") { it.replaceFirstChar { c -> c.uppercase() } }, style = Type.small)
}

@Composable
private fun MoveCard(table: Table) {
    val route = table.route ?: return
    Text("Move ${route.cost} ft, with ${maxOf(0, table.fight.movementLeft + table.fight.turn.safeFeet - route.cost)} ft left after", style = Type.strong)
    table.warning?.let { Text("This leaves $it's reach, so it can strike as you go.", style = Type.body.copy(color = Ink.Madder)) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        MainButton(if (table.warning == null) "Move" else "Move anyway") { table.confirm() }
        QuietButton("Cancel") { table.cancel() }
    }
}

@Composable
private fun CreatureCard(table: Table, c: Combatant) {
    val open = c.side == Side.HEROES || table.youAreDm
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(c.name, style = Type.heading)
            Text(if (open) "${c.hp} of ${c.stats.maxHp} HP, AC ${c.armorClass}" else c.looks().replaceFirstChar { it.uppercase() })
        }
        QuietButton("Close") { table.select(null) }
    }
    val marks = c.conditions.map { it.label } + c.effects.map { it.kind.label }.distinct() + listOfNotNull("hidden".takeIf { c.hidden != null }, c.concentration?.let { "concentrating on ${it.spell.label}" })
    if (marks.isNotEmpty()) Text(marks.joinToString().replaceFirstChar { it.uppercase() }, style = Type.small)
    if (table.yours && table.fight.prompt == null && c.side != table.fight.current.side) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (w in table.fight.current.stats.weapons) {
            val action = Action.Attack(w.name, c.id)
            val off = Rules.whyNot(table.fight, action, table.chair)
            val f = Forecast.attack(table.fight, table.fight.current.id, w.name, c.id)
            ChoiceButton(w.name, detail = if (off == null) "${(f.hitChance * 100).roundToInt()}% to hit" else "Can't reach", off = off != null) {
                if (off == null) { table.choose(Choosing.Strike(w.name)); table.pick(c.id) } else table.act(action)
            }
        }
    }
}

/** What the DM says about something you want to try. Nothing is spent until you go for it. */
@Composable
private fun StuntCard(table: Table) {
    val stunt = table.stunt ?: return
    Text("“${stunt.words}”", style = Type.heading)
    when (val v = stunt.verdict) {
        null -> Text("The DM is thinking it over", style = Type.body.copy(color = Ink.Ash))
        is Verdict.Allowed -> {
            if (v.because.isNotEmpty()) Text(v.because)
            val bonus = table.fight.current.stats.skill(v.ruling.skill)
            Text("${v.ruling.skill.label} check, DC ${v.ruling.dc}. You add ${if (bonus < 0) "$bonus" else "+$bonus"}.", style = Type.strong)
            Text(v.ruling.outcome { table.fight.find(it)?.name ?: it } + " It takes your action either way.", style = Type.small)
        }
        is Verdict.No -> Text(v.why)
        is Verdict.Trouble -> Text(v.why, style = Type.body.copy(color = Ink.Ember))
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (stunt.verdict) {
            is Verdict.Allowed -> MainButton("Go for it") { table.tryStunt() }
            is Verdict.Trouble -> MainButton("Ask again") { table.askStunt(stunt.words) }
            else -> Unit
        }
        QuietButton(if (stunt.verdict is Verdict.Allowed) "Think again" else "Back") { table.dropStunt() }
    }
}

@Composable
private fun StuntForm(table: Table, close: () -> Unit) {
    var words by rememberSaveable { mutableStateOf("") }
    Text("Try a stunt", style = Type.heading)
    Text("Say what you want to do. The DM picks the skill, how hard it is and what it does, and you decide after that.", style = Type.small)
    val ask = { if (words.isNotBlank()) { close(); table.askStunt(words) } }
    Field("What do you do?", words, hint = "Kick the brazier over", onDone = ask) { words = it.take(200) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        MainButton("Ask the DM", enabled = words.isNotBlank(), onClick = ask)
        QuietButton("Cancel", onClick = close)
    }
}

private enum class Shelf { NONE, SPELLS, MORE, STUNT }

@Composable
private fun Buttons(table: Table) {
    val fight = table.fight; val c = fight.current
    var shelf by remember(c.id, fight.round) { mutableStateOf(Shelf.NONE) }
    if (shelf == Shelf.STUNT) { StuntForm(table) { shelf = Shelf.NONE }; return }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(c.name, style = Type.heading, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val left = listOfNotNull(
                "${fight.movementLeft} ft",
                if (fight.turn.actions > 0) (if (fight.turn.actions > 1) "${fight.turn.actions} actions" else "action") else if (fight.turn.attacksLeft > 0) "${fight.turn.attacksLeft} more attack" else null,
                "bonus action".takeIf { fight.turn.bonusReady },
            )
            Text("Left this turn: ${left.joinToString()}", style = Type.small)
        }
        val done = fight.turn.actions == 0 && fight.turn.attacksLeft == 0
        if (done) MainButton("End turn") { table.act(Action.EndTurn) } else QuietButton("End turn") { table.act(Action.EndTurn) }
    }
    val stuntOff = table.stuntOff
    fun press(o: Option) { if (o.off != null) table.explain(o.off) else o.choosing?.let(table::choose) ?: o.action?.let(table::act) }
    if (shelf == Shelf.NONE) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (o in table.options) if (o.group == Option.Group.ATTACK || o.label == "Stand up") ChoiceButton(o.label, off = o.off != null) { press(o) }
        if (c.stats.casting != null) ChoiceButton("Spells") { shelf = Shelf.SPELLS }
        for (o in table.options) if (o.group == Option.Group.FEATURE && o.off == null) ChoiceButton(o.label) { press(o) }
        if (stuntOff == null) ChoiceButton("Try a stunt") { table.dismissNotice(); shelf = Shelf.STUNT }
        ChoiceButton("More") { shelf = Shelf.MORE }
    } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        QuietButton("Back") { shelf = Shelf.NONE }
        if (shelf == Shelf.SPELLS) {
            Text(c.slots.withIndex().joinToString { (i, n) -> "$n level ${i + 1} slot${if (n == 1) "" else "s"}" } + " left", style = Type.small)
            for (o in table.options.filter { it.group == Option.Group.SPELL }) {
                val spell = (o.choosing as Choosing.Casting).spell
                Column(Modifier.fillMaxWidth().clickable { press(o) }.heightIn(min = 48.dp).padding(vertical = 6.dp)) {
                    Text(o.label + if (spell.level == 0) "" else ", level ${spell.level}", style = Type.strong.copy(color = if (o.off == null) Ink.Bone else Ink.Ash))
                    Text(spell.text(), style = Type.small)
                }
                Rule()
            }
        } else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (o in table.options.filter { it.group == Option.Group.BASIC || it.group == Option.Group.FEATURE }) ChoiceButton(o.label, off = o.off != null) { press(o) }
            if (stuntOff != null && !table.youAreDm) ChoiceButton("Try a stunt", off = true) { table.explain(stuntOff) }
        }
    }
}

/** The latest rolls, dice first. */
@Composable
fun Dice(table: Table, calm: Boolean, modifier: Modifier = Modifier, most: Int = 3) {
    val cards = table.rolls
    if (cards.isEmpty()) return
    var hidden by remember(cards) { mutableStateOf(false) }
    if (hidden) return
    Column(modifier.widthIn(max = 420.dp).clip(CutCornerShape(topEnd = 14.dp)).background(Ink.Night.copy(alpha = 0.93f)).clickable { hidden = true }.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        fun name(id: String) = table.fight.find(id)?.name ?: id
        for (r in cards.takeLast(most)) Row(verticalAlignment = Alignment.CenterVertically) {
            // Green is good news for the heroes, whoever rolled.
            val heroes = table.fight.find(r.who)?.side == Side.HEROES
            val news = if (!r.success) Ink.Bone else if (heroes) Ink.Leaf else Ink.Madder
            Die(r.natural, if (r.success) news else Ink.Lichen, calm)
            Column(Modifier.padding(start = 12.dp)) {
                Text(name(r.who) + if (r.against != null) ", ${r.title} at ${name(r.against)}" else ", ${r.title}", style = Type.small)
                val verdict = if (r.critical) (if (r.targetLabel == "AC") "Critical hit" else "Back up") else if (r.targetLabel == "AC") (if (r.success) "Hit" else "Miss") else (if (r.success) "Success" else "Failure")
                Text(
                    verdict + (r.damage?.takeIf { it > 0 }?.let { ", $it damage" } ?: ""),
                    style = Type.strong.copy(color = news),
                )
                val sign = if (r.bonus < 0) "- ${-r.bonus}" else "+ ${r.bonus}"
                Text("${r.natural} $sign = ${r.total} against ${r.targetLabel} ${r.target}" + if (r.dice.size > 1) ", rolled ${r.dice.joinToString(" and ")}" else "", style = Type.small)
            }
        }
    }
}

@Composable
private fun Die(value: Int, colour: androidx.compose.ui.graphics.Color, calm: Boolean) {
    val spin = remember { Animatable(if (calm) 1f else 0f) }
    LaunchedEffect(Unit) { spin.animateTo(1f, tween(450, easing = LinearEasing)) }
    val done = spin.value >= 1f
    val shown = if (done) value else 1 + (value * 7 + (spin.value * 14).toInt() * 13) % 20
    val face = if (done) colour else Ink.Lichen
    Box(Modifier.size(46.dp).clip(CutCornerShape(14.dp)).background(face), Alignment.Center) {
        Text("$shown", style = Type.number.copy(color = if (face == Ink.Lichen) Ink.Bone else Ink.Night))
    }
}
