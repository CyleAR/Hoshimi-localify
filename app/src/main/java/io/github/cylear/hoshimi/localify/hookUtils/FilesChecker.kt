package io.github.cylear.hoshimi.localify.hookUtils

import android.content.res.XModuleResources
import android.util.Log
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader


object FilesChecker {
    lateinit var filesDir: File
    lateinit var modulePath: String
    const val localizationFilesDir = "hoshimi-local"
    var filesUpdated = false

    fun initAndCheck(fileDir: File, modulePath: String, forceReinstall: Boolean = false) {
        initDir(fileDir, modulePath)

        checkFiles(forceReinstall)
    }

    fun initDir(fileDir: File, modulePath: String) {
        this.filesDir = fileDir
        this.modulePath = modulePath
    }

    fun checkFiles(forceReinstall: Boolean = false) {
        val installedVersion = getInstalledVersion()
        val pluginVersion = getPluginVersion()
        Log.d("HoshimiLocal", "installedVer: $installedVersion, pluginVer: $pluginVersion")
        if (pluginVersion == "0.0") return

        // updateFiles() copies only once per process, so never delete files it would not copy back.
        if (forceReinstall) filesUpdated = false
        if (filesUpdated) return

        if (forceReinstall || installedVersion != pluginVersion) {
            val pluginBasePath = File(filesDir, localizationFilesDir)
            val localFilesDir = File(pluginBasePath, "local-files")
            val versionFile = File(pluginBasePath, "version.txt")
            if (localFilesDir.exists()) {
                deleteRecursively(localFilesDir)
            }
            if (versionFile.exists()) {
                versionFile.delete()
            }
            updateFiles()
        }
    }

    fun updateFiles() {
        if (filesUpdated) return
        if (getPluginVersion() == "0.0") return
        filesUpdated = true

        Log.i("HoshimiLocal", "Updating files...")
        val pluginBasePath = File(filesDir, localizationFilesDir)
        if (!pluginBasePath.exists()) {
            pluginBasePath.mkdirs()
        }

        val assets = XModuleResources.createInstance(modulePath, null).assets
        fun forAllAssetFiles(
            basePath: String,
            action: (String, InputStream?) -> Unit
        ) {
            val assetFiles = assets.list(basePath)!!
            for (file in assetFiles) {
                try {
                    assets.open("$basePath/$file")
                } catch (e: IOException) {
                    action("$basePath/$file", null)
                    forAllAssetFiles("$basePath/$file", action)
                    continue
                }.use {
                    action("$basePath/$file", it)
                }
            }
        }
        forAllAssetFiles(localizationFilesDir) { path, file ->
            val outFile = File(filesDir, path)
            if (file == null) {
                outFile.mkdirs()
            } else {
                outFile.outputStream().use { out ->
                    file.copyTo(out)
                }
            }
        }

        Log.i("HoshimiLocal", "Updated")
    }

    fun getPluginVersion(): String {
        val assets = XModuleResources.createInstance(modulePath, null).assets

        for (i in assets.list(localizationFilesDir).orEmpty()) {
            if (i.toString() == "version.txt") {
                return assets.open("$localizationFilesDir/$i").use { convertToString(it).trim().ifEmpty { "0.0" } }
            }
        }
        return "0.0"
    }

    fun getInstalledVersion(): String {
        val pluginFilesDir = File(filesDir, localizationFilesDir)
        if (!pluginFilesDir.exists()) return "0.0"

        val versionFile = File(pluginFilesDir, "version.txt")
        if (!versionFile.exists()) return "0.0"
        return versionFile.readText().trim()
    }

    fun convertToString(inputStream: InputStream?): String {
        val stringBuilder = StringBuilder()
        var reader: BufferedReader? = null
        try {
            reader = BufferedReader(InputStreamReader(inputStream))
            var line: String?
            while (reader.readLine().also { line = it } != null) {
                stringBuilder.append(line)
            }
        } catch (e: IOException) {
            e.printStackTrace()
        } finally {
            if (reader != null) {
                try {
                    reader.close()
                } catch (e: IOException) {
                    e.printStackTrace()
                }
            }
        }
        return stringBuilder.toString()
    }

    private fun deleteRecursively(file: File): Boolean {
        if (file.isDirectory) {
            val children = file.listFiles()
            if (children != null) {
                for (child in children) {
                    val success = deleteRecursively(child)
                    if (!success) {
                        return false
                    }
                }
            }
        }
        return file.delete()
    }

    fun cleanAssets() {
        val pluginBasePath = File(filesDir, localizationFilesDir)
        val localFilesDir = File(pluginBasePath, "local-files")

        val resourceDir = File(localFilesDir, "resource")
        val genericTransDir = File(localFilesDir, "genericTrans")
        val genericTransFile = File(localFilesDir, "generic.json")
        val i18nFile = File(localFilesDir, "localization.json")
        val masterTransDir = File(localFilesDir, "masterTrans")

        if (deleteRecursively(resourceDir)) {
            resourceDir.mkdirs()
        }
        if (deleteRecursively(genericTransDir)) {
            genericTransDir.mkdirs()
        }
        if (deleteRecursively(masterTransDir)) {
            masterTransDir.mkdirs()
        }
        if (genericTransFile.exists()) {
            genericTransFile.writeText("{}")
        }
        if (i18nFile.exists()) {
            i18nFile.writeText("{}")
        }
        
        // Delete version.txt so the plugin knows the assets have been wiped
        // and needs to extract them again next time useBuiltInAssets is true.
        val versionFile = File(pluginBasePath, "version.txt")
        if (versionFile.exists()) {
            versionFile.delete()
        }
    }
}
