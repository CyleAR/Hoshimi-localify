package io.github.cylear.hoshimi.localify.ui.pages.subPages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.cylear.hoshimi.localify.MainActivity
import io.github.cylear.hoshimi.localify.R
import io.github.cylear.hoshimi.localify.hairpacks.HairCatalog
import io.github.cylear.hoshimi.localify.hairpacks.HairPackDialog
import io.github.cylear.hoshimi.localify.hairpacks.HairPackError
import io.github.cylear.hoshimi.localify.hairpacks.HairPackException
import io.github.cylear.hoshimi.localify.hairpacks.HairPackRules
import io.github.cylear.hoshimi.localify.hairpacks.HairPackViewModel
import io.github.cylear.hoshimi.localify.hairpacks.InstalledHairModel
import io.github.cylear.hoshimi.localify.hairpacks.InstalledHairPack
import io.github.cylear.hoshimi.localify.ui.components.IPButton
import io.github.cylear.hoshimi.localify.ui.components.IPGroupConfirm
import io.github.cylear.hoshimi.localify.ui.components.IPRadio


/** Dialogs of the hair packs page; drawn by MainUI so that they cover the whole screen. */
@Composable
fun HairPackDialogs(context: MainActivity, screenH: Dp) {
    val viewModel: HairPackViewModel = viewModel(context)
    val state by viewModel.uiState.collectAsState()
    val dialog = state.dialog ?: return
    val catalog = state.catalog

    key(dialog) {
        when (dialog) {
            is HairPackDialog.Failure -> TextDialog(screenH, stringResource(R.string.hair_packs),
                errorText(dialog.error, catalog),
                onConfirm = viewModel::dismissDialog, onCancel = viewModel::dismissDialog)

            is HairPackDialog.ListReset -> TextDialog(screenH, stringResource(R.string.hair_packs),
                stringResource(R.string.hair_pack_list_reset),
                onConfirm = viewModel::dismissDialog, onCancel = viewModel::dismissDialog)

            is HairPackDialog.SwitchedOff -> TextDialog(screenH, stringResource(R.string.hair_packs),
                stringResource(R.string.hair_pack_switched_off,
                    catalog?.label(dialog.conflict.asset) ?: dialog.conflict.asset, dialog.conflict.pack.name),
                onConfirm = viewModel::dismissDialog, onCancel = viewModel::dismissDialog)

            is HairPackDialog.ConfirmReplace -> TextDialog(screenH, stringResource(R.string.hair_pack_replace_title),
                stringResource(R.string.hair_pack_replace_confirm, dialog.installedName, dialog.staged.pack.name),
                onConfirm = { viewModel.confirmReplace(dialog.staged) },
                onCancel = { viewModel.cancelReplace(dialog.staged) })

            is HairPackDialog.ConfirmRemove -> TextDialog(screenH, stringResource(R.string.hair_pack_remove),
                stringResource(R.string.hair_pack_remove_confirm, dialog.pack.name),
                onConfirm = { viewModel.remove(dialog.pack) }, onCancel = viewModel::dismissDialog)

            is HairPackDialog.Assign -> if (catalog != null) {
                AssignDialog(screenH, dialog.pack, catalog,
                    onConfirm = { target, slots -> viewModel.assign(dialog.pack, target, slots) },
                    onCancel = viewModel::dismissDialog)
            }
        }
    }
}

@Composable
private fun TextDialog(screenH: Dp, title: String, text: String, onConfirm: () -> Unit, onCancel: () -> Unit) {
    IPGroupConfirm(
        title = title,
        onCancel = onCancel,
        onConfirm = onConfirm,
        contentHeightForAnimation = screenH.value * 1.8f
    ) {
        LazyColumn(modifier = Modifier
            .sizeIn(maxHeight = screenH * 0.45f)
            .fillMaxWidth()) {
            item { Text(text) }
        }
    }
}

/** First step: pick the hair or outfit to replace. Second step: pick the models. */
@Composable
private fun AssignDialog(screenH: Dp,
                         pack: InstalledHairPack,
                         catalog: HairCatalog,
                         onConfirm: (String, Map<String, String>) -> Unit,
                         onCancel: () -> Unit) {
    var target by remember {
        mutableStateOf(
            if (pack.isOutfit) catalog.outfit(pack.character, pack.target)?.id
            else catalog.target(pack.character, pack.target)?.asset
        )
    }
    var slots by remember { mutableStateOf(if (pack.isOutfit) emptyMap() else pack.slots) }

    IPGroupConfirm(
        title = stringResource(R.string.hair_pack_change_title, pack.name),
        onCancel = onCancel,
        onConfirm = { target?.let { onConfirm(it, if (pack.isOutfit) emptyMap() else slots) } ?: onCancel() },
        contentHeightForAnimation = screenH.value * 1.8f
    ) {
        LazyColumn(modifier = Modifier
            .sizeIn(maxHeight = screenH * 0.6f)
            .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val selected = target
            if (selected == null) {
                if (pack.isOutfit) {
                    item { Text(stringResource(R.string.hair_pack_pick_outfit), fontSize = 14.sp) }
                    items(catalog.outfits(pack.character), key = { it.id }) { outfit ->
                        IPRadio(modifier = Modifier.fillMaxWidth(), text = catalog.label(outfit.id),
                            selected = outfit.id == pack.target) {
                            slots = if (outfit.id == pack.target) pack.slots else emptyMap()
                            target = outfit.id
                        }
                    }
                }
                else {
                    item { Text(stringResource(R.string.hair_pack_pick_target), fontSize = 14.sp) }
                    items(catalog.targets(pack.character), key = { it.asset }) { hair ->
                        IPRadio(modifier = Modifier.fillMaxWidth(), text = catalog.label(hair.asset),
                            selected = hair.asset == pack.target) {
                            slots = if (hair.asset == pack.target) pack.slots
                                else HairPackRules.defaultSlots(pack, hair.asset, catalog)
                            target = hair.asset
                        }
                    }
                }
                return@LazyColumn
            }

            val accessories = if (pack.isOutfit) emptyList() else catalog.accessories(selected)
            item(key = "target") {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.hair_pack_target, catalog.label(selected)), fontSize = 16.sp)
                    IPButton(modifier = Modifier
                        .fillMaxWidth()
                        .height(36.dp),
                        text = stringResource(R.string.hair_pack_other_target),
                        onClick = { target = null })
                }
            }
            if (pack.isOutfit) {
                item(key = selected) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${catalog.label(selected)} → ${pack.mainModel.name}", fontSize = 14.sp)
                        OutfitInfo(pack, catalog, selected)
                    }
                }
            }
            else if (accessories.isEmpty()) {
                item(key = selected) {
                    ModelChoice(stringResource(R.string.hair_pack_pick_model), pack.models, slots[selected]) {
                        slots = HairPackRules.withSlot(slots, selected, it)
                    }
                }
            }
            else {
                item(key = selected) {
                    Text("${catalog.label(selected)} → ${pack.mainModel.name}", fontSize = 14.sp)
                }
                items(accessories, key = { it.asset }) { accessory ->
                    ModelChoice(stringResource(R.string.hair_pack_accessory, catalog.label(accessory.asset)),
                        pack.accessoryModels, slots[accessory.asset], withOriginal = true) {
                        slots = HairPackRules.withSlot(slots, accessory.asset, it)
                    }
                }
            }
            if (pack.hasChibi) {
                item(key = "chibi") {
                    ChibiInfo(pack, catalog, selected, slots)
                }
            }
        }
    }
}

@Composable
private fun ModelChoice(title: String,
                        models: List<InstalledHairModel>,
                        selectedId: String?,
                        withOriginal: Boolean = false,
                        onSelect: (String?) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, fontSize = 14.sp)
        for (model in models) {
            IPRadio(modifier = Modifier.fillMaxWidth(), text = model.name,
                selected = model.id == selectedId, compact = true) { onSelect(model.id) }
        }
        if (withOriginal) {
            IPRadio(modifier = Modifier.fillMaxWidth(), text = stringResource(R.string.hair_pack_original),
                selected = selectedId == null, compact = true) { onSelect(null) }
        }
    }
}

@Composable
private fun errorText(error: Throwable, catalog: HairCatalog?): String {
    if (error !is HairPackException) {
        return stringResource(R.string.hair_pack_error_other, error.localizedMessage ?: error.toString())
    }
    val first = error.args.getOrElse(0) { "" }
    val second = error.args.getOrElse(1) { "" }
    return when (error.error) {
        HairPackError.NOT_A_ZIP -> stringResource(R.string.hair_pack_error_not_a_zip)
        HairPackError.DAMAGED_ZIP -> stringResource(R.string.hair_pack_error_damaged_zip)
        HairPackError.UNSAFE_PATH -> stringResource(R.string.hair_pack_error_unsafe_path, first)
        HairPackError.DUPLICATE_FILE -> stringResource(R.string.hair_pack_error_duplicate_file, first)
        HairPackError.TOO_MANY_ENTRIES -> stringResource(R.string.hair_pack_error_too_many_entries)
        HairPackError.FILE_TOO_LARGE -> stringResource(R.string.hair_pack_error_file_too_large, first)
        HairPackError.PACK_TOO_LARGE -> stringResource(R.string.hair_pack_error_pack_too_large)
        HairPackError.MANIFEST_MISSING -> stringResource(R.string.hair_pack_error_manifest_missing)
        HairPackError.MANIFEST_INVALID -> stringResource(R.string.hair_pack_error_manifest_invalid)
        HairPackError.UNSUPPORTED_VERSION -> stringResource(R.string.hair_pack_error_unsupported_version)
        HairPackError.BAD_ID -> stringResource(R.string.hair_pack_error_bad_id, first)
        HairPackError.DUPLICATE_ID -> stringResource(R.string.hair_pack_error_duplicate_id, first)
        HairPackError.EMPTY_NAME -> stringResource(R.string.hair_pack_error_empty_name)
        HairPackError.BAD_CHARACTER -> stringResource(R.string.hair_pack_error_bad_character, first)
        HairPackError.UNKNOWN_CHARACTER -> stringResource(R.string.hair_pack_error_unknown_character, first)
        HairPackError.MAIN_MODEL_COUNT -> stringResource(R.string.hair_pack_error_main_model_count)
        HairPackError.FILE_MISSING -> stringResource(R.string.hair_pack_error_file_missing, first)
        HairPackError.UNLISTED_FILE -> stringResource(R.string.hair_pack_error_unlisted_file, first)
        HairPackError.NOT_A_MODEL -> stringResource(R.string.hair_pack_error_not_a_model, first)
        HairPackError.BAD_ICON -> stringResource(R.string.hair_pack_error_bad_icon, first)
        HairPackError.SAME_MODEL_TWICE -> stringResource(R.string.hair_pack_error_same_model_twice, first)
        HairPackError.MODEL_IN_OTHER_PACK ->
            stringResource(R.string.hair_pack_error_model_in_other_pack, first, second)
        HairPackError.TARGET_IN_USE ->
            stringResource(R.string.hair_pack_error_target_in_use, catalog?.label(first) ?: first, second)
        HairPackError.NO_TARGET -> stringResource(R.string.hair_pack_error_no_target)
        HairPackError.BAD_ASSIGNMENT -> stringResource(R.string.hair_pack_error_bad_assignment)
        HairPackError.PACK_NOT_FOUND -> stringResource(R.string.hair_pack_error_pack_not_found)
        HairPackError.CHIBI_TARGET_NOT_ALLOWED ->
            stringResource(R.string.hair_pack_error_chibi_target_not_allowed)
        HairPackError.BAD_CHIBI_TARGET -> stringResource(R.string.hair_pack_error_bad_chibi_target, first)
        HairPackError.OUTFIT_ROLES -> stringResource(R.string.hair_pack_error_outfit_roles)
        HairPackError.ICON_NOT_BODY -> stringResource(R.string.hair_pack_error_icon_not_body, first)
    }
}
