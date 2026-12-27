package compendium.app.android

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.activity.SystemBarStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.AndroidViewModel
import compendium.app.R
import compendium.app.ui.App
import compendium.app.ui.AppState
import compendium.app.ui.Fonts
import compendium.app.ui.Screen
import java.io.File
import java.util.concurrent.Executors

class CompendiumApp : Application() {
    /** One thread for files, so that saves land in the order they were made. */
    val files = Executors.newSingleThreadExecutor()
}

class Holder(app: Application) : AndroidViewModel(app) {
    val state = AppState(File(app.filesDir, "table"), PhoneVault(File(app.noBackupFilesDir, "keys"))) { work -> (app as CompendiumApp).files.execute(work) }
    val updater = AndroidUpdater(app)
}

class MainActivity : ComponentActivity() {
    private val holder: Holder by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val clear = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(clear, clear)
        val fonts = Fonts(
            FontFamily(Font(R.font.grenze_gotisch_medium, FontWeight.Medium), Font(R.font.grenze_gotisch_bold, FontWeight.Bold)),
            FontFamily(Font(R.font.alegreya_sans_regular), Font(R.font.alegreya_sans_medium, FontWeight.Medium), Font(R.font.alegreya_sans_bold, FontWeight.Bold)),
        )
        setContent {
            BackHandler(enabled = holder.state.screen != Screen.HOME) { holder.state.back() }
            App(holder.state, holder.updater, fonts)
        }
    }

    override fun onStart() { super.onStart(); holder.state.awake = true }
    override fun onStop() { super.onStop(); holder.state.awake = false }

    override fun onResume() {
        super.onResume()
        holder.updater.check()
    }
}
