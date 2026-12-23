package com.gotilo.simtool.utils;

import android.annotation.SuppressLint;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.util.Log;

import com.gotilo.simtool.api.AppConstants;
import com.gotilo.simtool.service.AlarmService;
import com.gotilo.simtool.service.MotionGuardService;
import com.gotilo.simtool.service.PostBootRecoveryWorker;
import com.gotilo.simtool.service.StillAliveManager;

import org.json.JSONObject;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

public class BootReceiver extends BroadcastReceiver {

    private static final String TAG = "GotiloTwoStepBoot";
    private static final String RTDB_BASE_URL =
            "https://gotilo-fa97d-default-rtdb.asia-southeast1.firebasedatabase.app";
    private static final long BOOT_DEDUP_WINDOW_MS = 15_000L;

    @SuppressLint("MissingPermission")
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) return;

        String action = intent.getAction();
        Log.d(TAG, "System Broadcast Received: " + action);

        // 0. Graceful Shutdown Hook (will NOT run on forced shutdown / battery pull)
        if (Intent.ACTION_SHUTDOWN.equals(action)
                || "android.intent.action.QUICKBOOT_POWEROFF".equals(action)) {
            if (DirectBootStorage.isUserUnlocked(context)) {
                BatteryPullDetector.onSystemShutdown(context);
            }
            return;
        }

        // ============================================================
        // STEP 1: PRE-UNLOCK RECOVERY (Direct Boot / Lock Screen)
        // ============================================================
        if (Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(action)) {
            handleStep1LockedBoot(context);
            return;
        }

        // ============================================================
        // STEP 2: POST-UNLOCK FULL RECOVERY
        // ============================================================
        if (Intent.ACTION_USER_UNLOCKED.equals(action)
                || Intent.ACTION_BOOT_COMPLETED.equals(action)
                || "android.intent.action.QUICKBOOT_POWERON".equals(action)) {
            handleStep2UnlockedRecovery(context, action);
        }
    }

    private void handleStep1LockedBoot(Context context) {
        if (!DirectBootStorage.hasActiveAccount(context)) {
            Log.d(TAG, "Step 1 skipped: no active mirrored account in Direct Boot storage.");
            return;
        }

        long bootTime = System.currentTimeMillis() - SystemClock.elapsedRealtime();
        if (Math.abs(bootTime - DirectBootStorage.getLastStep1BootTime(context)) < BOOT_DEDUP_WINDOW_MS) {
            Log.d(TAG, "Step 1 already handled for this restart.");
            return;
        }

        // Mark Step 2 pending immediately before async network work
        DirectBootStorage.markStep1Triggered(context, bootTime, false);

        final String deviceId = DirectBootStorage.getDeviceId(context);
        final PendingResult pendingResult = goAsync();

        new Thread(() -> {
            try {
                // Retry twice briefly because mobile data/Wi-Fi may still be coming up right after boot
                boolean sent = false;
                for (int attempt = 1; attempt <= 2 && !sent; attempt++) {
                    if (attempt > 1) {
                        Thread.sleep(3000L);
                    }
                    boolean eventOk = postStep1Event(deviceId);
                    boolean hbOk = patchStep1Heartbeat(deviceId);
                    sent = eventOk || hbOk;
                }

                DirectBootStorage.updateStep1Sent(context, sent);
                Log.d(TAG, "Step 1 Pre-Unlock alert finished -> sent=" + sent);
            } catch (Exception e) {
                Log.e(TAG, "Step 1 Pre-Unlock error: " + e.getMessage());
            } finally {
                pendingResult.finish();
            }
        }).start();
    }

    private void handleStep2UnlockedRecovery(Context context, String triggerAction) {
        if (!DirectBootStorage.isUserUnlocked(context)) {
            Log.d(TAG, "Step 2 deferred: user storage still locked.");
            return;
        }

        long bootTime = System.currentTimeMillis() - SystemClock.elapsedRealtime();
        long lastStep2Boot = DirectBootStorage.getLastStep2BootTime(context);

        if (Math.abs(bootTime - lastStep2Boot) < BOOT_DEDUP_WINDOW_MS) {
            Log.d(TAG, "Step 2 already handled for this restart (" + triggerAction + "). Skipping duplicate.");
            return;
        }

        DirectBootStorage.setLastStep2BootTime(context, bootTime);

        DataPref dataPref = new DataPref(context);
        if (dataPref.isPlanExpired() || dataPref.getUid() == null || dataPref.getUid().isEmpty()) {
            DirectBootStorage.clearSession(context);
            StillAliveManager.stop(context);
            return;
        }

        // Keep DE storage fresh for the next restart
        DirectBootStorage.syncFromDataPref(context, dataPref);

        Log.w(TAG, "Step 2 Post-Unlock Recovery starting via " + triggerAction);

        // 1. Re-arm 15-minute Still-Alive heartbeat & Motion/Charger guards
        StillAliveManager.start(context);
        try {
            MotionGuardService.syncState(context);
        } catch (Exception e) {
            Log.e(TAG, "MotionGuardService resume failed on boot: " + e.getMessage(), e);
        }

        // 2. Resume emergency siren if it was active before restart
        if (dataPref.isSirenActive()) {
            Log.w(TAG, "Active siren flag detected on boot! Resuming AlarmService...");
            try {
                AlarmService.startSiren(context);
            } catch (Exception e) {
                Log.e(TAG, "Direct siren resume failed on boot: " + e.getMessage(), e);
            }
        }

        // 3. Run full GPS, Indoor, Front/Rear Camera & Audio recovery
        String powerLossReason = BatteryPullDetector.checkBootAndArm(context, "BootReceiver_Step2");

        if (powerLossReason != null) {
            Log.w(TAG, "Step 2 Abnormal Power Event Detected: " + powerLossReason);
            BatteryPullDetector.launchRecoveryAction(
                    context,
                    "BATTERY_PULL_RECOVERY",
                    powerLossReason,
                    1001
            );
        } else if (dataPref.hasPendingPowerLog()) {
            Log.d(TAG, "Battery-pull recovery already running for this boot. Standing down.");
        } else {
            Log.w(TAG, "Step 2 Normal boot recovery -> triggering SYNC_RECOVERY...");
            BatteryPullDetector.launchRecoveryAction(
                    context,
                    "SYNC_RECOVERY",
                    "RESTART_STEP2_UNLOCKED_RECOVERY",
                    1001
            );
        }

        // 4. Queue guaranteed online retry worker (fires automatically if offline during unlock)
        PostBootRecoveryWorker.enqueue(context);
    }

    /**
     * Lightweight Direct-Boot HTTP POST to /api/saveEventData.
     * Automatically logs the restart event and fires BhashSMS emergency SMS from index.js.
     */
    private boolean postStep1Event(String deviceId) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(AppConstants.BASE_URL + AppConstants.ENDPOINT_SAVE_EVENT_DATA);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(4500);
            conn.setReadTimeout(4500);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");

            JSONObject body = new JSONObject();
            body.put("deviceId", deviceId);
            body.put("reason", "RESTART_STEP1_LOCKED_BOOT");

            byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(bytes);
            }

            int code = conn.getResponseCode();
            Log.d(TAG, "Step 1 saveEventData HTTP " + code);
            return code >= 200 && code < 300;
        } catch (Exception e) {
            Log.w(TAG, "Step 1 saveEventData skipped/offline: " + e.getMessage());
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /**
     * Lightweight Direct-Boot REST PATCH to Firebase RTDB device_heartbeat/{safeDeviceId}.
     */
    private boolean patchStep1Heartbeat(String deviceId) {
        HttpURLConnection conn = null;
        try {
            String safeId = deviceId.replaceAll("[.#$\\[\\]]", "_");
            URL url = new URL(RTDB_BASE_URL + "/device_heartbeat/" + safeId + ".json");
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("PATCH");
            conn.setConnectTimeout(4500);
            conn.setReadTimeout(4500);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");

            JSONObject body = new JSONObject();
            body.put("lastSeen", System.currentTimeMillis());
            body.put("trigger", "LOCKED_BOOT_STEP1");
            body.put("deviceLocked", true);

            byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(bytes);
            }

            int code = conn.getResponseCode();
            Log.d(TAG, "Step 1 RTDB heartbeat HTTP " + code);
            return code >= 200 && code < 300;
        } catch (Exception e) {
            Log.w(TAG, "Step 1 RTDB heartbeat skipped/offline: " + e.getMessage());
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}