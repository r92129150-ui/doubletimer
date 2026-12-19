package com.doubletimer.app

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat

/**
 * Keeps the Double Timer countdown active in the background using a persistent
 * foreground notification plus AlarmManager exact alarms for level completion
 * and the 15-second confirmation window.
 */
class TimerForegroundService : Service() {

    companion object {
        const val CHANNEL_ONGOING = "double_timer_ongoing"
        const val CHANNEL_ALERTS = "double_timer_alerts"
        const val NOTIFICATION_ONGOING_ID = 1001
        const val NOTIFICATION_ALERT_ID = 1002

        const val ACTION_START = "com.doubletimer.app.START_TIMER"
        const val ACTION_STOP = "com.doubletimer.app.STOP_TIMER"
        const val EXTRA_LEVEL = "level"
        const val EXTRA_DEADLINE_MS = "deadline_ms"

        fun durationForLevel(level: Int): Long {
            return if (level <= 1) 120_000L else (level - 1).toLong() * 300_000L
        }
    }

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        createChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val level = intent.getIntExtra(EXTRA_LEVEL, 1)
                val deadlineMs = intent.getLongExtra(
                    EXTRA_DEADLINE_MS,
                    System.currentTimeMillis() + durationForLevel(level)
                )
                acquireWakeLock()
                startForeground(NOTIFICATION_ONGOING_ID, buildOngoingNotification(level, deadlineMs))
                scheduleExactAlarm(level, deadlineMs)
            }
            ACTION_STOP -> {
                cancelExactAlarms()
                releaseWakeLock()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        releaseWakeLock()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            val ongoing = NotificationChannel(
                CHANNEL_ONGOING,
                "Active Countdown",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows the running Double Timer level countdown"
            }

            val alerts = NotificationChannel(
                CHANNEL_ALERTS,
                "Level Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Alerts when a level finishes or the 15-second prompt expires"
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 300, 120, 300, 120, 420)
            }

            nm.createNotificationChannel(ongoing)
            nm.createNotificationChannel(alerts)
        }
    }

    private fun buildOngoingNotification(level: Int, deadlineMs: Long): Notification {
        val openIntent = packageManager.getLaunchIntentForPackage(packageName)
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val pauseIntent = Intent(this, NotificationActionReceiver::class.java).apply {
            action = NotificationActionReceiver.ACTION_PAUSE
        }
        val pausePending = PendingIntent.getBroadcast(
            this,
            10,
            pauseIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ONGOING)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("Double Timer · Level $level")
            .setContentText("Countdown active in background")
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setWhen(deadlineMs)
            .setOngoing(true)
            .setContentIntent(openPending)
            .addAction(0, "Pause", pausePending)
            .build()
    }

    private fun scheduleExactAlarm(level: Int, deadlineMs: Long) {
        val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val doneIntent = Intent(this, NotificationActionReceiver::class.java).apply {
            action = NotificationActionReceiver.ACTION_LEVEL_DONE
            putExtra(EXTRA_LEVEL, level)
        }
        val pi = PendingIntent.getBroadcast(
            this,
            20,
            doneIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, deadlineMs, pi)
        } else {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, deadlineMs, pi)
        }
    }

    private fun cancelExactAlarms() {
        val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        for (reqCode in listOf(20, 21)) {
            val intent = Intent(this, NotificationActionReceiver::class.java)
            val pi = PendingIntent.getBroadcast(
                this,
                reqCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            am.cancel(pi)
        }
    }

    private fun acquireWakeLock() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (wakeLock?.isHeld != true) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DoubleTimer::CountdownLock")
            wakeLock?.acquire(60 * 60 * 1000L)
        }
    }

    private fun releaseWakeLock() {
        if (wakeLock?.isHeld == true) {
            wakeLock?.release()
        }
        wakeLock = null
    }
}
