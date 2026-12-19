package com.doubletimer.app;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import androidx.core.app.NotificationCompat;

public class NotificationActionReceiver extends BroadcastReceiver {

    public static final String ACTION_CONTINUE = "com.doubletimer.app.ACTION_CONTINUE";
    public static final String ACTION_BREAK_5 = "com.doubletimer.app.ACTION_BREAK_5";
    public static final String ACTION_PAUSE = "com.doubletimer.app.ACTION_PAUSE";
    public static final String ACTION_LEVEL_DONE = "com.doubletimer.app.ACTION_LEVEL_DONE";
    public static final String ACTION_PROMPT_EXPIRED = "com.doubletimer.app.ACTION_PROMPT_EXPIRED";

    public static final String PREFS_NAME = "double_timer_native";

    public static void triggerVibration(Context context, long[] pattern) {
        try {
            Vibrator v = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
            if (v == null || !v.hasVibrator()) return;
            if (Build.VERSION.SDK_INT >= 26) {
                v.vibrate(VibrationEffect.createWaveform(pattern, -1));
            } else {
                v.vibrate(pattern, -1);
            }
        } catch (Throwable ignored) {
        }
    }

    private void savePendingAction(Context context, String action, int level, int minutes, long deadlineMs) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit()
            .putString("action", action)
            .putInt("level", level)
            .putInt("minutes", minutes)
            .putLong("deadlineMs", deadlineMs)
            .putLong("ts", System.currentTimeMillis())
            .apply();
    }

    private void startServiceCompat(Context context, Intent svc) {
        if (Build.VERSION.SDK_INT >= 26) {
            context.startForegroundService(svc);
        } else {
            context.startService(svc);
        }
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) return;
        TimerForegroundService.ensureChannels(context);

        NotificationManager nm =
            (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;

        int level = intent.getIntExtra(TimerForegroundService.EXTRA_LEVEL, 1);
        String mode = intent.getStringExtra(TimerForegroundService.EXTRA_MODE);
        if (mode == null) mode = "level";
        int breakMinutes = intent.getIntExtra(TimerForegroundService.EXTRA_BREAK_MINUTES, 5);
        boolean vibrateEnabled = intent.getBooleanExtra(TimerForegroundService.EXTRA_VIBRATE, true);
        int promptWindowSec = intent.getIntExtra(TimerForegroundService.EXTRA_PROMPT_WINDOW_SEC, 15);
        String channelId = vibrateEnabled
            ? TimerForegroundService.CHANNEL_ALERTS
            : TimerForegroundService.CHANNEL_ALERTS_SILENT;

        String action = intent.getAction();

        if (ACTION_LEVEL_DONE.equals(action)) {
            int nextLevel = level + 1;
            long nextMinutes = TimerForegroundService.durationForLevelMs(nextLevel) / 60_000L;
            boolean isBreak = "break".equals(mode);

            Intent openIntent = context.getPackageManager().getLaunchIntentForPackage(context.getPackageName());
            PendingIntent openPending = PendingIntent.getActivity(
                context,
                5,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
            );

            Intent yesIntent = new Intent(context, NotificationActionReceiver.class);
            yesIntent.setAction(ACTION_CONTINUE);
            yesIntent.putExtra(TimerForegroundService.EXTRA_LEVEL, nextLevel);
            yesIntent.putExtra(TimerForegroundService.EXTRA_VIBRATE, vibrateEnabled);
            yesIntent.putExtra(TimerForegroundService.EXTRA_PROMPT_WINDOW_SEC, promptWindowSec);
            PendingIntent yesPending = PendingIntent.getBroadcast(
                context, 30, yesIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
            );

            Intent breakIntent = new Intent(context, NotificationActionReceiver.class);
            breakIntent.setAction(ACTION_BREAK_5);
            breakIntent.putExtra(TimerForegroundService.EXTRA_LEVEL, level);
            breakIntent.putExtra(TimerForegroundService.EXTRA_VIBRATE, vibrateEnabled);
            breakIntent.putExtra(TimerForegroundService.EXTRA_PROMPT_WINDOW_SEC, promptWindowSec);
            PendingIntent breakPending = PendingIntent.getBroadcast(
                context, 32, breakIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
            );

            Intent pauseIntent = new Intent(context, NotificationActionReceiver.class);
            pauseIntent.setAction(ACTION_PAUSE);
            PendingIntent pausePending = PendingIntent.getBroadcast(
                context, 31, pauseIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
            );

            String title = isBreak
                ? breakMinutes + " min break complete — Ready for Level " + nextLevel + "?"
                : "Level " + level + " complete — Want to continue?";
            String text = isBreak
                ? "Tap within " + promptWindowSec + "s for Level " + nextLevel + " (" + nextMinutes + "m) or take a break."
                : "Tap within " + promptWindowSec + "s for Level " + nextLevel + " (" + nextMinutes + "m) or take a 5/10/15m break.";

            NotificationCompat.Builder builder = new NotificationCompat.Builder(context, channelId)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle(title)
                .setContentText(text)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setDefaults(NotificationCompat.DEFAULT_SOUND | NotificationCompat.DEFAULT_LIGHTS)
                .setContentIntent(openPending)
                .setAutoCancel(true)
                .addAction(0, "YES — L" + nextLevel, yesPending)
                .addAction(0, "5m Break", breakPending)
                .addAction(0, "Pause", pausePending);

            if (vibrateEnabled) {
                builder.setVibrate(TimerForegroundService.VIBRATE_LEVEL_COMPLETE);
                triggerVibration(context, TimerForegroundService.VIBRATE_LEVEL_COMPLETE);
            }

            Notification notification = builder.build();
            nm.notify(TimerForegroundService.NOTIFICATION_ALERT_ID, notification);

            // Schedule prompt expiry alarm
            AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            if (am != null) {
                Intent expIntent = new Intent(context, NotificationActionReceiver.class);
                expIntent.setAction(ACTION_PROMPT_EXPIRED);
                expIntent.putExtra(TimerForegroundService.EXTRA_LEVEL, level);
                expIntent.putExtra(TimerForegroundService.EXTRA_MODE, mode);
                expIntent.putExtra(TimerForegroundService.EXTRA_BREAK_MINUTES, breakMinutes);
                expIntent.putExtra(TimerForegroundService.EXTRA_VIBRATE, vibrateEnabled);
                expIntent.putExtra(TimerForegroundService.EXTRA_PROMPT_WINDOW_SEC, promptWindowSec);

                PendingIntent expPending = PendingIntent.getBroadcast(
                    context, 21, expIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
                );
                long expireAt = System.currentTimeMillis() + promptWindowSec * 1000L;
                if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, expireAt, expPending);
                } else {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, expireAt, expPending);
                }
            }
            return;
        }

        if (ACTION_CONTINUE.equals(action)) {
            nm.cancel(TimerForegroundService.NOTIFICATION_ALERT_ID);
            long deadlineMs = System.currentTimeMillis() + TimerForegroundService.durationForLevelMs(level);
            savePendingAction(context, "continue", level, 0, deadlineMs);

            Intent svc = new Intent(context, TimerForegroundService.class);
            svc.setAction(TimerForegroundService.ACTION_START);
            svc.putExtra(TimerForegroundService.EXTRA_LEVEL, level);
            svc.putExtra(TimerForegroundService.EXTRA_MODE, "level");
            svc.putExtra(TimerForegroundService.EXTRA_VIBRATE, vibrateEnabled);
            svc.putExtra(TimerForegroundService.EXTRA_PROMPT_WINDOW_SEC, promptWindowSec);
            svc.putExtra(TimerForegroundService.EXTRA_DEADLINE_MS, deadlineMs);
            startServiceCompat(context, svc);
            return;
        }

        if (ACTION_BREAK_5.equals(action)) {
            nm.cancel(TimerForegroundService.NOTIFICATION_ALERT_ID);
            long deadlineMs = System.currentTimeMillis() + 5L * 60_000L;
            savePendingAction(context, "break", level, 5, deadlineMs);

            Intent svc = new Intent(context, TimerForegroundService.class);
            svc.setAction(TimerForegroundService.ACTION_START);
            svc.putExtra(TimerForegroundService.EXTRA_LEVEL, level);
            svc.putExtra(TimerForegroundService.EXTRA_MODE, "break");
            svc.putExtra(TimerForegroundService.EXTRA_BREAK_MINUTES, 5);
            svc.putExtra(TimerForegroundService.EXTRA_VIBRATE, vibrateEnabled);
            svc.putExtra(TimerForegroundService.EXTRA_PROMPT_WINDOW_SEC, promptWindowSec);
            svc.putExtra(TimerForegroundService.EXTRA_DEADLINE_MS, deadlineMs);
            startServiceCompat(context, svc);
            return;
        }

        if (ACTION_PAUSE.equals(action)) {
            nm.cancel(TimerForegroundService.NOTIFICATION_ALERT_ID);
            savePendingAction(context, "pause", level, 0, 0L);

            Intent stopIntent = new Intent(context, TimerForegroundService.class);
            stopIntent.setAction(TimerForegroundService.ACTION_STOP);
            context.startService(stopIntent);
            return;
        }

        if (ACTION_PROMPT_EXPIRED.equals(action)) {
            boolean isBreak = "break".equals(mode);
            String body = isBreak
                ? "No response received within " + promptWindowSec + "s after your " + breakMinutes + "m break."
                : "No response received within " + promptWindowSec + "s after Level " + level + ".";

            NotificationCompat.Builder builder = new NotificationCompat.Builder(context, channelId)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("Sequence stopped")
                .setContentText(body)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setDefaults(NotificationCompat.DEFAULT_SOUND | NotificationCompat.DEFAULT_LIGHTS)
                .setAutoCancel(true);

            if (vibrateEnabled) {
                builder.setVibrate(TimerForegroundService.VIBRATE_PROMPT_EXPIRED);
                triggerVibration(context, TimerForegroundService.VIBRATE_PROMPT_EXPIRED);
            }

            nm.notify(TimerForegroundService.NOTIFICATION_ALERT_ID, builder.build());

            Intent stopIntent = new Intent(context, TimerForegroundService.class);
            stopIntent.setAction(TimerForegroundService.ACTION_STOP);
            context.startService(stopIntent);
        }
    }
}
