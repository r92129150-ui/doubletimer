package com.doubletimer.app

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat

class NotificationActionReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_CONTINUE = "com.doubletimer.app.ACTION_CONTINUE"
        const val ACTION_BREAK_5 = "com.doubletimer.app.ACTION_BREAK_5"
        const val ACTION_PAUSE = "com.doubletimer.app.ACTION_PAUSE"
        const val ACTION_LEVEL_DONE = "com.doubletimer.app.ACTION_LEVEL_DONE"
        const val ACTION_PROMPT_EXPIRED = "com.doubletimer.app.ACTION_PROMPT_EXPIRED"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val level = intent.getIntExtra(TimerForegroundService.EXTRA_LEVEL, 1)

        when (intent.action) {
            ACTION_LEVEL_DONE -> {
                val nextLevel = level + 1
                val nextMinutes = (TimerForegroundService.durationForLevel(nextLevel) / 60_000L)

                val yesIntent = Intent(context, NotificationActionReceiver::class.java).apply {
                    action = ACTION_CONTINUE
                    putExtra(TimerForegroundService.EXTRA_LEVEL, nextLevel)
                }
                val yesPending = PendingIntent.getBroadcast(
                    context, 30, yesIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )

                val breakIntent = Intent(context, NotificationActionReceiver::class.java).apply {
                    action = ACTION_BREAK_5
                    putExtra(TimerForegroundService.EXTRA_LEVEL, level)
                }
                val breakPending = PendingIntent.getBroadcast(
                    context, 32, breakIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )

                val pauseIntent = Intent(context, NotificationActionReceiver::class.java).apply {
                    action = ACTION_PAUSE
                }
                val pausePending = PendingIntent.getBroadcast(
                    context, 31, pauseIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )

                val notification = NotificationCompat.Builder(context, TimerForegroundService.CHANNEL_ALERTS)
                    .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                    .setContentTitle("Level $level completed — Want to continue?")
                    .setContentText("Tap YES within 15s for Level $nextLevel ($nextMinutes min) or take a 5m break.")
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setCategory(NotificationCompat.CATEGORY_ALARM)
                    .setVibrate(longArrayOf(0, 300, 120, 300, 120, 420))
                    .setDefaults(NotificationCompat.DEFAULT_SOUND or NotificationCompat.DEFAULT_LIGHTS)
                    .setAutoCancel(true)
                    .addAction(0, "YES — L$nextLevel", yesPending)
                    .addAction(0, "5m Break", breakPending)
                    .addAction(0, "Pause", pausePending)
                    .build()

                nm.notify(TimerForegroundService.NOTIFICATION_ALERT_ID, notification)

                // Schedule 15-second expiry alarm
                val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                val expIntent = Intent(context, NotificationActionReceiver::class.java).apply {
                    action = ACTION_PROMPT_EXPIRED
                    putExtra(TimerForegroundService.EXTRA_LEVEL, level)
                }
                val expPending = PendingIntent.getBroadcast(
                    context, 21, expIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val expireAt = System.currentTimeMillis() + 15_000L
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, expireAt, expPending)
                } else {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, expireAt, expPending)
                }
            }

            ACTION_CONTINUE -> {
                nm.cancel(TimerForegroundService.NOTIFICATION_ALERT_ID)
                val svc = Intent(context, TimerForegroundService::class.java).apply {
                    action = TimerForegroundService.ACTION_START
                    putExtra(TimerForegroundService.EXTRA_LEVEL, level)
                    putExtra(
                        TimerForegroundService.EXTRA_DEADLINE_MS,
                        System.currentTimeMillis() + TimerForegroundService.durationForLevel(level)
                    )
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(svc)
                } else {
                    context.startService(svc)
                }
            }

            ACTION_BREAK_5 -> {
                nm.cancel(TimerForegroundService.NOTIFICATION_ALERT_ID)
                val svc = Intent(context, TimerForegroundService::class.java).apply {
                    action = TimerForegroundService.ACTION_START
                    putExtra(TimerForegroundService.EXTRA_LEVEL, level)
                    putExtra(
                        TimerForegroundService.EXTRA_DEADLINE_MS,
                        System.currentTimeMillis() + 5 * 60_000L
                    )
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(svc)
                } else {
                    context.startService(svc)
                }
            }

            ACTION_PAUSE -> {
                nm.cancel(TimerForegroundService.NOTIFICATION_ALERT_ID)
                val stopIntent = Intent(context, TimerForegroundService::class.java).apply {
                    action = TimerForegroundService.ACTION_STOP
                }
                context.startService(stopIntent)
            }

            ACTION_PROMPT_EXPIRED -> {
                val stopped = NotificationCompat.Builder(context, TimerForegroundService.CHANNEL_ALERTS)
                    .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                    .setContentTitle("Sequence stopped")
                    .setContentText("No response received within 15 seconds after Level $level.")
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    .setVibrate(longArrayOf(0, 400, 150, 400))
                    .setDefaults(NotificationCompat.DEFAULT_SOUND or NotificationCompat.DEFAULT_LIGHTS)
                    .setAutoCancel(true)
                    .build()
                nm.notify(TimerForegroundService.NOTIFICATION_ALERT_ID, stopped)

                val svc = Intent(context, TimerForegroundService::class.java).apply {
                    action = TimerForegroundService.ACTION_STOP
                }
                context.startService(svc)
            }
        }
    }
}
