package io.github.cylear.hoshimi.localify

import android.app.Activity
import android.content.Intent
import android.util.Log
import android.widget.Toast
import androidx.core.content.FileProvider
import io.github.cylear.hoshimi.localify.hairpacks.HairCatalog
import io.github.cylear.hoshimi.localify.hairpacks.HairPackFileList
import io.github.cylear.hoshimi.localify.hairpacks.HairPackStore
import io.github.cylear.hoshimi.localify.hookUtils.FilesChecker
import io.github.cylear.hoshimi.localify.mainUtils.json
import io.github.cylear.hoshimi.localify.models.IdolyprideConfig
import io.github.cylear.hoshimi.localify.models.ProgramConfig
import io.github.cylear.hoshimi.localify.models.ProgramConfigSerializer
import kotlinx.serialization.SerializationException
import java.io.File


interface IHasConfigItems {
    var config: IdolyprideConfig
    var programConfig: ProgramConfig

    fun saveConfig() {}  // do nothing
}

interface IConfigurableActivity<T : Activity> : IHasConfigItems


fun <T> T.getConfigContent(): String where T : Activity {
    val configFile = File(filesDir, "ipr-config.json")
    return if (configFile.exists()) {
        configFile.readText()
    } else {
        Toast.makeText(this, "First launch detected, initialising configuration file...", Toast.LENGTH_SHORT).show()
        configFile.writeText("{}")
        "{}"
    }
}

fun <T> T.getProgramConfigContent(
    excludes: List<String> = emptyList(),
    origProgramConfig: ProgramConfig? = null
): String where T : Activity {
    val configFile = File(filesDir, "localify-config.json")
    if (excludes.isEmpty()) {
        return if (configFile.exists()) {
            configFile.readText()
        } else {
            "{}"
        }
    } else {
        return if (origProgramConfig == null) {
            if (configFile.exists()) {
                val parsedConfig = json.decodeFromString<ProgramConfig>(configFile.readText())
                json.encodeToString(ProgramConfigSerializer(excludes), parsedConfig)
            } else {
                "{}"
            }
        } else {
            json.encodeToString(ProgramConfigSerializer(excludes), origProgramConfig)
        }
    }
}

fun <T> T.loadConfig() where T : Activity, T : IHasConfigItems {
    val configStr = getConfigContent()
    config = try {
        json.decodeFromString<IdolyprideConfig>(configStr)
    } catch (e: SerializationException) {
        Toast.makeText(this, "Configuration file error: $e", Toast.LENGTH_SHORT).show()
        IdolyprideConfig()
    }
    saveConfig()

    val programConfigStr = getProgramConfigContent()
    programConfig = try {
        json.decodeFromString<ProgramConfig>(programConfigStr)
    } catch (e: SerializationException) {
        ProgramConfig()
    }
    if (programConfig.useAPIAssetsURL.isEmpty()) {
        programConfig.useAPIAssetsURL = getString(R.string.default_assets_check_api)
    }
}

fun <T> T.updateCurrentResourceVersionForGameStart() where T : Activity, T : IHasConfigItems {
    val version = when {
        programConfig.cleanLocalAssets -> ""
        programConfig.useAPIAssets -> {
            val versionFile = File(filesDir, "remote_files/version.txt")
            if (versionFile.exists()) versionFile.readText().trim() else ""
        }
        programConfig.useBuiltInAssets -> {
            try {
                assets.open("${FilesChecker.localizationFilesDir}/version.txt").use {
                    FilesChecker.convertToString(it).trim()
                }
            }
            catch (_: Exception) {
                ""
            }
        }
        else -> programConfig.currentResourceVersion
    }

    programConfig.currentResourceVersion = version
    File(filesDir, "localify-config.json").writeText(json.encodeToString(ProgramConfig.serializer(), programConfig))
    if (this is MainActivity) {
        programConfig.p = false
        programConfigViewModel.configState.value = programConfig.copy(p = true)
    }
}

fun <T> T.onClickStartGame(requestedPackage: String? = null, openPrivateServers: Boolean = false) where T : Activity, T : IHasConfigItems {
    val gamePackageName = TargetGamePackages.findInstalled(this, requestedPackage)
    if (gamePackageName == null) {
        Toast.makeText(this, "Game package not found.", Toast.LENGTH_SHORT).show()
        return
    }

    val lastStartPluginVersionFile = File(filesDir, "lastStartPluginVersion.txt")
    val lastStartPluginVersion = if (lastStartPluginVersionFile.exists()) {
        lastStartPluginVersionFile.readText()
    }
    else {
        "null"
    }
    val packInfo = packageManager.getPackageInfo(packageName, 0)
    val version = packInfo.versionName
    val versionCode = packInfo.longVersionCode
    val currentPluginVersion = "$version ($versionCode)"
    if (lastStartPluginVersion != currentPluginVersion) {  // Plugin version updated, force check resource updates
        lastStartPluginVersionFile.writeText(currentPluginVersion)
        programConfig.useBuiltInAssets = true
        
        // Force delete version.txt so FilesChecker detects 0.0 and extracts the new APK assets
        val pluginFilesDir = File(filesDir, "hoshimi-local")
        val versionFile = File(pluginFilesDir, "version.txt")
        if (versionFile.exists()) {
            versionFile.delete()
        }
    }
    updateCurrentResourceVersionForGameStart()

    val intent = Intent().apply {
        setClassName(
            gamePackageName,
            "com.google.firebase.MessagingUnityPlayerActivity"
        )
        putExtra("iprData", getConfigContent())
        putExtra("openPrivateServers", openPrivateServers)
        if (openPrivateServers) putExtra("privateServerDraft", programConfig.privateServerUrl)
        putExtra(
            "localData",
            getProgramConfigContent(listOf("localAPIAssetsVersion",
                "currentResourceVersion", "p"), programConfig)
        )
        putExtra("lVerName", version)
        flags = Intent.FLAG_ACTIVITY_NEW_TASK
    }

    val updateAPIFile = File(filesDir, "remote_files/remote.zip")
    val targetFile = if (programConfig.useAPIAssets && updateAPIFile.exists()) {
        updateAPIFile
    }
    else {
        null
    }

    if (targetFile != null) {
        val dirUri = FileProvider.getUriForFile(
            this,
            "${BuildConfig.APPLICATION_ID}.fileprovider",
            File(targetFile.absolutePath)
        )
        // intent.setDataAndType(dirUri, "resource/file")

        TargetGamePackages.all.forEach {
            grantUriPermission(
                it,
                dirUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
        intent.putExtra("resource_file", dirUri)
        // intent.clipData = ClipData.newRawUri("resource_file", dirUri)
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    }

    putHairPacks(intent, gamePackageName)
    startActivity(intent)
}

/** Tells the game which pack files to use and lets it read exactly those files. */
private fun Activity.putHairPacks(intent: Intent, gamePackageName: String) {
    try {
        val store = HairPackStore(File(filesDir, HairPackStore.FOLDER_NAME))
        val list = if (store.packs().isEmpty()) {
            HairPackFileList()
        }
        else {
            val catalog = assets.open(HairCatalog.ASSET_FILE).use { HairCatalog.parse(it.reader().readText()) }
            HairPackFileList.build(store.reconcileForLaunch(catalog), catalog) { pack, file ->
                val uri = FileProvider.getUriForFile(
                    this,
                    "${BuildConfig.APPLICATION_ID}.fileprovider",
                    store.file(pack, file)
                )
                grantUriPermission(gamePackageName, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                uri.toString()
            }
        }
        if (list.files.size > HairPackFileList.MAX_FILES) {
            Log.e(TAG, "[HairPacks] Too many pack files: ${list.files.size}")
            Toast.makeText(this,
                getString(R.string.hair_pack_too_many_files, list.files.size, HairPackFileList.MAX_FILES),
                Toast.LENGTH_LONG).show()
            return
        }
        intent.putExtra(HairPackFileList.EXTRA_NAME, list.toJson())
    }
    catch (e: Exception) {
        // Without the extra the game keeps the files it has.
        Log.e(TAG, "[HairPacks] Cannot send the packs to the game", e)
    }
}
