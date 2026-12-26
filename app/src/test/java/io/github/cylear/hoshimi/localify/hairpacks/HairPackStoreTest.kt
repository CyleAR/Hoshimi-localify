package io.github.cylear.hoshimi.localify.hairpacks

import io.github.cylear.hoshimi.localify.hairpacks.HairPackTestData.assertError
import io.github.cylear.hoshimi.localify.hairpacks.HairPackTestData.catalog
import io.github.cylear.hoshimi.localify.hairpacks.HairPackTestData.chibiJson
import io.github.cylear.hoshimi.localify.hairpacks.HairPackTestData.chibiPack
import io.github.cylear.hoshimi.localify.hairpacks.HairPackTestData.model
import io.github.cylear.hoshimi.localify.hairpacks.HairPackTestData.modelJson
import io.github.cylear.hoshimi.localify.hairpacks.HairPackTestData.outfitPack
import io.github.cylear.hoshimi.localify.hairpacks.HairPackTestData.packJson
import io.github.cylear.hoshimi.localify.hairpacks.HairPackTestData.reader
import io.github.cylear.hoshimi.localify.hairpacks.HairPackTestData.sha256
import io.github.cylear.hoshimi.localify.hairpacks.HairPackTestData.simplePack
import io.github.cylear.hoshimi.localify.hairpacks.HairPackTestData.zip
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File


class HairPackStoreTest {
    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var root: File
    private lateinit var store: HairPackStore

    @Before
    fun setUp() {
        root = File(temp.root, "hair_packs")
        store = HairPackStore(root)
    }

    private fun stage(zip: ByteArray) = store.stage(zip.inputStream(), reader())
    private fun installResult(zip: ByteArray) = store.install(stage(zip), catalog)
    private fun install(zip: ByteArray): InstalledHairPack = installResult(zip).pack
    private fun folders() = root.listFiles { f -> f.isDirectory }!!.map { it.name }

    @Test
    fun newPacksAreInstalledOffAndSurviveAReload() {
        val pack = install(simplePack())
        assertFalse(pack.enabled)
        assertNull(pack.target)
        assertEquals(listOf(pack), HairPackStore(root).packs())
        assertArrayEquals(model("pack main"), store.file(pack, pack.mainModel.file).readBytes())
        assertEquals(listOf(pack.dir), folders())
    }

    @Test
    fun failedAndDiscardedImportsLeaveNothingBehind() {
        assertError(HairPackError.DAMAGED_ZIP) { stage(simplePack().copyOf(200)) }
        store.discard(stage(simplePack()))
        assertTrue(folders().isEmpty())
        assertTrue(store.packs().isEmpty())
    }

    @Test
    fun leftoversAreRemovedByTheNextImport() {
        val first = install(simplePack())
        File(root, "import-old.tmp").mkdirs()
        val second = install(simplePack("other"))
        assertEquals(setOf(first.dir, second.dir), folders().toSet())
    }

    @Test
    fun rejectsAModelInstalledWithAnotherPack() {
        install(simplePack("first", content = "same"))
        assertError(HairPackError.MODEL_IN_OTHER_PACK, "Name main", "Pack first") {
            stage(simplePack("second", content = "same"))
        }
        // The same pack again is a replacement, not a second copy.
        install(simplePack("first", content = "same"))
        assertEquals(1, store.packs().size)
    }

    @Test
    fun replacingKeepsValidAssignments() {
        val old = install(simplePack())
        store.assign("pack", "tst-hair-10", HairPackRules.defaultSlots(old, "tst-hair-10", catalog), catalog)
        store.setEnabled("pack", true, catalog)

        val new = install(simplePack(content = "v2", accessories = 1, name = "New"))
        assertEquals("New", new.name)
        assertTrue(new.enabled)
        assertEquals(mapOf("tst-hair-10" to "main", "tst-hair-11" to "acc-1"), new.slots)
        assertEquals(listOf(new.dir), folders())

        val otherMain = install(simplePack(content = "v3", mainId = "other"))
        assertFalse(otherMain.enabled)
        assertNull(otherMain.target)
    }

    @Test
    fun enablingNeedsAFreeTarget() {
        install(simplePack("a"))
        install(simplePack("b"))
        assertError(HairPackError.NO_TARGET) { store.setEnabled("a", true, catalog) }

        store.assign("a", "tst-hair-00", mapOf("tst-hair-00" to "main"), catalog)
        store.assign("b", "tst-hair-00", mapOf("tst-hair-00" to "acc-1"), catalog)
        store.setEnabled("a", true, catalog)
        assertError(HairPackError.TARGET_IN_USE, "tst-hair-00", "Pack a") { store.setEnabled("b", true, catalog) }
        assertFalse(store.packs().first { it.id == "b" }.enabled)

        store.setEnabled("a", false, catalog)
        store.setEnabled("b", true, catalog)
        assertTrue(store.packs().first { it.id == "b" }.enabled)
    }

    @Test
    fun changingToATakenTargetSwitchesThePackOff() {
        install(simplePack("a"))
        install(simplePack("b"))
        store.assign("a", "tst-hair-00", mapOf("tst-hair-00" to "main"), catalog)
        store.assign("b", "tst-cost-00", mapOf("tst-cost-00" to "main"), catalog)
        store.setEnabled("a", true, catalog)
        store.setEnabled("b", true, catalog)

        val conflict = store.assign("b", "tst-hair-00", mapOf("tst-hair-00" to "main"), catalog)
        assertEquals("a", conflict?.pack?.id)
        val b = store.packs().first { it.id == "b" }
        assertFalse(b.enabled)
        assertEquals("tst-hair-00", b.target)
        assertError(HairPackError.BAD_ASSIGNMENT) {
            store.assign("b", "tst-hair-11", mapOf("tst-hair-11" to "main"), catalog)
        }
    }

    @Test
    fun removeDeletesThePack() {
        install(simplePack("a"))
        val b = install(simplePack("b"))
        store.remove("a")
        assertEquals(listOf(b), store.packs())
        assertEquals(listOf(b.dir), folders())
        assertError(HairPackError.PACK_NOT_FOUND) { store.setEnabled("a", false, catalog) }
    }

    @Test
    fun readsAnIndexSavedByThePreviousVersion() {
        val main = model("old main")
        val dir = "pack-old"
        File(root, dir).mkdirs()
        File(File(root, dir), "main.unity3d").writeBytes(main)
        File(root, "index.json").writeText(
            """{"formatVersion":1,"packs":[{"id":"old","name":"Old","character":"tst","dir":"$dir",""" +
            """"models":[{"id":"main","name":"Main","role":"main","file":{"name":"main.unity3d",""" +
            """"sha256":"${sha256(main)}","size":${main.size}}}],"enabled":true,""" +
            """"target":"tst-hair-00","slots":{"tst-hair-00":"main"}}]}"""
        )
        val pack = store.packs().single()
        assertEquals("old", pack.id)
        assertEquals(HairPackType.HAIR, pack.type)
        assertFalse(pack.isOutfit)
        assertNull(pack.chibi)
        assertFalse(pack.hasChibi)
        assertTrue(pack.enabled)
        assertEquals("tst-hair-00", pack.target)
        assertEquals(mapOf("tst-hair-00" to "main"), pack.slots)
        assertArrayEquals(main, store.file(pack, pack.mainModel.file).readBytes())
        assertTrue(HairPackRules.isValid(pack, pack.target, pack.slots, catalog))

        // The old pack can be replaced and keeps its assignment.
        val replacement = install(simplePack("old", content = "new", name = "New"))
        assertEquals("New", replacement.name)
        assertTrue(replacement.enabled)
        assertEquals(mapOf("tst-hair-00" to "main"), replacement.slots)
    }

    @Test
    fun readsAnIndexWithAChibiAndAnOutfitSavedByThePreviousVersion() {
        fun file(name: String) = """{"name":"$name","sha256":"${sha256(name.toByteArray())}","size":10}"""
        root.mkdirs()
        File(root, "index.json").writeText(
            """{"formatVersion":1,"packs":[{"id":"h","name":"H","author":null,"character":"tst","dir":"h-1",""" +
            """"models":[{"id":"main","name":"Main","role":"main","file":${file("main")},"icon":null}],"enabled":true,""" +
            """"target":"tst-hair-00","slots":{"tst-hair-00":"main"},"type":"hair","chibi":{"target":"tst-hair-00",""" +
            """"texture":${file("t")},"atlas":${file("a")},"skeleton":${file("s")}}},""" +
            """{"id":"o","name":"O","author":null,"character":"tst","dir":"o-1",""" +
            """"models":[{"id":"body","name":"Body","role":"body","file":${file("body")},"icon":null}],"enabled":true,""" +
            """"target":"tst-cos-01","slots":{},"type":"outfit","chibi":null}]}"""
        )
        assertFalse(store.reconcile(catalog))
        val (hair, outfit) = store.packs()
        assertTrue(hair.enabled && hair.isChibiActive())
        assertTrue(outfit.enabled && !outfit.hasChibi)
        assertEquals(5, HairPackFileList.build(store.packs(), catalog) { _, _ -> "x" }.files.size)

        // A new version with a chibi replaces the outfit pack and keeps its outfit.
        val replaced = install(outfitPack("o", chibi = true))
        assertTrue(replaced.enabled && replaced.hasChibi)
        assertEquals("tst-cos-01", replaced.target)
        assertEquals(replaced, HairPackStore(root).packs().last())
    }

    @Test
    fun duplicateOutfitChibiContentIsReportedWithThePackName() {
        install(outfitPack("a", chibi = true))
        val other = zip(
            "pack.json" to packJson(modelJson("body", "body"), id = "b", version = 2, type = "outfit",
                chibi = chibiJson(target = null)).toByteArray(),
            "models/body.unity3d" to model("b body"),
            "chibi/tex.unity3d" to model("b tex"),
            "chibi/atlas.unity3d" to model("a chibi atlas"),
            "chibi/skel.unity3d" to model("b skel")
        )
        assertError(HairPackError.MODEL_IN_OTHER_PACK, "Pack b", "Pack a") { stage(other) }
    }

    @Test
    fun installsAndAssignsAChibiPack() {
        val installed = install(chibiPack("a", content = "one"))
        assertTrue(installed.hasChibi)
        assertEquals("tst-hair-00", installed.chibi!!.target)
        assertFalse(installed.isChibiActive())
        assertFalse(installed.isChibiActive("tst-hair-10"))
        assertArrayEquals(model("one chibi texture"), store.file(installed, installed.chibi!!.texture).readBytes())
        assertArrayEquals(model("one chibi atlas"), store.file(installed, installed.chibi!!.atlas).readBytes())
        assertArrayEquals(model("one chibi skeleton"), store.file(installed, installed.chibi!!.skeleton).readBytes())

        store.assign("a", "tst-hair-00", mapOf("tst-hair-00" to "main"), catalog)
        store.setEnabled("a", true, catalog)
        var pack = store.packs().single()
        assertTrue(pack.isChibiActive(pack.target))
        assertTrue(pack.isChibiActive("tst-hair-00"))
        assertFalse(pack.isChibiActive("tst-hair-10"))
        assertFalse(pack.isChibiActive(null))

        // Choosing another hair leaves the chibi inactive.
        store.assign("a", "tst-hair-10", mapOf("tst-hair-10" to "main"), catalog)
        pack = store.packs().single()
        assertFalse(pack.isChibiActive(pack.target))
        assertEquals("tst-hair-00", pack.chibi!!.target)

        // The chibi is saved with the pack and survives a reload.
        assertEquals(pack, HairPackStore(root).packs().single())
    }

    @Test
    fun duplicateChibiContentIsRejectedAcrossPacks() {
        fun pack(id: String, main: String, chibi: String, part: String = "tex") = zip(
            "pack.json" to packJson(modelJson("main", "main"), id = id, name = "Pack $id",
                version = 2, type = "hair", chibi = chibiJson()).toByteArray(),
            "models/main.unity3d" to model(main),
            "chibi/tex.unity3d" to model(if (part == "tex") chibi else "$id tex"),
            "chibi/atlas.unity3d" to model(if (part == "atlas") chibi else "$id atlas"),
            "chibi/skel.unity3d" to model(if (part == "skel") chibi else "$id skel")
        )
        install(pack("a", "a main", "shared"))
        assertError(HairPackError.MODEL_IN_OTHER_PACK, "tst-hair-00", "Pack a") {
            stage(pack("b", "b main", "shared"))
        }
        // The same chibi content in a different chibi file is rejected too.
        assertError(HairPackError.MODEL_IN_OTHER_PACK, "tst-hair-00", "Pack a") {
            stage(pack("c", "c main", "shared", part = "atlas"))
        }
        assertError(HairPackError.MODEL_IN_OTHER_PACK, "tst-hair-00", "Pack a") {
            stage(pack("d", "d main", "shared", part = "skel"))
        }
    }

    @Test
    fun installsAndAssignsOutfitPacks() {
        val installed = install(outfitPack("o", content = "o"))
        assertTrue(installed.isOutfit)
        assertNull(installed.target)
        assertFalse(installed.enabled)
        assertEquals(HairModelRole.BODY, installed.mainModel.role)
        assertEquals(listOf(HairModelRole.BODY, HairModelRole.HAIR), installed.models.map { it.role })
        assertArrayEquals(model("o body"), store.file(installed, installed.mainModel.file).readBytes())
        assertArrayEquals(model("o hair"), store.file(installed, installed.models[1].file).readBytes())

        assertError(HairPackError.BAD_ASSIGNMENT) { store.assign("o", "tst-hair-00", mapOf("tst-hair-00" to "body"), catalog) }
        assertError(HairPackError.BAD_ASSIGNMENT) { store.assign("o", "abc-cos-00", emptyMap(), catalog) }
        assertNull(store.assign("o", "tst-cos-00", emptyMap(), catalog))
        store.setEnabled("o", true, catalog)

        var pack = store.packs().single()
        assertTrue(pack.enabled)
        assertEquals("tst-cos-00", pack.target)
        assertTrue(pack.slots.isEmpty())
        assertTrue(pack.isHairLeftOut(catalog))
        assertFalse(pack.isBodyShared(catalog))

        store.assign("o", "tst-cos-01", emptyMap(), catalog)
        pack = store.packs().single()
        assertEquals("tst-cos-01", pack.target)
        assertFalse(pack.isHairLeftOut(catalog))
        assertTrue(pack.isBodyShared(catalog))
        assertEquals(pack, HairPackStore(root).packs().single())
    }

    @Test
    fun outfitAndHairPacksConflictOnGameFiles() {
        install(simplePack("a", accessories = 0))
        store.assign("a", "tst-hair-20", mapOf("tst-hair-20" to "main"), catalog)
        store.setEnabled("a", true, catalog)

        install(outfitPack("o", content = "o"))
        // cos-02 owns hair-20, so the outfit would replace the same hair file as pack a.
        store.assign("o", "tst-cos-02", emptyMap(), catalog)
        assertError(HairPackError.TARGET_IN_USE, "tst-hair-20", "Pack a") { store.setEnabled("o", true, catalog) }

        // cos-00 has a shared hair, so its hair is left out and does not conflict with pack a.
        store.assign("o", "tst-cos-00", emptyMap(), catalog)
        store.setEnabled("o", true, catalog)
        val conflict = HairPackRules.findConflict(
            store.packs().first { it.id == "o" }.copy(target = "tst-cos-02"),
            store.packs(),
            catalog
        )
        assertEquals("tst-hair-20", conflict?.asset)
        assertEquals("a", conflict?.pack?.id)
    }

    @Test
    fun outfitsSharingABodyConflict() {
        install(outfitPack("first", content = "first"))
        store.assign("first", "tst-cos-02", emptyMap(), catalog)
        store.setEnabled("first", true, catalog)

        install(outfitPack("second", content = "second"))
        store.assign("second", "tst-cos-03", emptyMap(), catalog)
        assertError(HairPackError.TARGET_IN_USE, "tst-cost-00", "Pack first") {
            store.setEnabled("second", true, catalog)
        }
        assertFalse(store.packs().first { it.id == "second" }.enabled)
    }

    @Test
    fun anUnreadableIndexIsReset() {
        install(simplePack())
        assertFalse(store.resetIfUnreadable())
        File(root, "index.json").writeText("{broken")
        assertTrue(store.resetIfUnreadable())
        assertTrue(store.packs().isEmpty())
        install(simplePack())
    }

    @Test
    fun reconcileClearsAssignmentsThatAreNoLongerValid() {
        val withTarget = HairCatalog.parse(
            """{"formatVersion":1,"characters":[{"code":"tst"}],
               "hairs":[{"asset":"tst-hair-00","character":"tst","kind":"style"}]}"""
        )
        val withoutTarget = HairCatalog.parse(
            """{"formatVersion":1,"characters":[{"code":"tst"}],"hairs":[]}"""
        )
        install(simplePack("a"))
        store.assign("a", "tst-hair-00", mapOf("tst-hair-00" to "main"), withTarget)
        store.setEnabled("a", true, withTarget)

        assertTrue(store.reconcile(withoutTarget))
        val checked = store.packs().single()
        assertEquals("a", checked.id)
        assertFalse(checked.enabled)
        assertNull(checked.target)
        assertTrue(checked.slots.isEmpty())
        assertTrue(File(root, checked.dir).isDirectory)
        assertEquals(listOf(checked), HairPackStore(root).packs())
        assertFalse(store.reconcile(withoutTarget))
    }

    @Test
    fun reconcileSwitchesOffLaterConflictingPacksAndKeepsTheirAssignment() {
        val oldCatalog = HairCatalog.parse(
            """{"formatVersion":1,"characters":[{"code":"tst"}],
               "hairs":[{"asset":"tst-hair-00","character":"tst","kind":"style"},
                        {"asset":"tst-hair-10","character":"tst","kind":"style"}],
               "outfits":[
                {"id":"tst-cos-00","character":"tst","body":"tst-cost-00","hair":"tst-hair-00","icon":"tst-cos-00"},
                {"id":"tst-cos-01","character":"tst","body":"tst-cost-01","hair":"tst-hair-10","icon":"tst-cos-01"}
               ]}"""
        )
        val newCatalog = HairCatalog.parse(
            """{"formatVersion":1,"characters":[{"code":"tst"}],
               "hairs":[{"asset":"tst-hair-00","character":"tst","kind":"style"},
                        {"asset":"tst-hair-10","character":"tst","kind":"style"}],
               "outfits":[
                {"id":"tst-cos-00","character":"tst","body":"tst-cost-00","hair":"tst-hair-00","icon":"tst-cos-00"},
                {"id":"tst-cos-01","character":"tst","body":"tst-cost-00","hair":"tst-hair-10","icon":"tst-cos-01"}
               ]}"""
        )
        install(outfitPack("a", content = "a"))
        install(outfitPack("b", content = "b"))
        store.assign("a", "tst-cos-00", emptyMap(), oldCatalog)
        store.assign("b", "tst-cos-01", emptyMap(), oldCatalog)
        store.setEnabled("a", true, oldCatalog)
        store.setEnabled("b", true, oldCatalog)

        assertTrue(store.reconcile(newCatalog))
        val packs = store.packs()
        assertTrue(packs.first { it.id == "a" }.enabled)
        val b = packs.first { it.id == "b" }
        assertFalse(b.enabled)
        assertEquals("tst-cos-01", b.target)
        assertTrue(b.slots.isEmpty())
        assertEquals(packs, HairPackStore(root).packs())
        assertFalse(store.reconcile(newCatalog))
    }

    @Test
    fun reconcileForLaunchUsesCleanedPacksWhenSavingFails() {
        install(simplePack("a"))
        store.assign("a", "tst-hair-10", mapOf("tst-hair-10" to "main"), catalog)
        store.setEnabled("a", true, catalog)
        val changed = HairCatalog.parse("""{"formatVersion":1,"characters":[{"code":"tst"}],"hairs":[]}""")
        // Make writing the index fail.
        File(root, "index.json.tmp").mkdirs()

        val packs = store.reconcileForLaunch(changed)
        val cleaned = packs.single()
        assertEquals("a", cleaned.id)
        assertFalse(cleaned.enabled)
        assertNull(cleaned.target)
        assertTrue(cleaned.slots.isEmpty())

        // The old state is still on disk, but the cleaned packs were used for the list.
        val onDisk = store.packs().single()
        assertTrue(onDisk.enabled)
        assertEquals("tst-hair-10", onDisk.target)
        assertTrue(HairPackFileList.build(packs, changed) { _, _ -> "content://authority/x" }.files.isEmpty())
        assertEquals(packs, HairPackStore(root).reconcileForLaunch(changed))
    }

    @Test
    fun replacingWithAnInvalidAssignmentSwitchesThePackOff() {
        install(simplePack("a"))
        store.assign("a", "tst-hair-00", mapOf("tst-hair-00" to "main"), catalog)
        store.setEnabled("a", true, catalog)
        val changed = HairCatalog.parse("""{"formatVersion":1,"characters":[{"code":"tst"}],"hairs":[]}""")

        val result = store.install(stage(simplePack("a", content = "v2", name = "New")), changed)
        assertFalse(result.pack.enabled)
        assertNull(result.pack.target)
        assertTrue(result.pack.slots.isEmpty())
        assertNull(result.conflict)
        assertEquals(listOf(result.pack), store.packs())
    }

    @Test
    fun replacingWithAConflictingAssignmentSwitchesThePackOffAndReportsIt() {
        val oldCatalog = HairCatalog.parse(
            """{"formatVersion":1,"characters":[{"code":"tst"}],
               "hairs":[{"asset":"tst-hair-00","character":"tst","kind":"style"},
                        {"asset":"tst-hair-10","character":"tst","kind":"style"}],
               "outfits":[
                {"id":"tst-cos-00","character":"tst","body":"tst-cost-00","hair":"tst-hair-00","icon":"tst-cos-00"},
                {"id":"tst-cos-01","character":"tst","body":"tst-cost-01","hair":"tst-hair-10","icon":"tst-cos-01"}
               ]}"""
        )
        val newCatalog = HairCatalog.parse(
            """{"formatVersion":1,"characters":[{"code":"tst"}],
               "hairs":[{"asset":"tst-hair-00","character":"tst","kind":"style"},
                        {"asset":"tst-hair-10","character":"tst","kind":"style"}],
               "outfits":[
                {"id":"tst-cos-00","character":"tst","body":"tst-cost-00","hair":"tst-hair-00","icon":"tst-cos-00"},
                {"id":"tst-cos-01","character":"tst","body":"tst-cost-00","hair":"tst-hair-10","icon":"tst-cos-01"}
               ]}"""
        )
        install(outfitPack("a", content = "a"))
        install(outfitPack("b", content = "b"))
        store.assign("a", "tst-cos-00", emptyMap(), oldCatalog)
        store.assign("b", "tst-cos-01", emptyMap(), oldCatalog)
        store.setEnabled("a", true, oldCatalog)
        store.setEnabled("b", true, oldCatalog)

        val result = store.install(stage(outfitPack("b", content = "v2", name = "New B")), newCatalog)
        assertEquals("a", result.conflict?.pack?.id)
        assertEquals("tst-cost-00", result.conflict?.asset)
        assertFalse(result.pack.enabled)
        assertEquals("tst-cos-01", result.pack.target)
        assertTrue(result.pack.slots.isEmpty())
        assertEquals(result.pack, store.packs().first { it.id == "b" })
        assertTrue(store.packs().first { it.id == "a" }.enabled)
    }
}
