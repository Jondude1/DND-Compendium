package compendium.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import compendium.app.table.*
import compendium.rules.*

private fun signed(n: Int) = if (n < 0) "$n" else "+$n"

/** What has happened, newest last. Tap a line to see its math. */
@Composable
fun StoryPanel(table: Table, modifier: Modifier = Modifier) {
    val lines = remember(table.log) { table.log.mapNotNull { table.tell(it) } }
    var all by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<Int?>(null) }
    val list = rememberLazyListState()
    LaunchedEffect(lines.size) { if (lines.isNotEmpty()) list.scrollToItem(lines.lastIndex) }
    Column(modifier) {
        Switcher("Show the math", null, all, Modifier.padding(horizontal = 16.dp)) { all = it }
        Rule()
        LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(16.dp)) {
            items(lines.size) { i ->
                val t = lines[i]
                if (t.tone == Tone.TURN) Text(t.text, Modifier.padding(top = 14.dp, bottom = 4.dp), style = Type.heading.copy(color = Ink.Ember))
                else Column(Modifier.fillMaxWidth().clickable(enabled = t.math != null) { open = if (open == i) null else i }.heightIn(min = if (t.math != null) 48.dp else 32.dp).padding(vertical = 4.dp), Arrangement.Center) {
                    Text(t.text, style = Type.body.copy(color = when (t.tone) { Tone.GOOD -> Ink.Leaf; Tone.BAD -> Ink.Madder; Tone.DM -> Ink.Ember; else -> Ink.Bone }))
                    if (t.math != null && (all || open == i)) Text(t.math, style = Type.small)
                }
            }
        }
    }
}

/** A hero's whole sheet. */
@Composable
fun SheetPanel(table: Table, modifier: Modifier = Modifier) {
    val choices = table.fight.combatants.filter { if (table.youAreDm) true else it.side == Side.HEROES }
    var id by remember { mutableStateOf(choices.firstOrNull { table.controls(it.id) }?.id ?: choices.first().id) }
    val c = table.fight[id]; val s = c.stats
    Column(modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { for (o in choices) ChoiceButton(o.name, chosen = o.id == id) { id = o.id } }
        val about = heroTexts[id]
        Column { Text(c.name, style = Type.title); Text((about?.kind ?: "") + if (s.level > 0) ", level ${s.level}" else "", style = Type.body.copy(color = Ink.Ash)) }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("${c.hp} of ${s.maxHp} HP" + if (c.tempHp > 0) " and ${c.tempHp} temporary" else "", style = Type.number)
            HpBar(c.hp.toFloat() / s.maxHp, Modifier.fillMaxWidth(), 8.dp)
        }
        Text("Armor class ${c.armorClass}. Speed ${c.speed} ft. Initiative ${signed(s.initiativeBonus)}." + (if (s.darkvision > 0) " Darkvision ${s.darkvision} ft." else "") + if (s.resistances.isEmpty()) "" else " Resists ${s.resistances.joinToString { it.label }}.")
        val marks = c.conditions.map { it.label } + c.effects.map { it.kind.label }.distinct()
        if (marks.isNotEmpty()) Text("Right now: ${marks.joinToString()}", style = Type.body.copy(color = Ink.Ember))
        Rule()
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            for (a in Ability.entries) Column {
                Text(a.label.take(3), style = Type.small)
                Text(signed(s.modifier(a)), style = Type.number)
                Text("save ${signed(s.save(a))}", style = Type.small)
            }
        }
        Rule()
        Text("Attacks", style = Type.heading)
        for (w in s.weapons) Column {
            Text("${w.name}, ${signed(w.toHit)} to hit", style = Type.strong)
            Text(w.damage.joinToString(" and ") { "${it.dice} ${it.type.label}" } + if (w.melee) ", reach ${w.reach} ft" else ", range ${w.range} ft, ${w.longRange} at most", style = Type.small)
        }
        if (s.skills.isNotEmpty()) { Text("Skills", style = Type.heading); Text(s.skills.entries.sortedBy { it.key.label }.joinToString { "${it.key.label} ${signed(it.value)}" }) }
        val features = s.traits.mapNotNull { it.text() }
        if (features.isNotEmpty() || s.resources.isNotEmpty()) Text("Features", style = Type.heading)
        for ((r, max) in s.resources) Column { Text("${r.label}, ${c.resources[r]} of $max left", style = Type.strong); Text(r.recharge(), style = Type.small) }
        for ((name, what) in features) Column { Text(name, style = Type.strong); Text(what, style = Type.small) }
        s.casting?.let { casting ->
            Text("Spells", style = Type.heading)
            Text("${signed(casting.toHit)} to hit, save DC ${casting.dc}. " + c.slots.withIndex().joinToString { (i, n) -> "$n of ${casting.slots[i]} level ${i + 1} slots" } + " left.")
            for (spell in casting.known.sortedWith(compareBy({ it.level }, { it.label }))) Column {
                Text(spell.label + if (spell.level == 0) ", cantrip" else ", level ${spell.level}", style = Type.strong); Text(spell.text(), style = Type.small)
            }
        }
        if (about != null) { Text("Personality", style = Type.heading); Text("${about.manner}. ${about.flaw}.") }
    }
}

/** What only the DM can do. */
@Composable
fun DmPanel(table: Table, modifier: Modifier = Modifier) {
    var id by remember { mutableStateOf(table.fight.combatants.first { it.side == Side.ENEMIES }.id) }
    val c = table.fight[id]
    fun rule(change: Change) = table.act(Action.Overrule(change))
    Column(modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        QuietButton("Undo the last step", enabled = table.canUndo) { table.undo() }
        Text("House rules", style = Type.heading)
        val house = table.fight.house
        Switcher("Flanking", "Allies on opposite sides of a target get advantage in melee", house.flanking) { rule(Change.House(house.copy(flanking = it))) }
        Switcher("Brutal criticals", "The first set of dice on a critical hit counts as its maximum", house.brutalCriticals) { rule(Change.House(house.copy(brutalCriticals = it))) }
        Rule()
        Text("Next roll", style = Type.heading)
        var next by remember { mutableStateOf("") }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(next, { next = it.filter(Char::isDigit).take(2) }, Modifier.width(110.dp), textStyle = Type.number, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), label = { Text("Die shows", style = Type.small) })
            QuietButton("Set it", Modifier.padding(top = 8.dp), enabled = (next.toIntOrNull() ?: 0) in 1..20) { rule(Change.NextRolls(listOf(next.toInt()))); next = "" }
        }
        if (table.fight.loaded.isNotEmpty()) Text("Coming up: ${table.fight.loaded.joinToString()}", style = Type.small)
        Rule()
        Text("Change a creature", style = Type.heading)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { for (o in table.fight.combatants) ChoiceButton(o.name, chosen = o.id == id) { id = o.id } }
        Text("${c.hp} of ${c.stats.maxHp} HP" + if (c.dead) ", dead" else "", style = Type.number)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (step in listOf(-10, -5, -1, 1, 5, 10)) ChoiceButton(signed(step)) { rule(Change.HitPoints(id, (c.hp + step).coerceIn(0, c.stats.maxHp))) }
        }
        if (!c.dead) {
            QuietButton("Move ${c.name} anywhere") { table.choose(Choosing.Placing(id, c.name)) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (k in Condition.entries - Condition.UNCONSCIOUS) ChoiceButton(k.label.replaceFirstChar { it.uppercase() }, chosen = k in c.conditions) { rule(Change.SetCondition(id, k, k !in c.conditions)) }
            }
        }
        table.notice?.let { Text(it, style = Type.body.copy(color = Ink.Ember)) }
    }
}
