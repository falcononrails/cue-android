package io.github.falcononrails.cue.agent

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.SystemClock
import android.provider.MediaStore
import android.view.KeyEvent
import io.github.falcononrails.cue.core.AppEntry
import io.github.falcononrails.cue.core.SpokenTask

/** Use the player's public intents and Android's active media session. No notification access. */
internal class AndroidMedia(private val context: Context) {
    fun playing() = context.getSystemService(AudioManager::class.java).isMusicActive

    fun transport(key: SpokenTask.Key): String {
        val audio = context.getSystemService(AudioManager::class.java)
        val (code, message) = when (key) {
            SpokenTask.Key.NEXT -> KeyEvent.KEYCODE_MEDIA_NEXT to "Next track"
            SpokenTask.Key.PREVIOUS -> KeyEvent.KEYCODE_MEDIA_PREVIOUS to "Previous track"
            SpokenTask.Key.PAUSE -> KeyEvent.KEYCODE_MEDIA_PAUSE to "Pause"
            SpokenTask.Key.RESUME -> KeyEvent.KEYCODE_MEDIA_PLAY to "Resume"
        }
        val time = SystemClock.uptimeMillis()
        for (action in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            audio.dispatchMediaKeyEvent(KeyEvent(time, SystemClock.uptimeMillis(), action, code, 0))
        }
        return message
    }

    fun request(app: AppEntry?, query: String, play: Boolean): Boolean {
        if (app == null && !play) return false
        val action = if (play) MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH else Intent.ACTION_SEARCH
        val intent = Intent(action).apply {
            setPackage(app?.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(SearchManager.QUERY, query)
            if (play) putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
        }
        return try {
            val handler = intent.resolveActivity(context.packageManager) ?: return false
            if (app != null && app.packageName != handler.packageName) return false
            context.startActivity(intent)
            true
        } catch (_: android.content.ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }
}
