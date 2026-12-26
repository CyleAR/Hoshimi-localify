package io.github.cylear.hoshimi.localify.hairpacks

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable


/** Everything that can go wrong while importing or assigning a pack; the UI turns it into text. */
enum class HairPackError {
    NOT_A_ZIP,
    DAMAGED_ZIP,
    UNSAFE_PATH,            // entry name
    DUPLICATE_FILE,         // file name
    TOO_MANY_ENTRIES,
    FILE_TOO_LARGE,         // file name
    PACK_TOO_LARGE,
    MANIFEST_MISSING,
    MANIFEST_INVALID,
    UNSUPPORTED_VERSION,
    BAD_ID,                 // id
    DUPLICATE_ID,           // id
    EMPTY_NAME,
    BAD_CHARACTER,          // character code
    UNKNOWN_CHARACTER,      // character code
    MAIN_MODEL_COUNT,
    FILE_MISSING,           // file name
    UNLISTED_FILE,          // file name
    NOT_A_MODEL,            // file name
    BAD_ICON,               // file name
    SAME_MODEL_TWICE,       // file name
    MODEL_IN_OTHER_PACK,    // model name, name of the other pack
    TARGET_IN_USE,          // hair asset, name of the other pack
    NO_TARGET,
    BAD_ASSIGNMENT,
    PACK_NOT_FOUND,
    CHIBI_TARGET_NOT_ALLOWED,
    BAD_CHIBI_TARGET,       // target asset
    OUTFIT_ROLES,
    ICON_NOT_BODY           // file name
}

class HairPackException(val error: HairPackError, vararg val args: String) :
    Exception(if (args.isEmpty()) error.name else "${error.name}: ${args.joinToString()}")


// ---- pack.json ---------------------------------------------------------------------------------

@Serializable
enum class HairPackType {
    @SerialName("hair") HAIR,
    @SerialName("outfit") OUTFIT
}

@Serializable
enum class HairModelRole {
    @SerialName("main") MAIN,
    @SerialName("accessory") ACCESSORY,
    @SerialName("body") BODY,
    @SerialName("hair") HAIR
}

@Serializable
data class HairPackManifest(
    val formatVersion: Int,
    val id: String,
    val name: String,
    val author: String? = null,
    val character: String,
    val models: List<HairPackManifestModel>,
    val type: HairPackType? = null,
    val chibi: HairPackManifestChibi? = null
)

@Serializable
data class HairPackManifestModel(
    val id: String,
    val name: String,
    val role: HairModelRole,
    val file: String,
    val icon: String? = null
)

@Serializable
data class HairPackManifestChibi(
    val target: String? = null,
    val texture: String,
    val atlas: String,
    val skeleton: String
)


// ---- installed packs ---------------------------------------------------------------------------

/** A file in the pack folder. Hash and size are computed once, at import. */
@Serializable
data class HairPackFile(
    val name: String,
    val sha256: String,
    val size: Long
)

@Serializable
data class InstalledHairModel(
    val id: String,
    val name: String,
    val role: HairModelRole,
    val file: HairPackFile,
    val icon: HairPackFile? = null
)

/**
 * The optional chibi of a pack: three files. The chibi of a hair pack is active only on its
 * [target] hair; the chibi of an outfit pack has no target and follows the chosen outfit.
 */
@Serializable
data class InstalledHairChibi(
    val target: String? = null,
    val texture: HairPackFile,
    val atlas: HairPackFile,
    val skeleton: HairPackFile
)

/**
 * @property dir folder name inside the store.
 * @property target hair asset (style or costume) this pack replaces; for outfit packs the
 *   costume ID of the character. Null until the user picks one.
 * @property slots replaced hair asset -> model id: the target itself plus its accessory hairs.
 *   An accessory hair that keeps the original model has no entry. Empty for outfit packs.
 */
@Serializable
data class InstalledHairPack(
    val id: String,
    val name: String,
    val author: String? = null,
    val character: String,
    val dir: String,
    val models: List<InstalledHairModel>,
    val enabled: Boolean = false,
    val target: String? = null,
    val slots: Map<String, String> = emptyMap(),
    val type: HairPackType = HairPackType.HAIR,
    val chibi: InstalledHairChibi? = null
) {
    /** The model the pack is named after: the main model of a hair pack or the body of an outfit. */
    val mainModel: InstalledHairModel get() = models.first { it.role == HairModelRole.MAIN || it.role == HairModelRole.BODY }
    val accessoryModels: List<InstalledHairModel> get() = models.filter { it.role == HairModelRole.ACCESSORY }

    val isOutfit: Boolean get() = type == HairPackType.OUTFIT
    val hasChibi: Boolean get() = chibi != null

    /**
     * Whether the chibi is used for the chosen [target]. For hair packs the target must equal the
     * chibi's own; the chibi of an outfit pack is used on every outfit.
     */
    fun isChibiActive(target: String? = this.target): Boolean =
        chibi != null && if (isOutfit) target != null else chibi.target == target

    /** Outfits with a shared default hair leave the pack's hair model out. */
    fun isHairLeftOut(catalog: HairCatalog): Boolean =
        isOutfit && catalog.outfit(character, target)?.hairShared == true

    fun isBodyShared(catalog: HairCatalog): Boolean =
        isOutfit && catalog.outfit(character, target)?.bodyShared == true

    fun isChibiShared(catalog: HairCatalog): Boolean =
        isOutfit && hasChibi && catalog.outfit(character, target)?.let { catalog.isChibiShared(it) } == true

    fun model(id: String?): InstalledHairModel? = models.firstOrNull { it.id == id }
}

@Serializable
data class HairPackIndex(
    val formatVersion: Int = 1,
    val packs: List<InstalledHairPack> = emptyList()
)
