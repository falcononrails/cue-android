package com.skydive.pixel.agent

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.skydive.pixel.ui.MainActivity

class VoiceAgentForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                AgentOrchestrator.getInstance(applicationContext).stopNow("Service stopped")
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_LISTEN -> {
                AgentOrchestrator.getInstance(applicationContext).startVoiceCommand()
            }

            else -> {
                ServiceCompat.startForeground(
                    this,
                    NOTIF_ID,
                    buildNotification(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
                )
            }
        }
        return START_STICKY
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val listenIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, VoiceAgentForegroundService::class.java).apply { action = ACTION_LISTEN },
            PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, VoiceAgentForegroundService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Skydive Pixel")
            .setContentText("Local on-device voice agent active")
            .setContentIntent(openIntent)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_btn_speak_now, "Listen", listenIntent)
            .addAction(android.R.drawable.ic_delete, "Stop", stopIntent)
            .build()
    }

    private fun ensureChannel() {
        val mgr = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Skydive Pixel Voice Agent",
            NotificationManager.IMPORTANCE_LOW,
        )
        mgr.createNotificationChannel(channel)
    }

    companion object {
        const val ACTION_START = "com.skydive.pixel.ACTION_START"
        const val ACTION_STOP = "com.skydive.pixel.ACTION_STOP"
        const val ACTION_LISTEN = "com.skydive.pixel.ACTION_LISTEN"
        private const val CHANNEL_ID = "skydive_agent"
        private const val NOTIF_ID = 4201
    }
}
