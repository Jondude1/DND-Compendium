package compendium.app.map

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.Alignment
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import compendium.app.settings.MapLook
import compendium.app.table.Table
import compendium.app.table.looks
import compendium.app.ui.Ink
import compendium.app.ui.Type
import compendium.rules.*
import compendium.rules.Size as Bulk
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/*
 * The battle map. It draws what Table says and reports taps; it never decides a rule.
 * Duet owns this folder: the look, tokens, map images, walls, lights, effects and measuring.
 */

/** Where the map sits on screen. [cell] is the size of a square in pixels. */
class Camera {
    var cell by mutableFloatStateOf(0f)
    var origin by mutableStateOf(Offset.Zero)
    var view by mutableStateOf(Size.Zero)
    private var tall = 1; private var wide = 1; private var least = 1f

    fun fit(map: BattleMap, size: Size, touchable: Float, focus: Offset) {
        val changed = size != view
        view = size; wide = map.width; tall = map.height
        val whole = min(size.width / wide, size.height / tall)
        least = whole
        if (cell == 0f || changed) { cell = max(whole, touchable); centre(focus) }
    }

    fun centre(at: Offset) { origin = held(Offset(view.width / 2 - at.x * cell, view.height / 2 - at.y * cell)) }
    fun pan(by: Offset) { origin = held(origin + by) }

    fun zoom(by: Float, around: Offset) {
        val next = (cell * by).coerceIn(least, least * 8)
        origin = around - (around - origin) * (next / cell)
        cell = next
        origin = held(origin)
    }

    /** Keeps the map from being dragged off the screen, and centres it when it is smaller than the screen. */
    fun held(o: Offset): Offset {
        fun axis(v: Float, room: Float, span: Float) = if (span <= room) (room - span) / 2 else v.coerceIn(room - span, 0f)
        return Offset(axis(o.x, view.width, wide * cell), axis(o.y, view.height, tall * cell))
    }

    fun cellAt(p: Offset) = Cell(floor((p.x - origin.x) / cell).toInt(), floor((p.y - origin.y) / cell).toInt())
    fun shows(at: Offset): Boolean { val p = origin + at * cell; return p.x in cell..view.width - cell && p.y in cell..view.height - cell }
}

private fun Combatant.centre() = Offset(at.x + stats.size.side / 2f, at.y + stats.size.side / 2f)

@Composable
fun MapView(table: Table, modifier: Modifier = Modifier, look: MapLook = MapLook()) {
    val camera = remember(table) { Camera() }
    // Press and hold, then drag, to measure. The ruler stays until the next tap.
    var ruler by remember(table) { mutableStateOf<Pair<Cell, Cell>?>(null) }
    var tool by remember(table) { mutableStateOf(MapTool.MOVE) }
    var colour by remember { mutableLongStateOf(Sketch.colours.first()) }
    val sketch = remember(table) { Sketch() }
    // Bumped whenever the sketch changes, so the canvas redraws.
    var sketched by remember(table) { mutableIntStateOf(0) }
    // Read only while drawing, so the pulse redraws the canvas without recomposing the screen.
    val pulse: State<Float>? = if (look.motion) {
        rememberInfiniteTransition(label = "turn").animateFloat(0.35f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "pulse")
    } else null
    // A picture for this map, kept on the device. It only changes the look.
    val context = LocalContext.current
    val pictures = remember(context) { BackdropStore(context.filesDir) }
    val pictureKey = Backdrop.key(table.fight.map)
    var picture by remember(pictureKey) { mutableStateOf<ImageBitmap?>(null) }
    var pictureVersion by remember(pictureKey) { mutableIntStateOf(0) }
    LaunchedEffect(pictureKey, pictureVersion) { picture = pictures.load(pictureKey) }
    val scope = rememberCoroutineScope()
    val choosePicture = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            if (pictures.save(context, uri, pictureKey)) pictureVersion++
            else Toast.makeText(context, "That picture couldn't be opened. Try another one.", Toast.LENGTH_LONG).show()
        }
    }
    val measurer = rememberTextMeasurer()
    val label = Type.strong
    val touchable = with(LocalDensity.current) { 34.dp.toPx() }
    val focus = table.fight.current.let { c -> if (table.shown.any { it.id == c.id }) c else table.shown.first { it.side == Side.HEROES } }

    BoxWithConstraints(modifier.clipToBounds().semantics { contentDescription = describe(table) }) {
        val size = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        if (size.minDimension > 0) camera.fit(table.fight.map, size, touchable, focus.centre())
        // Follow the action when it moves off screen.
        LaunchedEffect(focus.id, focus.at) {
            if (!camera.shows(focus.centre())) {
                val from = camera.origin
                // Worked out afresh each frame, because the panel below can change the map's size on the way.
                Animatable(0f).animateTo(1f) {
                    val to = Offset(camera.view.width / 2 - focus.centre().x * camera.cell, camera.view.height / 2 - focus.centre().y * camera.cell)
                    camera.origin = camera.held(from + (to - from) * value)
                }
            }
        }
        Canvas(
            Modifier.fillMaxSize().pointerInput(table) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val start = camera.cellAt(down.position)
                    fun point(p: Offset) = MapPoint((p.x - camera.origin.x) / camera.cell, (p.y - camera.origin.y) / camera.cell)
                    // Drawing: one finger draws; a second finger cancels the mark.
                    if (tool.draws) {
                        sketch.begin(tool, point(down.position), colour)
                        sketched++
                        do {
                            val e = awaitPointerEvent()
                            if (e.changes.size > 1) { sketch.cancel(); sketched++; break }
                            sketch.extend(point(e.changes.first().position))
                            sketched++
                            e.changes.forEach { if (it.positionChanged()) it.consume() }
                        } while (e.changes.any { it.pressed })
                        sketch.finish()
                        sketched++
                        return@awaitEachGesture
                    }
                    // The ruler tool measures with a plain drag, no hold needed.
                    if (tool == MapTool.MEASURE) {
                        ruler = start to start
                        do {
                            val e = awaitPointerEvent()
                            ruler = start to camera.cellAt(e.changes.first().position)
                            e.changes.forEach { if (it.positionChanged()) it.consume() }
                        } while (e.changes.any { it.pressed })
                        return@awaitEachGesture
                    }
                    // Wait to see whether this is a press-and-hold (measure) or a tap or drag.
                    val early: PointerEvent? = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        var e: PointerEvent
                        do {
                            e = awaitPointerEvent()
                            val far = (e.changes.first().position - down.position).getDistance() > viewConfiguration.touchSlop
                        } while (e.changes.size == 1 && !far && e.changes.any { it.pressed })
                        e
                    }
                    if (early == null) {
                        ruler = start to start
                        do {
                            val e = awaitPointerEvent()
                            ruler = start to camera.cellAt(e.changes.first().position)
                            e.changes.forEach { if (it.positionChanged()) it.consume() }
                        } while (e.changes.any { it.pressed })
                        return@awaitEachGesture
                    }
                    if (ruler != null && early.changes.none { it.pressed }) { ruler = null; return@awaitEachGesture }
                    ruler = null
                    val mine = table.reach.isNotEmpty() && start in table.fight.current.area
                    var moved = false; var last = down.position
                    var event: PointerEvent = early
                    while (true) {
                        val far = (event.changes.first().position - down.position).getDistance() > viewConfiguration.touchSlop
                        if (event.changes.size > 1 || far) moved = true
                        last = event.changes.first().position
                        if (moved) {
                            if (event.changes.size > 1) camera.zoom(event.calculateZoom(), event.calculateCentroid())
                            if (mine && event.changes.size == 1) table.aim(camera.cellAt(last)) else camera.pan(event.calculatePan())
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                        if (event.changes.none { it.pressed }) break
                        event = awaitPointerEvent()
                    }
                    if (!moved) tap(table, start)
                    // Dropping your token moves it, unless that would cost you an attack: then you're asked first.
                    else if (mine && camera.cellAt(last) == table.destination && table.warning == null) table.confirm()
                }
            },
        ) {
            sketched.let { } // read so drawing redraws the canvas
            drawTable(table, camera, measurer, label, look, pulse?.value ?: 1f, ruler, sketch, picture.takeIf { look.pictures })
        }
        // Up the side on tablets and sideways phones; across the top on upright phones, clear of the dice.
        val upright = maxWidth > maxHeight || maxWidth >= 600.dp
        MapTools(
            tool = tool,
            choose = { tool = it; if (it != MapTool.MEASURE) ruler = null },
            colour = colour,
            pickColour = { colour = it },
            sketch = sketch,
            changed = { sketched++ },
            upright = upright,
            hasPicture = picture != null,
            choosePicture = { choosePicture.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            removePicture = { pictures.remove(pictureKey); picture = null },
            modifier = if (upright) Modifier.align(Alignment.CenterEnd).padding(8.dp).verticalScroll(rememberScrollState())
            else Modifier.align(Alignment.TopCenter).padding(8.dp).horizontalScroll(rememberScrollState()),
        )
    }
}

private fun tap(table: Table, cell: Cell) {
    val who = table.shown.filter { cell in it.area }.minByOrNull { it.dead }
    when {
        who != null && who.id in table.targets -> table.pick(who.id)
        cell in table.squares -> table.pick(cell)
        table.choosing != null -> Unit
        who != null && !who.dead -> table.select(who.id)
        cell in table.reach -> if (table.destination == cell && table.warning == null) table.confirm() else table.aim(cell)
        else -> { table.select(null); table.cancel() }
    }
}

private fun describe(table: Table): String = "Battle map. " + table.shown.joinToString(". ") { "${it.name}, ${it.looks()}, at column ${it.at.x + 1}, row ${it.at.y + 1}" }

/** Two letters for a token: HC for Hobgoblin Captain, W1 for Hobgoblin Warrior 1. */
fun initials(name: String): String {
    val words = name.split(' ')
    return if (words.last().toIntOrNull() != null) "${words[words.size - 2].first()}${words.last()}" else words.take(2).joinToString("") { it.take(1) }
}

private val firelit = Color(0xFF8C7A58)
private val moonlit = Color(0xFF455A5E)
private val unlit = Color(0xFF223033)
private val stone = Color(0xFF9AA39C)
private val heroFill = Color(0xFF17394A)
private val foeFill = Color(0xFF4E211C)
private val heroBold = Color(0xFF3FA2FF)
private val foeBold = Color(0xFFFF5A4A)

private fun DrawScope.drawTable(
    table: Table,
    cam: Camera,
    text: TextMeasurer,
    style: androidx.compose.ui.text.TextStyle,
    look: MapLook,
    pulse: Float,
    ruler: Pair<Cell, Cell>?,
    sketch: Sketch,
    picture: ImageBitmap?,
) {
    val fight = table.fight; val map = fight.map; val s = cam.cell
    fun corner(c: Cell) = Offset(cam.origin.x + c.x * s, cam.origin.y + c.y * s)
    val square = Size(s, s)
    val visible = table.visible; val explored = table.explored

    // The picture goes down first, under everything; fog is laid over it square by square below.
    if (picture != null) {
        val cut = Backdrop.crop(picture.width, picture.height, map.width, map.height)
        drawImage(
            picture,
            srcOffset = IntOffset(cut.x, cut.y), srcSize = IntSize(cut.width, cut.height),
            dstOffset = IntOffset(cam.origin.x.roundToInt(), cam.origin.y.roundToInt()),
            dstSize = IntSize((map.width * s).roundToInt(), (map.height * s).roundToInt()),
            filterQuality = FilterQuality.Medium,
        )
    }

    for (c in map.cells()) {
        val p = corner(c)
        if (p.x > size.width || p.y > size.height || p.x + s < 0 || p.y + s < 0) continue
        if (c !in explored || (!look.remembered && c !in visible)) {
            // Unseen squares stay hidden, picture or not.
            if (picture != null) drawRect(Ink.Night, p, Size(s + 1f, s + 1f))
            continue
        }
        if (picture != null) {
            // The picture shows the walls and the ground; only the light and the grid go over it.
            val shade = Backdrop.shade(map.lightAt(c))
            if (shade > 0f) drawRect(Color.Black.copy(alpha = shade), p, square)
            if (look.grid && map.terrainAt(c) != Terrain.WALL) drawRect(Color.Black.copy(alpha = 0.2f), p, square, style = Stroke(1f))
            if (c !in visible) drawRect(Ink.Night.copy(alpha = 0.62f), p, square)
            continue
        }
        drawRect(when (map.lightAt(c)) { Light.BRIGHT -> firelit; Light.DIM -> moonlit; Light.DARK -> unlit }, p, square)
        when (map.terrainAt(c)) {
            Terrain.WALL -> drawRect(stone, p, square)
            Terrain.HIGH_COVER -> { drawCircle(Color.Black.copy(alpha = 0.35f), s * 0.44f, p + Offset(s * 0.54f, s * 0.56f)); drawCircle(stone, s * 0.4f, p + Offset(s / 2, s / 2)) }
            Terrain.LOW_COVER -> for ((x, y, r) in rubble) drawCircle(stone.copy(alpha = 0.8f), s * r, p + Offset(s * x, s * y))
            Terrain.DIFFICULT -> for (x in listOf(0.25f, 0.5f, 0.75f)) drawLine(Color.Black.copy(alpha = 0.4f), p + Offset(s * (x - 0.1f), s * 0.7f), p + Offset(s * (x + 0.06f), s * 0.35f), s * 0.05f)
            Terrain.OPEN -> Unit
        }
        if (look.grid && map.terrainAt(c) != Terrain.WALL) drawRect(Color.Black.copy(alpha = 0.16f), p, square, style = Stroke(1f))
        if (c !in visible) drawRect(Ink.Night.copy(alpha = 0.62f), p, square)
    }
    for (l in map.sources) if (l.at in explored) {
        val at = corner(l.at) + Offset(s / 2, s / 2)
        if (l.at in visible) {
            // A wide, faint glow for dim light and a warm core for bright light; it breathes with the flame.
            val flicker = if (look.motion) 0.9f + 0.1f * pulse else 1f
            val dim = s * l.dim / 5f
            val bright = s * l.bright / 5f * flicker
            drawCircle(Brush.radialGradient(listOf(Ink.Ember.copy(alpha = 0.14f), Color.Transparent), at, dim), dim, at)
            drawCircle(Brush.radialGradient(listOf(Ink.Ember.copy(alpha = 0.45f), Color.Transparent), at, bright), bright, at)
        }
        drawCircle(Ink.Ember, s * 0.24f, at); drawCircle(Color(0xFFFFE2A0), s * 0.12f * (if (look.motion) 0.85f + 0.15f * pulse else 1f), at)
    }

    // Where you can go, and where a spell can land.
    for (c in table.reach.keys) drawRect(Ink.Sky.copy(alpha = 0.26f), corner(c), square)
    for (c in table.squares) drawRect(Ink.Ember.copy(alpha = 0.2f), corner(c), square)
    table.square?.let { at ->
        val casting = table.choosing as? compendium.app.table.Choosing.Casting
        if (casting?.spell == Spell.SHATTER) drawCircle(Ink.Ember.copy(alpha = 0.3f), s * 2.5f, corner(at) + Offset(s / 2, s / 2))
        drawRect(Ink.Ember, corner(at), square, style = Stroke(s * 0.08f))
    }
    table.route?.let { route ->
        val half = fight.current.stats.size.side * s / 2
        var from = corner(fight.current.at) + Offset(half, half)
        for (c in route.path) { val to = corner(c) + Offset(half, half); drawLine(Ink.Bone, from, to, s * 0.1f, StrokeCap.Round); from = to }
        drawRect(Ink.Bone, corner(route.cell), Size(half * 2, half * 2), style = Stroke(s * 0.08f))
    }

    if (sketch.shown || sketch.drawing != null) {
        fun at(p: MapPoint) = Offset(cam.origin.x + p.x * s, cam.origin.y + p.y * s)
        for (m in (if (sketch.shown) sketch.marks else emptyList()) + listOfNotNull(sketch.drawing)) {
            val ink = Color(m.colour)
            val stroke = Stroke(s * 0.08f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            when (m.tool) {
                MapTool.PEN -> drawPath(Path().apply { moveTo(at(m.start).x, at(m.start).y); for (p in m.points.drop(1)) lineTo(at(p).x, at(p).y) }, ink, style = stroke)
                MapTool.LINE -> drawLine(ink, at(m.start), at(m.end), s * 0.08f, StrokeCap.Round)
                MapTool.BOX -> {
                    val a = at(m.start); val b = at(m.end)
                    val tl = Offset(minOf(a.x, b.x), minOf(a.y, b.y))
                    drawRect(ink.copy(alpha = 0.12f), tl, Size(kotlin.math.abs(a.x - b.x), kotlin.math.abs(a.y - b.y)))
                    drawRect(ink, tl, Size(kotlin.math.abs(a.x - b.x), kotlin.math.abs(a.y - b.y)), style = stroke)
                }
                MapTool.CIRCLE -> {
                    val r = m.start.distanceTo(m.end) * s
                    drawCircle(ink.copy(alpha = 0.12f), r, at(m.start))
                    drawCircle(ink, r, at(m.start), style = stroke)
                }
                else -> Unit
            }
        }
    }

    for (c in table.shown.sortedBy { !it.dead }) {
        val side = c.stats.size.side * s
        val at = corner(c.at) + Offset(side / 2, side / 2)
        if (c.dead) {
            val r = side * 0.2f
            drawLine(Ink.Night, at + Offset(-r, -r), at + Offset(r, r), s * 0.1f); drawLine(Ink.Night, at + Offset(r, -r), at + Offset(-r, r), s * 0.1f)
            continue
        }
        val tint = when {
            look.contrast && c.side == Side.HEROES -> heroBold
            look.contrast -> foeBold
            c.side == Side.HEROES -> Ink.Sky
            else -> Ink.Madder
        }
        val radius = side * if (c.stats.size == Bulk.SMALL) 0.34f else 0.4f
        if (c.id == fight.current.id) {
            drawCircle(Ink.Ember.copy(alpha = 0.35f * pulse), radius + s * 0.2f, at)
            drawCircle(Ink.Ember, radius + s * 0.1f, at)
        }
        if (c.id in table.targets) drawCircle(Ink.Ember, radius + s * 0.12f, at, style = Stroke(s * 0.07f))
        if (c.id == table.selected || c.id in table.picks) drawCircle(Ink.Bone, radius + s * 0.12f, at, style = Stroke(s * 0.07f))
        drawCircle(if (c.standing) tint else Ink.Ash, radius, at)
        drawCircle(if (!c.standing) Ink.Night else if (c.side == Side.HEROES) heroFill else foeFill, radius * (if (look.contrast) 0.78f else 0.86f), at)
        // A soft highlight so tokens read as pieces on the table.
        drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.16f), Color.Transparent), at - Offset(radius * 0.3f, radius * 0.35f), radius), radius * 0.86f, at)
        if (Condition.PRONE in c.conditions) drawLine(tint, at + Offset(-radius * 0.6f, radius * 0.55f), at + Offset(radius * 0.6f, radius * 0.55f), s * 0.07f)
        if (c.side == Side.HEROES || table.youAreDm) {
            val sweep = 360f * c.hp / c.stats.maxHp
            drawArc(if (c.bloodied) Ink.Ember else Ink.Leaf, -90f, sweep, false, at - Offset(radius, radius) * 0.77f, Size(radius * 1.54f, radius * 1.54f), style = Stroke(radius * 0.1f))
        }
        val letters = initials(c.name)
        val tall = (radius * if (letters.length == 1) 1.05f else 0.8f).toSp()
        val word = text.measure(letters, style.copy(color = if (c.standing) Ink.Bone else Ink.Ash, fontSize = tall, lineHeight = tall, textAlign = TextAlign.Center))
        drawText(word, topLeft = at - Offset(word.size.width / 2f, word.size.height / 2f))
        val shownConditions = c.conditions.count { it != Condition.PRONE }
        if (shownConditions > 0) {
            val badge = at + Offset(radius * 0.75f, -radius * 0.75f)
            drawCircle(Ink.Ember, s * 0.16f, badge)
            val n = text.measure("$shownConditions", style.copy(color = Ink.Night, fontSize = (s * 0.2f).toSp(), lineHeight = (s * 0.2f).toSp()))
            drawText(n, topLeft = badge - Offset(n.size.width / 2f, n.size.height / 2f))
        }
        if (look.names) {
            val name = text.measure(c.name, style.copy(color = Ink.Bone, fontSize = (s * 0.22f).toSp(), lineHeight = (s * 0.24f).toSp()))
            val under = at + Offset(-name.size.width / 2f, side / 2f)
            drawRect(Ink.Night.copy(alpha = 0.7f), under, Size(name.size.width.toFloat(), name.size.height.toFloat()))
            drawText(name, topLeft = under)
        }
        for (e in c.effects) if (e.kind == EffectKind.SPIRITUAL_WEAPON && e.at != null) {
            val w = corner(e.at!!) + Offset(s / 2, s / 2)
            drawLine(Ink.Bone, w + Offset(0f, -s * 0.32f), w + Offset(0f, s * 0.32f), s * 0.08f, StrokeCap.Round); drawLine(Ink.Bone, w + Offset(-s * 0.18f, s * 0.1f), w + Offset(s * 0.18f, s * 0.1f), s * 0.08f, StrokeCap.Round)
        }
    }

    ruler?.let { (from, to) ->
        val a = corner(from) + Offset(s / 2, s / 2)
        val b = corner(to) + Offset(s / 2, s / 2)
        drawLine(Ink.Ember, a, b, s * 0.08f, StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(s * 0.3f, s * 0.2f)))
        drawCircle(Ink.Ember, s * 0.12f, a); drawCircle(Ink.Ember, s * 0.12f, b)
        val words = text.measure("${feetBetween(from, to)} ft", style.copy(color = Ink.Night, fontSize = (s * 0.32f).toSp(), lineHeight = (s * 0.36f).toSp()))
        val tag = b + Offset(s * 0.3f, -s * 0.3f - words.size.height)
        drawRoundRect(Ink.Ember, tag - Offset(s * 0.1f, s * 0.05f), Size(words.size.width + s * 0.2f, words.size.height + s * 0.1f), androidx.compose.ui.geometry.CornerRadius(s * 0.1f))
        drawText(words, topLeft = tag)
    }
}

private val rubble = listOf(Triple(0.3f, 0.35f, 0.16f), Triple(0.65f, 0.3f, 0.12f), Triple(0.45f, 0.68f, 0.18f), Triple(0.76f, 0.66f, 0.11f))
