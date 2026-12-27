package compendium.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import compendium.app.map.MapView
import compendium.app.map.initials
import compendium.app.settings.Prefs
import compendium.app.table.Table
import compendium.app.table.looks
import compendium.rules.Prompt
import compendium.rules.Side
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

enum class Tab(val label: String) { MAP("Map"), STORY("Story"), SHEET("Sheet"), DM("DM") }

@Composable
fun TableScreen(table: Table, prefs: Prefs, startOn: Tab = Tab.MAP, onLeave: () -> Unit) {
    // The computer plays its seats, one choice at a time, slowly enough to follow.
    LaunchedEffect(table, prefs.pace) {
        snapshotFlow { table.fight to table.yours }.collectLatest { (fight, yours) ->
            if (fight.winner == null && !yours) { delay(prefs.pace.millis); table.computerActs() }
        }
    }
    var tab by remember { mutableStateOf(startOn) }
    // A question always brings you back to the map, and so does something to aim.
    val asked = table.yours && table.fight.prompt != null
    LaunchedEffect(asked, table.choosing != null) { if (asked || table.choosing != null) tab = Tab.MAP }
    val tabs = Tab.entries.filter { it != Tab.DM || table.youAreDm }

    BoxWithConstraints(Modifier.fillMaxSize().background(Ink.Night).safeDrawingPadding()) {
        val wide = maxWidth >= 840.dp
        Column(Modifier.fillMaxSize()) {
            TurnStrip(table, onLeave)
            if (wide) Row(Modifier.weight(1f)) {
                Column(Modifier.weight(1.6f).fillMaxHeight()) { MapAndDice(table, prefs, Modifier.weight(1f)); Tray(table, onLeave) }
                Column(Modifier.weight(1f).fillMaxHeight().background(Ink.Moss)) {
                    val side = tabs - Tab.MAP
                    var open by remember { mutableStateOf(if (startOn == Tab.MAP) Tab.STORY else startOn) }
                    Tabs(side, open) { open = it }
                    Panel(table, open, Modifier.weight(1f).fillMaxWidth())
                }
            } else {
                if (tab == Tab.MAP) { MapAndDice(table, prefs, Modifier.weight(1f)); Tray(table, onLeave) }
                else Panel(table, tab, Modifier.weight(1f).fillMaxWidth())
                Rule()
                Tabs(tabs, tab) { tab = it }
            }
        }
    }
}

@Composable
private fun MapAndDice(table: Table, prefs: Prefs, modifier: Modifier) = Box(modifier.fillMaxWidth()) {
    MapView(table, Modifier.fillMaxSize(), prefs.map)
    key(table.rolls) { Dice(table, prefs.calm, Modifier.align(Alignment.BottomStart)) }
}

@Composable
private fun Panel(table: Table, tab: Tab, modifier: Modifier) = when (tab) {
    Tab.STORY -> StoryPanel(table, modifier)
    Tab.SHEET -> SheetPanel(table, modifier)
    Tab.DM -> DmPanel(table, modifier)
    Tab.MAP -> Unit
}

@Composable
private fun Tabs(tabs: List<Tab>, open: Tab, choose: (Tab) -> Unit) = Row(Modifier.fillMaxWidth().background(Ink.Moss)) {
    for (t in tabs) Column(Modifier.weight(1f).clickable(role = Role.Tab) { choose(t) }.heightIn(min = 52.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Text(t.label, style = Type.strong.copy(color = if (t == open) Ink.Ember else Ink.Ash))
        Spacer(Modifier.height(4.dp))
        Box(Modifier.size(28.dp, 3.dp).background(if (t == open) Ink.Ember else Ink.Moss))
    }
}

/** Everyone in turn order, starting with whoever is up. Tapping one is the same as tapping them on the map. */
@Composable
private fun TurnStrip(table: Table, onLeave: () -> Unit) {
    val fight = table.fight
    val order = (fight.order.drop(fight.turnIndex) + fight.order.take(fight.turnIndex)).mapNotNull { id -> table.shown.find { it.id == id && !it.dead } }
    Row(Modifier.fillMaxWidth().background(Ink.Moss).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.clickable(role = Role.Button, onClick = onLeave).semantics { contentDescription = "Leave the table. Round ${fight.round}." }.heightIn(min = 48.dp).padding(horizontal = 14.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Text("Leave", style = Type.strong)
            Text("Round ${fight.round}", style = Type.small)
        }
        // Whoever is acting stays at the front, even though the list keeps its place when it reorders.
        val row = rememberLazyListState()
        LaunchedEffect(fight.current.id, fight.round) { row.scrollToItem(0) }
        LazyRow(state = row, horizontalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(end = 12.dp)) {
            items(order, key = { it.id }) { c ->
                val tint = if (c.side == Side.HEROES) Ink.Sky else Ink.Madder
                val up = c.id == fight.current.id
                Column(
                    Modifier.width(58.dp).clickable(role = Role.Button) { if (c.id in table.targets) table.pick(c.id) else if (table.choosing == null) table.select(c.id) }
                        .semantics(mergeDescendants = true) { contentDescription = "${c.name}, ${c.looks()}" + if (up) ", taking their turn" else "" }.alpha(if (c.standing) 1f else 0.55f),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(Modifier.size(40.dp).clip(CircleShape).background(if (up) Ink.Ember else Ink.Night).border(2.dp, if (up) Ink.Ember else tint, CircleShape), Alignment.Center) {
                        Text(initials(c.name), style = Type.strong.copy(color = if (up) Ink.Night else Ink.Bone))
                    }
                    if (c.side == Side.HEROES || table.youAreDm) HpBar(c.hp.toFloat() / c.stats.maxHp, Modifier.width(40.dp), 5.dp)
                    else HpBar(when (c.looks()) { "unhurt" -> 1f; "hurt" -> 0.75f; "bloodied" -> 0.5f; else -> 0.25f }, Modifier.width(40.dp), 5.dp)
                }
            }
        }
    }
}
