package compendium.app.map

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compendium.app.ui.Ink

/** The map's own tool strip: 48dp buttons, standing up the side on wide screens and lying along the bottom on narrow ones. */
@Composable
fun MapTools(
    tool: MapTool,
    choose: (MapTool) -> Unit,
    colour: Long,
    pickColour: (Long) -> Unit,
    sketch: Sketch,
    changed: () -> Unit,
    upright: Boolean,
    modifier: Modifier = Modifier,
    hasPicture: Boolean = false,
    choosePicture: (() -> Unit)? = null,
    removePicture: (() -> Unit)? = null,
) {
    val buttons: @Composable () -> Unit = {
        for (t in MapTool.entries) ToolButton(t.label, t.tip, chosen = t == tool) { choose(t) }
        if (tool.draws) {
            for (c in Sketch.colours) ColourButton(c, chosen = c == colour) { pickColour(c) }
        }
        if (sketch.marks.isNotEmpty()) {
            ToolButton("↶", "Undo the last drawing") { sketch.undo(); changed() }
            ToolButton("🗑", "Clear all drawings") { sketch.clear(); changed() }
            ToolButton(if (sketch.shown) "👁" else "◌", if (sketch.shown) "Hide drawings" else "Show drawings", chosen = !sketch.shown) {
                sketch.shown = !sketch.shown; changed()
            }
        }
        if (choosePicture != null) ToolButton("🖼", if (hasPicture) "Change the map picture" else "Choose a map picture", onClick = choosePicture)
        if (hasPicture && removePicture != null) ToolButton("⊘", "Remove the map picture", onClick = removePicture)
    }
    val strip = modifier.background(Ink.Night.copy(alpha = 0.78f), RoundedCornerShape(12.dp)).padding(4.dp)
    if (upright) Column(strip, verticalArrangement = Arrangement.spacedBy(4.dp)) { buttons() }
    else Row(strip, horizontalArrangement = Arrangement.spacedBy(4.dp)) { buttons() }
}

@Composable
private fun ToolButton(glyph: String, tip: String, chosen: Boolean = false, onClick: () -> Unit) = Box(
    Modifier.size(48.dp)
        .background(if (chosen) Ink.Ember.copy(alpha = 0.3f) else Color.Transparent, RoundedCornerShape(10.dp))
        .border(1.dp, if (chosen) Ink.Ember else Ink.Lichen, RoundedCornerShape(10.dp))
        .semantics { contentDescription = tip; selected = chosen }
        .clickable(role = Role.Button, onClickLabel = tip, onClick = onClick),
    contentAlignment = Alignment.Center,
) { Text(glyph, color = if (chosen) Ink.Ember else Ink.Bone, fontSize = 20.sp) }

@Composable
private fun ColourButton(colour: Long, chosen: Boolean, onClick: () -> Unit) = Box(
    Modifier.size(48.dp).semantics { contentDescription = "Drawing colour"; selected = chosen }.clickable(role = Role.Button, onClick = onClick),
    contentAlignment = Alignment.Center,
) {
    Box(Modifier.size(if (chosen) 30.dp else 24.dp).background(Color(colour), CircleShape).border(if (chosen) 3.dp else 1.dp, Ink.Bone, CircleShape))
}
