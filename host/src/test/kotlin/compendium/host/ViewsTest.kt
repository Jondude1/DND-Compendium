package compendium.host

import compendium.rules.Ability
import compendium.rules.BattleMap
import compendium.rules.Cell
import compendium.rules.Combatant
import compendium.rules.D20
import compendium.rules.Event
import compendium.rules.RollMode
import compendium.rules.Rules
import compendium.rules.Side
import compendium.rules.Skill
import compendium.rules.StatBlock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ViewsTest {
    private fun block(id: String, character: Boolean = false) =
        StatBlock(id = id, name = id.replaceFirstChar { it.uppercase() }, ac = 12, maxHp = 20, scores = Ability.entries.associateWith { 10 }, character = character)

    // A wall splits the room: the hero is on the left, one foe on each side.
    private val map = BattleMap.parse(listOf("....#....", "....#....", "....#...."), name = "Split room")
    private val state = Rules.startInOrder(
        map,
        listOf(
            Combatant("hero", "Hero", block("hero", true), Side.HEROES, Cell(0, 1)),
            Combatant("near", "Near", block("near"), Side.ENEMIES, Cell(2, 1), hp = 9),
            Combatant("far", "Far", block("far"), Side.ENEMIES, Cell(7, 1)),
        ),
        seed = 1,
    )
    private val views = FightViews()

    @Test
    fun `squares behind the wall stay unknown and foes there stay hidden`() {
        val (built, known) = views.build(state, "hero", emptySet())
        assertEquals('?', built.map.terrain[1][7])
        assertEquals('.', built.map.terrain[1][2])
        assertTrue(Cell(2, 1) in known)
        assertEquals(setOf("hero", "near"), built.tokens.map { it.id }.toSet())
        assertEquals(listOf("hero", "near"), built.turn.order)
    }

    @Test
    fun `explored squares stay on the map once seen, marked as remembered`() {
        val (built, _) = views.build(state, "hero", setOf(Cell(7, 1)))
        assertEquals('.', built.map.terrain[1][7])
        assertEquals('m', built.map.seen!![1][7])
        assertEquals('v', built.map.seen!![1][2])
    }

    @Test
    fun `a foe's health shows as a word`() {
        val near = views.build(state, "hero", emptySet()).first.tokens.first { it.id == "near" }
        assertNull(near.hp)
        assertEquals("bloodied", near.health)
        assertNotNull(views.build(state, "hero", emptySet()).first.tokens.first { it.id == "hero" }.hp)
    }

    @Test
    fun `a foe's hiding roll and unseen moves stay secret, unseen names become Someone`() {
        val roll = D20(listOf(15), 15, RollMode.NORMAL)
        assertNull(views.line(state, "hero", Event.Checked("near", Skill.STEALTH, "to hide", roll, 2, 17, 15, true), "l1"))
        assertNull(views.line(state, "hero", Event.Moved("far", Cell(7, 1), Cell(6, 1), 5), "l2"))
        val hit = views.line(state, "hero", Event.Did("far", "growls"), "l3")!!
        assertEquals("Someone growls", hit.text)
        assertFalse(views.line(state, "hero", Event.Moved("near", Cell(2, 1), Cell(3, 1), 5), "l4") == null)
    }
}
