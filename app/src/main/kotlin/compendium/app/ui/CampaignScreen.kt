package compendium.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import compendium.app.table.DM_SEAT
import compendium.app.table.OpenCampaign
import compendium.app.table.Seat

/** One campaign: what to do next, what has happened, and who plays whom. */
@Composable
fun CampaignScreen(state: AppState, c: OpenCampaign, onBack: () -> Unit) = Page(c.name, onBack) {
    val left = Modifier.align(Alignment.Start)
    val t = state.table
    if (t != null) {
        val f = t.fight
        Text(if (f.winner != null) "The fight is over. Go back to the table to see how it ended." else "Round ${f.round} at the old watchtower. " + if (t.yours) "It's your move with ${f.deciding.name}." else "The computer is playing.")
        MainButton(if (f.winner != null) "Back to the table" else "Continue the fight", left) { state.screen = Screen.TABLE }
    } else if (c.won) {
        Text("The old watchtower is taken. The story beyond it is still being built, but you can fight here again with fresh heroes.")
        MainButton("Fight here again", left) { state.startFight() }
    } else {
        Text("Hobgoblins hold the old watchtower, and their fire is lit. " + if (c.setup.dm == Seat.YOU) "You defend it as the DM." else "Take it back.")
        MainButton("Start the fight", left) { state.startFight() }
    }
    Rule()
    Text("The story so far", style = Type.heading)
    val story = remember(c, c.revision, c.setup) { c.story() }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { for (line in story) Text(line) }
    Rule()
    Text("Who plays", style = Type.heading)
    val connections = state.models.connections
    if (connections.isEmpty()) Text("The computer's seats use the app's built-in tactics. Connect an AI to give them a mind and a voice.")
    else for (one in connections) QuietButton("Give every computer seat to ${one.name}", left) {
        if (c.setup.dm == Seat.COMPUTER) state.seat(DM_SEAT, one.id)
        for ((id, seat) in c.setup.heroes) if (seat == Seat.COMPUTER) state.seat(id, one.id)
    }
    SeatRow(state, c, DM_SEAT, if (c.setup.dm == Seat.YOU) "DM" else "DM and enemies", c.setup.dm)
    for ((id, seat) in c.setup.heroes) SeatRow(state, c, id, c.db.state.heroes[id]?.name ?: id, seat)
    QuietButton(if (connections.isEmpty()) "Connect an AI" else "AI players", left) { state.show(Screen.AI) }
    Rule()
    var sure by remember { mutableStateOf(false) }
    if (!sure) QuietButton("Delete this campaign", left) { sure = true }
    else {
        Text("This deletes ${c.name} and its whole story from this device. It can't be undone.", style = Type.body.copy(color = Ink.Madder))
        FlowRow(left, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            QuietButton("Delete it", color = Ink.Madder) { state.deleteCampaign() }
            QuietButton("Keep it") { sure = false }
        }
    }
}

@Composable
private fun SeatRow(state: AppState, c: OpenCampaign, id: String, name: String, seat: Seat) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Text(name, style = Type.strong)
    val connections = state.models.connections
    val chosen = c.setup.models[id]
    if (seat == Seat.YOU) Text("You", style = Type.small)
    else if (connections.isEmpty()) Text("Built-in tactics", style = Type.small)
    else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ChoiceButton("Built-in tactics", chosen = connections.none { it.id == chosen }) { state.seat(id, null) }
        for (one in connections) ChoiceButton(one.name, chosen = one.id == chosen) { state.seat(id, one.id) }
    }
}
