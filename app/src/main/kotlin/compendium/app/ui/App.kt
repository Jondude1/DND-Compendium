package compendium.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import compendium.app.ai.*
import compendium.app.settings.*
import compendium.app.table.*
import compendium.app.update.UpdateLine
import compendium.app.update.UpdateState
import compendium.app.update.Updater
import compendium.rules.*
import java.io.File

enum class Screen { HOME, CAMPAIGN, SETUP, TABLE, SETTINGS, AI }

/** What the app is showing. It outlives screen turns, so nothing is lost when the phone rotates. */
class AppState(dir: File, vault: KeyVault, web: Web = PlainWeb(), private val background: (() -> Unit) -> Unit) {
    private val shelf = Campaigns(File(dir, "campaigns")).also { it.adopt(dir) }
    private val prefsFile = PrefsFile(dir)
    var prefs by mutableStateOf(prefsFile.load()); private set
    var screen by mutableStateOf(Screen.HOME)

    /** False while the app is out of sight. */
    var awake by mutableStateOf(true)

    /** Where Back goes from a page that can be opened from more than one place. */
    private var from = Screen.HOME

    val models = Models(File(dir, "ai"), vault, web)
    private val mind = AiMind(models, { campaign?.setup }, { campaign?.db })
    val desk = AiDesk(models, mind::tryAgain)

    var campaigns by mutableStateOf(shelf.list()); private set
    var campaign by mutableStateOf<OpenCampaign?>(null); private set
    var table by mutableStateOf<Table?>(null); private set

    /** Something that went wrong and that you should know. */
    var problem by mutableStateOf<String?>(null); private set

    fun change(p: Prefs) { prefs = p; background { prefsFile.save(p) } }
    fun show(page: Screen) { from = screen; problem = null; screen = page }

    // --- campaigns ---

    fun newCampaign(name: String, setup: Setup) { campaign = shelf.create(name, setup); table = null; campaigns = shelf.list(); screen = Screen.CAMPAIGN }

    fun open(id: String) {
        val c = shelf.open(id)
        if (c == null) { problem = "That campaign's files are damaged, and so is the backup. They're still on this device, but this app can't read them."; return }
        problem = null
        campaign = c
        table = shelf.fight(id).load()?.let { saved -> Table.open(saved, mind) { keep(id, it) } }
        screen = Screen.CAMPAIGN
    }

    fun deleteCampaign() { val c = campaign ?: return; table = null; campaign = null; screen = Screen.HOME; background { shelf.delete(c.id) }; campaigns = campaigns.filter { it.id != c.id } }

    /** Gives a seat to a connected model, or back to the built-in tactics. */
    fun seat(id: String, connection: String?) {
        val c = campaign ?: return
        c.setup = c.setup.copy(models = if (connection == null) c.setup.models - id else c.setup.models + (id to connection))
        keep(c)
    }

    private fun keep(c: OpenCampaign) {
        // A copy, so that writing it down can't trip over the next change.
        val db = c.db.rewind(c.db.entries.size); val setup = c.setup
        background { shelf.save(c.id, db, setup) }
    }
    private fun keep(id: String, saved: SavedTable) = background { shelf.fight(id).save(saved) }

    // --- fights ---

    fun startFight() {
        val c = campaign ?: return
        settle()
        if (table == null) table = Table.start(c.setup.copy(seed = System.nanoTime()), mind) { keep(c.id, it) }.also { it.saveNow() }
        screen = Screen.TABLE
    }

    fun leaveTable() { settle(); screen = Screen.CAMPAIGN }

    /** Moves a finished fight into the campaign. */
    private fun settle() {
        val c = campaign ?: return
        val t = table?.takeIf { it.fight.winner != null } ?: return
        c.record(t.fight)
        keep(c)
        table = null
        background { shelf.fight(c.id).clear() }
    }

    /** Returns false when there is nowhere further back to go. */
    fun back(): Boolean {
        val t = table
        when (screen) {
            Screen.HOME -> return false
            Screen.TABLE -> when {
                t != null && t.stunt != null -> t.dropStunt()
                t != null && t.choosing != null -> t.cancel()
                t != null && (t.selected != null || t.destination != null) -> { t.select(null); t.cancel() }
                else -> leaveTable()
            }
            Screen.CAMPAIGN -> { campaigns = shelf.list(); screen = Screen.HOME }
            Screen.AI -> { desk.close(); screen = from }
            Screen.SETUP, Screen.SETTINGS -> screen = Screen.HOME
        }
        return true
    }
}

@Composable
fun App(state: AppState, updater: Updater, fonts: Fonts) = CompendiumTheme(fonts) {
    Box(Modifier.fillMaxSize().background(Ink.Night)) {
        val back: () -> Unit = { state.back() }
        when (state.screen) {
            Screen.HOME -> Home(state, updater)
            Screen.SETUP -> SetupScreen(back, state::newCampaign)
            Screen.SETTINGS -> SettingsScreen(state.prefs, state::change, updater, back)
            Screen.AI -> AiScreen(state.desk, back)
            Screen.CAMPAIGN -> state.campaign?.let { CampaignScreen(state, it, back) } ?: Home(state, updater)
            Screen.TABLE -> state.table?.let { t -> key(t) { TableScreen(t, state.prefs, awake = state.awake, onLeave = state::leaveTable) } } ?: Home(state, updater)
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
    val buttons = Modifier.widthIn(max = 360.dp).fillMaxWidth()
    state.problem?.let { Text(it, Modifier.widthIn(max = 460.dp), style = Type.body.copy(color = Ink.Ember)) }
    if (state.campaigns.isEmpty()) {
        Text("Play a hero or be the DM. The computer takes the other seats, and an AI can hold them if you connect one.", Modifier.widthIn(max = 460.dp))
        MainButton("New campaign", buttons) { state.show(Screen.SETUP) }
    } else {
        Text("Your campaigns", style = Type.heading)
        Column(Modifier.widthIn(max = 520.dp)) {
            for (c in state.campaigns) key(c.id) {
                Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { state.open(c.id) }.heightIn(min = 60.dp).padding(vertical = 8.dp), Arrangement.Center) {
                    Text(c.name, style = Type.strong)
                    Text(if (c.damaged) "Damaged" else if (c.fighting) "A fight is under way" else "Ready to play", style = Type.small.copy(color = if (c.fighting) Ink.Ember else Ink.Ash))
                }
                Rule()
            }
        }
        QuietButton("New campaign", buttons) { state.show(Screen.SETUP) }
    }
    QuietButton("AI players", buttons) { state.show(Screen.AI) }
    QuietButton("Settings", buttons) { state.show(Screen.SETTINGS) }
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
fun SetupScreen(onBack: () -> Unit, begin: (String, Setup) -> Unit) = Page("New campaign", onBack) {
    var name by rememberSaveable { mutableStateOf("") }
    var dm by remember { mutableStateOf(false) }
    var mine by remember { mutableStateOf(setOf("fighter")) }
    var house by remember { mutableStateOf(HouseRules()) }
    Field("Name", name, hint = "The old watchtower") { name = it.take(60) }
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
    MainButton(if (!dm && mine.isEmpty()) "Choose a hero first" else "Start the campaign", Modifier.align(Alignment.Start), enabled = dm || mine.isNotEmpty()) {
        begin(name, Setup(if (dm) Seat.YOU else Seat.COMPUTER, listOf("fighter", "rogue", "cleric", "wizard").associateWith { if (!dm && it in mine) Seat.YOU else Seat.COMPUTER }, house, System.currentTimeMillis()))
    }
}
