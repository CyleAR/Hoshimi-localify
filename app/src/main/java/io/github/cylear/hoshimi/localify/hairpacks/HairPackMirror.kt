package io.github.cylear.hoshimi.localify.hairpacks

import io.github.cylear.hoshimi.localify.mainUtils.json
import kotlinx.serialization.Serializable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest


/**
 * Makes the game's model folder match a [HairPackFileList]. Runs in the game process.
 *
 * @param open opens the content URI of a listed file.
 */
class HairPackMirror(
    private val folder: File,
    private val open: (String) -> InputStream,
    private val logError: (String, Throwable?) -> Unit
) {
    data class Result(val copied: Int, val kept: Int, val deleted: Int, val failed: Int)

    @Serializable
    private data class MirroredFile(val sha256: String, val size: Long)

    @Serializable
    private data class MirrorIndex(val formatVersion: Int = 1, val files: Map<String, MirroredFile> = emptyMap())

    private val indexFile = File(folder, INDEX_NAME)
    private val tempFolder = File(folder, TEMP_FOLDER_NAME)

    /**
     * New files are copied and checked first. Only then are outdated files removed and the new
     * ones renamed into place, so that the same model never sits under two names: Unity cannot open
     * a bundle twice. A file that cannot be copied is left out (the game uses the original hair).
     * The three files of a chibi are installed or removed together.
     */
    fun apply(list: HairPackFileList): Result {
        if (list.files.isEmpty()) {
            // Empty list: only remove files if the folder already exists (do not create it).
            if (!folder.isDirectory) return Result(0, 0, 0, 0)
        }
        else {
            if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Cannot create ${folder.path}")
        }
        tempFolder.deleteRecursively()

        val oldIndex = readIndex()

        val chibiGroups = LinkedHashMap<String, MutableList<Pair<HairPackFileEntry, HairPackFileList.Companion.ChibiPart>>>()
        val others = ArrayList<HairPackFileEntry>()
        for (entry in list.files) {
            val chibi = HairPackFileList.chibiFile(entry.path)
            if (chibi == null) others += entry
            else chibiGroups.getOrPut(chibi.first) { ArrayList() } += entry to chibi.second
        }

        val kept = LinkedHashMap<String, MirroredFile>()
        var keptCount = 0
        val singleToCopy = ArrayList<HairPackFileEntry>()
        for (entry in others) {
            if (isCurrent(entry, oldIndex)) {
                kept[entry.path] = MirroredFile(entry.sha256, entry.size)
                keptCount++
            }
            else singleToCopy += entry
        }

        val groupsToCopy = ArrayList<List<HairPackFileEntry>>()
        for ((_, items) in chibiGroups) {
            val entries = items.map { it.first }
            val complete = items.size == entries.size &&
                items.size == HairPackFileList.Companion.ChibiPart.values().size &&
                items.map { it.second }.toSet().size == entries.size
            if (complete && entries.all { isCurrent(it, oldIndex) }) {
                for (entry in entries) {
                    kept[entry.path] = MirroredFile(entry.sha256, entry.size)
                    keptCount++
                }
            }
            else if (complete) {
                groupsToCopy += entries
            }
            // An incomplete group is not installed; any old files are removed below.
        }

        val incomingSingles = LinkedHashMap<HairPackFileEntry, File>()
        val incomingGroups = ArrayList<Pair<List<HairPackFileEntry>, List<File>>>()
        var tempNumber = 0
        if (singleToCopy.isNotEmpty() || groupsToCopy.isNotEmpty()) tempFolder.mkdirs()

        for (entry in singleToCopy) {
            val temp = File(tempFolder, "${tempNumber++}.tmp")
            try {
                copyChecked(entry, temp)
                incomingSingles[entry] = temp
            }
            catch (e: Exception) {
                temp.delete()
                logError("Cannot copy ${entry.path}", e)
            }
        }
        for (entries in groupsToCopy) {
            val temps = ArrayList<File>()
            var ok = true
            for (entry in entries) {
                if (!ok) break
                val temp = File(tempFolder, "${tempNumber++}.tmp")
                try {
                    copyChecked(entry, temp)
                    temps += temp
                }
                catch (e: Exception) {
                    temp.delete()
                    ok = false
                    logError("Cannot copy ${entry.path}", e)
                }
            }
            if (ok) incomingGroups += entries to temps
            else temps.forEach { it.delete() }
        }

        // The index never claims a file that is about to change, even if this is interrupted.
        val files = LinkedHashMap<String, MirroredFile>()
        files.putAll(kept)
        writeIndex(files)
        val deleted = deleteAllExcept(files.keys)

        for ((entry, temp) in incomingSingles) {
            val target = File(folder, entry.path)
            target.parentFile?.mkdirs()
            if (temp.renameTo(target)) files[entry.path] = MirroredFile(entry.sha256, entry.size)
            else logError("Cannot rename the copy of ${entry.path}", null)
        }
        for ((entries, temps) in incomingGroups) {
            var renamed = 0
            for ((entry, temp) in entries.zip(temps)) {
                val target = File(folder, entry.path)
                target.parentFile?.mkdirs()
                if (temp.renameTo(target)) {
                    renamed++
                }
                else {
                    logError("Cannot rename the copy of ${entry.path}", null)
                    break
                }
            }
            if (renamed == entries.size) {
                for (entry in entries) files[entry.path] = MirroredFile(entry.sha256, entry.size)
            }
            else {
                // All or nothing: no file of the group may remain.
                for (entry in entries) File(folder, entry.path).delete()
                for (temp in temps) temp.delete()
            }
        }
        tempFolder.deleteRecursively()
        writeIndex(files)

        return Result(files.size - keptCount, keptCount, deleted, list.files.size - files.size)
    }

    private fun isCurrent(entry: HairPackFileEntry, index: MirrorIndex): Boolean {
        val file = File(folder, entry.path)
        return index.files[entry.path] == MirroredFile(entry.sha256, entry.size) &&
            file.isFile && file.length() == entry.size
    }

    private fun copyChecked(entry: HairPackFileEntry, target: File) {
        val digest = MessageDigest.getInstance("SHA-256")
        var size = 0L
        open(entry.uri).use { input ->
            target.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    size += count
                    if (size > entry.size) throw IOException("larger than ${entry.size} bytes")
                    digest.update(buffer, 0, count)
                    output.write(buffer, 0, count)
                }
            }
        }
        if (size != entry.size) throw IOException("got $size of ${entry.size} bytes")
        if (digest.digest().toHex() != entry.sha256) throw IOException("hash does not match")
    }

    private fun deleteAllExcept(paths: Set<String>): Int {
        var deleted = 0
        // Bottom-up, so a folder that became empty (icons) is removed as well.
        folder.walkBottomUp().onEnter { it != tempFolder }.forEach { file ->
            val path = file.relativeTo(folder).invariantSeparatorsPath
            when {
                file == folder || file == tempFolder || path == INDEX_NAME || path in paths -> {}
                file.isDirectory -> if (file.list().isNullOrEmpty()) file.delete()
                file.delete() -> deleted++
                else -> logError("Cannot delete $path", null)
            }
        }
        return deleted
    }

    private fun readIndex(): MirrorIndex {
        if (!indexFile.exists()) return MirrorIndex()
        return try {
            json.decodeFromString<MirrorIndex>(indexFile.readText()).takeIf { it.formatVersion == 1 }
        }
        catch (e: Exception) {
            logError("Cannot read $INDEX_NAME, copying everything again", e)
            null
        } ?: MirrorIndex()
    }

    private fun writeIndex(files: Map<String, MirroredFile>) {
        writeAtomically(indexFile, json.encodeToString(MirrorIndex.serializer(), MirrorIndex(files = files)))
    }

    companion object {
        const val INDEX_NAME = "index.json"
        private const val TEMP_FOLDER_NAME = ".incoming"
    }
}
