package io.github.cylear.hoshimi.localify.hairpacks

import android.app.Application
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.cylear.hoshimi.localify.TAG
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream


sealed interface HairPackDialog {
    data class Failure(val error: Throwable) : HairPackDialog
    data object ListReset : HairPackDialog
    /** The new target was saved, but the pack had to be switched off. */
    data class SwitchedOff(val conflict: HairPackRules.Conflict) : HairPackDialog
    data class ConfirmReplace(val staged: StagedHairPack, val installedName: String) : HairPackDialog
    data class ConfirmRemove(val pack: InstalledHairPack) : HairPackDialog
    data class Assign(val pack: InstalledHairPack) : HairPackDialog
}

/** @property progress of the running import; 0 or less while it is unknown. */
data class HairPacksUiState(
    val packs: List<InstalledHairPack> = emptyList(),
    val catalog: HairCatalog? = null,
    val busy: Boolean = false,
    val importing: Boolean = false,
    val progress: Float = -1f,
    val dialog: HairPackDialog? = null
)

class HairPackViewModel(application: Application) : AndroidViewModel(application) {
    private val store = HairPackStore(File(application.filesDir, HairPackStore.FOLDER_NAME))
    private val operationMutex = Mutex()

    private val state = MutableStateFlow(HairPacksUiState())
    val uiState: StateFlow<HairPacksUiState> = state.asStateFlow()

    init {
        launchOperation {
            val app = getApplication<Application>()
            val korean = app.resources.configuration.locales.get(0).language == "ko"
            val catalog = app.assets.open(HairCatalog.ASSET_FILE)
                .use { HairCatalog.parse(it.reader().readText(), korean) }
            state.update { it.copy(catalog = catalog) }
            if (store.resetIfUnreadable()) HairPackDialog.ListReset
            else {
                store.reconcile(catalog)
                null
            }
        }
    }

    fun iconFile(pack: InstalledHairPack): File? = pack.mainModel.icon?.let { store.file(pack, it) }

    fun showDialog(dialog: HairPackDialog) = state.update { it.copy(dialog = dialog) }

    fun dismissDialog() = state.update { it.copy(dialog = null) }

    fun import(uri: Uri) = launchOperation(importing = true) { catalog ->
        val resolver = getApplication<Application>().contentResolver
        val totalBytes = resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null
        } ?: 0L
        val input = resolver.openInputStream(uri) ?: throw IOException("Cannot open the file")
        val staged = ProgressInputStream(input, totalBytes) { progress ->
            state.update { it.copy(progress = progress) }
        }.use { store.stage(it, HairPackReader(requireCatalog(catalog), ::canDecode)) }

        val installed = store.packs().firstOrNull { it.id == staged.pack.id }
        if (installed != null) {
            HairPackDialog.ConfirmReplace(staged, installed.name)
        }
        else {
            store.install(staged, requireCatalog(catalog)).conflict?.let { HairPackDialog.SwitchedOff(it) }
        }
    }

    fun confirmReplace(staged: StagedHairPack) = launchOperation { catalog ->
        store.install(staged, requireCatalog(catalog)).conflict?.let { HairPackDialog.SwitchedOff(it) }
    }

    fun cancelReplace(staged: StagedHairPack) = launchOperation {
        store.discard(staged)
        null
    }

    fun remove(pack: InstalledHairPack) = launchOperation {
        store.remove(pack.id)
        null
    }

    fun setEnabled(pack: InstalledHairPack, enabled: Boolean) = launchOperation { catalog ->
        store.setEnabled(pack.id, enabled, requireCatalog(catalog))
        null
    }

    fun assign(pack: InstalledHairPack, target: String, slots: Map<String, String>) = launchOperation { catalog ->
        store.assign(pack.id, target, slots, requireCatalog(catalog))?.let { HairPackDialog.SwitchedOff(it) }
    }

    /** Runs one store operation off the main thread, then refreshes the list and shows the result. */
    private fun launchOperation(importing: Boolean = false, action: (HairCatalog?) -> HairPackDialog?) {
        viewModelScope.launch {
            operationMutex.withLock {
                state.update { it.copy(busy = true, importing = importing, progress = -1f, dialog = null) }
                val (dialog, packs) = withContext(Dispatchers.IO) {
                    val dialog = try {
                        action(state.value.catalog)
                    }
                    catch (e: Exception) {
                        Log.w(TAG, "Hair pack operation failed", e)
                        HairPackDialog.Failure(e)
                    }
                    dialog to runCatching { store.packs() }.getOrDefault(emptyList())
                }
                state.update { it.copy(packs = packs, busy = false, importing = false, dialog = dialog) }
            }
        }
    }

    private fun requireCatalog(catalog: HairCatalog?): HairCatalog =
        catalog ?: throw IOException("The outfit list is not available")

    /** ImageDecoder fails on truncated files, unlike BitmapFactory. */
    private fun canDecode(file: File): Boolean = try {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, _, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }.recycle()
        true
    }
    catch (_: IOException) {
        false
    }

    private class ProgressInputStream(
        input: InputStream,
        private val totalBytes: Long,
        private val onProgress: (Float) -> Unit
    ) : FilterInputStream(input) {
        private var readBytes = 0L
        private var lastPercent = 0

        override fun read(): Int = super.read().also { if (it >= 0) count(1) }

        override fun read(b: ByteArray, off: Int, len: Int): Int =
            super.read(b, off, len).also { if (it > 0) count(it) }

        private fun count(bytes: Int) {
            readBytes += bytes
            if (totalBytes <= 0) return
            val percent = (readBytes * 100 / totalBytes).toInt().coerceAtMost(100)
            if (percent != lastPercent) {
                lastPercent = percent
                onProgress(percent / 100f)
            }
        }
    }
}
