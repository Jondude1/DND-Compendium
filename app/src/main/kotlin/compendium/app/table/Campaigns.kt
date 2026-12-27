package compendium.app.table

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import compendium.app.ui.heroTexts
import compendium.campaign.*
import compendium.rules.Cell
import compendium.rules.Content
import compendium.rules.FightState
import compendium.rules.Side
import compendium.rules.toJson
import java.io.File
import java.util.UUID
import kotlinx.serialization.json.Json

private const val TOWER = "watchtower"
private const val TOWER_NAME = "The old watchtower"

/** A new campaign with the four heroes and the job in front of them. */
fun newCampaign(name: String): CampaignDb = CampaignDb(name).apply {
    val at = Cell(0, 0)
    for (h in listOf(Content.fighter(at), Content.rogue(at), Content.cleric(at), Content.wizard(at)))
        must(Change.AddHero(Hero(h.id, h.name, heroTexts.getValue(h.id).kind, h.stats.level, h.stats.maxHp)))
    must(Change.AddPlace(Place(TOWER, TOWER_NAME, "Hobgoblins hold it, and their fire is lit.")))
    must(Change.AddQuest(Quest(TOWER, "Take back the old watchtower", stage = "The hobgoblins hold it")))
}

/** For changes that can only be refused if this app has a mistake in it. */
internal fun CampaignDb.must(change: Change) { val r = propose(change); check(r is ApplyResult.Accepted) { (r as ApplyResult.Rejected).problem } }

private fun List<String>.named() = if (size < 2) joinToString() else dropLast(1).joinToString() + " and " + last()

/** One line in the list of campaigns. A [damaged] one can't be opened, but its files are still there. */
data class CampaignCard(val id: String, val name: String, val changed: Long, val fighting: Boolean, val damaged: Boolean = false)

/** The campaign that is open. */
class OpenCampaign(val id: String, val db: CampaignDb, setup: Setup) {
    val name get() = db.name
    var setup by mutableStateOf(setup)

    /** Goes up when the database changes, so the screen knows to look again. */
    var revision by mutableStateOf(0); private set

    val won get() = db.state.quests[TOWER]?.status == QuestStatus.DONE

    /** The story so far as you may know it: the DM hears everything, a player what their hero knows. */
    fun story(): List<String> = db.recap(40, if (setup.dm == Seat.YOU) null else setup.heroes.entries.firstOrNull { it.value == Seat.YOU }?.key)

    /** Writes down how a fight ended. Doing it twice changes nothing. */
    fun record(fight: FightState) {
        val winner = fight.winner ?: return
        val json = fight.toJson()
        if (db.state.fights.any { it.fightJson == json }) return
        val heroes = fight.combatants.filter { it.side == Side.HEROES }
        val dead = heroes.filter { it.dead }.map { it.name }; val down = heroes.filter { !it.dead && !it.standing }.map { it.name }
        val cost = listOfNotNull(
            dead.takeIf { it.isNotEmpty() }?.let { "${it.named()} died" }, down.takeIf { it.isNotEmpty() }?.let { "${it.named()} fell" },
        ).joinToString(", and ").ifEmpty { "Everyone was still standing" }
        val summary = (if (winner == Side.HEROES) "The heroes won" else "The heroes lost") + " in ${fight.round} rounds. $cost."
        db.must(Change.RecordFight(FightRecord("$TOWER-${db.state.fights.size + 1}", TOWER_NAME, summary, json)))
        if (db.state.quests[TOWER]?.status == QuestStatus.ACTIVE) {
            if (winner == Side.HEROES) db.must(Change.FinishQuest(TOWER, QuestStatus.DONE))
            else db.must(Change.AdvanceQuest(TOWER, "The hobgoblins threw the heroes back"))
        }
        // House rules the DM changed during the fight stay in force.
        setup = setup.copy(house = fight.house)
        revision++
    }
}

/**
 * Every campaign on this device, each in its own folder: `campaign.json` is the campaign database,
 * `seats.json` says who plays, and `fight.json` is the fight under way, if there is one.
 */
class Campaigns(private val dir: File) {
    private val json = Json { ignoreUnknownKeys = true }
    private fun folder(id: String) = File(dir, id)
    private fun database(id: String) = File(folder(id), "campaign.json")
    private fun backup(id: String) = File(folder(id), "campaign.json.bak")

    // The same files as CampaignStore, which can't be used here: it needs Files.readString and
    // Files.writeString, and Android 14 and older don't have them.
    private fun read(file: File): CampaignDb? = runCatching { CampaignDb.fromJson(file.readText()) }.getOrNull()

    /** The database, or its backup when the last save went wrong. */
    private fun load(id: String): CampaignDb? = read(database(id)) ?: read(backup(id))

    /** Latest first. */
    @Synchronized
    fun list(): List<CampaignCard> = dir.listFiles().orEmpty().filter { File(it, "campaign.json").exists() || File(it, "campaign.json.bak").exists() }.map { f ->
        val changed = f.listFiles().orEmpty().maxOfOrNull { it.lastModified() } ?: 0
        val db = load(f.name)
        CampaignCard(f.name, db?.name ?: "A campaign that can't be read", changed, File(f, "fight.json").exists(), damaged = db == null)
    }.sortedByDescending { it.changed }

    @Synchronized
    fun open(id: String): OpenCampaign? {
        val db = load(id) ?: return null
        val setup = runCatching { json.decodeFromString(Setup.serializer(), File(folder(id), "seats.json").readText()) }.getOrNull()
            ?: Setup(Seat.COMPUTER, db.state.heroes.keys.associateWith { if (it == "fighter") Seat.YOU else Seat.COMPUTER }, seed = 0)
        return OpenCampaign(id, db, setup)
    }

    fun create(name: String, setup: Setup): OpenCampaign =
        OpenCampaign(UUID.randomUUID().toString().take(8), newCampaign(name.trim().replace(Regex("\\s+"), " ").take(60).ifEmpty { TOWER_NAME }), setup).also { save(it.id, it.db, it.setup) }

    @Synchronized
    fun save(id: String, db: CampaignDb, setup: Setup) {
        folder(id).mkdirs()
        // The last good copy stays as the backup: a damaged file never replaces it.
        if (read(database(id)) != null) database(id).copyTo(backup(id), overwrite = true)
        replace(database(id), db.toJson())
        replace(File(folder(id), "seats.json"), json.encodeToString(Setup.serializer(), setup))
    }

    /** Writes beside the old file and then swaps, so a crash can't leave half of one. */
    private fun replace(file: File, text: String) {
        val new = File(file.path + ".new")
        new.writeText(text)
        if (!new.renameTo(file)) { file.delete(); check(new.renameTo(file)) { "Couldn't save ${file.name}" } }
    }

    fun fight(id: String) = Saves(folder(id))

    @Synchronized
    fun delete(id: String) { folder(id).deleteRecursively() }

    /** Older versions kept a single fight outside any campaign. It gets a campaign of its own. */
    fun adopt(old: File) {
        val saved = Saves(old).load() ?: return
        val c = create(TOWER_NAME, saved.setup)
        fight(c.id).save(saved)
        Saves(old).clear()
    }
}
