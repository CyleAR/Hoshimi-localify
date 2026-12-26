package io.github.cylear.hoshimi.localify.ui.pages.subPages

import android.content.res.Configuration.UI_MODE_NIGHT_NO
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.rememberAsyncImagePainter
import io.github.cylear.hoshimi.localify.MainActivity
import io.github.cylear.hoshimi.localify.R
import io.github.cylear.hoshimi.localify.hairpacks.HairCatalog
import io.github.cylear.hoshimi.localify.hairpacks.HairPackDialog
import io.github.cylear.hoshimi.localify.hairpacks.HairPackFile
import io.github.cylear.hoshimi.localify.hairpacks.HairPackViewModel
import io.github.cylear.hoshimi.localify.hairpacks.HairPacksUiState
import io.github.cylear.hoshimi.localify.hairpacks.HairModelRole
import io.github.cylear.hoshimi.localify.hairpacks.HairPackRules
import io.github.cylear.hoshimi.localify.hairpacks.HairPackType
import io.github.cylear.hoshimi.localify.hairpacks.InstalledHairModel
import io.github.cylear.hoshimi.localify.hairpacks.InstalledHairPack
import io.github.cylear.hoshimi.localify.ui.components.IPButton
import io.github.cylear.hoshimi.localify.ui.components.IPGroupBox
import io.github.cylear.hoshimi.localify.ui.components.IPProgressBar
import io.github.cylear.hoshimi.localify.ui.components.IPSwitch
import java.io.File


// Some file managers report zip files with one of the other types.
private val ZIP_MIME_TYPES = arrayOf(
    "application/zip", "application/x-zip-compressed", "application/octet-stream"
)

@Composable
fun HairPacksPage(modifier: Modifier = Modifier,
                  context: MainActivity? = null,
                  bottomSpacerHeight: Dp = 120.dp,
                  screenH: Dp = 1080.dp) {
    if (context == null) {
        HairPacksContent(modifier, HairPacksUiState(), bottomSpacerHeight, screenH)
        return
    }

    val viewModel: HairPackViewModel = viewModel(context)
    val state by viewModel.uiState.collectAsState()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.import(uri)
    }

    HairPacksContent(modifier, state, bottomSpacerHeight, screenH,
        iconFile = viewModel::iconFile,
        onImport = { picker.launch(ZIP_MIME_TYPES) },
        onEnabledChange = viewModel::setEnabled,
        onChange = { viewModel.showDialog(HairPackDialog.Assign(it)) },
        onRemove = { viewModel.showDialog(HairPackDialog.ConfirmRemove(it)) })
}

/** The pack list split into the Hairstyles and Outfits categories, in this order. */
private val PACK_CATEGORIES = listOf(HairPackType.HAIR, HairPackType.OUTFIT)

@Composable
private fun HairPacksContent(modifier: Modifier,
                             state: HairPacksUiState,
                             bottomSpacerHeight: Dp,
                             screenH: Dp,
                             iconFile: (InstalledHairPack) -> File? = { null },
                             onImport: () -> Unit = {},
                             onEnabledChange: (InstalledHairPack, Boolean) -> Unit = { _, _ -> },
                             onChange: (InstalledHairPack) -> Unit = {},
                             onRemove: (InstalledHairPack) -> Unit = {}) {
    LazyColumn(modifier = modifier
        .sizeIn(maxHeight = screenH)
        .fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        item {
            IPGroupBox(modifier, stringResource(R.string.hair_packs)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(text = stringResource(R.string.hair_packs_notice), fontSize = 14.sp)

                    IPButton(modifier = Modifier
                        .fillMaxWidth()
                        .height(40.dp),
                        text = stringResource(R.string.hair_pack_import),
                        enabled = !state.busy && state.catalog != null,
                        onClick = onImport)

                    if (state.importing) {
                        IPProgressBar(progress = state.progress,
                            pendingText = stringResource(R.string.hair_pack_importing))
                    }
                }
            }

            Spacer(Modifier.height(6.dp))
        }

        PACK_CATEGORIES.forEach { type ->
            val packs = state.packs.filter { it.type == type }
            if (packs.isNotEmpty()) {
                item(key = "category-$type") {
                    Text(text = stringResource(
                            if (type == HairPackType.OUTFIT) R.string.hair_pack_category_outfit
                            else R.string.hair_pack_category_hair),
                        fontSize = 18.sp,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.fillMaxWidth())

                    Spacer(Modifier.height(4.dp))
                }

                items(packs, key = { it.id }) { pack ->
                    HairPackItem(modifier, pack, state.catalog, !state.busy, iconFile(pack),
                        onEnabledChange = { onEnabledChange(pack, it) },
                        onChange = { onChange(pack) },
                        onRemove = { onRemove(pack) })

                    Spacer(Modifier.height(6.dp))
                }
            }
        }

        item {
            Spacer(modifier = modifier.height(bottomSpacerHeight))
        }
    }
}

@Composable
private fun HairPackItem(modifier: Modifier,
                         pack: InstalledHairPack,
                         catalog: HairCatalog?,
                         buttonsEnabled: Boolean,
                         icon: File?,
                         onEnabledChange: (Boolean) -> Unit,
                         onChange: () -> Unit,
                         onRemove: () -> Unit) {
    IPGroupBox(modifier, catalog?.characterName(pack.character) ?: pack.character) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) {
                    Image(painter = rememberAsyncImagePainter(icon),
                        contentDescription = null,
                        modifier = Modifier.size(64.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(text = pack.name, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    pack.author?.let {
                        Text(text = stringResource(R.string.hair_pack_author, it), fontSize = 13.sp,
                            color = Color.Gray, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }

            if (pack.isOutfit) {
                OutfitCardInfo(pack, catalog)
            }
            else if (pack.slots.isEmpty()) {
                Text(text = stringResource(R.string.hair_pack_no_target), fontSize = 14.sp)
            }
            else {
                Column {
                    Text(text = stringResource(R.string.hair_pack_replaces), fontSize = 14.sp)
                    pack.slots.forEach { (asset, modelId) ->
                        Text(text = "${catalog?.label(asset) ?: asset} → ${pack.model(modelId)?.name ?: modelId}",
                            fontSize = 13.sp)
                    }
                }
            }

            if (pack.hasChibi) {
                ChibiInfo(pack, catalog, pack.target, pack.slots)
            }

            IPSwitch(text = stringResource(R.string.hair_pack_use), checked = pack.enabled) {
                if (buttonsEnabled) onEnabledChange(it)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IPButton(modifier = Modifier
                    .weight(1f)
                    .height(40.dp),
                    text = stringResource(R.string.hair_pack_change),
                    enabled = buttonsEnabled,
                    onClick = onChange)
                IPButton(modifier = Modifier
                    .weight(1f)
                    .height(40.dp),
                    text = stringResource(R.string.hair_pack_remove),
                    enabled = buttonsEnabled,
                    bgColors = listOf(Color(0xFFF9F9F9), Color(0xFFF0F0F0)),
                    textColor = Color(0xFF111111),
                    onClick = onRemove)
            }
        }
    }
}


@Composable
private fun OutfitCardInfo(pack: InstalledHairPack, catalog: HairCatalog?) {
    val target = pack.target
    if (target == null || catalog == null || catalog.outfit(pack.character, target) == null) {
        Text(text = stringResource(R.string.hair_pack_no_target), fontSize = 14.sp)
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(text = stringResource(R.string.hair_pack_target, catalog.label(target)), fontSize = 14.sp)
        OutfitInfo(pack, catalog, target)
    }
}

/** Notes shown for a chosen outfit target: whether the pack's hair is left out and whether the body is shared. */
@Composable
internal fun OutfitInfo(pack: InstalledHairPack, catalog: HairCatalog?, target: String?) {
    if (catalog == null || target == null) return
    val outfitPack = pack.copy(target = target)
    if (!outfitPack.isOutfit || catalog.outfit(pack.character, target) == null) return
    val hairLeftOut = pack.models.any { it.role == HairModelRole.HAIR } && outfitPack.isHairLeftOut(catalog)
    val bodyShared = outfitPack.isBodyShared(catalog)
    if (!hairLeftOut && !bodyShared) return
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (hairLeftOut) {
            Text(text = stringResource(R.string.hair_pack_hair_not_used),
                fontSize = 13.sp, color = Color.Gray)
        }
        if (bodyShared) {
            Text(text = stringResource(R.string.hair_pack_body_shared),
                fontSize = 13.sp, color = Color.Gray)
        }
    }
}

/**
 * Notes shown for a pack with a chibi: whether it is active and whether accessories follow the
 * choice; for outfit packs whether other outfits share the chibi.
 */
@Composable
internal fun ChibiInfo(pack: InstalledHairPack,
                       catalog: HairCatalog?,
                       target: String?,
                       slots: Map<String, String>) {
    if (!pack.hasChibi || target == null) return
    if (pack.isOutfit) {
        if (catalog != null && pack.copy(target = target).isChibiShared(catalog)) {
            Text(text = stringResource(R.string.hair_pack_chibi_shared),
                fontSize = 13.sp, color = Color.Gray)
        }
        return
    }
    val chibiTarget = pack.chibi?.target ?: return
    if (!pack.isChibiActive(target)) {
        Text(text = stringResource(R.string.hair_pack_chibi_not_active,
                catalog?.label(chibiTarget) ?: chibiTarget),
            fontSize = 13.sp, color = Color.Gray)
    }
    else if (catalog != null && accessoriesDiffer(pack, target, slots, catalog)) {
        Text(text = stringResource(R.string.hair_pack_chibi_accessories),
            fontSize = 13.sp, color = Color.Gray)
    }
}

/** Whether the accessory slots of [target] differ from the pack's default accessory assignment. */
internal fun accessoriesDiffer(pack: InstalledHairPack,
                               target: String,
                               slots: Map<String, String>,
                               catalog: HairCatalog): Boolean {
    val defaultSlots = HairPackRules.defaultSlots(pack, target, catalog)
    return catalog.accessories(target).any { slots[it.asset] != defaultSlots[it.asset] }
}


@Preview(showBackground = true, uiMode = UI_MODE_NIGHT_NO, widthDp = 320)
@Composable
fun HairPacksPagePreview() {
    val file = HairPackFile("example.unity3d", "", 1)
    val hairPack = InstalledHairPack(
        id = "example", name = "Example pack", author = "Someone", character = "smr", dir = "",
        models = listOf(InstalledHairModel("example", "Example", HairModelRole.MAIN, file)),
        target = "smr-hair-00", slots = mapOf("smr-hair-00" to "example")
    )
    val outfitPack = InstalledHairPack(
        id = "outfit-example", name = "Example outfit", author = "Someone", character = "smr",
        dir = "", models = listOf(InstalledHairModel("body", "Example body",
            HairModelRole.BODY, file)),
        type = HairPackType.OUTFIT, target = "smr-costume-00"
    )
    HairPacksContent(Modifier,
        HairPacksUiState(packs = listOf(hairPack, outfitPack), importing = true),
        120.dp, 1080.dp)
}
