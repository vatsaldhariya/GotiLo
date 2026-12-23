package com.gotilo.simtool.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.content.res.AssetFileDescriptor;
import android.database.ContentObserver;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.provider.Settings;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import com.gotilo.simtool.R;
import com.gotilo.simtool.screen.DashboardActivity;
import com.gotilo.simtool.utils.DataPref;

public class AlarmService extends Service {

    private static final String TAG = "AlarmService";
    private static final String CHANNEL_ID = "AlarmServiceChannel";
    private static final int NOTIFICATION_ID = 999;

    public static final String ACTION_START_ALARM = "START_ALARM";
    public static final String ACTION_STOP_ALARM = "STOP_ALARM";
    public static final String EXTRA_ALLOW_UNLOCK_STOP = "ALLOW_UNLOCK_STOP";

    private static volatile boolean sirenRunning = false;
    private static volatile boolean allowUnlockToStop = false;

    private MediaPlayer mediaPlayer;
    private AudioManager audioManager;
    private Vibrator vibrator;
    private PowerManager.WakeLock wakeLock;
    private DataPref pref;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private BroadcastReceiver volumeReceiver;
    private ContentObserver volumeObserver;

    private int originalVolume = -1;

    public static boolean isSirenRunning() {
        return sirenRunning;
    }

    // Remote / Web Dashboard trigger -> CANNOT be stopped by screen unlock (MPIN or Remote STOP only)
    public static void startSiren(Context context) {
        startSiren(context, false);
    }

    // Local sensor trigger (Snatch / Pocket / Charger) -> optional stop when owner unlocks screen
    public static void startSiren(Context context, boolean stopOnOwnerUnlock) {
        allowUnlockToStop = stopOnOwnerUnlock;
        new DataPref(context).setSirenActive(true);
        Intent intent = new Intent(context, AlarmService.class);
        intent.setAction(ACTION_START_ALARM);
        intent.putExtra(EXTRA_ALLOW_UNLOCK_STOP, stopOnOwnerUnlock);
        ContextCompat.startForegroundService(context, intent);
    }

    public static void stopSiren(Context context) {
        new DataPref(context).setSirenActive(false);
        sirenRunning = false;
        allowUnlockToStop = false;
        Intent intent = new Intent(context, AlarmService.class);
        intent.setAction(ACTION_STOP_ALARM);
        try {
            context.startService(intent);
        } catch (Exception e) {
            context.stopService(new Intent(context, AlarmService.class));
        }
    }

    private final Runnable volumeEnforcerLoop = new Runnable() {
        @Override
        public void run() {
            if (!sirenRunning) return;
            forceMaxAlarmVolume();
            ensurePlaybackActive();
            handler.postDelayed(this, 200);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        pref = new DataPref(this);
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        initVibrator();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = (intent != null) ? intent.getAction() : null;

        if (ACTION_STOP_ALARM.equals(action)) {
            stopAlarm();
            stopSelf();
            return START_NOT_STICKY;
        }

        // If restarted by Android (intent == null), resume only if siren flag is still active
        if (ACTION_START_ALARM.equals(action) || (intent == null && pref.isSirenActive())) {
            if (intent != null && intent.hasExtra(EXTRA_ALLOW_UNLOCK_STOP)) {
                allowUnlockToStop = intent.getBooleanExtra(EXTRA_ALLOW_UNLOCK_STOP, false);
            }
            startForegroundSafe();
            playAlarm();
            return START_STICKY;
        }

        stopSelf();
        return START_NOT_STICKY;
    }

    private void startForegroundSafe() {
        Notification notification = createNotification();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            );
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private void playAlarm() {
        if (sirenRunning && mediaPlayer != null && mediaPlayer.isPlaying()) {
            forceMaxAlarmVolume();
            return;
        }

        sirenRunning = true;
        pref.setSirenActive(true);
        acquireWakeLock();

        if (audioManager == null) {
            audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        }

        if (audioManager != null && originalVolume < 0) {
            originalVolume = audioManager.getStreamVolume(AudioManager.STREAM_ALARM);
        }

        forceMaxAlarmVolume();
        registerVolumeLocks();
        startAlarmPlayer();
        startVibration();

        handler.removeCallbacks(volumeEnforcerLoop);
        handler.postDelayed(volumeEnforcerLoop, 200);
    }

    private void startAlarmPlayer() {
        releaseMediaPlayer();

        AudioAttributes audioAttributes = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();

        try {
            mediaPlayer = new MediaPlayer();
            mediaPlayer.setAudioAttributes(audioAttributes);

            AssetFileDescriptor afd = getResources().openRawResourceFd(R.raw.alert_alarm);
            if (afd != null) {
                mediaPlayer.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
                afd.close();
            } else {
                Uri customAlarmUri = Uri.parse("android.resource://" + getPackageName() + "/" + R.raw.alert_alarm);
                mediaPlayer.setDataSource(this, customAlarmUri);
            }

            routeToBuiltInSpeaker(mediaPlayer);

            mediaPlayer.setLooping(true);
            mediaPlayer.setVolume(1.0f, 1.0f);
            mediaPlayer.setOnErrorListener((mp, what, extra) -> {
                if (sirenRunning) {
                    handler.postDelayed(this::startAlarmPlayer, 250);
                }
                return true;
            });
            mediaPlayer.prepare();
            mediaPlayer.start();
        } catch (Exception e) {
            Log.e(TAG, "Error playing custom alarm, falling back to system alarm", e);
            startFallbackAlarm(audioAttributes);
        }
    }

    private void startFallbackAlarm(AudioAttributes audioAttributes) {
        try {
            Uri fallbackUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
            if (fallbackUri == null) {
                fallbackUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
            }
            mediaPlayer = new MediaPlayer();
            mediaPlayer.setAudioAttributes(audioAttributes);
            mediaPlayer.setDataSource(this, fallbackUri);
            routeToBuiltInSpeaker(mediaPlayer);
            mediaPlayer.setLooping(true);
            mediaPlayer.setVolume(1.0f, 1.0f);
            mediaPlayer.prepare();
            mediaPlayer.start();
        } catch (Exception e) {
            Log.e(TAG, "Fallback alarm failed", e);
        }
    }

    private void routeToBuiltInSpeaker(MediaPlayer player) {
        if (audioManager == null || player == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return;
        }
        try {
            AudioDeviceInfo[] outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS);
            for (AudioDeviceInfo device : outputs) {
                if (device.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) {
                    player.setPreferredDevice(device);
                    break;
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Built-in speaker routing skipped: " + e.getMessage());
        }
    }

    private void ensurePlaybackActive() {
        if (mediaPlayer == null) {
            startAlarmPlayer();
            return;
        }
        try {
            if (!mediaPlayer.isPlaying()) {
                routeToBuiltInSpeaker(mediaPlayer);
                mediaPlayer.setVolume(1.0f, 1.0f);
                mediaPlayer.start();
            }
        } catch (Exception e) {
            startAlarmPlayer();
        }
    }

    private void forceMaxAlarmVolume() {
        if (audioManager == null) return;
        try {
            int maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
                    audioManager.isStreamMute(AudioManager.STREAM_ALARM)) {
                audioManager.adjustStreamVolume(AudioManager.STREAM_ALARM, AudioManager.ADJUST_UNMUTE, 0);
            }
            if (audioManager.getStreamVolume(AudioManager.STREAM_ALARM) < maxVolume) {
                audioManager.setStreamVolume(AudioManager.STREAM_ALARM, maxVolume, 0);
            }
        } catch (SecurityException se) {
            Log.w(TAG, "Volume adjustment blocked by system policy: " + se.getMessage());
        } catch (Exception ignored) {
        }
    }

    private void registerVolumeLocks() {
        unregisterVolumeLocks();

        volumeReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (!sirenRunning || intent == null) return;

                // Owner unlocked phone with Fingerprint / Face / Screen PIN
                if (Intent.ACTION_USER_PRESENT.equals(intent.getAction())) {
                    if (allowUnlockToStop) {
                        Log.d(TAG, "Owner unlocked device. Silencing local theft siren.");
                        stopAlarm();
                        stopSelf();
                    }
                    return;
                }

                forceMaxAlarmVolume();
                if (Intent.ACTION_HEADSET_PLUG.equals(intent.getAction())) {
                    routeToBuiltInSpeaker(mediaPlayer);
                }
            }
        };
        IntentFilter filter = new IntentFilter();
        filter.addAction("android.media.VOLUME_CHANGED_ACTION");
        filter.addAction(Intent.ACTION_HEADSET_PLUG);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        ContextCompat.registerReceiver(this, volumeReceiver, filter, ContextCompat.RECEIVER_EXPORTED);

        volumeObserver = new ContentObserver(handler) {
            @Override
            public void onChange(boolean selfChange) {
                if (sirenRunning) {
                    forceMaxAlarmVolume();
                }
            }
        };
        getContentResolver().registerContentObserver(
                Settings.System.CONTENT_URI,
                true,
                volumeObserver
        );
    }

    private void unregisterVolumeLocks() {
        if (volumeReceiver != null) {
            try {
                unregisterReceiver(volumeReceiver);
            } catch (Exception ignored) {
            }
            volumeReceiver = null;
        }
        if (volumeObserver != null) {
            try {
                getContentResolver().unregisterContentObserver(volumeObserver);
            } catch (Exception ignored) {
            }
            volumeObserver = null;
        }
    }

    private void stopAlarm() {
        sirenRunning = false;
        allowUnlockToStop = false;
        if (pref != null) {
            pref.setSirenActive(false);
        }

        handler.removeCallbacksAndMessages(null);
        unregisterVolumeLocks();
        releaseMediaPlayer();
        stopVibration();
        releaseWakeLock();

        if (audioManager != null && originalVolume >= 0) {
            try {
                audioManager.setStreamVolume(AudioManager.STREAM_ALARM, originalVolume, 0);
            } catch (Exception ignored) {
            }
            originalVolume = -1;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } else {
            stopForeground(true);
        }
    }

    private void releaseMediaPlayer() {
        if (mediaPlayer != null) {
            try {
                if (mediaPlayer.isPlaying()) {
                    mediaPlayer.stop();
                }
            } catch (Exception ignored) {
            }
            try {
                mediaPlayer.reset();
                mediaPlayer.release();
            } catch (Exception ignored) {
            }
            mediaPlayer = null;
        }
    }

    private void initVibrator() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            VibratorManager vm = (VibratorManager) getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
            if (vm != null) {
                vibrator = vm.getDefaultVibrator();
            }
        } else {
            vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        }
    }

    private void startVibration() {
        if (vibrator == null || !vibrator.hasVibrator()) return;
        long[] pattern = {0, 600, 200, 600, 200};
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                AudioAttributes vibAttrs = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .build();
                vibrator.vibrate(VibrationEffect.createWaveform(pattern, 0), vibAttrs);
            } else {
                vibrator.vibrate(pattern, 0);
            }
        } catch (Exception ignored) {
        }
    }

    private void stopVibration() {
        if (vibrator != null) {
            try {
                vibrator.cancel();
            } catch (Exception ignored) {
            }
        }
    }

    private void acquireWakeLock() {
        releaseWakeLock();
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "GotiLo:AlarmSirenWakeLock");
            wakeLock.setReferenceCounted(false);
            wakeLock.acquire(30 * 60 * 1000L);
        }
    }

    private void releaseWakeLock() {
        if (wakeLock != null && wakeLock.isHeld()) {
            try {
                wakeLock.release();
            } catch (Exception ignored) {
            }
        }
        wakeLock = null;
    }

    private Notification createNotification() {
        Intent openDash = new Intent(this, DashboardActivity.class);
        openDash.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPending = PendingIntent.getActivity(
                this,
                999,
                openDash,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "Security Alarm", NotificationManager.IMPORTANCE_HIGH);
            channel.setSound(null, null);
            channel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                nm.createNotificationChannel(channel);
            }
        }
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("Gotilo Security")
                .setContentText("Emergency alarm is currently sounding.")
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentIntent(openPending)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setOngoing(true)
                .setAutoCancel(false)
                .setSilent(true)
                .build();
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        super.onTaskRemoved(rootIntent);
        if (pref != null && pref.isSirenActive()) {
            startSiren(getApplicationContext(), allowUnlockToStop);
        }
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        if (sirenRunning) {
            stopAlarm();
        }
        super.onDestroy();
    }
}