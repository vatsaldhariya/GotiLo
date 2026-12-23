package com.gotilo.simtool.service;

import android.app.KeyguardManager;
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
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import com.gotilo.simtool.R;
import com.gotilo.simtool.screen.DashboardActivity;
import com.gotilo.simtool.utils.BatteryPullDetector;
import com.gotilo.simtool.utils.DataPref;

import java.util.ArrayList;
import java.util.List;

public class MotionGuardService extends Service implements SensorEventListener {

    private static final String TAG = "GotiloMotionGuard";
    private static final String CHANNEL_ID = "gotilo_motion_guard_channel";
    private static final int NOTIFICATION_ID = 4105;

    // Snatch tuning (m/s^2 linear acceleration)
    private static final float SNATCH_VIOLENT_SPIKE = 28.0f;
    private static final float SNATCH_MEDIUM_SPIKE = 20.0f;
    private static final long SNATCH_DOUBLE_PEAK_WINDOW_MS = 450L;
    private static final long SNATCH_ARM_DELAY_MS = 5000L;
    private static final long TRIGGER_COOLDOWN_MS = 15000L;

    // Pocket tuning
    private static final long POCKET_CONFIRM_NEAR_MS = 1500L;
    private static final long POCKET_UNLOCK_GRACE_MS = 2500L;

    private static volatile boolean running = false;

    private DataPref pref;
    private SensorManager sensorManager;
    private Sensor linearAccelSensor;
    private Sensor fallbackAccelSensor;
    private Sensor proximitySensor;
    private PowerManager.WakeLock sensorWakeLock;
    private BroadcastReceiver guardReceiver;

    private final Handler handler = new Handler(Looper.getMainLooper());

    // Gravity filter state for devices without TYPE_LINEAR_ACCELERATION
    private final float[] gravity = new float[]{0f, 0f, 0f};
    private boolean gravityInitialized = false;

    // Runtime detection state
    private long snatchArmedAtMs = 0L;
    private long lastMediumSpikeMs = 0L;
    private long lastTriggerMs = 0L;

    private boolean isProximityNear = false;
    private boolean phoneConfirmedInPocket = false;
    private boolean pocketGracePending = false;

    private static volatile boolean localMotionAlarmActive = false;

    public static void clearLocalAlarmFlag() {
        localMotionAlarmActive = false;
    }

    private final Runnable confirmInPocketRunnable = () -> {
        if (isProximityNear && pref != null && pref.isPocketAlarmEnabled()) {
            phoneConfirmedInPocket = true;
            Log.d(TAG, "Pocket Guard ARMED: Phone confirmed inside pocket.");
        }
    };

    private final Runnable pocketTriggerRunnable = () -> {
        pocketGracePending = false;
        if (pref == null || !pref.isPocketAlarmEnabled() || pref.isPlanExpired()) return;

        // If owner unlocked the phone during the 2.5s grace window, stand down silently
        if (!isDeviceLocked()) {
            phoneConfirmedInPocket = false;
            Log.d(TAG, "Pocket pull cancelled: Owner unlocked device.");
            return;
        }

        phoneConfirmedInPocket = false;
        triggerTheftAlarm("POCKET_THEFT_ALERT", "🚨 POCKET THEFT", 1005);
    };

    public static boolean isRunning() {
        return running;
    }

    public static void syncState(Context context) {
        DataPref dataPref = new DataPref(context);
        if (!dataPref.isPlanExpired() && dataPref.isAnyMotionAlarmEnabled()) {
            Intent intent = new Intent(context, MotionGuardService.class);
            ContextCompat.startForegroundService(context, intent);
        } else {
            context.stopService(new Intent(context, MotionGuardService.class));
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        pref = new DataPref(this);
        sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        if (sensorManager != null) {
            linearAccelSensor = sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION);
            fallbackAccelSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            proximitySensor = sensorManager.getDefaultSensor(Sensor.TYPE_PROXIMITY);
        }
        createNotificationChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (pref == null) pref = new DataPref(this);

        if (pref.isPlanExpired() || !pref.isAnyMotionAlarmEnabled()) {
            stopSelf();
            return START_NOT_STICKY;
        }

        running = true;
        startForegroundSafe(buildNotification());
        configureSensorsAndReceivers();
        return START_STICKY;
    }

    private void startForegroundSafe(Notification notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            );
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private void configureSensorsAndReceivers() {
        if (sensorManager != null) {
            sensorManager.unregisterListener(this);
        }
        handler.removeCallbacks(confirmInPocketRunnable);
        handler.removeCallbacks(pocketTriggerRunnable);
        pocketGracePending = false;
        gravityInitialized = false;

        boolean snatchOn = pref.isSnatchAlarmEnabled();
        boolean pocketOn = pref.isPocketAlarmEnabled();

        if (sensorManager != null) {
            if (snatchOn) {
                snatchArmedAtMs = System.currentTimeMillis() + SNATCH_ARM_DELAY_MS;
                lastMediumSpikeMs = 0L;
                Sensor activeAccel = (linearAccelSensor != null) ? linearAccelSensor : fallbackAccelSensor;
                if (activeAccel != null) {
                    sensorManager.registerListener(this, activeAccel, SensorManager.SENSOR_DELAY_UI);
                }
            }

            if (pocketOn && proximitySensor != null) {
                phoneConfirmedInPocket = false;
                sensorManager.registerListener(this, proximitySensor, SensorManager.SENSOR_DELAY_NORMAL);
            }
        }

        // Keep CPU awake for sensors only when Snatch or Pocket guard is ON
        if (snatchOn || pocketOn) {
            acquireSensorWakeLock();
        } else {
            releaseSensorWakeLock();
        }

        registerGuardReceiver();
        Log.d(TAG, "Guards configured -> Snatch=" + snatchOn
                + ", Pocket=" + pocketOn
                + ", Charger=" + pref.isChargerPullAlarmEnabled());
    }

    private void registerGuardReceiver() {
        unregisterGuardReceiver();

        guardReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent == null || intent.getAction() == null) return;
                if (pref == null) pref = new DataPref(context);
                if (pref.isPlanExpired()) {
                    stopSelf();
                    return;
                }

                String action = intent.getAction();

                if (Intent.ACTION_USER_PRESENT.equals(action)) {
                    // Cancel any pending pocket pull grace timer
                    if (pocketGracePending) {
                        handler.removeCallbacks(pocketTriggerRunnable);
                        pocketGracePending = false;
                        phoneConfirmedInPocket = false;
                    }

                    // Auto-silence local Snatch / Pocket / Charger siren when owner unlocks phone
                    if (localMotionAlarmActive && AlarmService.isSirenRunning()) {
                        localMotionAlarmActive = false;
                        AlarmService.stopSiren(getApplicationContext());
                        Log.d(TAG, "Owner unlocked device. Local theft siren silenced.");
                    }
                    return;
                }

                if (Intent.ACTION_POWER_DISCONNECTED.equals(action)) {
                    if (pref.isChargerPullAlarmEnabled() && isDeviceLocked()) {
                        triggerTheftAlarm("CHARGER_PULL_ALERT", "🔌 CHARGER UNPLUGGED", 1003);
                    }
                }
            }
        };

        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_POWER_DISCONNECTED);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        ContextCompat.registerReceiver(this, guardReceiver, filter, ContextCompat.RECEIVER_EXPORTED);
    }

    private void unregisterGuardReceiver() {
        if (guardReceiver != null) {
            try {
                unregisterReceiver(guardReceiver);
            } catch (Exception ignored) {
            }
            guardReceiver = null;
        }
        if (!isDeviceLocked()) return;
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event == null || event.sensor == null || pref == null || pref.isPlanExpired()) return;

        int type = event.sensor.getType();

        // 1. SNATCH GUARD
        if ((type == Sensor.TYPE_LINEAR_ACCELERATION || type == Sensor.TYPE_ACCELEROMETER)
                && pref.isSnatchAlarmEnabled()) {

            long now = System.currentTimeMillis();
            if (now < snatchArmedAtMs) return;

            float lx, ly, lz;
            if (type == Sensor.TYPE_LINEAR_ACCELERATION) {
                lx = event.values[0];
                ly = event.values[1];
                lz = event.values[2];
            } else {
                // High-pass filter to isolate linear jerk from 9.81 m/s^2 gravity
                final float alpha = 0.8f;
                if (!gravityInitialized) {
                    gravity[0] = event.values[0];
                    gravity[1] = event.values[1];
                    gravity[2] = event.values[2];
                    gravityInitialized = true;
                    return;
                }
                gravity[0] = alpha * gravity[0] + (1 - alpha) * event.values[0];
                gravity[1] = alpha * gravity[1] + (1 - alpha) * event.values[1];
                gravity[2] = alpha * gravity[2] + (1 - alpha) * event.values[2];

                lx = event.values[0] - gravity[0];
                ly = event.values[1] - gravity[1];
                lz = event.values[2] - gravity[2];
            }

            float magnitude = (float) Math.sqrt(lx * lx + ly * ly + lz * lz);

            if (magnitude >= SNATCH_VIOLENT_SPIKE) {
                lastMediumSpikeMs = 0L;
                triggerTheftAlarm("SNATCH_THEFT_ALERT", "🚨 SNATCH DETECTED", 1004);
            } else if (magnitude >= SNATCH_MEDIUM_SPIKE) {
                if (now - lastMediumSpikeMs <= SNATCH_DOUBLE_PEAK_WINDOW_MS && lastMediumSpikeMs > 0L) {
                    lastMediumSpikeMs = 0L;
                    triggerTheftAlarm("SNATCH_THEFT_ALERT", "🚨 SNATCH DETECTED", 1004);
                } else {
                    lastMediumSpikeMs = now;
                }
            }
            return;
        }

        // 2. POCKET GUARD
        if (type == Sensor.TYPE_PROXIMITY && pref.isPocketAlarmEnabled() && proximitySensor != null) {
            float distance = event.values[0];
            float nearThreshold = Math.min(proximitySensor.getMaximumRange(), 3.0f);
            boolean currentlyNear = distance < nearThreshold;

            if (currentlyNear) {
                isProximityNear = true;
                if (pocketGracePending) {
                    handler.removeCallbacks(pocketTriggerRunnable);
                    pocketGracePending = false;
                }
                if (!phoneConfirmedInPocket) {
                    handler.removeCallbacks(confirmInPocketRunnable);
                    handler.postDelayed(confirmInPocketRunnable, POCKET_CONFIRM_NEAR_MS);
                }
            } else {
                isProximityNear = false;
                handler.removeCallbacks(confirmInPocketRunnable);

                if (phoneConfirmedInPocket && !pocketGracePending) {
                    if (isDeviceLocked()) {
                        pocketGracePending = true;
                        Log.w(TAG, "Phone removed from pocket while locked! Starting 2.5s unlock grace...");
                        handler.postDelayed(pocketTriggerRunnable, POCKET_UNLOCK_GRACE_MS);
                    } else {
                        phoneConfirmedInPocket = false;
                    }
                }
            }
        }
    }

    private void triggerTheftAlarm(String transparentAction, String eventReason, int requestCode) {
        long now = System.currentTimeMillis();
        if (now - lastTriggerMs < TRIGGER_COOLDOWN_MS) {
            return;
        }
        lastTriggerMs = now;

        Log.e(TAG, "THEFT GUARD TRIGGERED: " + eventReason);

        // 1. Start siren with owner-unlock disarm enabled
        AlarmService.startSiren(getApplicationContext(), true);

        // 2. If already locked (Pocket / Charger), launch capture directly
        if (isDeviceLocked()) {
            handler.postDelayed(() -> BatteryPullDetector.launchRecoveryAction(
                    getApplicationContext(),
                    transparentAction,
                    eventReason,
                    requestCode
            ), 250);
            return;
        }

        // 3. Phone is unlocked (Snatch) -> lock via Accessibility first (keeps Fingerprint enabled)
        boolean requestedSoftLock = BatteryPullDetector.lockDeviceNow(getApplicationContext());

        if (!requestedSoftLock) {
            // Accessibility wasn't active -> force-lock immediately via Device Admin
            BatteryPullDetector.forceLockWithAdmin(getApplicationContext());
            handler.postDelayed(() -> BatteryPullDetector.launchRecoveryAction(
                    getApplicationContext(),
                    transparentAction,
                    eventReason,
                    requestCode
            ), 500);
            return;
        }

        // 4. Wait until Keyguard is actually locked before TransparentActivity wakes the screen
        waitForLockThenLaunch(transparentAction, eventReason, requestCode, 0);
    }

    private void waitForLockThenLaunch(String transparentAction, String eventReason, int requestCode, int attempt) {
        handler.postDelayed(() -> {
            if (isDeviceLocked()) {
                Log.w(TAG, "Keyguard confirmed locked (attempt " + attempt + "). Launching capture...");
                handler.postDelayed(() -> BatteryPullDetector.launchRecoveryAction(
                        getApplicationContext(),
                        transparentAction,
                        eventReason,
                        requestCode
                ), 200);
                return;
            }

            // Poll every 150ms up to ~1.2 seconds for Samsung's screen-off animation to finish locking
            if (attempt < 8) {
                waitForLockThenLaunch(transparentAction, eventReason, requestCode, attempt + 1);
            } else {
                // Still unlocked after 1.2s (e.g., "Lock instantly with Side key" is OFF) -> force lock
                Log.w(TAG, "Soft lock did not engage Keyguard in 1.2s. Applying Device Admin lock...");
                BatteryPullDetector.forceLockWithAdmin(getApplicationContext());
                handler.postDelayed(() -> BatteryPullDetector.launchRecoveryAction(
                        getApplicationContext(),
                        transparentAction,
                        eventReason,
                        requestCode
                ), 400);
            }
        }, 150);
    }
    private boolean isDeviceLocked() {
        KeyguardManager km = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
        return (km != null && km.isKeyguardLocked()) || (pref != null && pref.isKioskLocked());
    }

    private void acquireSensorWakeLock() {
        if (sensorWakeLock != null && sensorWakeLock.isHeld()) return;
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null) {
            sensorWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "GotiLo:MotionGuardLock");
            sensorWakeLock.setReferenceCounted(false);
            sensorWakeLock.acquire();
        }
    }

    private void releaseSensorWakeLock() {
        if (sensorWakeLock != null && sensorWakeLock.isHeld()) {
            try {
                sensorWakeLock.release();
            } catch (Exception ignored) {
            }
        }
        sensorWakeLock = null;
    }

    private Notification buildNotification() {
        List<String> active = new ArrayList<>();
        if (pref.isSnatchAlarmEnabled()) active.add("Snatch");
        if (pref.isPocketAlarmEnabled()) active.add("Pocket");
        if (pref.isChargerPullAlarmEnabled()) active.add("Charger");

        String summary = active.isEmpty()
                ? "Motion Guard active"
                : "Armed: " + String.join(" · ", active);

        Intent openIntent = new Intent(this, DashboardActivity.class);
        openIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent contentIntent = PendingIntent.getActivity(
                this,
                4105,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("GotiLo Theft Guard")
                .setContentText(summary)
                .setSmallIcon(R.drawable.ic_shield_check)
                .setContentIntent(contentIntent)
                .setOngoing(true)
                .setSilent(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build();
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "Snatch, Pocket & Charger Guard",
                    NotificationManager.IMPORTANCE_LOW
            );
            channel.setSound(null, null);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                nm.createNotificationChannel(channel);
            }
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    @Override
    public void onDestroy() {
        running = false;
        handler.removeCallbacksAndMessages(null);
        if (sensorManager != null) {
            sensorManager.unregisterListener(this);
        }
        unregisterGuardReceiver();
        releaseSensorWakeLock();
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}