package com.doubletimer.app;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import androidx.core.app.NotificationCompat;

public class TimerForegroundService extends Service {

    public static final String ACTION_START = "com.doubletimer.app.SERVICE_START";
    public static final String ACTION_STOP = "com.doubletimer.app.SERVICE_STOP";

    public static final String EXTRA_LEVEL = "extra_level";
    public static final String EXTRA_DEADLINE_MS = "extra_deadline_ms";
    public static final String EXTRA_MODE = "extra_mode";
    public static final String EXTRA_BREAK_MINUTES = "extra_break_minutes";
    public static final String EXTRA_VIBRATE = "extra_vibrate";
    public static final String EXTRA_PROMPT_WINDOW_SEC = "extra_prompt_window_sec";

    public static final String CHANNEL_ONGOING = "double_timer_ongoing";
    public static final String CHANNEL_ALERTS = "double_timer_alerts_v2";
    public static final String CHANNEL_ALERTS_SILENT = "double_timer_alerts_silent_v2";

    public static final int NOTIFICATION_ONGOING_ID = 1001;
    public static final int NOTIFICATION_ALERT_ID = 1002;

    public static final long[] VIBRATE_LEVEL_COMPLETE = new long[]{0, 300, 120, 300, 120, 420};
    public static final long[] VIBRATE_PROMPT_EXPIRED = new long[]{0, 400, 150, 400};

    private PowerManager.WakeLock wakeLock = null;

    public static long durationForLevelMs(int level) {
        return (level <= 1 ? 120L : (long) (level - 1) * 300L) * 1000L;
    }

    public static void ensureChannels(Context context) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;

            NotificationChannel ongoing = new NotificationChannel(
                CHANNEL_ONGOING,
                "Active Countdown",
                NotificationManager.IMPORTANCE_LOW
            );
            ongoing.setDescription("Ongoing background countdown shown while Double Timer is running");
            ongoing.setShowBadge(false);
            ongoing.enableVibration(false);

            NotificationChannel alerts = new NotificationChannel(
                CHANNEL_ALERTS,
                "Level & Break Alerts (Vibrate)",
                NotificationManager.IMPORTANCE_HIGH
            );
            alerts.setDescription("High-priority alerts with vibration when a level or break finishes");
            alerts.enableVibration(true);
            alerts.setVibrationPattern(VIBRATE_LEVEL_COMPLETE);

            NotificationChannel silentAlerts = new NotificationChannel(
                CHANNEL_ALERTS_SILENT,
                "Level & Break Alerts (No Vibration)",
                NotificationManager.IMPORTANCE_HIGH
            );
            silentAlerts.setDescription("High-priority alerts without vibration");
            silentAlerts.enableVibration(false);

            nm.createNotificationChannel(ongoing);
            nm.createNotificationChannel(alerts);
            nm.createNotificationChannel(silentAlerts);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        ensureChannels(this);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_STOP.equals(action)) {
            cancelExactAlarms();
            releaseWakeLock();
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }

        int level = intent != null ? intent.getIntExtra(EXTRA_LEVEL, 1) : 1;
        String mode = intent != null ? intent.getStringExtra(EXTRA_MODE) : "level";
        if (mode == null) mode = "level";
        int breakMinutes = intent != null ? intent.getIntExtra(EXTRA_BREAK_MINUTES, 5) : 5;
        boolean vibrateEnabled = intent == null || intent.getBooleanExtra(EXTRA_VIBRATE, true);
        int promptWindowSec = intent != null ? intent.getIntExtra(EXTRA_PROMPT_WINDOW_SEC, 15) : 15;
        long defaultDur = "break".equals(mode) ? breakMinutes * 60_000L : durationForLevelMs(level);
        long deadlineMs = intent != null
            ? intent.getLongExtra(EXTRA_DEADLINE_MS, System.currentTimeMillis() + defaultDur)
            : System.currentTimeMillis() + defaultDur;

        acquireWakeLock();
        Notification ongoing = buildOngoingNotification(level, mode, breakMinutes, deadlineMs);
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ONGOING_ID,
                ongoing,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            );
        } else {
            startForeground(NOTIFICATION_ONGOING_ID, ongoing);
        }

        cancelExactAlarms();
        scheduleExactAlarm(level, mode, breakMinutes, vibrateEnabled, promptWindowSec, deadlineMs);
        return START_REDELIVER_INTENT;
    }

    @Override
    public void onDestroy() {
        cancelExactAlarms();
        releaseWakeLock();
        super.onDestroy();
    }

    private Notification buildOngoingNotification(
        int level,
        String mode,
        int breakMinutes,
        long deadlineMs
    ) {
        Intent openIntent = getPackageManager().getLaunchIntentForPackage(getPackageName());
        PendingIntent openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Intent pauseIntent = new Intent(this, NotificationActionReceiver.class);
        pauseIntent.setAction(NotificationActionReceiver.ACTION_PAUSE);
        PendingIntent pausePending = PendingIntent.getBroadcast(
            this,
            10,
            pauseIntent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        String title = "break".equals(mode)
            ? "Double Timer · " + breakMinutes + "m Break"
            : "Double Timer · Level " + level;
        String text = "break".equals(mode)
            ? "Break timer active in background"
            : "Countdown active in background";

        return new NotificationCompat.Builder(this, CHANNEL_ONGOING)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(title)
            .setContentText(text)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setWhen(deadlineMs)
            .setOngoing(true)
            .setContentIntent(openPending)
            .addAction(0, "Pause", pausePending)
            .build();
    }

    private void scheduleExactAlarm(
        int level,
        String mode,
        int breakMinutes,
        boolean vibrateEnabled,
        int promptWindowSec,
        long deadlineMs
    ) {
        AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;

        Intent doneIntent = new Intent(this, NotificationActionReceiver.class);
        doneIntent.setAction(NotificationActionReceiver.ACTION_LEVEL_DONE);
        doneIntent.putExtra(EXTRA_LEVEL, level);
        doneIntent.putExtra(EXTRA_MODE, mode);
        doneIntent.putExtra(EXTRA_BREAK_MINUTES, breakMinutes);
        doneIntent.putExtra(EXTRA_VIBRATE, vibrateEnabled);
        doneIntent.putExtra(EXTRA_PROMPT_WINDOW_SEC, promptWindowSec);

        PendingIntent pi = PendingIntent.getBroadcast(
            this,
            20,
            doneIntent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, deadlineMs, pi);
        } else {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, deadlineMs, pi);
        }
    }

    private void cancelExactAlarms() {
        AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;

        Intent doneIntent = new Intent(this, NotificationActionReceiver.class);
        doneIntent.setAction(NotificationActionReceiver.ACTION_LEVEL_DONE);
        PendingIntent donePi = PendingIntent.getBroadcast(
            this,
            20,
            doneIntent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
        am.cancel(donePi);

        Intent expIntent = new Intent(this, NotificationActionReceiver.class);
        expIntent.setAction(NotificationActionReceiver.ACTION_PROMPT_EXPIRED);
        PendingIntent expPi = PendingIntent.getBroadcast(
            this,
            21,
            expIntent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
        am.cancel(expPi);
    }

    private void acquireWakeLock() {
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm == null) return;
        if (wakeLock == null || !wakeLock.isHeld()) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DoubleTimer::CountdownLock");
            wakeLock.acquire(60L * 60L * 1000L);
        }
    }

    private void releaseWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        } catch (Throwable ignored) {
        }
        wakeLock = null;
    }
}
