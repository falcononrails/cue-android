package io.github.falcononrails.cue

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.WaveReader
import io.github.falcononrails.cue.accessibility.SetOfMarkAnnotator
import io.github.falcononrails.cue.agent.AgentOrchestrator
import io.github.falcononrails.cue.ai.ModelCatalog
import io.github.falcononrails.cue.ai.transcribe
import io.github.falcononrails.cue.core.ActionParser
import io.github.falcononrails.cue.core.AgentAction
import io.github.falcononrails.cue.core.AppSearch
import io.github.falcononrails.cue.core.AppEntry
import io.github.falcononrails.cue.core.FastPathRouter
import io.github.falcononrails.cue.core.SafetyGuard
import io.github.falcononrails.cue.core.UiNode
import io.github.falcononrails.cue.core.UiSnapshot
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Opt in with -e cueBench true. Uses only synthetic pixels and bundled sample speech. */
class CueBenchmark {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val args = InstrumentationRegistry.getArguments()

    @Test
    fun routing() {
        assumeTrue(args.getString("cueBench") == "true")
        val screen = UiSnapshot("com.android.settings", 1080, 2400, (1..120).map {
            UiNode(it, text = if (it == 114) "Network & internet" else "Choice $it", clickable = true)
        })
        val apps = (1..200).map {
            AppEntry(if (it == 184) "Weather" else "Application $it", "pkg$it", listOf("label $it", "short $it"))
        }
        val launcher = screen.copy(packageName = "demo.launcher",
            nodes = listOf(UiNode(1, contentDescription = "Chrome", clickable = true)))
        val chrome = listOf(AppEntry("Chrome", "com.android.chrome"))
        check(FastPathRouter.route("Show me Chrome", launcher, chrome) is AgentAction.HighlightNode)
        check(FastPathRouter.route("Open Chrome", launcher, chrome) is AgentAction.LaunchApp)
        check(FastPathRouter.route("Mm, can you scroll and show me more restaurants?", screen) is AgentAction.Scroll)
        for (command in listOf("What time is it?", "Circle the network setting", "Open Weather app", "Tap network")) {
            val times = LongArray(240)
            for (i in -80 until times.size) {
                val start = System.nanoTime()
                val action = FastPathRouter.route(command, screen, apps)
                if (action is AgentAction.TapNode || action is AgentAction.LaunchApp) {
                    SafetyGuard.evaluate(action, screen, command)
                }
                if (i >= 0) times[i] = System.nanoTime() - start
                check(action !is AgentAction.EscalateToVision)
            }
            times.sort()
            Log.i("CueBench", "$command median=${times[120] / 1000}us p95=${times[228] / 1000}us")
        }
    }

    @Test
    fun lookup() = runBlocking {
        assumeTrue(args.getString("cueBench") == "true")
        val spec = args.getString("visionModel")?.let { requireNotNull(ModelCatalog.find(it)) }
            ?: ModelCatalog.defaultVision
        val engine = AgentOrchestrator.getInstance(context).visionEngine
        val examples = listOf(
            "Nearby restaurants?" to "restaurants",
            "How many minutes are left?" to null,
            "Any pharmacies around here?" to "pharmacies",
            "What's the speed limit?" to null,
            "Des cafés à proximité ?" to "cafés",
            "Are any restaurants visible on the screen?" to null,
            "Nearby restaurants" to "restaurants",
            "Read the name of the road" to null,
        )
        val correct = examples.count { (goal, expected) ->
            val result = engine.classifySearch(spec, goal).getOrThrow()
            val query = AppSearch.spokenQuery(result.rawText, goal)
            Log.i("CueBench", "lookup=$goal correct=${expected == query} ms=${result.latencyMs}")
            query == expected
        }
        Log.i("CueBench", "Lookup decisions $correct/${examples.size}")
        check(correct == examples.size) { "Unexpected lookup decisions ($correct/${examples.size})" }
    }

    @Test
    fun vision() = runBlocking {
        assumeTrue(args.getString("cueBench") == "true")
        val spec = args.getString("visionModel")?.let { requireNotNull(ModelCatalog.find(it)) }
            ?: ModelCatalog.defaultVision
        val engine = AgentOrchestrator.getInstance(context).visionEngine
        val backend = engine.ensureLoaded(spec).getOrThrow()
        val labels = listOf("Account", "Settings", "Help", "About", "Storage", "Privacy", "Languages", "Display")
        val screen = UiSnapshot("fixture", 1080, 2400, labels.mapIndexed { i, label ->
            UiNode(i + 1, text = label, clickable = true, boundsLeft = 64, boundsRight = 1016,
                boundsTop = 320 + i * 240, boundsBottom = 520 + i * 240)
        })
        val image = Bitmap.createBitmap(1080, 2400, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 62f }
        Canvas(image).apply {
            drawColor(Color.WHITE)
            drawText("Available credits: 275", 90f, 160f, paint)
            screen.nodes.forEach {
                paint.color = Color.LTGRAY
                drawRect(64f, it.boundsTop.toFloat(), 1016f, it.boundsBottom.toFloat(), paint)
                paint.color = Color.BLACK
                drawText(it.text, 160f, it.centerY() + 20f, paint)
            }
        }
        try {
            for (qa in listOf(false, true)) {
                val goal = if (qa) "How many credits are available? Answer with the number." else "Tap Privacy"
                val summary = if (qa) "" else screen.toCompactPromptString()
                val times = mutableListOf<Long>()
                repeat(6) { i ->
                    val start = SystemClock.elapsedRealtime()
                    val jpeg = SetOfMarkAnnotator.annotateToJpeg(image, screen, drawBadges = !qa)
                    val result = engine.analyzeScreenAndDecide(spec, goal, jpeg, summary, emptyList(), qa).getOrThrow()
                    val elapsed = SystemClock.elapsedRealtime() - start
                    val correct = if (qa) result.rawText.contains("275")
                        else (ActionParser.parse(result.rawText) as? AgentAction.TapNode)?.nodeId == 6
                    Log.i("CueBench", "$backend qa=$qa inference=${result.latencyMs} total=$elapsed correct=$correct")
                    check(correct) { "Unexpected reply for $goal = ${result.rawText.take(180)}" }
                    if (i > 0) times += elapsed
                }
                Log.i("CueBench", "qa=$qa median=${times.sorted()[2]}ms")
            }
            for (size in listOf(46f, 38f, 32f)) {
                paint.textSize = size
                Canvas(image).apply {
                    drawColor(Color.WHITE)
                    repeat(19) { i ->
                        drawText("Item $i    Reference ${1749 + i * 17}", 54f, 120f + i * 115f, paint)
                    }
                }
                val jpeg = SetOfMarkAnnotator.annotateToJpeg(image, screen, drawBadges = false)
                val response = engine.analyzeScreenAndDecide(spec,
                    "What is the reference number for item 12? Answer with the number only.",
                    jpeg, "", emptyList(), true).getOrThrow()
                Log.i("CueBench", "size=$size correct=${response.rawText.contains("1953")} ms=${response.latencyMs}")
            }
        } finally {
            image.recycle()
        }
    }

    @Test
    fun speech() = runBlocking {
        assumeTrue(args.getString("cueBench") == "true")
        val spec = requireNotNull(ModelCatalog.find(ModelCatalog.ID_PARAKEET_V3))
        val dir = ModelCatalog.targetPath(context, spec)
        val speech = AgentOrchestrator.getInstance(context).speechEngine
        speech.ensureLoaded(spec.id)
        speech.release()
        val clips = listOf("en", "fr").map { WaveReader.readWave(File(dir, "test_wavs/$it.wav").path) }
        val baseline = mutableMapOf<Int, String>()
        for (threads in listOf(4, 2, 3, 5, 6)) {
            val config = requireNotNull(speech.buildSherpaConfig(dir))
            config.modelConfig.numThreads = threads
            val recognizer = OfflineRecognizer(null, config)
            try {
                val times = mutableListOf<Long>()
                repeat(8) { i ->
                    val idx = i % clips.size
                    val clip = clips[idx]
                    val start = SystemClock.elapsedRealtime()
                    val result = recognizer.transcribe(clip.samples, clip.sampleRate)
                    val elapsed = SystemClock.elapsedRealtime() - start
                    check(result.isNotBlank())
                    check(baseline.getOrPut(idx) { result } == result)
                    if (i > 1) times += elapsed
                }
                Log.i("CueBench", "threads=$threads en/fr=$times")
            } finally {
                recognizer.release()
            }
        }
    }
}
