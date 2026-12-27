package compendium.app

import compendium.app.map.MapPoint
import compendium.app.map.MapTool
import compendium.app.map.Sketch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DrawingTest {
    private val ink = Sketch.colours.first()

    @Test
    fun `a freehand line keeps its points but skips tiny wobbles`() {
        val s = Sketch()
        s.begin(MapTool.PEN, MapPoint(1f, 1f), ink)
        s.extend(MapPoint(1.02f, 1f))
        s.extend(MapPoint(1.5f, 1f))
        s.extend(MapPoint(2f, 1.5f))
        s.finish()
        assertEquals(3, s.marks.single().points.size)
        assertNull(s.drawing)
    }

    @Test
    fun `shapes keep only their two ends`() {
        val s = Sketch()
        s.begin(MapTool.BOX, MapPoint(1f, 1f), ink)
        s.extend(MapPoint(2f, 2f))
        s.extend(MapPoint(4f, 3f))
        s.finish()
        assertEquals(listOf(MapPoint(1f, 1f), MapPoint(4f, 3f)), s.marks.single().points)
    }

    @Test
    fun `a tap with a pen leaves no mark, and the move tool draws nothing`() {
        val s = Sketch()
        s.begin(MapTool.LINE, MapPoint(1f, 1f), ink)
        s.finish()
        s.begin(MapTool.MOVE, MapPoint(1f, 1f), ink)
        s.extend(MapPoint(3f, 3f))
        s.finish()
        assertTrue(s.marks.isEmpty())
    }

    @Test
    fun `undo, clear and cancel`() {
        val s = Sketch()
        repeat(3) { i ->
            s.begin(MapTool.CIRCLE, MapPoint(i.toFloat(), 0f), ink)
            s.extend(MapPoint(i + 1f, 1f))
            s.finish()
        }
        s.undo()
        assertEquals(2, s.marks.size)
        s.begin(MapTool.LINE, MapPoint(0f, 0f), ink)
        s.extend(MapPoint(5f, 5f))
        s.cancel()
        assertEquals(2, s.marks.size)
        s.clear()
        assertTrue(s.marks.isEmpty())
    }
}
