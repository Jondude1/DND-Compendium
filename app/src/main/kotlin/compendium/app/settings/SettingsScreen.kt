package compendium.app.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import compendium.app.ui.*
import compendium.app.update.UpdateLine
import compendium.app.update.UpdateState
import compendium.app.update.Updater

@Composable
fun SettingsScreen(prefs: Prefs, change: (Prefs) -> Unit, updater: Updater, onBack: () -> Unit) = Page("Settings", onBack) {
    Text("Updates", style = Type.heading)
    Text("You have version ${updater.version}.")
    UpdateLine(updater)
    if (updater.state !is UpdateState.Available && updater.state !is UpdateState.Downloading) QuietButton("Check for updates", enabled = updater.state != UpdateState.Checking) { updater.check(asked = true) }
    Rule()
    Text("At the table", style = Type.heading)
    Text("How fast the computer plays its turns")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (p in Pace.entries) ChoiceButton(p.label, chosen = p == prefs.pace) { change(prefs.copy(pace = p)) } }
    Switcher("Still dice", "Show results straight away, without the roll", prefs.calm) { change(prefs.copy(calm = it)) }
    Rule()
    Text("Map", style = Type.heading)
    val look = prefs.map
    fun set(next: MapLook) = change(prefs.copy(map = next))
    Switcher("Grid lines", "Draw the squares", look.grid) { set(look.copy(grid = it)) }
    Switcher("Token names", "Show names under tokens", look.names) { set(look.copy(names = it)) }
    Switcher("High contrast", "Bolder token colours and outlines", look.contrast) { set(look.copy(contrast = it)) }
    Switcher("Remembered places", "Keep places you've seen on the map, dimmed", look.remembered) { set(look.copy(remembered = it)) }
    Switcher("Moving light", "Pulse the turn ring and flicker the flames", look.motion) { set(look.copy(motion = it)) }
    Switcher("Map pictures", "Show a map's picture under the grid", look.pictures) { set(look.copy(pictures = it)) }
    Text("Press and hold on the map, then drag, to measure a distance. Choose a map picture with the picture button on the map.", style = Type.small)
    Rule()
    Text("Credits", style = Type.heading)
    Text(RULES_CREDIT)
    Text("The rules are compatible with fifth edition. This app is not made or endorsed by Wizards of the Coast.", style = Type.small)
    Text("Lettering: Grenze Gotisch by Omnibus-Type and Alegreya Sans by Huerta Tipográfica, both under the SIL Open Font License.", style = Type.small)
}

/** The exact credit the rules license asks for. Don't reword it. */
const val RULES_CREDIT = "This work includes material from the System Reference Document 5.2.1 (“SRD 5.2.1”) by Wizards of the Coast LLC, available at https://www.dndbeyond.com/srd. " +
    "The SRD 5.2.1 is licensed under the Creative Commons Attribution 4.0 International License, available at https://creativecommons.org/licenses/by/4.0/legalcode."
