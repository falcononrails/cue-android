package com.skydive.pixel.ai

import android.content.Context
import java.io.File

enum class ModelKind {
    VLM_LITERT,
    STT_SHERPA_ARCHIVE,
    VAD_ONNX,
}

data class ModelSpec(
    val id: String,
    val title: String,
    val subtitle: String,
    val kind: ModelKind,
    val downloadUrl: String,
    val filename: String,
    val extractedDirName: String? = null,
    val sizeMb: Int,
    val recommended: Boolean = false,
    val isTensorG6Npu: Boolean = false,
)

object ModelCatalog {

    const val ID_GEMMA4_E2B_G6 = "gemma-4-e2b-tensor-g6"
    const val ID_GEMMA4_E4B = "gemma-4-e4b-general"
    const val ID_PARAKEET_V3 = "parakeet-tdt-v3-int8"
    const val ID_MOONSHINE_TINY_EN = "moonshine-tiny-en-int8"
    const val ID_SILERO_VAD = "silero-vad-v5"

    val all: List<ModelSpec> = listOf(
        ModelSpec(
            id = ID_GEMMA4_E2B_G6,
            title = "Gemma 4 E2B IT (Tensor G6 NPU)",
            subtitle = "AOT-compiled for Pixel 11 Pro TPU/NPU • Vision + text • Apache 2.0",
            kind = ModelKind.VLM_LITERT,
            downloadUrl = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it_Google_Tensor_G6.litertlm",
            filename = "gemma-4-E2B-it_Google_Tensor_G6.litertlm",
            sizeMb = 3294,
            recommended = true,
            isTensorG6Npu = true,
        ),
        ModelSpec(
            id = ID_GEMMA4_E4B,
            title = "Gemma 4 E4B IT (GPU/CPU)",
            subtitle = "Higher visual reasoning accuracy • Runs on GPU/CPU fallback",
            kind = ModelKind.VLM_LITERT,
            downloadUrl = "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/resolve/main/gemma-4-E4B-it.litertlm",
            filename = "gemma-4-E4B-it.litertlm",
            sizeMb = 3325,
            recommended = false,
            isTensorG6Npu = false,
        ),
        ModelSpec(
            id = ID_PARAKEET_V3,
            title = "Parakeet TDT 0.6B v3 int8",
            subtitle = "NVIDIA ultra-fast STT (~0.1s) • EN, FR + 23 European languages",
            kind = ModelKind.STT_SHERPA_ARCHIVE,
            downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8.tar.bz2",
            filename = "sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8.tar.bz2",
            extractedDirName = "sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8",
            sizeMb = 466,
            recommended = true,
        ),
        ModelSpec(
            id = ID_MOONSHINE_TINY_EN,
            title = "Moonshine Tiny EN int8",
            subtitle = "Lightweight fast English-only STT • Small RAM footprint",
            kind = ModelKind.STT_SHERPA_ARCHIVE,
            downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-moonshine-tiny-en-int8.tar.bz2",
            filename = "sherpa-onnx-moonshine-tiny-en-int8.tar.bz2",
            extractedDirName = "sherpa-onnx-moonshine-tiny-en-int8",
            sizeMb = 103,
            recommended = false,
        ),
        ModelSpec(
            id = ID_SILERO_VAD,
            title = "Silero VAD v5",
            subtitle = "Voice activity detection for automatic end-of-speech cutoff",
            kind = ModelKind.VAD_ONNX,
            downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad_v5.onnx",
            filename = "silero_vad_v5.onnx",
            sizeMb = 2,
            recommended = true,
        ),
    )

    fun find(id: String): ModelSpec? = all.firstOrNull { it.id == id }

    /**
     * External app-specific storage so both in-app downloads AND `adb push` into
     * `/sdcard/Android/data/com.skydive.pixel/files/models/` work without root.
     */
    fun modelsDir(context: Context): File {
        val dir = context.getExternalFilesDir("models") ?: File(context.filesDir, "models")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun targetPath(context: Context, spec: ModelSpec): File {
        val base = modelsDir(context)
        return if (spec.kind == ModelKind.STT_SHERPA_ARCHIVE && spec.extractedDirName != null) {
            File(base, spec.extractedDirName)
        } else {
            File(base, spec.filename)
        }
    }

    fun isInstalled(context: Context, spec: ModelSpec): Boolean {
        val path = targetPath(context, spec)
        return when (spec.kind) {
            ModelKind.VLM_LITERT -> path.isFile && path.length() > 100L * 1024L * 1024L
            ModelKind.VAD_ONNX -> path.isFile && path.length() > 100_000L
            ModelKind.STT_SHERPA_ARCHIVE -> {
                if (!path.isDirectory) return false
                val files = path.listFiles()?.map { it.name }?.toSet().orEmpty()
                "tokens.txt" in files && files.any { it.endsWith(".onnx") || it.endsWith(".ort") }
            }
        }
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
