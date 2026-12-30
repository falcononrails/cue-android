package io.github.falcononrails.cue.ai

import android.content.Context
import android.os.Build
import androidx.annotation.Keep
import com.google.gson.Gson
import java.io.File

@Keep
enum class ModelKind {
    VLM_LITERT,
    STT_SHERPA_ARCHIVE,
    VAD_ONNX,
}

@Keep
data class ModelSpec(
    val id: String,
    val title: String,
    val subtitle: String,
    val kind: ModelKind,
    val downloadUrl: String,
    val filename: String,
    val sizeBytes: Long,
    val sha256: String,
    val tensor: String? = null,
) {
    val sizeMb: Int get() = (sizeBytes / 1_048_576L).toInt()
    val extractedDirName: String get() = filename.removeSuffix(".tar.bz2")
}

object ModelCatalog {
    const val ID_PARAKEET_V3 = "parakeet-tdt-v3-int8"
    const val ID_MOONSHINE_TINY_EN = "moonshine-tiny-en-int8"
    const val ID_SILERO_VAD = "silero-vad-v5"

    // The USB installer reads this same manifest. A compiled NPU file is specific to one chip.
    private val catalog by lazy {
        requireNotNull(javaClass.getResourceAsStream("/cue-models.json")).bufferedReader().use {
            Gson().fromJson(it, Array<ModelSpec>::class.java).toList()
        }
    }

    internal fun compatibleModels(soc: String): List<ModelSpec> {
        val chip = soc.trim().removePrefix("Google ").trim()
        return catalog.filter { it.tensor == null || it.tensor.equals(chip, ignoreCase = true) }
    }

    val all by lazy { compatibleModels(Build.SOC_MODEL.orEmpty()) }
    val visibleVlmModels by lazy { all.filter { it.kind == ModelKind.VLM_LITERT } }
    val visibleSttModels by lazy { all.filter { it.kind == ModelKind.STT_SHERPA_ARCHIVE } }
    val defaultVision: ModelSpec get() = visibleVlmModels.first()

    fun find(id: String): ModelSpec? = all.firstOrNull { it.id == id }

    fun modelsDir(context: Context): File {
        val dir = context.getExternalFilesDir("models") ?: File(context.filesDir, "models")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun targetPath(context: Context, spec: ModelSpec): File {
        return File(modelsDir(context), spec.extractedDirName)
    }

    fun isInstalled(context: Context, spec: ModelSpec): Boolean = isComplete(targetPath(context, spec), spec)

    internal fun isComplete(path: File, spec: ModelSpec): Boolean {
        if (spec.kind != ModelKind.STT_SHERPA_ARCHIVE) return path.isFile && path.length() == spec.sizeBytes
        if (!path.isDirectory) return false
        fun present(name: String) = File(path, name).let { it.isFile && it.length() > 0 }
        if (!present("tokens.txt")) return false
        val parts = if (spec.id == ID_PARAKEET_V3) listOf("encoder", "decoder", "joiner")
            else listOf("preprocess", "encode", "uncached_decode", "cached_decode")
        return parts.all { present("$it.int8.onnx") || present("$it.onnx") }
    }

    fun findAnyInstalledVlm(context: Context, preferredId: String): ModelSpec? {
        val preferred = find(preferredId)
        if (preferred != null && preferred.kind == ModelKind.VLM_LITERT && isInstalled(context, preferred)) {
            return preferred
        }
        return all.firstOrNull { it.kind == ModelKind.VLM_LITERT && isInstalled(context, it) }
    }

    fun findAnyInstalledStt(context: Context, preferredId: String): ModelSpec? {
        val preferred = find(preferredId)
        if (preferred != null && preferred.kind == ModelKind.STT_SHERPA_ARCHIVE && isInstalled(context, preferred)) {
            return preferred
        }
        return all.firstOrNull { it.kind == ModelKind.STT_SHERPA_ARCHIVE && isInstalled(context, it) }
    }
}
