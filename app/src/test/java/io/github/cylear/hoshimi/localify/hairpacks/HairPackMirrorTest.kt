package io.github.cylear.hoshimi.localify.hairpacks

import io.github.cylear.hoshimi.localify.hairpacks.HairPackTestData.sha256
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException


class HairPackMirrorTest {
    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var folder: File
    private val sources = HashMap<String, ByteArray>()
    private val opened = ArrayList<String>()
    private val errors = ArrayList<String>()

    private val pathA = "mdl_chr_a_hair.unity3d"
    private val pathB = "mdl_chr_b_hair.unity3d"
    private val iconA = "icons/img_hair_thumb_a.png"

    @Before
    fun setUp() {
        folder = File(temp.root, "hoshimi-local/models")
    }

    /** Lists [content] at [path]; the "URI" is the path plus the content. */
    private fun entry(path: String, content: String): HairPackFileEntry {
        val data = content.toByteArray()
        sources["$path=$content"] = data
        return HairPackFileEntry(path, sha256(data), data.size.toLong(), "$path=$content")
    }

    private fun apply(vararg entries: HairPackFileEntry): HairPackMirror.Result {
        opened.clear()
        errors.clear()
        return HairPackMirror(
            folder,
            open = { opened += it; (sources[it] ?: throw IOException("missing")).inputStream() },
            logError = { message, _ -> errors += message }
        ).apply(HairPackFileList(files = entries.toList()))
    }

    private fun contents(): Map<String, String> = folder.walk().filter { it.isFile && it.name != HairPackMirror.INDEX_NAME }
        .associate { it.relativeTo(folder).invariantSeparatorsPath to it.readText() }

    @Test
    fun copiesOnlyWhatChanged() {
        assertEquals(HairPackMirror.Result(3, 0, 0, 0), apply(entry(pathA, "one"), entry(iconA, "icon"), entry(pathB, "two")))
        assertEquals(mapOf(pathA to "one", iconA to "icon", pathB to "two"), contents())

        assertEquals(HairPackMirror.Result(0, 3, 0, 0), apply(entry(pathA, "one"), entry(iconA, "icon"), entry(pathB, "two")))
        assertTrue(opened.isEmpty())

        apply(entry(pathA, "ONE"), entry(iconA, "icon"), entry(pathB, "two"))
        assertEquals(listOf("$pathA=ONE"), opened)
        assertEquals(mapOf(pathA to "ONE", iconA to "icon", pathB to "two"), contents())
    }

    @Test
    fun deletesEverythingThatIsNotListed() {
        apply(entry(pathA, "one"), entry(iconA, "icon"))
        File(folder, "old_hair.unity3d").writeText("from an older version")
        File(folder, ".incoming").mkdirs()
        File(folder, ".incoming/0.tmp").writeText("interrupted")

        apply(entry(pathA, "one"))
        assertEquals(mapOf(pathA to "one"), contents())
        assertFalse(File(folder, "icons").exists())

        assertEquals(HairPackMirror.Result(0, 0, 1, 0), apply())
        assertTrue(contents().isEmpty())
    }

    @Test
    fun filesWithWrongSizeOrHashAreNotInstalled() {
        val good = entry(pathA, "good")
        for (bad in listOf(good.copy(size = 3), good.copy(size = 5), good.copy(sha256 = "0".repeat(64)), good.copy(uri = "none"))) {
            val result = apply(bad, entry(pathB, "two"))
            assertEquals(1, result.failed)
            assertEquals(1, errors.size)
            assertEquals(mapOf(pathB to "two"), contents())
        }
        // The next start tries again.
        assertEquals(0, apply(good, entry(pathB, "two")).failed)
        assertEquals(mapOf(pathA to "good", pathB to "two"), contents())
    }

    @Test
    fun aFailedSwapNeverLeavesTheSameModelTwice() {
        apply(entry(pathA, "one"), entry(pathB, "two"))
        val swappedA = entry(pathA, "two")
        sources.remove("$pathA=two")
        apply(swappedA, entry(pathB, "one"))
        assertEquals(mapOf(pathB to "one"), contents())
    }

    @Test
    fun repairsDamagedFilesAndIndex() {
        apply(entry(pathA, "one"), entry(pathB, "two"))
        File(folder, pathA).delete()
        File(folder, pathB).writeText("cut")
        File(folder, pathB).appendText("longer")
        assertEquals(2, apply(entry(pathA, "one"), entry(pathB, "two")).copied)

        File(folder, HairPackMirror.INDEX_NAME).writeText("{broken")
        assertEquals(2, apply(entry(pathA, "one"), entry(pathB, "two")).copied)
        assertEquals(mapOf(pathA to "one", pathB to "two"), contents())
    }

    private val chibiAsset = "tst-hair-00"
    private val chibiPaths = listOf(
        "spi_sd_chr_hair_${chibiAsset}.unity3d",
        "spi_sd_chr_hair_${chibiAsset}.atlas.unity3d",
        "spi_sd_chr_hair_${chibiAsset}.skl.unity3d"
    )

    private fun chibi(content: String) = chibiPaths.map { entry(it, "$content $it") }

    @Test
    fun chibiFilesAreInstalledAndKeptTogether() {
        val trio = chibi("old")
        assertEquals(HairPackMirror.Result(4, 0, 0, 0), apply(entry(pathA, "a"), *trio.toTypedArray()))
        val expected = mapOf(pathA to "a") + chibiPaths.zip(trio).associate { (path, e) -> path to e.uri.substringAfter("=") }
        assertEquals(expected, contents())
        assertEquals(HairPackMirror.Result(0, 4, 0, 0), apply(entry(pathA, "a"), *trio.toTypedArray()))

        // One damaged file means the whole trio is copied again.
        File(folder, chibiPaths[1]).writeText("damaged")
        assertEquals(HairPackMirror.Result(3, 1, 3, 0), apply(entry(pathA, "a"), *trio.toTypedArray()))
        assertEquals(expected, contents())
    }

    @Test
    fun failedChibiCopyLeavesNoneOfTheThree() {
        apply(entry(pathA, "a"), *chibi("old").toTypedArray())
        val next = chibi("new")
        // The atlas copy fails after the texture was already copied to temporary storage.
        sources.remove("${chibiPaths[1]}=${next[1].uri.substringAfter("=")}")
        val result = apply(entry(pathA, "a"), *next.toTypedArray())
        assertEquals(HairPackMirror.Result(0, 1, 3, 3), result)
        assertEquals(mapOf(pathA to "a"), contents())
        assertTrue(errors.any { it.contains(chibiPaths[1]) })

        // The next start copies all three correctly.
        assertEquals(HairPackMirror.Result(3, 1, 0, 0), apply(entry(pathA, "a"), *chibi("good").toTypedArray()))
        assertEquals(setOf(pathA) + chibiPaths, contents().keys)

        // A fresh trio that fails to copy is not installed at all.
        apply()
        val bad = chibi("bad")
        sources.remove("${chibiPaths[0]}=${bad[0].uri.substringAfter("=")}")
        assertEquals(HairPackMirror.Result(0, 0, 0, 3), apply(*bad.toTypedArray()))
        assertTrue(contents().isEmpty())
    }

    @Test
    fun aCrashHalfwayThroughChibiFilesIsCleanedUpOnTheNextStart() {
        apply(entry(pathA, "a"), *chibi("old").toTypedArray())
        // Simulate a previous process that died after removing the old entries from the index
        // and leaving one new chibi file on disk.
        File(folder, HairPackMirror.INDEX_NAME).writeText("""{"formatVersion":1,"files":{}}""")
        File(folder, chibiPaths[0]).writeText("half written")
        val broken = chibi("new")
        sources.remove("${chibiPaths[2]}=${broken[2].uri.substringAfter("=")}")
        // pathA is listed and still matches neither index nor... it is copied again from source.
        val result = apply(entry(pathA, "a"), *broken.toTypedArray())
        assertEquals(1, result.copied)
        assertEquals(3, result.failed)
        for (path in chibiPaths) assertFalse(path, File(folder, path).exists())
        assertEquals(mapOf(pathA to "a"), contents())
    }

    @Test
    fun anIncompleteChibiListRemovesTheOldChibiFiles() {
        apply(entry(pathA, "a"), *chibi("old").toTypedArray())
        val partial = chibiPaths.take(2).map { entry(it, "new $it") }
        opened.clear()
        errors.clear()
        val result = HairPackMirror(
            folder,
            open = { opened += it; (sources[it] ?: throw IOException("missing")).inputStream() },
            logError = { message, _ -> errors += message }
        ).apply(HairPackFileList(files = partial))
        assertEquals(HairPackMirror.Result(0, 0, 4, 2), result)
        assertTrue(contents().isEmpty())
        for (path in chibiPaths) assertFalse(path, File(folder, path).exists())
    }

    @Test
    fun outfitAndHairChibiOfTheSameAssetAreSeparate() {
        val hair = chibi("hair")
        val outfitPaths = chibiPaths.map { it.replace("_hair_", "_cos_") }
        val outfit = outfitPaths.map { entry(it, "outfit $it") }
        assertEquals(HairPackMirror.Result(6, 0, 0, 0), apply(*(hair + outfit).toTypedArray()))

        // A failing file removes the three outfit files and leaves the hair's.
        val next = outfitPaths.map { entry(it, "next $it") }
        sources.remove(next[2].uri)
        assertEquals(HairPackMirror.Result(0, 3, 3, 3), apply(*(hair + next).toTypedArray()))
        assertEquals(chibiPaths.toSet(), contents().keys)
    }

    @Test
    fun emptyListDoesNotCreateFolder() {
        assertFalse(folder.parentFile!!.exists())
        val result = apply()
        assertEquals(HairPackMirror.Result(0, 0, 0, 0), result)
        assertFalse(folder.parentFile!!.exists())
    }
}
