package com.greckatube.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioManager;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

/**
 * Foreground-сервис на время фонового воспроизведения: не даёт системе усыпить процесс
 * и Wi-Fi, пока видео/звук играют при свёрнутом приложении или выключенном экране.
 * Если звук перестал играть (пауза/конец ролика) — сам останавливается через ~30 секунд.
 */
public class PlaybackService extends Service {
    private static final String CHANNEL_ID = "greckatube_playback";
    private static final int NOTIF_ID = 1001;
    private static final long WATCH_INTERVAL_MS = 10_000L;
    private static final int IDLE_CHECKS_TO_STOP = 3;

    private PowerManager.WakeLock mWakeLock;
    private WifiManager.WifiLock mWifiLock;
    private Handler mHandler;
    private int mIdleChecks = 0;

    private final Runnable mAudioWatch = new Runnable() {
        @Override
        public void run() {
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            if (am != null && am.isMusicActive()) {
                mIdleChecks = 0;
            } else if (++mIdleChecks >= IDLE_CHECKS_TO_STOP) {
                stopSelf();
                return;
            }
            if (mHandler != null) mHandler.postDelayed(this, WATCH_INTERVAL_MS);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
        // Сразу переводим сервис в foreground (в onCreate, а не только в onStartCommand),
        // чтобы уложиться в системный таймаут 5 с после startForegroundService().
        goForeground();
    }

    private void goForeground() {
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            b = new Notification.Builder(this, CHANNEL_ID);
        } else {
            b = new Notification.Builder(this);
        }
        b.setContentTitle("GreckaTube")
                .setContentText("Воспроизведение в фоне")
                .setSmallIcon(R.drawable.ic_stat_grain)
                .setOngoing(true);

        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(
                this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        b.setContentIntent(pi);

        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, b.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTIF_ID, b.build());
        }
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID, "Воспроизведение", NotificationManager.IMPORTANCE_LOW);
                ch.setDescription("Фоновое воспроизведение видео");
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // Повторный вызов startForegroundService() (сервис уже создан) — обновляем уведомление.
        goForeground();
        acquireLocks();
        startWatchdog();
        return START_NOT_STICKY;
    }

    private void startWatchdog() {
        if (mHandler == null) mHandler = new Handler(Looper.getMainLooper());
        mHandler.removeCallbacks(mAudioWatch);
        mIdleChecks = 0;
        mHandler.postDelayed(mAudioWatch, WATCH_INTERVAL_MS);
    }

    @SuppressWarnings("deprecation")
    private void acquireLocks() {
        if (mWakeLock == null || !mWakeLock.isHeld()) {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                mWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "GreckaTube:playback");
                mWakeLock.setReferenceCounted(false);
                mWakeLock.acquire();
            }
        }
        if (mWifiLock == null || !mWifiLock.isHeld()) {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                mWifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "GreckaTube:playback");
                mWifiLock.setReferenceCounted(false);
                mWifiLock.acquire();
            }
        }
    }

    @Override
    public void onDestroy() {
        if (mHandler != null) {
            mHandler.removeCallbacks(mAudioWatch);
            mHandler = null;
        }
        if (mWakeLock != null && mWakeLock.isHeld()) mWakeLock.release();
        if (mWifiLock != null && mWifiLock.isHeld()) mWifiLock.release();
        stopForeground(true);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
