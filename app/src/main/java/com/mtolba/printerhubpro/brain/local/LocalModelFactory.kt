package com.mtolba.printerhubpro.brain.local

import android.content.Context
import android.content.res.AssetManager
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream

/** The model inside the APK: `assets/llm/model.properties` plus the `.gguf` it names (stored uncompressed). */
class AssetModelLocation(private val assets: AssetManager) : ModelLocation {
    override fun descriptor(): ModelDescriptor? = try {
        assets.open(MANIFEST).use { ModelDescriptor.parse(it.readBytes().toString(Charsets.UTF_8)) }
    } catch (e: FileNotFoundException) {
        null
    }

    override fun open(): InputStream {
        val d = descriptor() ?: throw FileNotFoundException("no model manifest")
        return assets.open("llm/" + d.fileName, AssetManager.ACCESS_STREAMING)
    }

    companion object {
        const val MANIFEST = "llm/model.properties"
    }
}

object LocalModelFactory {
    /** Directory (files/models) that holds the copied model. Backup exclusion is owned by Team 4 (files/models). */
    const val MODEL_DIR = "models"

    fun create(context: Context, config: LocalModelConfig = LocalModelConfig()): LocalModelRuntime {
        val app = context.applicationContext
        val installer = ModelInstaller(AssetModelLocation(app.assets), File(app.filesDir, MODEL_DIR))
        return LocalModelRuntime(installer, { LlamaEngine(app.applicationInfo.nativeLibraryDir) }, config)
    }
}
