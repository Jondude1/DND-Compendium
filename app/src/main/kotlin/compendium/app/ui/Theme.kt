package compendium.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** A tabletop at night: mossy dark green, bone-coloured lettering, and firelight for whatever you can act on. */
object Ink {
    val Night = Color(0xFF12201F)
    val Moss = Color(0xFF1B2F2C)
    val Lichen = Color(0xFF35524C)
    val Bone = Color(0xFFEDE8DA)
    val Ash = Color(0xFFABBAB2)
    val Ember = Color(0xFFF0A63C)
    val Madder = Color(0xFFEA7A6D)
    val Sky = Color(0xFF7FC0E0)
    val Leaf = Color(0xFF8CCB8A)
}

class Fonts(val display: FontFamily, val body: FontFamily)

val LocalFonts = staticCompositionLocalOf { Fonts(FontFamily.Serif, FontFamily.SansSerif) }

object Type {
    val title @Composable get() = TextStyle(fontFamily = LocalFonts.current.display, fontWeight = FontWeight.Bold, fontSize = 44.sp, lineHeight = 44.sp, color = Ink.Bone)
    val heading @Composable get() = TextStyle(fontFamily = LocalFonts.current.display, fontWeight = FontWeight.Medium, fontSize = 27.sp, lineHeight = 30.sp, color = Ink.Bone)
    val body @Composable get() = TextStyle(fontFamily = LocalFonts.current.body, fontSize = 18.sp, lineHeight = 24.sp, color = Ink.Bone, fontFeatureSettings = "lnum")
    val strong @Composable get() = body.copy(fontWeight = FontWeight.Bold)
    val small @Composable get() = TextStyle(fontFamily = LocalFonts.current.body, fontSize = 16.sp, lineHeight = 21.sp, color = Ink.Ash, fontFeatureSettings = "lnum")
    val number @Composable get() = strong.copy(fontFeatureSettings = "tnum, lnum")
}

@Composable
fun CompendiumTheme(fonts: Fonts, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalFonts provides fonts) {
        MaterialTheme(
            colorScheme = darkColorScheme(
                primary = Ink.Ember, onPrimary = Ink.Night, secondary = Ink.Sky, background = Ink.Night, onBackground = Ink.Bone,
                surface = Ink.Moss, onSurface = Ink.Bone, surfaceVariant = Ink.Lichen, onSurfaceVariant = Ink.Ash, outline = Ink.Lichen, error = Ink.Madder,
            ),
        ) {
            CompositionLocalProvider(LocalTextStyle provides Type.body, LocalContentColor provides Ink.Bone, content = content)
        }
    }
}

private val shape = RoundedCornerShape(8.dp)

/** The one thing to do next. */
@Composable
fun MainButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) = Button(
    onClick, modifier.heightIn(min = 48.dp), enabled, shape,
    ButtonDefaults.buttonColors(Ink.Ember, Ink.Night, Ink.Lichen, Ink.Ash), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
) { Text(text, style = Type.strong.copy(color = if (enabled) Ink.Night else Ink.Ash), textAlign = TextAlign.Center) }

@Composable
fun QuietButton(text: String, modifier: Modifier = Modifier, color: Color = Ink.Bone, enabled: Boolean = true, onClick: () -> Unit) = OutlinedButton(
    onClick, modifier.heightIn(min = 48.dp), enabled, shape, border = BorderStroke(1.dp, Ink.Lichen), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
) { Text(text, style = Type.strong.copy(color = if (enabled) color else Ink.Ash), textAlign = TextAlign.Center) }

/** A choice among several. A button that is [off] still answers a tap, to say why. */
@Composable
fun ChoiceButton(text: String, modifier: Modifier = Modifier, detail: String? = null, chosen: Boolean = false, off: Boolean = false, onClick: () -> Unit) = Column(
    modifier.clip(shape).background(if (chosen) Ink.Ember else if (off) Color.Transparent else Ink.Lichen).clickable(role = Role.Button, onClick = onClick)
        .heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 7.dp),
    verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
) {
    val tint = if (chosen) Ink.Night else if (off) Ink.Ash else Ink.Bone
    Text(text, style = Type.strong.copy(color = tint), maxLines = 1)
    if (detail != null) Text(detail, style = Type.small.copy(color = if (chosen) Ink.Night else Ink.Ash), maxLines = 1)
}

@Composable
fun Switcher(label: String, detail: String?, on: Boolean, modifier: Modifier = Modifier, change: (Boolean) -> Unit) = Row(
    modifier.fillMaxWidth().clickable(role = Role.Switch) { change(!on) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f).padding(end = 16.dp)) {
        Text(label, style = Type.strong)
        if (detail != null) Text(detail, style = Type.small)
    }
    Switch(on, null, colors = SwitchDefaults.colors(checkedThumbColor = Ink.Night, checkedTrackColor = Ink.Ember, uncheckedThumbColor = Ink.Ash, uncheckedTrackColor = Ink.Night))
}

@Composable
fun Rule(modifier: Modifier = Modifier) = HorizontalDivider(modifier, 1.dp, Ink.Lichen)

/** Hit points as a bar. */
@Composable
fun HpBar(share: Float, modifier: Modifier = Modifier, height: Dp = 6.dp) = Box(modifier.height(height).clip(RoundedCornerShape(height / 2)).background(Ink.Night)) {
    Box(Modifier.fillMaxHeight().fillMaxWidth(share.coerceIn(0f, 1f)).background(if (share > 0.5f) Ink.Leaf else if (share > 0.25f) Ink.Ember else Ink.Madder))
}
