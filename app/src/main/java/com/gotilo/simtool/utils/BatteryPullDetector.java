package com.gotilo.simtool.utils;

import android.accessibilityservice.AccessibilityService;
import android.app.KeyguardManager;
import android.app.PendingIntent;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Build;
import android.os.UserManager;
import android.provider.Settings;
import android.util.Log;

import com.gotilo.simtool.screen.TransparentActivity;
import com.gotilo.simtool.service.MyAdminReceiver;
import com.gotilo.simtool.service.YourAccessibilityService;

public final class BatteryPullDetector {

    private static final String TAG = "BatteryPullDetector";

    private BatteryPullDetector() {}

    public static boolean isUserStorageUnlocked(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            UserManager um = (UserManager) context.getSystemService(Context.USER_SERVICE);
            return um == null || um.isUserUnlocked();
        }
        return true;
    }

    public static int getBootCount(Context context) {
        try {
            return Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        } catch (Exception e) {
            return -1;
        }
    }

    public static int getCurrentBatteryLevel(Context context) {
        try {
            BatteryManager bm = (BatteryManager) context.getSystemService(Context.BATTERY_SERVICE);
            if (bm != null) {
                int cap = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
                if (cap >= 0 && cap <= 100) {
                    return cap;
                }
            }
            Intent batteryIntent = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (batteryIntent != null) {
                int level = batteryIntent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = batteryIntent.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
                if (level >= 0 && scale > 0) {
                    return (level * 100) / scale;
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed to read battery level: " + e.getMessage());
        }
        return -1;
    }

    public static void onSystemShutdown(Context context) {
        if (!isUserStorageUnlocked(context)) return;
        try {
            DataPref pref = new DataPref(context);
            KeyguardManager km = (KeyguardManager) context.getSystemService(Context.KEYGUARD_SERVICE);
            boolean isLocked = (km != null && km.isKeyguardLocked()) || pref.isKioskLocked();
            int level = getCurrentBatteryLevel(context);

            pref.markCleanShutdown(isLocked, level);
            Log.w(TAG, "Clean shutdown recorded (whileLocked=" + isLocked + ", battery=" + level + "%)");
        } catch (Exception e) {
            Log.e(TAG, "Error recording shutdown state: " + e.getMessage());
        }
    }

    /**
     * Thread-safe, race-free boot evaluator.
     * Safe to call from BootReceiver, YourAccessibilityService.onServiceConnected(), and DashboardActivity.onCreate().
     * Only the FIRST caller after a reboot evaluates the previous session and returns a non-null alert reason.
     */
    public static synchronized String checkBootAndArm(Context context, String source) {
        if (!isUserStorageUnlocked(context)) {
            Log.d(TAG, "[" + source + "] Storage still locked, skipping boot check.");
            return null;
        }

        DataPref pref = new DataPref(context);
        int currentBoot = getBootCount(context);
        int lastBoot = pref.getLastBootCount();
        int currentBattery = getCurrentBatteryLevel(context);

        Log.w(TAG, "[" + source + "] Boot check -> currentBoot=" + currentBoot
                + ", lastBoot=" + lastBoot
                + ", wasActive=" + pref.isPowerSessionActive()
                + ", wasClean=" + pref.wasCleanShutdown()
                + ", wasUnauthorized=" + pref.wasUnauthorizedShutdown()
                + ", lastBat=" + pref.getLastBatteryLevel() + "%");

        // First-ever arming on this install
        if (lastBoot == -1 || !pref.isPowerSessionActive()) {
            if (currentBoot != -1) {
                pref.setLastBootCount(currentBoot);
            }
            pref.markPowerSessionActive(currentBattery);
            Log.w(TAG, "[" + source + "] Session ARMED for boot #" + currentBoot + " (battery=" + currentBattery + "%)");
            return null;
        }

        // Still on the same boot -> already evaluated, just refresh battery %
        if (currentBoot == -1 || currentBoot == lastBoot) {
            if (currentBattery >= 0) {
                pref.updateLastBatteryLevel(currentBattery);
            }
            return null;
        }

        // NEW BOOT DETECTED! Snapshot previous session flags BEFORE re-arming
        boolean wasClean = pref.wasCleanShutdown();
        boolean wasUnauthorized = pref.wasUnauthorizedShutdown();
        int lastBattery = pref.getLastBatteryLevel();

        // Mark new boot handled immediately so no other component double-fires
        pref.setLastBootCount(currentBoot);
        pref.markPowerSessionActive(currentBattery);

        String reason = null;
        if (!wasClean) {
            if (lastBattery > 10) {
                reason = "🚨 FORCED SHUTDOWN (" + lastBattery + "%)";
            } else if (lastBattery >= 0) {
                reason = "🪫 POWER LOSS (" + lastBattery + "%)";
            } else {
                reason = "🚨 FORCED SHUTDOWN";
            }
        } else if (wasUnauthorized) {
            reason = lastBattery >= 0
                    ? "🚨 LOCKED SHUTDOWN (" + lastBattery + "%)"
                    : "🚨 LOCKED SHUTDOWN";
        }

        if (reason != null) {
            pref.savePendingPowerLog(reason, System.currentTimeMillis());
            Log.e(TAG, "[" + source + "] POWER LOSS TRIGGERED: " + reason);
        } else {
            Log.w(TAG, "[" + source + "] Normal unlocked reboot verified (boot #" + currentBoot + ").");
        }
        return reason;
    }

    public static boolean lockDeviceNow(Context context) {
        try {
            YourAccessibilityService service = YourAccessibilityService.getInstance();
            if (service != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                boolean locked = service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN);
                Log.w(TAG, "Accessibility GLOBAL_ACTION_LOCK_SCREEN result=" + locked);
                if (locked) {
                    return true;
                }
            } else {
                Log.w(TAG, "Accessibility service not running; cannot use GLOBAL_ACTION_LOCK_SCREEN.");
            }
        } catch (Exception e) {
            Log.e(TAG, "Accessibility lock failed: " + e.getMessage());
        }
        return false;
    }

    public static void forceLockWithAdmin(Context context) {
        try {
            DevicePolicyManager dpm =
                    (DevicePolicyManager) context.getSystemService(Context.DEVICE_POLICY_SERVICE);
            ComponentName adminComponent = new ComponentName(context, MyAdminReceiver.class);

            if (dpm != null && dpm.isAdminActive(adminComponent)) {
                dpm.lockNow();
                Log.w(TAG, "Device force-locked via Device Admin fallback.");
            } else {
                Log.e(TAG, "Device Admin is not active; unable to force-lock.");
            }
        } catch (Exception e) {
            Log.e(TAG, "Device Admin lockNow failed: " + e.getMessage());
        }
    }

    public static void launchRecoveryAction(Context context, String action, String eventReason, int requestCode) {
        Intent activityIntent = new Intent(context, TransparentActivity.class);
        activityIntent.putExtra("ACTION", action);
        if (eventReason != null) {
            activityIntent.putExtra("EVENT_REASON", eventReason);
        }
        activityIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);

        try {
            PendingIntent pendingIntent = PendingIntent.getActivity(
                    context,
                    requestCode,
                    activityIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
            );
            pendingIntent.send();
        } catch (Exception e) {
            Log.e(TAG, "PendingIntent launch failed, trying direct startActivity: " + e.getMessage());
            try {
                context.startActivity(activityIntent);
            } catch (Exception ex) {
                Log.e(TAG, "Failed to launch TransparentActivity: " + ex.getMessage());
            }
        }
    }
}