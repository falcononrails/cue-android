package com.skydive.pixel.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import android.os.SystemClock
import android.util.Log
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.Message
import java.io.ByteArrayOutputStream

/** Test the actual driver and model once. No user screenshots enter calibration. */
internal class PortableBackends(context: Context) {
    private val choices = context.getSharedPreferences("vision_backends", Context.MODE_PRIVATE)
    private fun key(spec: ModelSpec) = "v2-litert-0.21-140/${Build.FINGERPRINT}/${spec.sha256}"

    fun useCpu(spec: ModelSpec) {
        choices.edit().putString(key(spec), CPU).apply()
    }

    fun select(spec: ModelSpec, open: (String) -> Engine, warm: (Engine) -> Conversation?): String {
        val key = key(spec)
        choices.getString(key, null)?.let { return it }

        // A bad native driver can kill the process without throwing. Avoid a crash loop on restart.
        if (!choices.edit().putString(key, CPU).commit()) return CPU
        val cpu = measure(CPU, open, warm)
        val gpu = measure(GPU, open, warm)
        val choice = faster(cpu, gpu)
        Log.i("SkydivePixel", "Portable vision CPU=$cpu ms GPU=$gpu ms selected=$choice")
        choices.edit().putString(key, choice).apply()
        return choice
    }

    @OptIn(ExperimentalApi::class)
    private fun measure(name: String, open: (String) -> Engine, warm: (Engine) -> Conversation?): Long? = try {
        // Use the same conversation cloning path as a real screenshot. Never hold both engines.
        open(name).use { engine ->
            val template = warm(engine) ?: return null
            template.use {
                val times = listOf("275", "946", "582", "391").map { digits ->
                    val message = Message.user(Contents.of(
                        Content.ImageBytes(sample(digits)),
                        Content.Text("Question: Read the number in the image. Reply with digits only."),
                    ))
                    val start = SystemClock.elapsedRealtime()
                    val answer = template.clone().use { conversation -> conversation.sendMessage(message).toString() }
                    if (answer.trim().trimEnd('.') != digits) return null
                    SystemClock.elapsedRealtime() - start
                }
                Log.i("SkydivePixel", "Portable $name sample times $times ms")
                times.drop(1).sorted()[1]
            }
        }
    } catch (failure: Exception) {
        Log.w("SkydivePixel", "$name probe failed: ${failure.javaClass.simpleName}")
        null
    } catch (_: LinkageError) {
        null
    }

    private fun sample(digits: String): ByteArray {
        val bitmap = Bitmap.createBitmap(480, 960, Bitmap.Config.ARGB_8888)
        try {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                textSize = 140f
                textAlign = Paint.Align.CENTER
            }
            Canvas(bitmap).apply {
                drawColor(Color.WHITE)
                drawText(digits, 240f, 520f, paint)
            }
            return ByteArrayOutputStream().use {
                check(bitmap.compress(Bitmap.CompressFormat.JPEG, 82, it))
                it.toByteArray()
            }
        } finally {
            bitmap.recycle()
        }
    }

    companion object {
        const val CPU = "CPU"
        const val GPU = "GPU"

        // When the timings are close, prefer CPU to avoid extra GPU memory and startup cost.
        fun faster(cpuMs: Long?, gpuMs: Long?) =
            if (gpuMs != null && (cpuMs == null || gpuMs < cpuMs * 0.9)) GPU else CPU
    }
}
