package io.github.cylear.hoshimi.localify.hairpacks

import io.github.cylear.hoshimi.localify.hairpacks.HairPackTestData.catalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File


class HairCatalogTest {
    @Test
    fun targetsListStylesBeforeCostumesWithoutAccessories() {
        assertEquals(
            listOf("tst-hair-00", "tst-hair-10", "tst-hair-20", "tst-hair-30", "tst-hair-31", "tst-cost-00", "tst-hair-21"),
            catalog.targets("tst").map { it.asset }
        )
        assertNull(catalog.target("tst", "tst-hair-11"))
        assertNull(catalog.target("tst", "abc-hair-00"))
        assertNotNull(catalog.target("tst", "tst-cost-00"))
    }

    @Test
    fun labelsFallBackAndShowTheAssetForRepeatedNames() {
        assertEquals("Fancy", catalog.label("tst-hair-10"))
        assertEquals("Same (tst-hair-20)", catalog.label("tst-hair-20"))
        assertEquals("Same (tst-hair-21)", catalog.label("tst-hair-21"))
        assertEquals("日本語", catalog.label("tst-hair-30"))
        assertEquals("tst-hair-31", catalog.label("tst-hair-31"))
        // The same name for another character is not a repeat.
        assertEquals("Plain", catalog.label("tst-hair-00"))
        assertEquals("エー", catalog.characterName("abc"))
    }

    @Test
    fun outfitsAreListedAndLookedUpPerCharacter() {
        assertEquals(listOf("tst-cos-00", "tst-cos-01", "tst-cos-02", "tst-cos-03", "tst-cos-04", "tst-cos-05"),
            catalog.outfits("tst").map { it.id })
        assertEquals(listOf("abc-cos-00"), catalog.outfits("abc").map { it.id })
        assertTrue(catalog.outfits("xxx").isEmpty())
        assertEquals("Shared", catalog.outfit("tst", "tst-cos-00")?.nameEn)
        assertTrue(catalog.outfit("tst", "tst-cos-00")!!.hairShared)
        assertTrue(catalog.outfit("tst", "tst-cos-01")!!.bodyShared)
        assertFalse(catalog.outfit("tst", "tst-cos-02")!!.bodyShared)
        assertFalse(catalog.outfit("tst", "tst-cos-02")!!.hairShared)
        assertNull(catalog.outfit("tst", "abc-cos-00"))
        assertNull(catalog.outfit("tst", "tst-hair-00"))
        assertNull(catalog.outfit("tst", null))
    }

    @Test
    fun outfitChibiFallsBackToTheBodyAsset() {
        fun chibi(character: String, id: String) = catalog.outfit(character, id)!!
        assertEquals("tst-cost-00", chibi("tst", "tst-cos-00").chibiAsset)
        assertTrue(catalog.isChibiShared(chibi("tst", "tst-cos-00")))
        assertEquals("tst-sd-01", chibi("tst", "tst-cos-01").chibiAsset)
        assertFalse(catalog.isChibiShared(chibi("tst", "tst-cos-01")))
        // Shared with an outfit of another character that has its own body.
        assertEquals("tst-sd-02", chibi("tst", "tst-cos-02").chibiAsset)
        assertTrue(catalog.isChibiShared(chibi("tst", "tst-cos-02")))
        assertTrue(catalog.isChibiShared(chibi("abc", "abc-cos-00")))
    }

    @Test
    fun outfitLabelsFallBackAndShowTheIdForRepeatedNames() {
        assertEquals("Shared", catalog.label("tst-cos-00"))
        assertEquals("Dup (tst-cos-02)", catalog.label("tst-cos-02"))
        assertEquals("Dup (tst-cos-03)", catalog.label("tst-cos-03"))
        assertEquals("日本語", catalog.label("tst-cos-04"))
        assertEquals("tst-cos-05", catalog.label("tst-cos-05"))
    }

    @Test
    fun catalogWithoutOutfitsHasNoOutfits() {
        val old = HairCatalog.parse(
            """
            {"formatVersion":1,
             "characters":[{"code":"tst","nameEn":"Test","nameJa":""}],
             "hairs":[{"asset":"tst-hair-00","character":"tst","nameEn":"Plain","nameJa":"","kind":"style"}]}
            """
        )
        assertTrue(old.outfits("tst").isEmpty())
        assertNull(old.outfit("tst", "tst-cos-00"))
        assertEquals("Plain", old.label("tst-hair-00"))
    }

    @Test
    fun koreanNamesAreShownOnlyWhenAskedFor() {
        val text = File("src/main/assets/${HairCatalog.ASSET_FILE}").readText()
        val korean = HairCatalog.parse(text, korean = true)
        assertEquals("스위트 레이디 래빗", korean.label("cos-ai-anml-00"))
        assertEquals("Okuyama Sumire", HairCatalog.parse(text).characterName("smr"))
        // Without a Korean name the other names are used.
        assertEquals(HairCatalog.parse(text).characterName("lim"), korean.characterName("lim"))

        for (character in listOf("ai", "smr", "stm", "lim")) {
            val labels = korean.targets(character).map { korean.label(it.asset) }
            assertEquals(labels.size, labels.toSet().size)
            val outfits = korean.outfits(character).map { korean.label(it.id) }
            assertEquals(outfits.size, outfits.toSet().size)
        }
    }

    @Test
    fun shippedCatalogIsUsable() {
        val file = File("src/main/assets/${HairCatalog.ASSET_FILE}")
        val shipped = HairCatalog.parse(file.readText())
        assertTrue(shipped.hasCharacter("smr"))
        assertFalse(shipped.hasCharacter("zzz"))
        assertEquals(listOf("smr-hair-21", "smr-hair-22", "smr-hair-23"),
            shipped.accessories("smr-hair-20").map { it.asset })

        // Every asset must give paths that the game side accepts, and labels must be unambiguous.
        val assets = Regex("\"asset\": ?\"([^\"]*)\"").findAll(file.readText()).map { it.groupValues[1] }.toList()
        assertTrue(assets.size > 900)
        val entries = assets.flatMap { listOf(HairPackFileList.modelPath(it), HairPackFileList.iconPath(it)) }
            .map { HairPackFileEntry(it, "0".repeat(64), 1, "content://a/x") }
        val parsedTotal = entries.chunked(200).sumOf { chunk ->
            HairPackFileList.parse(HairPackFileList(files = chunk).toJson(), "a").files.size
        }
        assertEquals(entries.size, parsedTotal)
        val characters = assets.map { it.substringBefore('-') }.toSet()
        for (outfit in shipped.outfits("smr") + shipped.outfits("stm") + shipped.outfits("lim")) {
            val name = HairPackFileList.outfitChibiName(outfit.chibiAsset)
            assertEquals(name, HairPackFileList.chibiFile(HairPackFileList.chibiTexturePath(name))?.first)
        }
        assertEquals("stm-casl-00", shipped.outfit("lim", "cos-lim-casl-00")?.chibiAsset)
        assertEquals("smr-ggyt-01", shipped.outfit("smr", "cos-smr-ggyt-01")?.chibiAsset)
        assertEquals(listOf("cos-smr-buny-00", "cos-smr-buny-99"),
            shipped.outfits("smr").filter { shipped.isChibiShared(it) }.map { it.id })
        for (character in characters) {
            val labels = shipped.targets(character).map { shipped.label(it.asset) }
            assertEquals(labels.size, labels.toSet().size)
        }
    }
}
