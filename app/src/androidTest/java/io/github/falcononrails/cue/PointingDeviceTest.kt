package io.github.falcononrails.cue

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import io.github.falcononrails.cue.accessibility.AndroidPointHost
import io.github.falcononrails.cue.accessibility.CueAccessibilityService
import io.github.falcononrails.cue.core.FastPathRouter
import io.github.falcononrails.cue.core.Location
import io.github.falcononrails.cue.core.PointLocator
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opt in with -e pointSetting "Screen timeout" on a test device. Start on Settings home,
 * then bind Cue Accessibility during the first 10s (instrumentation restarts the process). */
class PointingDeviceTest {
    @Test fun pointToSetting() = runBlocking {
        val subject = InstrumentationRegistry.getArguments().getString("pointSetting").orEmpty()
        assumeTrue(subject.isNotBlank())
        val service = withTimeout(10000) {
            while (CueAccessibilityService.getInstance() == null) delay(150)
            checkNotNull(CueAccessibilityService.getInstance())
        }
        val host = AndroidPointHost(service)
        val screen = host.capture()
        check(screen.packageName == host.settingsPackage) { "Start on the Settings home page" }
        val request = checkNotNull(FastPathRouter.pointRequest("Where is the $subject setting?"))
        check(request.find(screen) == null) { "Choose an offscreen setting" }
        val location = PointLocator(host).locate(request, screen)
        check(location is Location.Found) { "Lookup failed: ${location.javaClass.simpleName}" }
        val result = location.node
        check(!result.editable && result.displayLabel().equals(subject, true))
        check(service.showHighlightNode(result.id, location.screen))
        Log.i("PointingDeviceTest", "Marked $subject at ${result.centerX()},${result.centerY()}")
        delay(3000)
        check(host.capture().windowId == location.screen.windowId)
    }
}
