package io.github.falcononrails.cue.agent

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.text.format.DateFormat
import io.github.falcononrails.cue.core.SystemQueryKind
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object DeviceInfoHelper {

    fun resolve(context: Context, kind: SystemQueryKind): String = when (kind) {
        SystemQueryKind.ANDROID_VERSION -> {
            "Android ${Build.VERSION.RELEASE} on ${Build.MODEL}"
        }

        SystemQueryKind.BATTERY -> {
            val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            val pct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
            val statusIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val status = statusIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
            when {
                pct in 0..100 && charging -> "$pct%, charging"
                pct in 0..100 -> "$pct% battery"
                else -> "Battery level unavailable"
            }
        }

        SystemQueryKind.TIME -> {
            val pattern = if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a"
            SimpleDateFormat(pattern, Locale.getDefault()).format(Date())
        }

        SystemQueryKind.DATE -> {
            SimpleDateFormat("EEEE, MMMM d", Locale.getDefault()).format(Date())
        }
    }
}
