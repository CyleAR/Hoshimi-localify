package io.github.cylear.hoshimi.localify.hairpacks

import io.github.cylear.hoshimi.localify.mainUtils.json
import kotlinx.serialization.Serializable


@Serializable
data class HairPackFileEntry(
    val path: String,
    val sha256: String,
    val size: Long,
    val uri: String
)

/** One game file a pack installs: which asset it belongs to, its game path and its stored file. */
data class HairPackOutput(
    val asset: String,
    val path: String,
    val file: HairPackFile
)

/**
 * The "hairPacks" launch extra: every file the game should use. An empty list removes everything.
 */
@Serializable
data class HairPackFileList(
    val formatVersion: Int = 1,
    val files: List<HairPackFileEntry> = emptyList()
) {
    /** What the list installs, regardless of order and of where the files are read from. */
    val contentKey: Map<String, String> get() = files.associate { it.path to it.sha256 }

    fun toJson(): String = json.encodeToString(serializer(), this)

    companion object {
        const val EXTRA_NAME = "hairPacks"

        private const val ASSET = "[a-z0-9]+(?:-[a-z0-9]+)*"
        private const val ASSET_PATTERN = "($ASSET)"
        private val MODEL_PATH = Regex("mdl_chr_${ASSET_PATTERN}_hair\\.unity3d")
        private val BODY_PATH = Regex("mdl_chr_${ASSET_PATTERN}_body\\.unity3d")
        private val CHIBI_TEXTURE_PATH = Regex("(spi_sd_chr_(?:hair|cos)_$ASSET)\\.unity3d")
        private val CHIBI_ATLAS_PATH = Regex("(spi_sd_chr_(?:hair|cos)_$ASSET)\\.atlas\\.unity3d")
        private val CHIBI_SKELETON_PATH = Regex("(spi_sd_chr_(?:hair|cos)_$ASSET)\\.skl\\.unity3d")
        private val ICON_PATH = Regex("icons/img_hair_thumb_${ASSET_PATTERN}\\.png")
        private val OUTFIT_ICON_PATH = Regex("icons/img_cos_thumb_${ASSET_PATTERN}\\.png")
        private val SHA256 = Regex("[0-9a-f]{64}")
        private const val MAX_PATH_LENGTH = 128
        const val MAX_FILES = 200

        internal enum class ChibiPart { TEXTURE, ATLAS, SKELETON }

        fun modelPath(asset: String) = "mdl_chr_${asset}_hair.unity3d"
        fun bodyPath(asset: String) = "mdl_chr_${asset}_body.unity3d"
        fun hairChibiName(asset: String) = "spi_sd_chr_hair_$asset"
        fun outfitChibiName(asset: String) = "spi_sd_chr_cos_$asset"
        fun chibiTexturePath(chibiName: String) = "$chibiName.unity3d"
        fun chibiAtlasPath(chibiName: String) = "$chibiName.atlas.unity3d"
        fun chibiSkeletonPath(chibiName: String) = "$chibiName.skl.unity3d"
        fun iconPath(asset: String) = "icons/img_hair_thumb_$asset.png"
        fun outfitIconPath(asset: String) = "icons/img_cos_thumb_$asset.png"

        /** The chibi name (hair or outfit) and which of its three files [path] is, or null for any other path. */
        internal fun chibiFile(path: String): Pair<String, ChibiPart>? {
            CHIBI_TEXTURE_PATH.matchEntire(path)?.let { return it.groupValues[1] to ChibiPart.TEXTURE }
            CHIBI_ATLAS_PATH.matchEntire(path)?.let { return it.groupValues[1] to ChibiPart.ATLAS }
            CHIBI_SKELETON_PATH.matchEntire(path)?.let { return it.groupValues[1] to ChibiPart.SKELETON }
            return null
        }

        /**
         * Parses the extra in the game process. The game activity is exported, so the content is
         * not trusted: only known file names, and only files served by [authority].
         *
         * @throws IllegalArgumentException when anything in the list is invalid.
         */
        fun parse(text: String, authority: String): HairPackFileList {
            val list = json.decodeFromString(serializer(), text)
            require(list.formatVersion == 1) { "unsupported version ${list.formatVersion}" }
            require(list.files.size <= MAX_FILES) { "too many files (max $MAX_FILES)" }
            val chibi = HashMap<String, MutableSet<ChibiPart>>()
            for (entry in list.files) {
                val maxSize = when {
                    entry.path.length > MAX_PATH_LENGTH -> 0L
                    MODEL_PATH.matches(entry.path) -> HairPackReader.MAX_MODEL_BYTES
                    BODY_PATH.matches(entry.path) -> HairPackReader.MAX_MODEL_BYTES
                    CHIBI_TEXTURE_PATH.matches(entry.path) -> HairPackReader.MAX_CHIBI_BYTES
                    CHIBI_ATLAS_PATH.matches(entry.path) -> HairPackReader.MAX_CHIBI_BYTES
                    CHIBI_SKELETON_PATH.matches(entry.path) -> HairPackReader.MAX_CHIBI_BYTES
                    ICON_PATH.matches(entry.path) -> HairPackReader.MAX_ICON_BYTES
                    OUTFIT_ICON_PATH.matches(entry.path) -> HairPackReader.MAX_ICON_BYTES
                    else -> 0L
                }
                require(maxSize > 0) { "invalid path" }
                require(entry.size in 1..maxSize) { "invalid size for ${entry.path}" }
                require(SHA256.matches(entry.sha256)) { "invalid hash for ${entry.path}" }
                require(entry.uri.startsWith("content://$authority/")) { "invalid URI for ${entry.path}" }
                chibiFile(entry.path)?.let { (name, part) ->
                    chibi.getOrPut(name) { mutableSetOf() }.add(part)
                }
            }
            require(list.contentKey.size == list.files.size) { "duplicate path" }
            for ((name, parts) in chibi) {
                require(parts.size == ChibiPart.entries.size) { "incomplete chibi files for $name" }
            }
            return list
        }

        /** The game files one pack installs, in list order. Invalid assignments install nothing. */
        fun outputs(pack: InstalledHairPack, catalog: HairCatalog): List<HairPackOutput> {
            if (!HairPackRules.isValid(pack, pack.target, pack.slots, catalog)) return emptyList()
            if (pack.type == HairPackType.OUTFIT) {
                val outfit = catalog.outfit(pack.character, pack.target) ?: return emptyList()
                val body = pack.models.firstOrNull { it.role == HairModelRole.BODY } ?: return emptyList()
                val outputs = ArrayList<HairPackOutput>()
                outputs += HairPackOutput(outfit.body, bodyPath(outfit.body), body.file)
                body.icon?.let { outputs += HairPackOutput(outfit.icon, outfitIconPath(outfit.icon), it) }
                if (!outfit.hairShared) {
                    pack.models.firstOrNull { it.role == HairModelRole.HAIR }?.let { hair ->
                        outputs += HairPackOutput(outfit.hair, modelPath(outfit.hair), hair.file)
                    }
                }
                pack.chibi?.let { outputs += chibiOutputs(outfit.chibiAsset, outfitChibiName(outfit.chibiAsset), it) }
                return outputs
            }

            val outputs = ArrayList<HairPackOutput>()
            for ((asset, modelId) in pack.slots) {
                val model = pack.model(modelId) ?: continue
                outputs += HairPackOutput(asset, modelPath(asset), model.file)
                model.icon?.let { outputs += HairPackOutput(asset, iconPath(asset), it) }
            }
            val target = pack.target
            if (target != null && pack.chibi != null && pack.isChibiActive(target)) {
                outputs += chibiOutputs(target, hairChibiName(target), pack.chibi)
            }
            return outputs
        }

        private fun chibiOutputs(asset: String, chibiName: String, chibi: InstalledHairChibi) = listOf(
            HairPackOutput(asset, chibiTexturePath(chibiName), chibi.texture),
            HairPackOutput(asset, chibiAtlasPath(chibiName), chibi.atlas),
            HairPackOutput(asset, chibiSkeletonPath(chibiName), chibi.skeleton)
        )

        /** Files of all enabled packs. [uriFor] returns the content URI of a file in the store. */
        fun build(
            packs: List<InstalledHairPack>,
            catalog: HairCatalog,
            uriFor: (InstalledHairPack, HairPackFile) -> String
        ): HairPackFileList {
            val files = ArrayList<HairPackFileEntry>()
            val claimed = HashSet<String>()
            for (pack in packs) {
                if (!pack.enabled) continue
                val outputs = outputs(pack, catalog)
                val paths = outputs.mapTo(HashSet()) { it.path }
                // A pack that conflicts with an earlier one contributes no files at all.
                if (paths.size != outputs.size || paths.any { it in claimed }) continue
                for (output in outputs) {
                    val file = output.file
                    files += HairPackFileEntry(output.path, file.sha256, file.size, uriFor(pack, file))
                }
                claimed += paths
            }
            return HairPackFileList(files = files)
        }
    }
}
