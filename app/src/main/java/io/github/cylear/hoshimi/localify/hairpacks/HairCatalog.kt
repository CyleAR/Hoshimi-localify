package io.github.cylear.hoshimi.localify.hairpacks

import io.github.cylear.hoshimi.localify.mainUtils.json
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable


@Serializable
enum class HairKind {
    @SerialName("style") STYLE,
    @SerialName("costume") COSTUME,
    @SerialName("accessory") ACCESSORY
}

@Serializable
data class HairCatalogCharacter(
    val code: String,
    val nameEn: String = "",
    val nameJa: String = "",
    val nameKo: String = ""
)

@Serializable
data class CatalogHair(
    val asset: String,
    val character: String,
    val nameEn: String = "",
    val nameJa: String = "",
    val nameKo: String = "",
    val kind: HairKind,
    val parent: String? = null
)

/**
 * A costume whose body, default hair and chibi may be replaced by an outfit pack.
 *
 * @property chibi asset of the costume's chibi; only listed when it differs from [body].
 */
@Serializable
data class CatalogOutfit(
    val id: String,
    val character: String,
    val nameEn: String = "",
    val nameJa: String = "",
    val nameKo: String = "",
    val body: String,
    val hair: String,
    val icon: String,
    val chibi: String? = null,
    val bodyShared: Boolean = false,
    val hairShared: Boolean = false
) {
    val chibiAsset: String get() = chibi ?: body
}

@Serializable
private data class HairCatalogFile(
    val formatVersion: Int,
    val characters: List<HairCatalogCharacter>,
    val hairs: List<CatalogHair>,
    val outfits: List<CatalogOutfit> = emptyList()
)

/**
 * The hairs and outfits of the game (assets/hair_catalog.json): names and IDs only.
 * Updated with tools/update_hair_catalog.py.
 *
 * @param korean shows Korean names where there are any.
 */
class HairCatalog(
    characters: List<HairCatalogCharacter>,
    hairs: List<CatalogHair>,
    outfits: List<CatalogOutfit> = emptyList(),
    private val korean: Boolean = false
) {
    private val charactersByCode = characters.associateBy { it.code }
    private val hairsByAsset = hairs.associateBy { it.asset }
    private val hairsByCharacter = hairs.groupBy { it.character }
    private val accessoriesByParent = hairs.filter { it.kind == HairKind.ACCESSORY }.groupBy { it.parent }
    private val outfitsById = outfits.associateBy { it.id }
    private val outfitsByCharacter = outfits.groupBy { it.character }
    private val outfitChibiCounts = outfits.groupingBy { it.chibiAsset }.eachCount()

    private data class NameKey(val character: String, val accessory: Boolean, val group: String, val name: String)
    private val nameCounts = hairs.groupingBy { it.nameKey() }.eachCount()
    private val outfitNameCounts = outfits.groupingBy { it.nameKey() }.eachCount()

    private fun CatalogHair.nameKey() =
        NameKey(character, kind == HairKind.ACCESSORY, "hair", plainName(this))

    private fun CatalogOutfit.nameKey() =
        NameKey(character, false, "outfit", plainName(this))

    fun hasCharacter(code: String): Boolean = code in charactersByCode

    fun characterName(code: String): String {
        val character = charactersByCode[code] ?: return code
        return displayName(character.nameKo, character.nameEn, character.nameJa, code)
    }

    /** Hairs a pack of this character can replace: styles first, then costumes. */
    fun targets(character: String): List<CatalogHair> {
        val hairs = hairsByCharacter[character].orEmpty()
        return hairs.filter { it.kind == HairKind.STYLE } + hairs.filter { it.kind == HairKind.COSTUME }
    }

    fun target(character: String, asset: String?): CatalogHair? =
        hairsByAsset[asset]?.takeIf { it.character == character && it.kind != HairKind.ACCESSORY }

    fun accessories(target: String): List<CatalogHair> = accessoriesByParent[target].orEmpty()

    /** Costumes an outfit pack of this character can replace. */
    fun outfits(character: String): List<CatalogOutfit> = outfitsByCharacter[character].orEmpty()

    fun outfit(character: String, id: String?): CatalogOutfit? =
        outfitsById[id]?.takeIf { it.character == character }

    /** Whether other costumes, of any character, use the same chibi as [outfit]. */
    fun isChibiShared(outfit: CatalogOutfit): Boolean = (outfitChibiCounts[outfit.chibiAsset] ?: 0) > 1

    /** Display name; the asset ID is added when another hair of the same character shares the name. */
    fun label(asset: String): String {
        hairsByAsset[asset]?.let { hair ->
            val name = plainName(hair)
            return if (name != asset && (nameCounts[hair.nameKey()] ?: 0) > 1) "$name ($asset)" else name
        }
        outfitsById[asset]?.let { outfit ->
            val name = plainName(outfit)
            return if (name != asset && (outfitNameCounts[outfit.nameKey()] ?: 0) > 1) "$name ($asset)" else name
        }
        return asset
    }

    private fun plainName(hair: CatalogHair): String =
        displayName(hair.nameKo, hair.nameEn, hair.nameJa, hair.asset)

    private fun plainName(outfit: CatalogOutfit): String =
        displayName(outfit.nameKo, outfit.nameEn, outfit.nameJa, outfit.id)

    private fun displayName(ko: String, en: String, ja: String, id: String): String =
        (if (korean) ko else "").ifBlank { en }.ifBlank { ja }.ifBlank { id }

    companion object {
        const val ASSET_FILE = "hair_catalog.json"

        fun parse(text: String, korean: Boolean = false): HairCatalog {
            val file = json.decodeFromString<HairCatalogFile>(text)
            require(file.formatVersion == 1) { "Unsupported outfit catalog version ${file.formatVersion}" }
            return HairCatalog(file.characters, file.hairs, file.outfits, korean)
        }
    }
}
