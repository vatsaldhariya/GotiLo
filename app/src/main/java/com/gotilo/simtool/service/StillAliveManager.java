package com.gotilo.simtool.service;

import android.annotation.SuppressLint;
import android.app.KeyguardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Build;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;

import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;

import com.google.firebase.database.FirebaseDatabase;
import com.gotilo.simtool.utils.DataPref;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class StillAliveManager {

    private static final String TAG = "GotiloStillAlive";
    private static final String UNIQUE_WORK_NAME = "gotilo_still_alive_heartbeat";
    private static final long HEARTBEAT_INTERVAL_MINUTES = 15L;

    private StillAliveManager() {}

    /**
     * Schedules the automatic 15-minute heartbeat (survives swipes, Doze & reboots)
     * and fires an immediate ping right away.
     */
    public static void start(Context context) {
        Context appContext = context.getApplicationContext();
        DataPref pref = new DataPref(appContext);

        if (pref.isPlanExpired() || pref.getUid() == null || pref.getUid().isEmpty()) {
            stop(appContext);
            return;
        }

        Constraints constraints = new Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build();

        PeriodicWorkRequest request = new PeriodicWorkRequest.Builder(
                StillAliveWorker.class,
                HEARTBEAT_INTERVAL_MINUTES,
                TimeUnit.MINUTES
        )
                .setConstraints(constraints)
                .build();

        WorkManager.getInstance(appContext).enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
        );

        sendHeartbeatAsync(appContext, "AUTO_ARM");
        Log.d(TAG, "Automatic Still-Alive heartbeat scheduled (every 15 min).");
    }

    public static void stop(Context context) {
        WorkManager.getInstance(context.getApplicationContext())
                .cancelUniqueWork(UNIQUE_WORK_NAME);
        Log.d(TAG, "Automatic Still-Alive heartbeat stopped.");
    }

    /**
     * Non-blocking ping for Activities, Services, and BroadcastReceivers.
     */
    public static void sendHeartbeatAsync(Context context, String triggerSource) {
        Context appContext = context.getApplicationContext();
        new Thread(() -> sendHeartbeatBlocking(appContext, triggerSource)).start();
    }

    /**
     * Blocking ping used inside WorkManager so Android waits until Firebase confirms the write.
     */
    public static boolean sendHeartbeatBlocking(Context context, String triggerSource) {
        Context appContext = context.getApplicationContext();
        DataPref pref = new DataPref(appContext);

        if (pref.isPlanExpired() || pref.getUid() == null || pref.getUid().isEmpty()) {
            return false;
        }

        String deviceId = pref.getDeviceId();
        if (deviceId == null || deviceId.isEmpty()) {
            deviceId = Settings.Secure.getString(appContext.getContentResolver(), Settings.Secure.ANDROID_ID);
        }
        if (deviceId == null || deviceId.isEmpty()) {
            return false;
        }

        String safeDeviceId = deviceId.replaceAll("[.#$\\[\\]]", "_");
        Map<String, Object> payload = buildPayload(appContext, triggerSource);

        CountDownLatch latch = new CountDownLatch(1);
        AtomicBoolean success = new AtomicBoolean(false);

        try {
            FirebaseDatabase.getInstance()
                    .getReference("device_heartbeat")
                    .child(safeDeviceId)
                    .setValue(payload)
                    .addOnSuccessListener(unused -> {
                        success.set(true);
                        Log.d(TAG, "Still-Alive ping sent [" + triggerSource + "] -> battery="
                                + payload.get("batteryLevel") + "%, net=" + payload.get("networkType"));
                        latch.countDown();
                    })
                    .addOnFailureListener(e -> {
                        Log.e(TAG, "Still-Alive ping failed: " + e.getMessage());
                        latch.countDown();
                    });

            latch.await(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            Log.e(TAG, "Still-Alive error: " + e.getMessage());
        }

        return success.get();
    }

    private static Map<String, Object> buildPayload(Context context, String triggerSource) {
        Map<String, Object> map = new HashMap<>();
        long now = System.currentTimeMillis();

        int batteryPct = -1;
        boolean isCharging = false;
        try {
            Intent batIntent = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (batIntent != null) {
                int level = batIntent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = batIntent.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
                int status = batIntent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                if (level >= 0 && scale > 0) {
                    batteryPct = (level * 100) / scale;
                }
                isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING
                        || status == BatteryManager.BATTERY_STATUS_FULL;
            }
        } catch (Exception ignored) {
        }

        KeyguardManager km = (KeyguardManager) context.getSystemService(Context.KEYGUARD_SERVICE);
        boolean isLocked = km != null && km.isKeyguardLocked();

        map.put("lastSeen", now);
        map.put("trigger", triggerSource);
        map.put("batteryLevel", batteryPct);
        map.put("isCharging", isCharging);
        map.put("networkType", getNetworkType(context));
        map.put("wifiName", getConnectedWifiName(context));
        map.put("accessibilityActive", isAccessibilityEnabled(context));
        map.put("deviceLocked", isLocked);
        map.put("appVersion", getAppVersion(context));
        return map;
    }

    @SuppressLint("MissingPermission")
    private static String getNetworkType(Context context) {
        try {
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return "Unknown";

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Network active = cm.getActiveNetwork();
                if (active == null) return "Offline";
                NetworkCapabilities caps = cm.getNetworkCapabilities(active);
                if (caps == null) return "Offline";
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return "Wi-Fi";
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) return "Mobile Data";
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return "Ethernet";
            }
            return "Connected";
        } catch (Exception e) {
            return "Connected";
        }
    }

    @SuppressLint("MissingPermission")
    @SuppressWarnings("deprecation")
    private static String getConnectedWifiName(Context context) {
        try {
            WifiManager wm = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm == null || !wm.isWifiEnabled()) return "";
            WifiInfo info = wm.getConnectionInfo();
            if (info == null || info.getNetworkId() == -1) return "";
            String ssid = info.getSSID();
            if (ssid != null) ssid = ssid.replace("\"", "").trim();
            if (ssid == null || ssid.isEmpty() || ssid.equalsIgnoreCase("<unknown ssid>")) return "";
            return ssid;
        } catch (Exception e) {
            return "";
        }
    }

    private static boolean isAccessibilityEnabled(Context context) {
        try {
            String expected = new ComponentName(context, YourAccessibilityService.class).flattenToString();
            String enabled = Settings.Secure.getString(
                    context.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            );
            if (enabled != null) {
                TextUtils.SimpleStringSplitter splitter = new TextUtils.SimpleStringSplitter(':');
                splitter.setString(enabled);
                while (splitter.hasNext()) {
                    if (splitter.next().equalsIgnoreCase(expected)) {
                        return true;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    private static String getAppVersion(Context context) {
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            return info.versionName != null ? info.versionName : "1.0";
        } catch (Exception e) {
            return "1.0";
        }
    }
}