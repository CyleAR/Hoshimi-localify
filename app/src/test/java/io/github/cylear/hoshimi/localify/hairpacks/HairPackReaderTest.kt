package io.github.cylear.hoshimi.localify.hairpacks

import io.github.cylear.hoshimi.localify.hairpacks.HairPackTestData.assertError
import io.github.cylear.hoshimi.localify.hairpacks.HairPackTestData.chibiJson
import io.github.cylear.hoshimi.localify.hairpacks.HairPackTestData.chibiPack
import io.github.cylear.hoshimi.localify.hairpacks.HairPackTestData.outfitPack
import io.github.cylear.hoshimi.localify.hairpacks.HairPackTestData.model
import io.github.cylear.hoshimi.localify.hairpacks.HairPackTestData.modelJson
import io.github.cylear.hoshimi.localify.hairpacks.HairPackTestData.packJson
import io.github.cylear.hoshimi.localify.hairpacks.HairPackTestData.png
import io.github.cylear.hoshimi.localify.hairpacks.HairPackTestData.reader
import io.github.cylear.hoshimi.localify.hairpacks.HairPackTestData.sha256
import io.github.cylear.hoshimi.localify.hairpacks.HairPackTestData.simplePack
import io.github.cylear.hoshimi.localify.hairpacks.HairPackTestData.zip
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File


class HairPackReaderTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun read(zip: ByteArray, reader: HairPackReader = reader()): StagedHairPack =
        reader.read(zip.inputStream(), temp.newFolder())

    /** pack.json plus one valid file for "models/main.unity3d". */
    private fun packWith(json: String, vararg more: Pair<String, ByteArray>) =
        zip("pack.json" to json.toByteArray(), "models/main.unity3d" to model("main"), *more)

    @Test
    fun readsAValidPack() {
        val staged = read(simplePack())
        val pack = staged.pack
        assertEquals("pack", pack.id)
        assertEquals("tst", pack.character)
        assertNull(pack.author)
        assertFalse(pack.enabled)
        assertNull(pack.target)
        assertEquals("main", pack.mainModel.id)
        assertEquals(listOf("acc-1", "acc-2"), pack.accessoryModels.map { it.id })
        assertEquals(sha256(model("pack main")), pack.mainModel.file.sha256)
        assertEquals(model("pack main").size.toLong(), pack.mainModel.file.size)
        assertArrayEquals(png(8, 8), File(staged.folder, pack.mainModel.icon!!.name).readBytes())
        assertEquals(setOf("main.unity3d", "main.png", "acc-1.unity3d", "acc-2.unity3d"),
            staged.folder.list()!!.toSet())
    }

    @Test
    fun acceptsFoldersAnyOrderAndUnknownFields() {
        val json = packJson(modelJson("main", "main")).replaceFirst("{", "{\"future\":[1,{}],")
        read(zip("models/" to ByteArray(0), "models/main.unity3d" to model("main"), "pack.json" to json.toByteArray()))
    }

    @Test
    fun rejectsFilesThatAreNotUsableZips() {
        assertError(HairPackError.NOT_A_ZIP) { read("not a zip".toByteArray()) }
        assertError(HairPackError.NOT_A_ZIP) { read(ByteArray(0)) }
        val valid = simplePack()
        assertError(HairPackError.DAMAGED_ZIP) { read(valid.copyOf(120)) }
    }

    @Test
    fun rejectsUnsafePaths() {
        for (path in listOf("../x", "models/../../x", "/etc/x", "models//x", "./x", "a\\..\\x", "C:/x", "a/\u0001")) {
            assertFalse(path, HairPackReader.isSafePath(path))
        }
        assertTrue(HairPackReader.isSafePath("models/some..name.unity3d"))
        val json = packJson(modelJson("main", "main"))
        assertError(HairPackError.UNSAFE_PATH, "../evil") { read(packWith(json, "../evil" to ByteArray(1))) }
        assertError(HairPackError.UNSAFE_PATH, "/evil") { read(packWith(json, "/evil" to ByteArray(1))) }
        assertError(HairPackError.UNSAFE_PATH, "../") { read(packWith(json, "../" to ByteArray(0))) }
    }

    @Test
    fun rejectsDuplicateEntriesAndFilesListedTwice() {
        // ZipOutputStream refuses duplicate names, so rename one afterwards.
        val duplicate = packWith(packJson(modelJson("main", "main")), "models/mai2.unity3d" to model("x"))
        val renamed = String(duplicate, Charsets.ISO_8859_1).replace("mai2", "main").toByteArray(Charsets.ISO_8859_1)
        assertError(HairPackError.DUPLICATE_FILE, "models/main.unity3d") { read(renamed) }

        assertError(HairPackError.DUPLICATE_FILE, "models/main.unity3d") {
            read(packWith(packJson(modelJson("main", "main"), modelJson("b", file = "models/main.unity3d"))))
        }
    }

    @Test
    fun rejectsMissingAndUnlistedFiles() {
        assertError(HairPackError.MANIFEST_MISSING) { read(zip("models/main.unity3d" to model("main"))) }
        assertError(HairPackError.FILE_MISSING, "models/b.unity3d") {
            read(packWith(packJson(modelJson("main", "main"), modelJson("b"))))
        }
        assertError(HairPackError.FILE_MISSING, "icons/main.png") {
            read(packWith(packJson(modelJson("main", "main", icon = true))))
        }
        assertError(HairPackError.UNLISTED_FILE, "readme.txt") {
            read(packWith(packJson(modelJson("main", "main")), "readme.txt" to ByteArray(1)))
        }
    }

    @Test
    fun rejectsInvalidManifests() {
        val main = modelJson("main", "main")
        fun check(error: HairPackError, json: String) = assertError(error) { read(packWith(json)) }
        check(HairPackError.MANIFEST_INVALID, "{")
        check(HairPackError.MANIFEST_INVALID, """{"formatVersion":1,"id":"pack"}""")
        check(HairPackError.MANIFEST_INVALID, packJson(modelJson("main", "other")))
        check(HairPackError.UNSUPPORTED_VERSION, """{"formatVersion":3}""")
        check(HairPackError.MANIFEST_INVALID, """{"formatVersion":2}""")
        check(HairPackError.BAD_ID, packJson(main, id = "Pack"))
        check(HairPackError.BAD_ID, packJson(main, id = "a".repeat(65)))
        check(HairPackError.BAD_ID, packJson(modelJson("../main", "main")))
        check(HairPackError.DUPLICATE_ID, packJson(main, modelJson("main")))
        check(HairPackError.EMPTY_NAME, packJson(main, name = " "))
        check(HairPackError.BAD_CHARACTER, packJson(main, character = "T"))
        check(HairPackError.UNKNOWN_CHARACTER, packJson(main, character = "zzz"))
        check(HairPackError.MAIN_MODEL_COUNT, packJson(modelJson("main")))
        check(HairPackError.MAIN_MODEL_COUNT, packJson(main, modelJson("b", "main")))
        check(HairPackError.MAIN_MODEL_COUNT, packJson())
    }

    @Test
    fun rejectsAManifestThatIsNotUtf8() {
        val text = packJson(modelJson("main", "main")).replace("Pack pack", "Pack X")
        val broken = text.toByteArray()
        broken[broken.indexOf('X'.code.toByte())] = 0xFF.toByte()
        assertError(HairPackError.MANIFEST_INVALID) {
            read(zip("pack.json" to broken, "models/main.unity3d" to model("main")))
        }
    }

    @Test
    fun versionOnePacksMayNotUseTheNewFields() {
        val main = modelJson("main", "main")
        assertError(HairPackError.MANIFEST_INVALID) { read(packWith(packJson(main, type = "hair"))) }
        assertError(HairPackError.MANIFEST_INVALID) {
            read(packWith(packJson(main, type = "outfit")))
        }
        assertError(HairPackError.MANIFEST_INVALID) {
            read(packWith(packJson(main, chibi = chibiJson())))
        }
    }

    @Test
    fun readsVersionTwoHairPacksWithAndWithoutChibi() {
        val plain = read(chibiPack(withChibi = false)).pack
        assertEquals(HairPackType.HAIR, plain.type)
        assertFalse(plain.hasChibi)
        assertFalse(plain.isChibiActive("tst-hair-00"))
        assertFalse(plain.isChibiActive(null))

        val withChibi = read(chibiPack("pack", content = "c"))
        val pack = withChibi.pack
        assertEquals(HairPackType.HAIR, pack.type)
        assertTrue(pack.hasChibi)
        assertEquals("tst-hair-00", pack.chibi!!.target)
        assertFalse(pack.isChibiActive())
        assertFalse(pack.isChibiActive("tst-hair-10"))
        assertTrue(pack.isChibiActive("tst-hair-00"))
        assertEquals(sha256(model("c chibi texture")), pack.chibi!!.texture.sha256)
        assertEquals(sha256(model("c chibi atlas")), pack.chibi!!.atlas.sha256)
        assertEquals(sha256(model("c chibi skeleton")), pack.chibi!!.skeleton.sha256)
        assertEquals(setOf("main.unity3d", "_chibi_texture.unity3d", "_chibi_atlas.unity3d", "_chibi_skeleton.unity3d"),
            withChibi.folder.list()!!.toSet())
        assertArrayEquals(model("c chibi atlas"), File(withChibi.folder, pack.chibi!!.atlas.name).readBytes())
    }

    @Test
    fun validatesTheChibi() {
        val main = modelJson("main", "main")
        fun json(chibi: String = chibiJson()) =
            packJson(main, version = 2, type = "hair", chibi = chibi)

        for (target in listOf("abc-hair-00", "tst", "tst_", "tst-", "TST-hair-00", "tst-hair-",
                "tst-hair-99", "tst-hair-11")) {
            assertError(HairPackError.BAD_CHIBI_TARGET, target) {
                read(packWith(json(chibiJson(target = target))))
            }
        }
        // Styles and costumes of the character are valid chibi targets.
        for (target in listOf("tst-hair-00", "tst-hair-21", "tst-cost-00")) {
            assertEquals(target, read(chibiPack(target = target)).pack.chibi!!.target)
        }
        // The three paths must be different.
        assertError(HairPackError.DUPLICATE_FILE, "same") {
            read(packWith(json(chibiJson(texture = "same", atlas = "same", skeleton = "s"))))
        }
        assertError(HairPackError.DUPLICATE_FILE, "models/main.unity3d") {
            read(packWith(json(chibiJson(texture = "models/main.unity3d"))))
        }
        // Missing, unlisted and non-model chibi files.
        assertError(HairPackError.FILE_MISSING, "chibi/skel.unity3d") {
            read(packWith(json(), "chibi/tex.unity3d" to model("t"), "chibi/atlas.unity3d" to model("a")))
        }
        assertError(HairPackError.UNLISTED_FILE, "extra.bin") {
            read(zip("pack.json" to json().toByteArray(), "models/main.unity3d" to model("main"),
                "chibi/tex.unity3d" to model("t"), "chibi/atlas.unity3d" to model("a"),
                "chibi/skel.unity3d" to model("s"), "extra.bin" to ByteArray(1)))
        }
        assertError(HairPackError.NOT_A_MODEL, "chibi/atlas.unity3d") {
            read(packWith(json(), "chibi/tex.unity3d" to model("t"), "chibi/atlas.unity3d" to "junk".toByteArray(),
                "chibi/skel.unity3d" to model("s")))
        }
        // Duplicate content: chibi against the model and among the chibi files.
        assertError(HairPackError.SAME_MODEL_TWICE, "chibi/tex.unity3d") {
            read(packWith(json(), "chibi/tex.unity3d" to model("main"),
                "chibi/atlas.unity3d" to model("a"), "chibi/skel.unity3d" to model("s")))
        }
        assertError(HairPackError.SAME_MODEL_TWICE, "chibi/skel.unity3d") {
            read(packWith(json(), "chibi/tex.unity3d" to model("same"),
                "chibi/atlas.unity3d" to model("a"), "chibi/skel.unity3d" to model("same")))
        }
        // 8 MB per chibi file.
        val limit = HairPackReader.MAX_CHIBI_BYTES.toInt()
        val biggest = model("big").copyOf(limit)
        read(packWith(json(), "chibi/tex.unity3d" to biggest,
            "chibi/atlas.unity3d" to model("a"), "chibi/skel.unity3d" to model("s")))
        assertError(HairPackError.FILE_TOO_LARGE, "chibi/tex.unity3d") {
            read(packWith(json(), "chibi/tex.unity3d" to biggest.copyOf(limit + 1),
                "chibi/atlas.unity3d" to model("a"), "chibi/skel.unity3d" to model("s")))
        }
        // The three files are optional as a group: a complete chibi is required.
        assertError(HairPackError.FILE_MISSING, "chibi/tex.unity3d") {
            read(packWith(json()))
        }
    }

    @Test
    fun readsValidOutfitPacks() {
        val bodyOnly = read(outfitPack("pack", hair = false, icon = false)).pack
        assertEquals(HairPackType.OUTFIT, bodyOnly.type)
        assertTrue(bodyOnly.isOutfit)
        assertFalse(bodyOnly.hasChibi)
        assertNull(bodyOnly.chibi)
        assertEquals(HairModelRole.BODY, bodyOnly.mainModel.role)
        assertEquals(1, bodyOnly.models.size)

        val full = read(outfitPack("pack", icon = true))
        assertEquals(HairPackType.OUTFIT, full.pack.type)
        assertEquals(listOf(HairModelRole.BODY, HairModelRole.HAIR), full.pack.models.map { it.role })
        assertEquals("body", full.pack.mainModel.id)
        assertEquals(listOf(HairModelRole.BODY, HairModelRole.HAIR),
            full.pack.models.map { it.role })
        assertEquals(2, full.pack.models.size)
    }

    @Test
    fun readsOutfitPacksWithAChibi() {
        val staged = read(outfitPack("pack", content = "c", chibi = true))
        val pack = staged.pack
        assertTrue(pack.isOutfit)
        assertTrue(pack.hasChibi)
        val chibi = pack.chibi!!
        assertNull(chibi.target)
        assertEquals(listOf("c chibi texture", "c chibi atlas", "c chibi skeleton").map { sha256(model(it)) },
            listOf(chibi.texture, chibi.atlas, chibi.skeleton).map { it.sha256 })
        assertEquals(setOf("body.unity3d", "body.png", "hair.unity3d", "_chibi_texture.unity3d",
            "_chibi_atlas.unity3d", "_chibi_skeleton.unity3d"), staged.folder.list()!!.toSet())
        // It follows the chosen outfit.
        assertFalse(pack.isChibiActive())
        assertTrue(pack.isChibiActive("tst-cos-00"))
        assertTrue(pack.isChibiActive("tst-cos-01"))
    }

    @Test
    fun validatesTheChibiOfOutfitPacks() {
        fun pack(chibi: String, vararg files: Pair<String, ByteArray>) = zip(
            "pack.json" to packJson(modelJson("body", "body"), version = 2, type = "outfit", chibi = chibi).toByteArray(),
            "models/body.unity3d" to model("body"), *files)
        val json = chibiJson(target = null)
        val texture = "chibi/tex.unity3d" to model("t")
        val atlas = "chibi/atlas.unity3d" to model("a")
        val skeleton = "chibi/skel.unity3d" to model("s")
        read(pack(json, texture, atlas, skeleton))

        for (target in listOf("tst-cos-00", "tst-hair-00", "")) {
            assertError(HairPackError.CHIBI_TARGET_NOT_ALLOWED) {
                read(pack(chibiJson(target = target), texture, atlas, skeleton))
            }
        }
        assertError(HairPackError.MANIFEST_INVALID) {
            read(pack("""{"texture":"chibi/tex.unity3d","atlas":"chibi/atlas.unity3d"}""", texture, atlas))
        }
        assertError(HairPackError.DUPLICATE_FILE, "same") {
            read(pack(chibiJson(target = null, texture = "same", atlas = "same"), skeleton))
        }
        assertError(HairPackError.FILE_MISSING, "chibi/skel.unity3d") { read(pack(json, texture, atlas)) }
        assertError(HairPackError.NOT_A_MODEL, "chibi/atlas.unity3d") {
            read(pack(json, texture, "chibi/atlas.unity3d" to "junk".toByteArray(), skeleton))
        }
        assertError(HairPackError.SAME_MODEL_TWICE, "chibi/tex.unity3d") {
            read(pack(json, "chibi/tex.unity3d" to model("body"), atlas, skeleton))
        }
        assertError(HairPackError.FILE_TOO_LARGE, "chibi/tex.unity3d") {
            read(pack(json, "chibi/tex.unity3d" to model("t").copyOf(HairPackReader.MAX_CHIBI_BYTES.toInt() + 1),
                atlas, skeleton))
        }
        // The target stays required for hair packs.
        assertError(HairPackError.MANIFEST_INVALID) {
            read(packWith(packJson(modelJson("main", "main"), version = 2, type = "hair", chibi = json),
                texture, atlas, skeleton))
        }
    }

    @Test
    fun validatesOutfitRolesAndIcons() {
        fun check(error: HairPackError, vararg models: String, chibi: String? = null) {
            val json = packJson(*models, version = 2, type = "outfit", chibi = chibi)
            assertError(error) { read(packWith(json)) }
        }
        check(HairPackError.OUTFIT_ROLES)
        check(HairPackError.OUTFIT_ROLES, modelJson("m", "hair"))
        check(HairPackError.OUTFIT_ROLES, modelJson("a", "body"), modelJson("b", "body"))
        check(HairPackError.OUTFIT_ROLES, modelJson("a", "body"), modelJson("h1", "hair"), modelJson("h2", "hair"))
        check(HairPackError.OUTFIT_ROLES, modelJson("a", "body"), modelJson("m", "main"))
        check(HairPackError.OUTFIT_ROLES, modelJson("a", "body"), modelJson("x", "accessory"))
        check(HairPackError.CHIBI_TARGET_NOT_ALLOWED, modelJson("a", "body"), chibi = chibiJson())
        check(HairPackError.ICON_NOT_BODY, modelJson("a", "body"), modelJson("h", "hair", icon = true))
        // The body may have an icon, and it must be a valid icon.
        check(HairPackError.FILE_MISSING, modelJson("a", "body", icon = true))
        val json = packJson(modelJson("body", "body", icon = true), version = 2, type = "outfit")
        assertError(HairPackError.BAD_ICON, "icons/body.png") {
            read(zip("pack.json" to json.toByteArray(), "models/body.unity3d" to model("body"),
                "icons/body.png" to "JPEG".toByteArray()))
        }
        read(zip("pack.json" to json.toByteArray(), "models/body.unity3d" to model("body"),
            "icons/body.png" to png(8, 8)))
        // Unknown type and missing type.
        assertError(HairPackError.MANIFEST_INVALID) { read(packWith(packJson(modelJson("main", "main"), version = 2))) }
        assertError(HairPackError.MANIFEST_INVALID) {
            read(packWith(packJson(modelJson("main", "main"), version = 2, type = "wigs")))
        }
    }

    @Test
    fun rejectsInvalidModelsAndIcons() {
        assertError(HairPackError.NOT_A_MODEL, "models/main.unity3d") {
            read(zip("pack.json" to packJson(modelJson("main", "main")).toByteArray(),
                "models/main.unity3d" to "UnityF".toByteArray()))
        }
        assertError(HairPackError.SAME_MODEL_TWICE, "models/b.unity3d") {
            read(packWith(packJson(modelJson("main", "main"), modelJson("b")), "models/b.unity3d" to model("main")))
        }

        val withIcon = packJson(modelJson("main", "main", icon = true))
        fun icon(data: ByteArray) = packWith(withIcon, "icons/main.png" to data)
        read(icon(png(1024, 1024)))
        for (bad in listOf(png(1025, 1), png(1, 1025), "JPEG".toByteArray(), ByteArray(100))) {
            assertError(HairPackError.BAD_ICON, "icons/main.png") { read(icon(bad)) }
        }
        assertError(HairPackError.BAD_ICON) { read(icon(png(8, 8)), reader(decodeIcon = false)) }
        assertError(HairPackError.FILE_TOO_LARGE, "icons/main.png") {
            read(icon(png(8, 8) + ByteArray(HairPackReader.MAX_ICON_BYTES.toInt())))
        }
    }

    @Test
    fun enforcesLimitsWhileReading() {
        val json = packJson(modelJson("main", "main"))
        val limit = HairPackReader.MAX_MODEL_BYTES.toInt()
        val largest = model("main").copyOf(limit)
        read(zip("pack.json" to json.toByteArray(), "models/main.unity3d" to largest))
        assertError(HairPackError.FILE_TOO_LARGE, "models/main.unity3d") {
            read(zip("pack.json" to json.toByteArray(), "models/main.unity3d" to largest.copyOf(limit + 1)))
        }
        assertError(HairPackError.PACK_TOO_LARGE) {
            read(zip(*(1..7).map { "models/$it" to largest }.toTypedArray()))
        }
        assertError(HairPackError.TOO_MANY_ENTRIES) {
            read(zip(*(1..65).map { "f$it" to ByteArray(0) }.toTypedArray()))
        }
        assertError(HairPackError.FILE_TOO_LARGE, "pack.json") {
            read(zip("pack.json" to ByteArray(HairPackReader.MAX_MANIFEST_BYTES.toInt() + 1)))
        }
    }

    @Test
    fun doesNotTrustSizesInTheZipHeaders() {
        val json = packJson(modelJson("main", "main"))
        val zip = zip("models/main.unity3d" to model("main").copyOf(HairPackReader.MAX_MODEL_BYTES.toInt() + 1),
            "pack.json" to json.toByteArray())
        // Claim 16 bytes in the first local header (flags without data descriptor, then the size).
        zip[6] = 0
        for ((offset, value) in listOf(18 to 40_000, 22 to 16)) {
            for (i in 0..3) zip[offset + i] = (value shr (8 * i)).toByte()
        }
        assertError(HairPackError.FILE_TOO_LARGE, "models/main.unity3d") { read(zip) }
    }
}
