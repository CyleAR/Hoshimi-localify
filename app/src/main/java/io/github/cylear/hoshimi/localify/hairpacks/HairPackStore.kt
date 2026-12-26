package io.github.cylear.hoshimi.localify.hairpacks

import io.github.cylear.hoshimi.localify.mainUtils.json
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID


/** The installed pack, plus the enabled pack it had to be switched off against, if any. */
data class HairPackInstallResult(
    val pack: InstalledHairPack,
    val conflict: HairPackRules.Conflict? = null
)

/**
 * Installed packs of the module app: one folder per pack plus index.json. Every import gets a new
 * folder and the index is replaced atomically, so an interrupted import or replacement leaves the
 * previous state; folders the index does not know are removed by the next import.
 */
class HairPackStore(private val root: File) {
    private val indexFile = File(root, "index.json")

    fun packs(): List<InstalledHairPack> = synchronized(LOCK) { readIndex().packs }

    /**
     * Checks saved assignments against [catalog]: an invalid assignment is cleared and its pack
     * switched off. Of enabled packs claiming the same file, the later one is switched off and keeps
     * its assignment. Saves when anything changed.
     */
    fun reconcile(catalog: HairCatalog): Boolean = synchronized(LOCK) {
        val (packs, changed) = reconcileLocked(catalog)
        if (changed) writePacks(packs)
        changed
    }

    /**
     * Reconciles like [reconcile] and returns the packs to use, saving them when they changed.
     * When they cannot be saved, the cleaned packs are still returned for this launch.
     */
    fun reconcileForLaunch(catalog: HairCatalog): List<InstalledHairPack> = synchronized(LOCK) {
        val (packs, changed) = reconcileLocked(catalog)
        if (changed) {
            try {
                writePacks(packs)
            }
            catch (_: Exception) {
                // The cleaned packs are still used for this launch even though they were not saved.
            }
        }
        packs
    }

    private fun reconcileLocked(catalog: HairCatalog): Pair<List<InstalledHairPack>, Boolean> {
        val packs = readIndex().packs
        val claimed = HashSet<String>()
        var changed = false
        val updated = packs.map { pack ->
            var result = pack
            if (!HairPackRules.isValid(pack, pack.target, pack.slots, catalog)) {
                result = pack.copy(enabled = false, target = null, slots = emptyMap())
            }
            else if (pack.enabled) {
                val outputs = HairPackFileList.outputs(pack, catalog)
                if (outputs.any { it.path in claimed }) {
                    result = pack.copy(enabled = false)
                }
                else {
                    outputs.forEach { claimed += it.path }
                }
            }
            if (result != pack) changed = true
            result
        }
        return updated to changed
    }

    /** Moves an unreadable index aside so that the feature can be used again, starting empty. */
    fun resetIfUnreadable(): Boolean = synchronized(LOCK) {
        try {
            readIndex()
            false
        }
        catch (_: IllegalArgumentException) {
            indexFile.renameTo(File(root, "index.json.bad"))
            true
        }
    }

    fun file(pack: InstalledHairPack, file: HairPackFile): File = File(File(root, pack.dir), file.name)

    /** Unpacks and checks a zip without installing it; follow with [install] or [discard]. */
    fun stage(input: InputStream, reader: HairPackReader): StagedHairPack {
        synchronized(LOCK) { deleteUnusedFolders() }
        val suffix = UUID.randomUUID().toString().take(8)
        val temp = File(root, "import-$suffix.tmp")
        if (!temp.mkdirs()) throw IOException("Cannot create ${temp.name}")
        try {
            val staged = reader.read(input, temp)
            synchronized(LOCK) { checkModelsNotInstalled(staged.pack, readIndex().packs) }
            return staged
        }
        catch (t: Throwable) {
            temp.deleteRecursively()
            throw t
        }
    }

    fun discard(staged: StagedHairPack) {
        staged.folder.deleteRecursively()
    }

    /**
     * Installs a staged pack, replacing an installed pack with the same ID. New packs are off. A
     * replacement whose saved assignment is invalid gets it cleared and is switched off; a
     * conflicting one keeps it but is switched off and the conflict returned.
     */
    fun install(staged: StagedHairPack, catalog: HairCatalog): HairPackInstallResult = synchronized(LOCK) {
        try {
            val packs = readIndex().packs
            checkModelsNotInstalled(staged.pack, packs)

            val folder = File(root, "${staged.pack.id}-${staged.folder.name.removePrefix("import-").removeSuffix(".tmp")}")
            if (!staged.folder.renameTo(folder)) throw IOException("Cannot store pack ${staged.pack.id}")

            val old = packs.firstOrNull { it.id == staged.pack.id }
            var pack = staged.pack.copy(dir = folder.name)
            var conflict: HairPackRules.Conflict? = null
            if (old != null) {
                if (!HairPackRules.isValid(old, old.target, old.slots, catalog)) {
                    pack = pack.copy(enabled = false, target = null, slots = emptyMap())
                }
                else {
                    pack = HairPackRules.carryOver(old, pack, catalog)
                    conflict = if (pack.enabled) HairPackRules.findConflict(pack, packs, catalog) else null
                    if (conflict != null) pack = pack.copy(enabled = false)
                }
            }
            try {
                writePacks(if (old == null) packs + pack else packs.map { if (it.id == pack.id) pack else it })
            }
            catch (t: Throwable) {
                folder.deleteRecursively()
                throw t
            }
            old?.let { File(root, it.dir).deleteRecursively() }
            HairPackInstallResult(pack, conflict)
        }
        catch (t: Throwable) {
            discard(staged)
            throw t
        }
    }

    fun remove(id: String): Unit = synchronized(LOCK) {
        val packs = readIndex().packs
        val pack = packs.firstOrNull { it.id == id } ?: return
        writePacks(packs - pack)
        File(root, pack.dir).deleteRecursively()
    }

    /**
     * Saves what a pack replaces. An enabled pack whose new target is taken is saved switched off;
     * the conflict is returned.
     */
    fun assign(id: String, target: String, slots: Map<String, String>, catalog: HairCatalog): HairPackRules.Conflict? =
        synchronized(LOCK) {
            val packs = readIndex().packs
            val pack = find(packs, id)
            if (!HairPackRules.isValid(pack, target, slots, catalog)) {
                throw HairPackException(HairPackError.BAD_ASSIGNMENT)
            }
            val changed = pack.copy(target = target, slots = slots)
            val conflict = if (pack.enabled) HairPackRules.findConflict(changed, packs, catalog) else null
            update(packs, changed.copy(enabled = pack.enabled && conflict == null))
            conflict
        }

    fun setEnabled(id: String, enabled: Boolean, catalog: HairCatalog): Unit = synchronized(LOCK) {
        val packs = readIndex().packs
        val pack = find(packs, id)
        if (enabled) {
            if (!HairPackRules.isValid(pack, pack.target, pack.slots, catalog)) {
                throw HairPackException(HairPackError.NO_TARGET)
            }
            HairPackRules.findConflict(pack, packs, catalog)?.let {
                throw HairPackException(HairPackError.TARGET_IN_USE, it.asset, it.pack.name)
            }
        }
        update(packs, pack.copy(enabled = enabled))
    }

    private fun find(packs: List<InstalledHairPack>, id: String): InstalledHairPack =
        packs.firstOrNull { it.id == id } ?: throw HairPackException(HairPackError.PACK_NOT_FOUND)

    private fun update(packs: List<InstalledHairPack>, pack: InstalledHairPack) =
        writePacks(packs.map { if (it.id == pack.id) pack else it })

    /** Unity cannot open the same bundle twice, so a model or chibi file may be installed only once. */
    private fun checkModelsNotInstalled(pack: InstalledHairPack, packs: List<InstalledHairPack>) {
        val own = pack.models.map { it.name to it.file } +
            pack.chibi?.let { chibi ->
                val name = chibi.target ?: pack.name
                listOf(name to chibi.texture, name to chibi.atlas, name to chibi.skeleton)
            }.orEmpty()
        for (other in packs) {
            if (other.id == pack.id) continue
            val hashes = (other.models.map { it.file } +
                other.chibi?.let { listOf(it.texture, it.atlas, it.skeleton) }.orEmpty())
                .mapTo(HashSet()) { it.sha256 }
            own.firstOrNull { (_, file) -> file.sha256 in hashes }?.let {
                throw HairPackException(HairPackError.MODEL_IN_OTHER_PACK, it.first, other.name)
            }
        }
    }

    private fun readIndex(): HairPackIndex {
        if (!indexFile.exists()) return HairPackIndex()
        val index = json.decodeFromString<HairPackIndex>(indexFile.readText())
        require(index.formatVersion == 1) { "Unsupported outfit pack index version ${index.formatVersion}" }
        return index
    }

    private fun writePacks(packs: List<InstalledHairPack>) {
        writeAtomically(indexFile, json.encodeToString(HairPackIndex.serializer(), HairPackIndex(packs = packs)))
    }

    private fun deleteUnusedFolders() {
        val used = readIndex().packs.map { it.dir }.toSet()
        root.listFiles { file -> file.isDirectory && file.name !in used }?.forEach { it.deleteRecursively() }
    }

    companion object {
        const val FOLDER_NAME = "hair_packs"

        // MainActivity and TranslucentActivity use their own instances in one process.
        private val LOCK = Any()
    }
}

internal fun writeAtomically(file: File, text: String) {
    val temp = File(file.parentFile, "${file.name}.tmp")
    temp.outputStream().use {
        it.write(text.toByteArray())
        it.fd.sync()
    }
    // Unlike File.renameTo, this also replaces an existing file on Windows, where the tests may run.
    Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
}
