package com.tinydroid.alas;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Build;
import android.os.IBinder;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;

/**
 * 后台保活前台服务：可选 静音循环播放（无声音频保活）+ 悬浮窗（1x1 透明悬浮 view 保活）。
 * 状态存 alas_ui: keep_audio / keep_overlay。
 */
public final class KeepAliveService extends Service {
    static final String PREFS = "alas_ui", KEY_AUDIO = "keep_audio", KEY_OVERLAY = "keep_overlay";
    private static final String CHANNEL = "tinyalas_keepalive";
    private static final int NOTIF_ID = 0x4141;
    private static final String ACTION_SYNC = "com.tinydroid.alas.KEEPALIVE_SYNC";
    private static final String ACTION_STOP = "com.tinydroid.alas.KEEPALIVE_STOP";

    static volatile boolean running;
    private MediaPlayer player;
    private View overlayView;
    private WindowManager wm;

    /** Call after toggling prefs: starts the foreground service while any mode is on, stops it otherwise. */
    static void sync(Context ctx) {
        boolean audio = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_AUDIO, false);
        boolean overlay = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_OVERLAY, false);
        Intent i = new Intent(ctx, KeepAliveService.class);
        if (audio || overlay) {
            i.setAction(ACTION_SYNC);
            try { ctx.startForegroundService(i); } catch (Throwable ignored) { }
        } else {
            try { ctx.stopService(i); } catch (Throwable ignored) { }
        }
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            NotificationChannel ch = new NotificationChannel(CHANNEL, "后台运行", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("TinyAlas 后台保活通知");
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_SYNC : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        boolean audio = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_AUDIO, false);
        boolean overlay = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_OVERLAY, false);
        if (!audio && !overlay) {
            stopSelf();
            return START_NOT_STICKY;
        }
        startForeground(NOTIF_ID, buildNotification(audio, overlay));
        running = true;
        applyAudio(audio);
        applyOverlay(overlay);
        return START_STICKY;
    }

    private Notification buildNotification(boolean audio, boolean overlay) {
        Intent open = new Intent(this, AlasActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, flags);
        String what = (audio ? "无声音频" : "") + (audio && overlay ? " + " : "") + (overlay ? "悬浮窗" : "");
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
        b.setContentTitle("TinyAlas 后台运行中")
                .setContentText("保活方式：" + what)
                .setSmallIcon(android.R.drawable.ic_menu_info_details)
                .setOngoing(true)
                .setContentIntent(pi);
        return b.build();
    }

    private void applyAudio(boolean on) {
        if (on) {
            if (player != null) return;
            try {
                player = MediaPlayer.create(this, R.raw.keepalive);
                if (player == null) return;
                player.setLooping(true);
                if (Build.VERSION.SDK_INT >= 21) {
                    player.setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
                }
                player.start();
            } catch (Throwable t) {
                releaseAudio();
            }
        } else {
            releaseAudio();
        }
    }

    private void releaseAudio() {
        try { if (player != null) { player.stop(); player.release(); } } catch (Throwable ignored) { }
        player = null;
    }

    private void applyOverlay(boolean on) {
        if (on) {
            if (overlayView != null) return;
            if (!Settings.canDrawOverlays(this)) return;
            try {
                View v = new View(this);
                v.setBackgroundColor(0x01000000);            // almost transparent 1x1 dot
                WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                        2, 2, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                        PixelFormat.TRANSLUCENT);
                lp.gravity = Gravity.TOP | Gravity.START;
                lp.x = 0; lp.y = 0;
                wm.addView(v, lp);
                overlayView = v;
            } catch (Throwable t) {
                overlayView = null;
            }
        } else {
            removeOverlay();
        }
    }

    private void removeOverlay() {
        if (overlayView == null) return;
        try { wm.removeView(overlayView); } catch (Throwable ignored) { }
        overlayView = null;
    }

    @Override public void onDestroy() {
        running = false;
        releaseAudio();
        removeOverlay();
        super.onDestroy();
    }
}
