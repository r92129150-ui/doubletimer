package com.doubletimer.app;

import android.Manifest;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.PermissionState;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;
import org.json.JSONException;

@CapacitorPlugin(
    name = "DoubleTimerNative",
    permissions = {
        @Permission(alias = "notifications", strings = { Manifest.permission.POST_NOTIFICATIONS })
    }
)
public class DoubleTimerNativePlugin extends Plugin {

    @PluginMethod
    public void requestNotificationPermission(PluginCall call) {
        Context ctx = getContext();
        TimerForegroundService.ensureChannels(ctx);
        if (Build.VERSION.SDK_INT < 33) {
            JSObject ret = new JSObject();
            ret.put("granted", NotificationManagerCompat.from(ctx).areNotificationsEnabled());
            call.resolve(ret);
            return;
        }
        if (getPermissionState("notifications") == PermissionState.GRANTED) {
            JSObject ret = new JSObject();
            ret.put("granted", true);
            call.resolve(ret);
            return;
        }
        requestPermissionForAlias("notifications", call, "notificationsPermsCallback");
    }

    @PermissionCallback
    private void notificationsPermsCallback(PluginCall call) {
        boolean granted = getPermissionState("notifications") == PermissionState.GRANTED;
        JSObject ret = new JSObject();
        ret.put("granted", granted);
        call.resolve(ret);
    }

    @PluginMethod
    public void startTimer(PluginCall call) {
        Context ctx = getContext();
        TimerForegroundService.ensureChannels(ctx);

        int level = call.getInt("level", 1);
        long deadlineMs = call.getLong("deadlineMs", System.currentTimeMillis() + TimerForegroundService.durationForLevelMs(level));
        String mode = call.getString("mode", "level");
        int breakMinutes = call.getInt("breakMinutes", 5);
        boolean vibrateEnabled = Boolean.TRUE.equals(call.getBoolean("vibrateEnabled", true));
        int promptWindowSec = call.getInt("promptWindowSec", 15);

        Intent svc = new Intent(ctx, TimerForegroundService.class);
        svc.setAction(TimerForegroundService.ACTION_START);
        svc.putExtra(TimerForegroundService.EXTRA_LEVEL, level);
        svc.putExtra(TimerForegroundService.EXTRA_DEADLINE_MS, deadlineMs);
        svc.putExtra(TimerForegroundService.EXTRA_MODE, mode);
        svc.putExtra(TimerForegroundService.EXTRA_BREAK_MINUTES, breakMinutes);
        svc.putExtra(TimerForegroundService.EXTRA_VIBRATE, vibrateEnabled);
        svc.putExtra(TimerForegroundService.EXTRA_PROMPT_WINDOW_SEC, promptWindowSec);

        if (Build.VERSION.SDK_INT >= 26) {
            ctx.startForegroundService(svc);
        } else {
            ctx.startService(svc);
        }

        JSObject ret = new JSObject();
        ret.put("ok", true);
        call.resolve(ret);
    }

    @PluginMethod
    public void stopTimer(PluginCall call) {
        Context ctx = getContext();
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.cancel(TimerForegroundService.NOTIFICATION_ALERT_ID);
        }
        Intent svc = new Intent(ctx, TimerForegroundService.class);
        svc.setAction(TimerForegroundService.ACTION_STOP);
        ctx.startService(svc);

        JSObject ret = new JSObject();
        ret.put("ok", true);
        call.resolve(ret);
    }

    @PluginMethod
    public void showAlert(PluginCall call) {
        Context ctx = getContext();
        TimerForegroundService.ensureChannels(ctx);

        String title = call.getString("title", "Double Timer");
        String body = call.getString("body", "");
        boolean vibrateEnabled = Boolean.TRUE.equals(call.getBoolean("vibrateEnabled", true));
        long[] pattern = parsePattern(call.getArray("pattern"));

        String channelId = vibrateEnabled
            ? TimerForegroundService.CHANNEL_ALERTS
            : TimerForegroundService.CHANNEL_ALERTS_SILENT;

        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) {
            JSObject ret = new JSObject();
            ret.put("ok", false);
            call.resolve(ret);
            return;
        }

        NotificationCompat.Builder builder = new NotificationCompat.Builder(ctx, channelId)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_SOUND | NotificationCompat.DEFAULT_LIGHTS)
            .setAutoCancel(true);

        if (vibrateEnabled) {
            builder.setVibrate(pattern);
            NotificationActionReceiver.triggerVibration(ctx, pattern);
        }

        nm.notify(TimerForegroundService.NOTIFICATION_ALERT_ID + 1, builder.build());

        JSObject ret = new JSObject();
        ret.put("ok", true);
        call.resolve(ret);
    }

    @PluginMethod
    public void vibrate(PluginCall call) {
        long[] pattern = parsePattern(call.getArray("pattern"));
        NotificationActionReceiver.triggerVibration(getContext(), pattern);
        JSObject ret = new JSObject();
        ret.put("ok", true);
        call.resolve(ret);
    }

    @PluginMethod
    public void consumePendingAction(PluginCall call) {
        SharedPreferences prefs = getContext().getSharedPreferences(
            NotificationActionReceiver.PREFS_NAME,
            Context.MODE_PRIVATE
        );
        String action = prefs.getString("action", "");
        JSObject ret = new JSObject();
        if (action == null || action.isEmpty()) {
            ret.put("action", "");
            call.resolve(ret);
            return;
        }
        ret.put("action", action);
        ret.put("level", prefs.getInt("level", 1));
        ret.put("minutes", prefs.getInt("minutes", 0));
        ret.put("deadlineMs", prefs.getLong("deadlineMs", 0L));
        ret.put("ts", prefs.getLong("ts", 0L));
        prefs.edit().clear().apply();
        call.resolve(ret);
    }

    private long[] parsePattern(JSArray arr) {
        if (arr == null || arr.length() == 0) {
            return new long[]{0, 200, 100, 200};
        }
        long[] out = new long[arr.length() + 1];
        out[0] = 0L;
        for (int i = 0; i < arr.length(); i++) {
            try {
                out[i + 1] = Math.max(0L, arr.getLong(i));
            } catch (JSONException e) {
                out[i + 1] = 150L;
            }
        }
        return out;
    }
}
