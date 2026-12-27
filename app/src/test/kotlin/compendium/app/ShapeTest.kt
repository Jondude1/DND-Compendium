package compendium.app

import androidx.compose.ui.unit.dp
import compendium.app.ui.TableShape.*
import compendium.app.ui.shapeFor
import kotlin.test.Test
import kotlin.test.assertEquals

class ShapeTest {
    @Test fun `phones, tablets, foldables and split screens each get a layout that fits`() {
        assertEquals(PHONE, shapeFor(360.dp, 640.dp))
        assertEquals(PHONE, shapeFor(412.dp, 892.dp))
        assertEquals(PHONE_SIDEWAYS, shapeFor(640.dp, 360.dp))
        assertEquals(PHONE_SIDEWAYS, shapeFor(892.dp, 412.dp))
        assertEquals(TABLET, shapeFor(800.dp, 1280.dp))
        assertEquals(TABLET_SIDEWAYS, shapeFor(1280.dp, 800.dp))
        assertEquals(PHONE, shapeFor(640.dp, 700.dp))
        assertEquals(PHONE, shapeFor(400.dp, 800.dp))
    }
}
