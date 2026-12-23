package com.gotilo.simtool.screen;

import android.app.Activity;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.Toast;

import androidx.core.content.ContextCompat;

import com.gotilo.simtool.service.AlarmService;
import com.gotilo.simtool.service.LiveTrackingService;
import com.gotilo.simtool.service.MediaCaptureService;
import com.gotilo.simtool.utils.DataPref;
import com.gotilo.simtool.utils.GitHubUpdater;

import java.io.File;

public class TransparentActivity extends Activity {

    private static final String TAG = "TransparentActivity";
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private boolean hasFiredService = false; // Prevent double-execution
    private String pendingAction = null;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Log.d(TAG, "TransparentActivity created! Waking up screen...");

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        }

        WindowManager.LayoutParams params = getWindow().getAttributes();
        params.width = 1;
        params.height = 1;
        params.gravity = Gravity.TOP | Gravity.START;
        getWindow().setAttributes(params);

        getWindow().addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                        | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        );

        pendingAction = getIntent().getStringExtra("ACTION");
        Log.d(TAG, "Action queued: " + pendingAction);
    }

    private long getFinishDelayMs() {
        if ("SNATCH_THEFT_ALERT".equals(pendingAction)
                || "POCKET_THEFT_ALERT".equals(pendingAction)
                || "CHARGER_PULL_ALERT".equals(pendingAction)) {
            return 600L; // Release lock screen immediately so Fingerprint works
        }
        return 2500L;
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);

        if (hasFocus && !hasFiredService && pendingAction != null) {
            Log.w(TAG, "Activity officially gained screen focus! Firing FGS now...");
            hasFiredService = true;

            startRequestedService(pendingAction);
            mainHandler.postDelayed(this::finish, getFinishDelayMs());
        }
    }

    @Override
    protected void onResume() {
        super.onResume();

        // Fallback if the phone is deeply asleep and refuses to grant window focus
        mainHandler.postDelayed(() -> {
            if (!hasFiredService && pendingAction != null) {
                Log.w(TAG, "Window focus timeout. Brute-forcing service start...");
                hasFiredService = true;

                startRequestedService(pendingAction);
                mainHandler.postDelayed(this::finish, getFinishDelayMs());
            }
        }, 1200L);
    }

    @Override
    protected void onDestroy() {
        mainHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private void startRequestedService(String action) {
        try {
            switch (action) {

                // ==========================================
                // REMOTE SCREEN LOCK COMMANDS
                // ==========================================
                case "LOCK_SCREEN":
                    new DataPref(this).setKioskLocked(true);
                    Intent kioskIntent = new Intent(this, KioskActivity.class);
                    kioskIntent.putExtra("REASON", "API_REMOTE_LOCK");
                    kioskIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                    startActivity(kioskIntent);
                    Log.d(TAG, "Device Screen Locked remotely");
                    Toast.makeText(this, "Gotilo Security: Screen Locked", Toast.LENGTH_LONG).show();
                    break;

                case "UNLOCK_SCREEN":
                    new DataPref(this).setKioskLocked(false);
                    KioskActivity.remoteUnlock();
                    Log.d(TAG, "Device Screen Unlocked remotely");
                    Toast.makeText(this, "Gotilo Security: Screen Unlocked", Toast.LENGTH_LONG).show();
                    break;
                // ==========================================

                case "LOCK_APPS":
                    new DataPref(this).setAppLockActive(true);
                    Log.d(TAG, "App Lock ON executed via TransparentActivity");
                    Toast.makeText(this, "Gotilo Security: Apps Locked", Toast.LENGTH_SHORT).show();
                    break;

                case "UNLOCK_APPS":
                    new DataPref(this).setAppLockActive(false);
                    Log.d(TAG, "App Lock OFF executed via TransparentActivity");
                    Toast.makeText(this, "Gotilo Security: Apps Unlocked", Toast.LENGTH_SHORT).show();
                    break;

                case "CAPTURE_OFFLINE":
                    Intent offlineIntent = new Intent(this, MediaCaptureService.class);
                    offlineIntent.putExtra("MEDIA_COMMAND", "CAPTURE_OFFLINE");
                    ContextCompat.startForegroundService(this, offlineIntent);
                    break;

                case "CAPTURE_BOTH":
                case "CAPTURE_AUDIO":
                case "CAPTURE_VIDEO":
                    Intent mediaIntent = new Intent(this, MediaCaptureService.class);
                    mediaIntent.putExtra("MEDIA_COMMAND", action);
                    ContextCompat.startForegroundService(this, mediaIntent);
                    break;

                case "LIVE_TRACKING":
                    Intent startTrackIntent = new Intent(this, LiveTrackingService.class);
                    startTrackIntent.putExtra("ACTION", "LIVE_TRACKING");
                    ContextCompat.startForegroundService(this, startTrackIntent);
                    break;

                case "STOP_TRACKING":
                case "STOP_LOCATION":
                    Intent stopTrackIntent = new Intent(this, LiveTrackingService.class);
                    stopTrackIntent.putExtra("ACTION", "STOP_TRACKING");
                    startService(stopTrackIntent);
                    break;

                case "SYNC_RECOVERY":
                    DataPref pref = new DataPref(this);
                    if (!pref.isPlanExpired() && pref.isSirenActive() && !AlarmService.isSirenRunning()) {
                        AlarmService.startSiren(getApplicationContext());
                    }
                    Intent recoveryIntent = new Intent(this, MediaCaptureService.class);
                    recoveryIntent.putExtra("MEDIA_COMMAND", "SYNC_RECOVERY");
                    ContextCompat.startForegroundService(this, recoveryIntent);
                    break;

                case "SIM_CHANGED_RECOVERY":
                    Intent simIntent = new Intent(this, MediaCaptureService.class);
                    simIntent.putExtra("MEDIA_COMMAND", "SYNC_RECOVERY");
                    simIntent.putExtra("EVENT_REASON", "🚨 SIM CARD CHANGED");
                    ContextCompat.startForegroundService(this, simIntent);
                    break;

                case "WRONG_PASSWORD_RECOVERY":
                    Intent wrongPassIntent = new Intent(this, MediaCaptureService.class);
                    wrongPassIntent.putExtra("MEDIA_COMMAND", "SYNC_RECOVERY");
                    wrongPassIntent.putExtra("EVENT_REASON", "🚨 3 WRONG PASSWORD ATTEMPTS");
                    ContextCompat.startForegroundService(this, wrongPassIntent);
                    break;

                case "PLAY_SOUND":
                    AlarmService.startSiren(getApplicationContext());
                    break;

                case "STOP_SOUND":
                    AlarmService.stopSiren(getApplicationContext());
                    break;

                case "APP_UPDATE":
                    String apkUrl = getIntent().getStringExtra("APK_URL");
                    GitHubUpdater.startDownloadAndInstall(this, apkUrl);
                    Log.d(TAG, "App update download started via TransparentActivity");
                    break;

                case "INSTALL_APK":
                    String apkPath = getIntent().getStringExtra("APK_PATH");
                    if (apkPath != null) {
                        GitHubUpdater.installApk(this, new File(apkPath));
                        Log.d(TAG, "Installer launched via TransparentActivity");
                    }
                    break;

                case "BATTERY_PULL_RECOVERY":
                    DataPref bpPref = new DataPref(this);
                    if (!bpPref.isPlanExpired() && bpPref.isSirenActive() && !AlarmService.isSirenRunning()) {
                        AlarmService.startSiren(getApplicationContext());
                    }
                    String powerReason = getIntent().getStringExtra("EVENT_REASON");
                    if (powerReason == null || powerReason.isEmpty()) {
                        powerReason = "🚨 FORCED SHUTDOWN";
                    }
                    Intent batteryPullIntent = new Intent(this, MediaCaptureService.class);
                    batteryPullIntent.putExtra("MEDIA_COMMAND", "SYNC_RECOVERY");
                    batteryPullIntent.putExtra("EVENT_REASON", powerReason);
                    ContextCompat.startForegroundService(this, batteryPullIntent);
                    break;

                case "LOW_BATTERY_LAST_GASP":
                    String lowBatReason = getIntent().getStringExtra("EVENT_REASON");
                    if (lowBatReason == null || lowBatReason.isEmpty()) {
                        lowBatReason = "🪫 LOW BATTERY";
                    }
                    Intent lowBatIntent = new Intent(this, MediaCaptureService.class);
                    lowBatIntent.putExtra("MEDIA_COMMAND", "SYNC_RECOVERY");
                    lowBatIntent.putExtra("EVENT_REASON", lowBatReason);
                    ContextCompat.startForegroundService(this, lowBatIntent);
                    break;

                case "CHARGER_PULL_ALERT":
                    AlarmService.startSiren(getApplicationContext(), true);
                    Intent chargerPullIntent = new Intent(this, MediaCaptureService.class);
                    chargerPullIntent.putExtra("MEDIA_COMMAND", "SYNC_RECOVERY");
                    chargerPullIntent.putExtra("EVENT_REASON", "🔌 CHARGER UNPLUGGED");
                    ContextCompat.startForegroundService(this, chargerPullIntent);
                    break;

                case "SNATCH_THEFT_ALERT":
                    AlarmService.startSiren(getApplicationContext(), true);
                    Intent snatchIntent = new Intent(this, MediaCaptureService.class);
                    snatchIntent.putExtra("MEDIA_COMMAND", "SYNC_RECOVERY");
                    snatchIntent.putExtra("EVENT_REASON", "🚨 SNATCH DETECTED");
                    ContextCompat.startForegroundService(this, snatchIntent);
                    break;

                case "POCKET_THEFT_ALERT":
                    AlarmService.startSiren(getApplicationContext(), true);
                    Intent pocketIntent = new Intent(this, MediaCaptureService.class);
                    pocketIntent.putExtra("MEDIA_COMMAND", "SYNC_RECOVERY");
                    pocketIntent.putExtra("EVENT_REASON", "🚨 POCKET THEFT");
                    ContextCompat.startForegroundService(this, pocketIntent);
                    break;

                default:
                    Log.w(TAG, "Unknown action received: " + action);
            }
        } catch (Exception e) {
            Log.e(TAG, "CRITICAL ERROR starting service: " + e.getMessage(), e);
        }
    }
}