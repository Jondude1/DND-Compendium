package compendium.campaign

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * Saving and loading a campaign on disk.
 *
 * A campaign is one JSON file. Before every save over an existing file, the
 * old file is copied aside as `<name>.bak`, so an update can never destroy
 * the only copy of a campaign: the automatic backup the design promises.
 */
object CampaignStore {

    fun backupPath(path: Path): Path = path.resolveSibling(path.fileName.toString() + ".bak")

    /** Save [db] to [path], keeping the previous file as a backup first. */
    fun save(db: CampaignDb, path: Path) {
        path.parent?.let { Files.createDirectories(it) }
        if (Files.exists(path)) {
            Files.copy(path, backupPath(path), StandardCopyOption.REPLACE_EXISTING)
        }
        Files.writeString(path, db.toJson())
    }

    /** Load the campaign saved at [path]. */
    fun load(path: Path): CampaignDb = CampaignDb.fromJson(Files.readString(path))
}
