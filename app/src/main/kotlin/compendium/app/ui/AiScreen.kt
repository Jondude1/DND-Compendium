package compendium.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import compendium.app.ai.AiDesk
import compendium.app.ai.Draft
import compendium.app.ai.Kind

/** Where models are connected. Who plays which seat is chosen on each campaign's page. */
@Composable
fun AiScreen(desk: AiDesk, onBack: () -> Unit) = Page("AI players", onBack) {
    val draft = desk.draft
    if (draft != null) { AddForm(desk, draft); return@Page }
    Text("Connect an AI and it can be your DM, play the enemies or take the other heroes. Without one, the app's built-in tactics play those seats.")
    for (c in desk.models.connections) key(c.id) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(c.name, style = Type.heading)
            Text(c.model + if (c.kind == Kind.SERVER) " at ${c.address.substringAfter("://").removeSuffix("/v1")}" else "", style = Type.small)
            desk.checks[c.id]?.let { Text(it, style = Type.body.copy(color = if (it.startsWith("Works")) Ink.Leaf else Ink.Ember)) }
            var sure by remember { mutableStateOf(false) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                QuietButton("Test", enabled = desk.busy == null) { desk.check(c.id) }
                QuietButton("Change model", enabled = desk.busy == null) { desk.change(c.id) }
                if (sure) QuietButton("Yes, remove it", color = Ink.Madder) { desk.remove(c.id) } else QuietButton("Remove") { sure = true }
            }
            if (sure) Text("Its seats go back to the built-in tactics, and its key is deleted from this device.", style = Type.small)
        }
        Rule()
    }
    desk.busy?.let { Text("$it…", style = Type.body.copy(color = Ink.Ash)) }
    Text("Connect", style = Type.heading)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ChoiceButton("Claude", detail = "with your own key") { desk.add(Kind.CLAUDE) }
        ChoiceButton("My own server", detail = "Ollama, LM Studio and others") { desk.add(Kind.SERVER) }
    }
    val used = desk.models.used
    if (used.questions > 0) Text("Since you opened the app: ${used.questions} ${if (used.questions == 1) "question" else "questions"}, ${"%,d".format(used.tokensIn)} tokens in and ${"%,d".format(used.tokensOut)} out.", style = Type.small)
}

@Composable
private fun ColumnScope.AddForm(desk: AiDesk, d: Draft) {
    val offered = d.offered
    if (offered == null) {
        if (d.kind == Kind.CLAUDE) {
            Text("Make a key in the Claude Console at platform.claude.com, then paste it here. Anthropic charges that account for what the game uses, separately from a Claude subscription.")
            if (d.id == null) Field("Key", d.key, secret = true, onDone = desk::find) { v -> desk.edit { it.copy(key = v) } }
            Text("The key is encrypted on this device and only ever sent to Anthropic.", style = Type.small)
        } else {
            Text("Any server that speaks the OpenAI chat format works. On your own network the address can be as short as 192.168.1.20:11434.")
            if (d.id == null) {
                Field("Name", d.name, hint = "My server") { v -> desk.edit { it.copy(name = v) } }
                Field("Address", d.address, hint = "192.168.1.20:11434", address = true) { v -> desk.edit { it.copy(address = v) } }
                Field("Key, if it needs one", d.key, secret = true, onDone = desk::find) { v -> desk.edit { it.copy(key = v) } }
            }
        }
    } else {
        Text("Choose a model", style = Type.heading)
        if (d.kind == Kind.CLAUDE) Text("A fight asks many small questions, so a quick model like Haiku keeps turns moving and costs less.", style = Type.small)
        Column {
            for ((id, name) in offered) {
                Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { desk.choose(id) }.heightIn(min = 52.dp).padding(vertical = 8.dp), Arrangement.Center) {
                    Text(name, style = Type.strong)
                    if (name != id) Text(id, style = Type.small)
                }
                Rule()
            }
        }
    }
    desk.problem?.let { Text(it, style = Type.body.copy(color = Ink.Ember)) }
    desk.busy?.let { Text("$it…", style = Type.body.copy(color = Ink.Ash)) }
    FlowRow(Modifier.align(Alignment.Start), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (offered == null) MainButton("Find its models", enabled = desk.busy == null) { desk.find() }
        QuietButton("Cancel") { desk.close() }
    }
}
