package compendium.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import compendium.app.settings.*
import compendium.app.table.*
import compendium.app.update.UpdateLine
import compendium.app.update.UpdateState
import compendium.app.update.Updater
import compendium.rules.*
import java.io.File

enum class Screen { HOME, SETUP, TABLE, SETTINGS }

/** What the app is showing. It outlives screen turns, so nothing is lost when the phone rotates. */
class AppState(dir: File, private val background: (() -> Unit) -> Unit) {
    private val saves = Saves(dir)
    private val prefsFile = PrefsFile(dir)
    var prefs by mutableStateOf(prefsFile.load()); private set
    var screen by mutableStateOf(Screen.HOME)
    var table by mutableStateOf<Table?>(saves.load()?.let { Table.open(it, save = ::keep) }); private set

    private fun keep(saved: SavedTable) = background { saves.save(saved) }
    fun change(p: Prefs) { prefs = p; background { prefsFile.save(p) } }
    fun begin(setup: Setup) { table = Table.start(setup, save = ::keep).also { it.saveNow() }; screen = Screen.TABLE }
    fun leaveTable() { if (table?.fight?.winner != null) { table = null; background { saves.clear() } }; screen = Screen.HOME }

    /** Returns false when there is nowhere further back to go. */
    fun back(): Boolean {
        val t = table
        when {
            screen == Screen.HOME -> return false
            screen == Screen.TABLE && t != null && t.choosing != null -> t.cancel()
            screen == Screen.TABLE && t != null && (t.selected != null || t.destination != null) -> { t.select(null); t.cancel() }
            screen == Screen.TABLE -> leaveTable()
            else -> screen = Screen.HOME
        }
        return true
    }
}

@Composable
fun App(state: AppState, updater: Updater, fonts: Fonts) = CompendiumTheme(fonts) {
    Box(Modifier.fillMaxSize().background(Ink.Night)) {
        when (state.screen) {
            Screen.HOME -> Home(state, updater)
            Screen.SETUP -> SetupScreen({ state.screen = Screen.HOME }, state::begin)
            Screen.SETTINGS -> SettingsScreen(state.prefs, state::change, updater) { state.screen = Screen.HOME }
            Screen.TABLE -> state.table?.let { t -> key(t) { TableScreen(t, state.prefs, onLeave = state::leaveTable) } } ?: Home(state, updater)
        }
    }
}

@Composable
private fun Home(state: AppState, updater: Updater) = Column(
    Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp), Arrangement.spacedBy(16.dp),
) {
    if (updater.state is UpdateState.Available || updater.state is UpdateState.Downloading || updater.state is UpdateState.Failed) UpdateLine(updater, Modifier.widthIn(max = 520.dp))
    Spacer(Modifier.height(48.dp))
    Text("DND Compendium", style = Type.title)
    Text("Hobgoblins hold the old watchtower, and their fire is lit. You can take it back, or defend it as the DM.", Modifier.widthIn(max = 460.dp))
    Spacer(Modifier.height(8.dp))
    val buttons = Modifier.widthIn(max = 360.dp).fillMaxWidth()
    val t = state.table
    if (t != null) {
        MainButton("Continue the fight", buttons) { state.screen = Screen.TABLE }
        val f = t.fight
        Text(if (f.winner != null) "It's over. Look back at how it went." else "Round ${f.round}. " + if (t.yours) "It's your move with ${f.deciding.name}." else "The computer is playing.", style = Type.small)
        QuietButton("New fight", buttons) { state.screen = Screen.SETUP }
    } else MainButton("New fight", buttons) { state.screen = Screen.SETUP }
    QuietButton("Settings", buttons) { state.screen = Screen.SETTINGS }
}

/** A titled page that scrolls. */
@Composable
fun Page(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally,
) {
    Column(Modifier.widthIn(max = 620.dp), Arrangement.spacedBy(14.dp)) {
        QuietButton("Back", onClick = onBack)
        Text(title, style = Type.title)
        content()
    }
}

@Composable
fun SetupScreen(onBack: () -> Unit, begin: (Setup) -> Unit) = Page("New fight", onBack) {
    var dm by remember { mutableStateOf(false) }
    var mine by remember { mutableStateOf(setOf("fighter")) }
    var house by remember { mutableStateOf(HouseRules()) }
    Text("Your chair", style = Type.heading)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ChoiceButton("Play a hero", chosen = !dm) { dm = false }
        ChoiceButton("Be the DM", chosen = dm) { dm = true }
    }
    if (dm) {
        Text("You play the hobgoblins and their wolf, and your rulings stand. The computer plays the four heroes.")
        Rule()
        Text("House rules", style = Type.heading)
        Switcher("Flanking", "Allies on opposite sides of a target get advantage in melee", house.flanking) { house = house.copy(flanking = it) }
        Switcher("Brutal criticals", "The first set of dice on a critical hit counts as its maximum", house.brutalCriticals) { house = house.copy(brutalCriticals = it) }
    } else {
        Text("The computer is the DM and plays the enemies. Its rules bind you, so there's no undo. Choose one hero or more; it plays the rest.")
        for (hero in listOf(Content.fighter(Cell(0, 0)), Content.rogue(Cell(0, 0)), Content.cleric(Cell(0, 0)), Content.wizard(Cell(0, 0)))) {
            val about = heroTexts.getValue(hero.id)
            Switcher(hero.name, "${about.kind}. ${about.manner}.", hero.id in mine) { on -> mine = if (on) mine + hero.id else mine - hero.id }
            Rule()
        }
    }
    MainButton(if (!dm && mine.isEmpty()) "Choose a hero first" else "Start the fight", Modifier.align(Alignment.Start), enabled = dm || mine.isNotEmpty()) {
        begin(Setup(if (dm) Seat.YOU else Seat.COMPUTER, listOf("fighter", "rogue", "cleric", "wizard").associateWith { if (!dm && it in mine) Seat.YOU else Seat.COMPUTER }, house, System.currentTimeMillis()))
    }
}
