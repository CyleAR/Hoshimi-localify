package io.github.cylear.hoshimi.localify.hairpacks

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import io.github.cylear.hoshimi.localify.BuildConfig
import io.github.cylear.hoshimi.localify.HoshimiHookMain
import io.github.cylear.hoshimi.localify.TAG
import io.github.cylear.hoshimi.localify.hookUtils.FilesChecker
import java.io.File
import java.io.IOException
import kotlin.concurrent.thread


/**
 * Game side of the hair packs: reads the [HairPackFileList.EXTRA_NAME] extra and mirrors the files
 * into hoshimi-local/models, where the native hooks look for them. Never throws.
 */
object HairPackReceiver {
    private const val AUTHORITY = "${BuildConfig.APPLICATION_ID}.fileprovider"

    private var lastExtra: String? = null
    private var appliedContent: Map<String, String>? = null
    private var deferredExtra: String? = null

    /**
     * Called for every intent seen in the main game process, repeatedly for the same one. The first
     * list is applied, once per process. The game may already have loaded models by the time another
     * list arrives, so that one only asks for a restart. Without the extra the current files stay.
     * The latest extra seen before the IPR config is ready is kept and applied once it is.
     */
    @Synchronized
    fun onIntent(context: Context, intent: Intent?, iprConfigReady: Boolean = true) {
        try {
            val intentExtra = intent?.getStringExtra(HairPackFileList.EXTRA_NAME)
            val deferred = deferredExtra
            // Before readiness, a newer intent replaces the deferred one. Once ready, the latest
            // deferred intent is applied first, falling back to the activity's intentionally passed intent.
            val extra = if (iprConfigReady) deferred ?: intentExtra ?: return
            else intentExtra ?: deferred ?: return
            if (extra == lastExtra) {
                if (deferred != null) deferredExtra = null
                return
            }

            val list = HairPackFileList.parse(extra, AUTHORITY)

            if (!iprConfigReady) {
                // Not ready yet; keep the latest one to apply when initIprConfig finishes.
                deferredExtra = extra
                Log.i(TAG, "[HairPacks] IPR config not ready; deferring hair pack mirror")
                return
            }

            if (deferred != null) deferredExtra = null
            lastExtra = extra
            val applied = appliedContent
            if (applied == null) {
                appliedContent = list.contentKey
                val appContext = context.applicationContext ?: context
                thread(name = "HoshimiHairPacks") { apply(appContext, list) }
            }
            else if (applied != list.contentKey) {
                Log.i(TAG, "[HairPacks] The list changed; it is applied after a restart")
                HoshimiHookMain.showToast(restartMessage(context))
            }
        }
        catch (e: IllegalArgumentException) {
            if (iprConfigReady) deferredExtra = null
            val message = e.message.orEmpty()
            if (message.contains("too many files") || message.contains("max")) {
                Log.e(TAG, "[HairPacks] Hair pack list exceeds the limit, keeping the current files: $message", e)
            }
            else {
                Log.e(TAG, "[HairPacks] Cannot read the hair pack list, keeping the current files", e)
            }
        }
        catch (t: Throwable) {
            if (iprConfigReady) deferredExtra = null
            Log.e(TAG, "[HairPacks] Cannot read the hair pack list, keeping the current files", t)
        }
    }

    private fun apply(context: Context, list: HairPackFileList) {
        try {
            val folder = File(File(context.filesDir, FilesChecker.localizationFilesDir), "models")
            val result = HairPackMirror(
                folder,
                open = { uri ->
                    context.contentResolver.openInputStream(Uri.parse(uri))
                        ?: throw IOException("no data")
                },
                logError = { message, error -> Log.e(TAG, "[HairPacks] $message", error) }
            ).apply(list)
            Log.i(TAG, "[HairPacks] Applied ${list.files.size} file(s): $result")
        }
        catch (t: Throwable) {
            Log.e(TAG, "[HairPacks] Cannot apply the hair packs", t)
        }
    }

    private fun restartMessage(context: Context): String =
        when (context.resources.configuration.locales.get(0).language) {
            "ko" -> "의상이나 헤어스타일이 변경되었습니다. 게임을 완전히 재시작해야 적용됩니다."
            "zh" -> "你的服装或发型已更改。需要完全重启游戏才能生效。"
            else -> "Your outfits or hairstyles have changed. Fully restart the game to apply them."
        }
}
