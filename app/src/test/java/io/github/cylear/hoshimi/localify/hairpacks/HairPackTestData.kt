package io.github.cylear.hoshimi.localify.hairpacks

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.fail


/** Made-up packs and hairs; nothing here comes from the game. */
internal object HairPackTestData {
    val catalog = HairCatalog.parse(
        """
        {"formatVersion":1,
         "characters":[{"code":"tst","nameEn":"Test Idol","nameJa":"テスト"},{"code":"abc","nameEn":"","nameJa":"エー"}],
         "hairs":[
          {"asset":"tst-cost-00","character":"tst","nameEn":"Costume","nameJa":"","kind":"costume"},
          {"asset":"tst-hair-00","character":"tst","nameEn":"Plain","nameJa":"","kind":"style"},
          {"asset":"tst-hair-10","character":"tst","nameEn":"Fancy","nameJa":"","kind":"style"},
          {"asset":"tst-hair-11","character":"tst","nameEn":"Hat","nameJa":"","kind":"accessory","parent":"tst-hair-10"},
          {"asset":"tst-hair-12","character":"tst","nameEn":"Bow","nameJa":"","kind":"accessory","parent":"tst-hair-10"},
          {"asset":"tst-hair-13","character":"tst","nameEn":"Pin","nameJa":"","kind":"accessory","parent":"tst-hair-10"},
          {"asset":"tst-hair-20","character":"tst","nameEn":"Same","nameJa":"","kind":"style"},
          {"asset":"tst-hair-21","character":"tst","nameEn":"Same","nameJa":"","kind":"costume"},
          {"asset":"tst-hair-30","character":"tst","nameEn":"","nameJa":"日本語","kind":"style"},
          {"asset":"tst-hair-31","character":"tst","nameEn":"","nameJa":"","kind":"style"},
          {"asset":"abc-hair-00","character":"abc","nameEn":"Plain","nameJa":"","kind":"style"}
         ],
         "outfits":[
          {"id":"tst-cos-00","character":"tst","nameEn":"Shared","nameJa":"","body":"tst-cost-00","hair":"tst-hair-00","icon":"tst-cos-00","hairShared":true},
          {"id":"tst-cos-01","character":"tst","nameEn":"Own","nameJa":"","body":"tst-cost-00","hair":"tst-hair-10","icon":"tst-cos-icon-01","chibi":"tst-sd-01","bodyShared":true},
          {"id":"tst-cos-02","character":"tst","nameEn":"Dup","nameJa":"","body":"tst-cost-00","hair":"tst-hair-20","icon":"tst-cos-02","chibi":"tst-sd-02"},
          {"id":"tst-cos-03","character":"tst","nameEn":"Dup","nameJa":"","body":"tst-cost-00","hair":"tst-hair-21","icon":"tst-cos-03"},
          {"id":"tst-cos-04","character":"tst","nameEn":"","nameJa":"日本語","body":"tst-cost-00","hair":"tst-hair-30","icon":"tst-cos-04"},
          {"id":"tst-cos-05","character":"tst","nameEn":"","nameJa":"","body":"tst-cost-00","hair":"tst-hair-31","icon":"tst-cos-05"},
          {"id":"abc-cos-00","character":"abc","nameEn":"Other","nameJa":"","body":"abc-cost-00","hair":"abc-hair-00","icon":"abc-cos-00","chibi":"tst-sd-02"}
         ]}
        """
    )

    fun reader(decodeIcon: Boolean = true) = HairPackReader(catalog) { decodeIcon }

    fun model(content: String): ByteArray = "UnityFS\u0000dummy $content".toByteArray()

    fun png(width: Int, height: Int): ByteArray {
        fun chunk(out: DataOutputStream, type: String, data: ByteArray) {
            val body = type.toByteArray() + data
            out.writeInt(data.size)
            out.write(body)
            out.writeInt(CRC32().apply { update(body) }.value.toInt())
        }

        val header = ByteArrayOutputStream()
        DataOutputStream(header).run {
            writeInt(width)
            writeInt(height)
            write(byteArrayOf(8, 0, 0, 0, 0))  // 8-bit grey
        }
        val deflater = Deflater().apply { setInput(ByteArray((width + 1) * height)); finish() }
        val pixels = ByteArray(64 * 1024)
        val pixelBytes = deflater.deflate(pixels)

        val result = ByteArrayOutputStream()
        DataOutputStream(result).run {
            write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
            chunk(this, "IHDR", header.toByteArray())
            chunk(this, "IDAT", pixels.copyOf(pixelBytes))
            chunk(this, "IEND", ByteArray(0))
        }
        return result.toByteArray()
    }

    fun modelJson(id: String, role: String = "accessory", icon: Boolean = false, file: String = "models/$id.unity3d") =
        """{"id":"$id","name":"Name $id","role":"$role","file":"$file"""" +
            (if (icon) ""","icon":"icons/$id.png"""" else "") + "}"

    fun chibiJson(target: String? = "tst-hair-00", texture: String = "chibi/tex.unity3d",
                  atlas: String = "chibi/atlas.unity3d", skeleton: String = "chibi/skel.unity3d") =
        "{" + (if (target != null) """"target":"$target",""" else "") +
            """"texture":"$texture","atlas":"$atlas","skeleton":"$skeleton"}"""

    fun packJson(vararg models: String, id: String = "pack", character: String = "tst", version: Int = 1,
                 name: String = "Pack $id", type: String? = null, chibi: String? = null): String {
        val parts = ArrayList<String>()
        parts += "\"formatVersion\":$version"
        parts += "\"id\":\"$id\""
        parts += "\"name\":\"$name\""
        parts += "\"character\":\"$character\""
        parts += "\"models\":[${models.joinToString(",")}]"
        if (type != null) parts += "\"type\":\"$type\""
        if (chibi != null) parts += "\"chibi\":$chibi"
        return "{" + parts.joinToString(",") + "}"
    }

    fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, data) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    /** A pack with a main model "main" and accessories "acc-1", "acc-2"; [content] makes the hashes unique. */
    fun simplePack(id: String = "pack", content: String = id, accessories: Int = 2, mainId: String = "main",
                   name: String = "Pack $id"): ByteArray {
        val accessoryIds = (1..accessories).map { "acc-$it" }
        val json = packJson(modelJson(mainId, "main", icon = true), *accessoryIds.map { modelJson(it) }.toTypedArray(),
            id = id, name = name)
        return zip(
            "pack.json" to json.toByteArray(),
            "models/$mainId.unity3d" to model("$content main"),
            "icons/$mainId.png" to png(8, 8),
            *accessoryIds.map { "models/$it.unity3d" to model("$content $it") }.toTypedArray()
        )
    }

    fun outfitPack(id: String = "pack", content: String = id, hair: Boolean = true, icon: Boolean = true,
                   bodyId: String = "body", hairId: String = "hair", name: String = "Pack $id",
                   chibi: Boolean = false): ByteArray {
        val models = ArrayList<String>()
        models += modelJson(bodyId, "body", icon = icon, file = "models/$bodyId.unity3d")
        if (hair) models += modelJson(hairId, "hair", file = "models/$hairId.unity3d")
        val json = packJson(*models.toTypedArray(), id = id, name = name, version = 2, type = "outfit",
            chibi = if (chibi) chibiJson(target = null) else null)
        val entries = ArrayList<Pair<String, ByteArray>>()
        entries += "pack.json" to json.toByteArray()
        entries += "models/$bodyId.unity3d" to model("$content body")
        if (icon) entries += "icons/$bodyId.png" to png(8, 8)
        if (hair) entries += "models/$hairId.unity3d" to model("$content hair")
        if (chibi) entries += chibiFiles(content)
        return zip(*entries.toTypedArray())
    }

    /** A format 2 hair pack with one main model and an optional chibi. */
    fun chibiPack(id: String = "pack", content: String = id, target: String = "tst-hair-00",
                  withChibi: Boolean = true, name: String = "Pack $id"): ByteArray {
        val main = modelJson("main", "main")
        val json = packJson(main, id = id, name = name, version = 2, type = "hair",
            chibi = if (withChibi) chibiJson(target) else null)
        val entries = arrayListOf(
            "pack.json" to json.toByteArray(),
            "models/main.unity3d" to model("$content main")
        )
        if (withChibi) entries += chibiFiles(content)
        return zip(*entries.toTypedArray())
    }

    private fun chibiFiles(content: String) = listOf(
        "chibi/tex.unity3d" to model("$content chibi texture"),
        "chibi/atlas.unity3d" to model("$content chibi atlas"),
        "chibi/skel.unity3d" to model("$content chibi skeleton")
    )

    fun installedChibi(id: String = "pack", target: String = "tst-hair-00", chibiTarget: String = target,
                       enabled: Boolean = false): InstalledHairPack =
        installed(id, mapOf(target to "main"), target, enabled).copy(
            type = HairPackType.HAIR,
            chibi = chibi(id, chibiTarget)
        )

    private fun chibi(id: String, target: String?): InstalledHairChibi {
        fun file(name: String, content: String) =
            HairPackFile(name, sha256("$id/$content".toByteArray()), 10)
        return InstalledHairChibi(
            target,
            file("chibi_texture.unity3d", "texture"),
            file("chibi_atlas.unity3d", "atlas"),
            file("chibi_skeleton.unity3d", "skeleton")
        )
    }

    fun installedOutfit(id: String = "pack", target: String? = "tst-cos-00", enabled: Boolean = false,
                        hair: Boolean = true, withChibi: Boolean = false,
                        character: String = "tst"): InstalledHairPack {
        fun file(name: String) = HairPackFile(name, sha256("$id/$name".toByteArray()), 10)
        val models = arrayListOf(
            InstalledHairModel("body", "Body", HairModelRole.BODY, file("body.unity3d"), file("body.png"))
        )
        if (hair) models += InstalledHairModel("hair", "Hair", HairModelRole.HAIR, file("hair.unity3d"))
        return InstalledHairPack(id, "Pack $id", null, character, "$id-folder", models, enabled, target,
            emptyMap(), HairPackType.OUTFIT, if (withChibi) chibi(id, null) else null)
    }

    fun installed(id: String, slots: Map<String, String> = emptyMap(), target: String? = slots.keys.firstOrNull(),
                  enabled: Boolean = false, accessories: Int = 2): InstalledHairPack {
        fun file(model: String, extension: String) =
            HairPackFile("$model.$extension", sha256("$id/$model.$extension".toByteArray()), 10)
        val models = listOf(
            InstalledHairModel("main", "Main", HairModelRole.MAIN, file("main", "unity3d"), file("main", "png"))
        ) + (1..accessories).map {
            InstalledHairModel("acc-$it", "Accessory $it", HairModelRole.ACCESSORY, file("acc-$it", "unity3d"))
        }
        return InstalledHairPack(id, "Pack $id", null, "tst", "$id-folder", models, enabled, target, slots)
    }

    fun sha256(data: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(data).toHex()

    fun assertError(error: HairPackError, vararg args: String, block: () -> Unit) {
        try {
            block()
        }
        catch (e: HairPackException) {
            assertEquals(error, e.error)
            if (args.isNotEmpty()) assertEquals(args.toList(), e.args.toList())
            return
        }
        fail("Expected $error")
    }
}
