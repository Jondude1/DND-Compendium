package compendium.app.update

import androidx.compose.foundation.layout.*
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import compendium.app.ui.Ink
import compendium.app.ui.MainButton
import compendium.app.ui.QuietButton
import compendium.app.ui.Type

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object Current : UpdateState
    data class Available(val update: Update) : UpdateState
    data class Downloading(val update: Update, val share: Float) : UpdateState
    data class Failed(val why: String) : UpdateState
}

/** Finds, downloads and installs new versions. The Android side does the real work. */
interface Updater {
    val version: String
    val state: UpdateState

    /** [asked] is true when someone pressed the button, so the answer should always be shown. */
    fun check(asked: Boolean = false)
    fun install()
    fun later()
}

@Composable
fun UpdateLine(updater: Updater, modifier: Modifier = Modifier) = Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
    when (val s = updater.state) {
        UpdateState.Idle -> Unit
        UpdateState.Checking -> Text("Checking for a new version", style = Type.body.copy(color = Ink.Ash))
        UpdateState.Current -> Text("That's the latest version.", style = Type.body.copy(color = Ink.Leaf))
        is UpdateState.Available -> {
            Text("Version ${s.update.version} is ready to install.", style = Type.strong)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { MainButton("Update") { updater.install() }; QuietButton("Later") { updater.later() } }
        }
        is UpdateState.Downloading -> {
            Text("Downloading version ${s.update.version}")
            LinearProgressIndicator({ s.share }, Modifier.fillMaxWidth(), color = Ink.Ember, trackColor = Ink.Lichen)
        }
        is UpdateState.Failed -> Text(s.why, style = Type.body.copy(color = Ink.Madder))
    }
}
