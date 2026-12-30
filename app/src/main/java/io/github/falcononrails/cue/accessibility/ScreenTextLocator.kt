package io.github.falcononrails.cue.accessibility

import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import io.github.falcononrails.cue.core.FastPathRouter
import io.github.falcononrails.cue.core.SafetyGuard
import io.github.falcononrails.cue.core.UiNode
import io.github.falcononrails.cue.core.UiSnapshot
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/** A read-only fallback for explicit pointing at text that has no accessibility node. */
internal class ScreenTextLocator {
    private val reader by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    suspend fun find(service: CueAccessibilityService, screen: UiSnapshot, subject: String): UiNode? {
        val wanted = FastPathRouter.normalize(subject)
        if (wanted.isBlank() || screen.packageName.isBlank() ||
            SafetyGuard.isBlockedPackage(screen.packageName)) return null
        val frame = service.captureScreenshotBitmap() ?: return null
        if (frame.width != screen.screenWidth || frame.height != screen.screenHeight) {
            frame.recycle()
            return null
        }
        // ML Kit may still be reading the bitmap after cancellation.
        val rect = try {
            val result = reader.process(InputImage.fromBitmap(frame, 0))
            result.addOnCompleteListener { frame.recycle() }
            withTimeoutOrNull(1800) {
                suspendCancellableCoroutine<Rect?> { continuation ->
                    result.addOnCompleteListener { task ->
                        if (!continuation.isActive) return@addOnCompleteListener
                        val match = if (!task.isSuccessful) null else task.result.textBlocks
                            .flatMap { it.lines }.flatMap { line ->
                                if (FastPathRouter.normalize(line.text) == wanted) listOfNotNull(line.boundingBox)
                                else line.elements.filter { FastPathRouter.normalize(it.text) == wanted }
                                    .mapNotNull { it.boundingBox }
                            }.singleOrNull()
                        continuation.resume(match)
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: RuntimeException) {
            frame.recycle()
            null
        } ?: return null
        val fresh = service.captureUiSnapshot()
        if (fresh.windowId != screen.windowId || fresh.packageName != screen.packageName ||
            fresh.nodes != screen.nodes || rect.isEmpty) return null
        return UiNode(-1, text = subject, packageName = screen.packageName, boundsLeft = rect.left,
            boundsRight = rect.right, boundsTop = rect.top, boundsBottom = rect.bottom)
    }
}
