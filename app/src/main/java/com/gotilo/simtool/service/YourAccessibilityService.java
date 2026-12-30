package com.gotilo.simtool.service;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;

import com.gotilo.simtool.api.ApiService;
import com.gotilo.simtool.api.RetrofitClient;
import com.gotilo.simtool.model.AppBlockRequest;
import com.gotilo.simtool.screen.KioskActivity;
import com.gotilo.simtool.screen.MpinActivity;
import com.gotilo.simtool.utils.BatteryPullDetector;
import com.gotilo.simtool.utils.DataPref;
import com.gotilo.simtool.utils.GitHubUpdater;

import okhttp3.ResponseBody;
import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

public class YourAccessibilityService extends AccessibilityService {

    private static final String TAG = "GotiloAppBlocker";
    private static final long WAKE_GRACE_MS = 1500L;

    private static YourAccessibilityService instance;
    private DataPref pref;
    private BroadcastReceiver powerConnectedReceiver;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private View guardCurtainView;
    private long lastSettingsScanTime = 0L;
    private long lastUsbScanTime = 0L;
    private long lastGuardLaunchTime = 0L;
    private long lastLockShadeScanTime = 0L;
    private long lastScreenOnTime = 0L;
    private int lastTrackedBatteryLevel = -1;

    public static YourAccessibilityService getInstance() {
        return instance;
    }

    public static void onGuardVisible() {
        if (instance != null) {
            instance.mainHandler.removeCallbacks(instance.guardLaunchFailsafe);
        }
    }

    public static void dismissGuardCurtain() {
        if (instance != null) {
            instance.mainHandler.post(() -> {
                instance.mainHandler.removeCallbacks(instance.guardLaunchFailsafe);
                instance.removeGuardCurtain();
            });
        }
    }

    private boolean isInWakeGraceWindow() {
        return (System.currentTimeMillis() - lastScreenOnTime) < WAKE_GRACE_MS;
    }

    // Failsafe for Vivo/Oppo when OEM blocks background startActivity(MpinActivity)
    private final Runnable guardLaunchFailsafe = () -> {
        if (!MpinActivity.isSettingsGuardInForeground() && !MpinActivity.isSettingsBypassActive()) {
            Log.w(TAG, "OEM blocked MpinActivity overlay -> kicking protected setting to Home.");
            performGlobalAction(GLOBAL_ACTION_BACK);
            performGlobalAction(GLOBAL_ACTION_HOME);
            Toast.makeText(getApplicationContext(), "Gotilo Security: Protected Setting Locked", Toast.LENGTH_SHORT).show();
        }
        removeGuardCurtain();
    };

    private final Runnable curtainSafetyTimeout = this::removeGuardCurtain;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        pref = new DataPref(this);

        if (pref.isPlanExpired() || pref.getUid() == null || pref.getUid().isEmpty()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                disableSelf();
            }
            return;
        }

        AccessibilityServiceInfo info = new AccessibilityServiceInfo();
        info.eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED |
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED |
                AccessibilityEvent.TYPE_VIEW_CLICKED;
        info.feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC;
        info.flags = AccessibilityServiceInfo.DEFAULT |
                AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS |
                AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS;
        this.setServiceInfo(info);

        String bootPowerReason = BatteryPullDetector.checkBootAndArm(this, "AccessibilityService");
        if (bootPowerReason != null) {
            BatteryPullDetector.launchRecoveryAction(
                    getApplicationContext(),
                    "BATTERY_PULL_RECOVERY",
                    bootPowerReason,
                    1001
            );
        }

        registerPowerConnectedReceiver();
        StillAliveManager.start(getApplicationContext());
        Log.d(TAG, "Gotilo Accessibility Service Connected & Configured with Global Shield!");
    }

    private void registerPowerConnectedReceiver() {
        unregisterPowerConnectedReceiver();

        powerConnectedReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent == null || intent.getAction() == null) return;
                if (pref == null) pref = new DataPref(context);
                if (pref.isPlanExpired()) return;

                String action = intent.getAction();

                if (Intent.ACTION_SCREEN_ON.equals(action)) {
                    lastScreenOnTime = System.currentTimeMillis();
                    return;
                }

                if (Intent.ACTION_POWER_CONNECTED.equals(action)) {
                    StillAliveManager.sendHeartbeatAsync(context, "CHARGER_CONNECTED");
                    Log.d(TAG, "Charger connected! Checking GitHub for updates...");
                    pref.setLowBatteryAlertSent(false);
                    GitHubUpdater.checkForUpdate(context);
                    return;
                }

                if (Intent.ACTION_POWER_DISCONNECTED.equals(action)) {
                    if (!MotionGuardService.isRunning() && pref.isChargerPullAlarmEnabled()) {
                        KeyguardManager km = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
                        boolean isLocked = (km != null && km.isKeyguardLocked()) || pref.isKioskLocked();
                        if (isLocked) {
                            BatteryPullDetector.lockDeviceNow(getApplicationContext());
                            AlarmService.startSiren(getApplicationContext(), true);
                            BatteryPullDetector.launchRecoveryAction(
                                    getApplicationContext(),
                                    "CHARGER_PULL_ALERT",
                                    "🔌 CHARGER UNPLUGGED",
                                    1003
                            );
                        }
                    }
                    return;
                }

                if (Intent.ACTION_BATTERY_CHANGED.equals(action)) {
                    int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                    int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
                    int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                    if (level < 0 || scale <= 0) return;

                    int batteryPct = (level * 100) / scale;
                    boolean isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING
                            || status == BatteryManager.BATTERY_STATUS_FULL;

                    if (batteryPct != lastTrackedBatteryLevel) {
                        lastTrackedBatteryLevel = batteryPct;
                        pref.updateLastBatteryLevel(batteryPct);
                    }

                    if (isCharging || batteryPct >= 15) {
                        if (pref.isLowBatteryAlertSent()) {
                            pref.setLowBatteryAlertSent(false);
                        }
                        return;
                    }

                    if (pref.isLowBatteryAlertEnabled()
                            && batteryPct > 0
                            && batteryPct <= 5
                            && !pref.isLowBatteryAlertSent()) {
                        pref.setLowBatteryAlertSent(true);
                        Log.w(TAG, "5% Last-Chance Alert triggered (" + batteryPct + "%). Capturing last location & media.");
                        BatteryPullDetector.launchRecoveryAction(
                                getApplicationContext(),
                                "LOW_BATTERY_LAST_GASP",
                                "🪫 LOW BATTERY (" + batteryPct + "%)",
                                1002
                        );
                    }
                }
            }
        };

        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_POWER_CONNECTED);
        filter.addAction(Intent.ACTION_POWER_DISCONNECTED);
        filter.addAction(Intent.ACTION_BATTERY_CHANGED);

        ContextCompat.registerReceiver(
                this,
                powerConnectedReceiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED
        );
    }

    private void unregisterPowerConnectedReceiver() {
        if (powerConnectedReceiver != null) {
            try {
                unregisterReceiver(powerConnectedReceiver);
            } catch (IllegalArgumentException ignored) {
            }
            powerConnectedReceiver = null;
        }
    }

    private void showGuardCurtain() {
        if (guardCurtainView != null) return;
        WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (wm == null) return;

        try {
            View curtain = new View(this);
            curtain.setBackgroundColor(Color.parseColor("#FF050505"));

            WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.OPAQUE
            );
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                params.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            }
            wm.addView(curtain, params);
            guardCurtainView = curtain;

            mainHandler.removeCallbacks(curtainSafetyTimeout);
            mainHandler.postDelayed(curtainSafetyTimeout, 1200);
        } catch (Exception e) {
            Log.e(TAG, "Guard curtain error: " + e.getMessage());
        }
    }

    private void removeGuardCurtain() {
        mainHandler.removeCallbacks(curtainSafetyTimeout);
        if (guardCurtainView != null) {
            try {
                WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
                if (wm != null) {
                    wm.removeView(guardCurtainView);
                }
            } catch (Exception ignored) {
            }
            guardCurtainView = null;
        }
    }

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        if (AlarmService.isSirenRunning()) {
            int keyCode = event.getKeyCode();
            if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
                    || keyCode == KeyEvent.KEYCODE_VOLUME_UP
                    || keyCode == KeyEvent.KEYCODE_VOLUME_MUTE) {
                return true;
            }
        }
        return super.onKeyEvent(event);
    }

    @Override
    public boolean onUnbind(Intent intent) {
        unregisterPowerConnectedReceiver();
        removeGuardCurtain();
        mainHandler.removeCallbacksAndMessages(null);
        instance = null;
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        unregisterPowerConnectedReceiver();
        removeGuardCurtain();
        mainHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null || event.getPackageName() == null) return;

        if (pref == null) pref = new DataPref(this);

        if (pref.isPlanExpired() || pref.getUid() == null || pref.getUid().isEmpty()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                disableSelf();
            }
            return;
        }

        String currentPackage = event.getPackageName().toString();
        String currentClass = event.getClassName() != null ? event.getClassName().toString() : "";
        int eventType = event.getEventType();

        // ====================================================================
        // STEP A: AUTOMATIC CALIBRATION
        // ====================================================================
        if (pref.isPowerMenuCalibrationActive()) {
            if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                if (currentPackage.equals(getPackageName())) return;

                boolean hasPowerMenu = false;
                AccessibilityNodeInfo calRoot = getRootInActiveWindow();
                if (calRoot != null) {
                    hasPowerMenu = isRealPowerMenuTree(calRoot);
                    calRoot.recycle();
                }

                if (hasPowerMenu || currentClass.toLowerCase().contains("globalactions") ||
                        currentClass.toLowerCase().contains("powerdialog")) {
                    pref.savePowerMenuSignature(currentPackage, currentClass);
                    pref.setPowerMenuCalibrationActive(false);

                    mainHandler.postDelayed(() -> {
                        performGlobalAction(GLOBAL_ACTION_BACK);
                        Toast.makeText(getApplicationContext(), "✓ Power Menu Calibrated Automatically!", Toast.LENGTH_SHORT).show();
                    }, 200);
                    return;
                }
            }
        }

        // ====================================================================
        // STEP B: PREVENT STATUS BAR & POWER MENU ON LOCK SCREEN (WITHOUT SCREEN-OFF LOOP)
        // ====================================================================
        KeyguardManager keyguardManager = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
        boolean isSystemLocked = (keyguardManager != null && keyguardManager.isKeyguardLocked());
        boolean isKioskActive = pref.isKioskLocked();

        if (isSystemLocked || isKioskActive) {
            MpinActivity.revokeSettingsBypass();

            if (currentPackage.equals(getPackageName())) {
                return;
            }

            // Do not interfere while the screen is waking up from the power button
            if (isInWakeGraceWindow()) {
                return;
            }

            String savedPkg = pref.getPowerMenuPackage();
            String savedClass = pref.getPowerMenuClass();
            String lowerClass = currentClass.toLowerCase();
            String lowerPkg = currentPackage.toLowerCase();
            String eventText = extractEventTextLower(event);

            if (eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED && !lowerPkg.contains("systemui")) {
                return;
            }

            if (lowerPkg.contains("biometric") || lowerPkg.contains("fingerprint")
                    || lowerPkg.contains("face") || lowerPkg.contains("auth")) {
                return;
            }

            if (!isKioskActive && (
                    lowerClass.contains("biometric")
                            || lowerClass.contains("fingerprint")
                            || lowerClass.contains("udfps")
                            || lowerClass.contains("bouncer")
                            || lowerClass.contains("credential")
                            || (eventType == AccessibilityEvent.TYPE_VIEW_CLICKED && isBiometricOrUnlockUi(lowerClass, eventText))
            )) {
                return;
            }

            if (isKioskActive && lowerPkg.contains("systemui") && (
                    lowerClass.contains("bouncer") ||
                            lowerClass.contains("keyguard") ||
                            lowerClass.contains("pattern") ||
                            lowerClass.contains("password") ||
                            lowerClass.contains("pin") ||
                            lowerClass.contains("lockscreen") ||
                            lowerClass.contains("credential")
            )) {
                turnOffScreenWithAdmin(true);
                Intent kioskIntent = new Intent(this, KioskActivity.class);
                kioskIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                startActivity(kioskIntent);
                return;
            }

            // 1. Status Bar / Quick Settings / ColorOS Control Center Trap
            if (lowerPkg.contains("systemui")) {
                if (eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) {
                    String text = event.getText() != null ? event.getText().toString().toLowerCase() : "";
                    String desc = event.getContentDescription() != null ? event.getContentDescription().toString().toLowerCase() : "";

                    if (isBiometricOrUnlockUi(lowerClass, text + " " + desc)
                            || text.contains("gotilo") || desc.contains("gotilo")) {
                        return;
                    }

                    if (desc.contains("wifi") || desc.contains("wi-fi") || desc.contains("airplane") ||
                            desc.contains("location") || desc.contains("bluetooth") || desc.contains("internet") ||
                            desc.contains("data") || desc.contains("hotspot") || desc.contains("do not disturb") ||
                            desc.contains("usb") || desc.contains("charging") ||
                            text.contains("wifi") || text.contains("wi-fi") || text.contains("airplane") ||
                            text.contains("usb") || text.contains("charging")) {

                        dismissLockScreenShade();
                        return;
                    }
                }

                if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                        || eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {

                    boolean isQuickSettingsExplicit = lowerClass.contains("quicksettings")
                            || lowerClass.contains("qspanel")
                            || lowerClass.contains("controlcenter")
                            || lowerClass.contains("oplusqs")
                            || eventText.contains("quick settings")
                            || eventText.contains("quick panel")
                            || eventText.contains("control center");

                    boolean isStatusBarIntrusion = isQuickSettingsExplicit;

                    if (!isStatusBarIntrusion) {
                        long now = System.currentTimeMillis();
                        if (eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                                && (now - lastLockShadeScanTime) < 250) {
                            return;
                        }
                        lastLockShadeScanTime = now;
                        isStatusBarIntrusion = isQuickSettingsExpanded();
                    }

                    if (isStatusBarIntrusion) {
                        dismissLockScreenShade();
                        return;
                    }
                }
            }

            // 2. Power Menu Block
            boolean isPowerMenuIntrusion = false;
            if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                if (lowerClass.contains("globalactions") ||
                        lowerClass.contains("secglobalactions") ||
                        lowerClass.contains("powerdialog") ||
                        lowerClass.contains("shutdown")) {
                    isPowerMenuIntrusion = true;
                } else if (!savedPkg.isEmpty() && !savedClass.isEmpty()
                        && currentPackage.equals(savedPkg) && currentClass.equals(savedClass)) {
                    isPowerMenuIntrusion = true;
                } else if (currentPackage.equals("android") ||
                        lowerPkg.contains("systemui") || lowerPkg.contains("miui") ||
                        lowerPkg.contains("coloros") || lowerPkg.contains("vivo")) {
                    if (lowerClass.contains("power")) {
                        isPowerMenuIntrusion = true;
                    } else {
                        AccessibilityNodeInfo root = getRootInActiveWindow();
                        if (root != null) {
                            if (isRealPowerMenuTree(root)) {
                                isPowerMenuIntrusion = true;
                            }
                            root.recycle();
                        }
                    }
                }
            }

            if (isPowerMenuIntrusion) {
                performGlobalAction(GLOBAL_ACTION_BACK);
                // Only force screen off during active remote Kiosk lockdown, not normal lock screen
                if (isKioskActive) {
                    mainHandler.postDelayed(() -> turnOffScreenWithAdmin(true), 50);
                }
                return;
            }
        }

        // ====================================================================
        // STEP C: APP LOCKER (DYNAMIC LIST)
        // ====================================================================
        if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            if (pref.isAppLockActive()) {
                java.util.Set<String> dynamicBlockedPackages = pref.getBlockedApps();
                if (dynamicBlockedPackages.contains(currentPackage)) {
                    performGlobalAction(GLOBAL_ACTION_HOME);
                    Toast.makeText(this, "Gotilo Security: App Access Restricted", Toast.LENGTH_SHORT).show();
                    reportBlockedAppToApi(currentPackage);
                    return;
                }
            }
        }

        // ====================================================================
        // STEP D: MPIN GUARD ON ACCESSIBILITY, ADMIN, APP INFO, DEV OPTIONS & FACTORY RESET
        // ====================================================================
        if (!isSystemLocked && pref.hasMpin() && !MpinActivity.isSettingsBypassActive()) {
            if (currentPackage.equals(getPackageName())) {
                return;
            }

            String lowerPkg = currentPackage.toLowerCase();
            if (isProtectedSystemPackage(lowerPkg)) {
                if (eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) {
                    String clickedLabel = detectProtectedFromEventText(event);
                    if (clickedLabel != null) {
                        launchPinnedMpinGuard(clickedLabel);
                        return;
                    }
                }

                if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                    String lowerClass = currentClass.toLowerCase();
                    String quickLabel = detectProtectedFast(lowerClass, event);
                    if (quickLabel != null) {
                        launchPinnedMpinGuard(quickLabel);
                        return;
                    }

                    if (!lowerClass.contains("settingshomepageactivity")) {
                        String scannedLabel = scanProtectedSettingsTree();
                        if (scannedLabel != null) {
                            launchPinnedMpinGuard(scannedLabel);
                            return;
                        }
                    }
                }

                if (eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
                    long now = System.currentTimeMillis();
                    if ((now - lastSettingsScanTime) >= 300) {
                        lastSettingsScanTime = now;
                        String scannedLabel = scanProtectedSettingsTree();
                        if (scannedLabel != null) {
                            launchPinnedMpinGuard(scannedLabel);
                            return;
                        }
                    }
                }
            }
        }

        // ====================================================================
        // STEP E: USB TRANSFER BLOCKER
        // ====================================================================
        if (!MpinActivity.isSettingsBypassActive() &&
                (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                        eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)) {

            if (currentPackage.equals("com.android.settings") ||
                    currentPackage.equals("com.android.systemui") ||
                    currentClass.toLowerCase().contains("usb")) {

                long now = System.currentTimeMillis();
                if (eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED && (now - lastUsbScanTime) < 400) {
                    return;
                }
                lastUsbScanTime = now;

                AccessibilityNodeInfo rootNode = getRootInActiveWindow();
                if (rootNode != null) {
                    if (isUsbScreenSinglePass(rootNode, 0)) {
                        Log.w(TAG, "USB Preferences Opened! Blocking to keep Charging Only.");
                        performGlobalAction(GLOBAL_ACTION_BACK);
                        performGlobalAction(GLOBAL_ACTION_HOME);
                        Toast.makeText(this, "Gotilo Security: USB Charging Only Mode Active", Toast.LENGTH_SHORT).show();

                        if (isKioskActive) {
                            turnOffScreenWithAdmin(true);
                        }
                    }
                    rootNode.recycle();
                }
            }
        }
    }

    private boolean isBiometricOrUnlockUi(String lowerClass, String lowerText) {
        String combined = (lowerClass != null ? lowerClass : "") + " " + (lowerText != null ? lowerText : "");
        return combined.contains("biometric")
                || combined.contains("fingerprint")
                || combined.contains("udfps")
                || combined.contains("bouncer")
                || combined.contains("keyguard")
                || combined.contains("credential")
                || combined.contains("authcontainer")
                || combined.contains("unlock");
    }

    /**
     * Collapses the notification/quick-settings shade without turning off the screen.
     */
    private void dismissLockScreenShade() {
        for (int i = 0; i <= 200; i += 40) {
            mainHandler.postDelayed(() -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE);
                }
                performGlobalAction(GLOBAL_ACTION_BACK);
            }, i);
        }
    }

    private boolean isQuickSettingsExpanded() {
        AccessibilityNodeInfo activeRoot = getRootInActiveWindow();
        if (activeRoot != null) {
            java.util.HashSet<String> matchedTiles = new java.util.HashSet<>();
            collectQuickSettingsTiles(activeRoot, matchedTiles, 0);
            activeRoot.recycle();
            if (matchedTiles.size() >= 2) {
                return true;
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            java.util.List<android.view.accessibility.AccessibilityWindowInfo> windows = getWindows();
            if (windows != null) {
                for (android.view.accessibility.AccessibilityWindowInfo win : windows) {
                    if (win == null) continue;
                    AccessibilityNodeInfo root = win.getRoot();
                    if (root == null) continue;
                    try {
                        CharSequence pkg = root.getPackageName();
                        if (pkg != null && pkg.toString().toLowerCase().contains("systemui")) {
                            java.util.HashSet<String> matchedTiles = new java.util.HashSet<>();
                            collectQuickSettingsTiles(root, matchedTiles, 0);
                            if (matchedTiles.size() >= 2) {
                                return true;
                            }
                        }
                    } finally {
                        root.recycle();
                    }
                }
            }
        }
        return false;
    }

    private void collectQuickSettingsTiles(AccessibilityNodeInfo node, java.util.Set<String> matched, int depth) {
        if (node == null || depth > 8 || matched.size() >= 2) return;

        matchQuickSettingsTile(node.getText(), matched);
        matchQuickSettingsTile(node.getContentDescription(), matched);
        if (matched.size() >= 2) return;

        int childCount = node.getChildCount();
        for (int i = 0; i < childCount; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                collectQuickSettingsTiles(child, matched, depth + 1);
                child.recycle();
                if (matched.size() >= 2) return;
            }
        }
    }

    private void matchQuickSettingsTile(CharSequence cs, java.util.Set<String> matched) {
        if (cs == null) return;
        String lower = cs.toString().toLowerCase().trim();
        if (lower.isEmpty() || lower.length() > 40) return;

        if (lower.contains("airplane") || lower.contains("flight mode")) matched.add("airplane");
        else if (lower.contains("mobile data") || lower.equals("data")) matched.add("data");
        else if (lower.contains("wi-fi") || lower.equals("wifi")) matched.add("wifi");
        else if (lower.contains("bluetooth")) matched.add("bluetooth");
        else if (lower.contains("hotspot")) matched.add("hotspot");
        else if (lower.contains("location")) matched.add("location");
        else if (lower.contains("flashlight") || lower.contains("torch")) matched.add("torch");
        else if (lower.contains("auto-rotate") || lower.contains("auto rotate")) matched.add("rotate");
        else if (lower.contains("brightness")) matched.add("brightness");
    }

    private boolean isProtectedSystemPackage(String lowerPkg) {
        return lowerPkg.equals("com.android.settings")
                || lowerPkg.contains("packageinstaller")
                || lowerPkg.contains("samsung.android.lool")
                || lowerPkg.contains("samsung.android.settings")
                || lowerPkg.equals("com.iqoo.secure")
                || lowerPkg.contains("com.vivo.permissionmanager")
                || lowerPkg.contains("com.vivo.settings")
                || lowerPkg.contains("com.vivo.appfilter")
                || lowerPkg.contains("com.vivo.abe")
                || lowerPkg.contains("com.coloros.safecenter")
                || lowerPkg.contains("com.oplus.safecenter")
                || lowerPkg.contains("com.oplus.appdetail")
                || lowerPkg.contains("com.coloros.securitypermission")
                || lowerPkg.contains("com.oplus.securitypermission")
                || lowerPkg.contains("com.oplus.settings")
                || lowerPkg.contains("com.oppo.settings")
                || lowerPkg.contains("com.oppo.safe")
                || lowerPkg.contains("com.miui.securitycenter")
                || lowerPkg.contains("com.xiaomi.misettings")
                || lowerPkg.contains("com.huawei.systemmanager")
                || lowerPkg.contains("com.hihonor.systemmanager");
    }

    private void launchPinnedMpinGuard(String protectedLabel) {
        long now = System.currentTimeMillis();
        if (MpinActivity.isSettingsGuardInForeground() || (now - lastGuardLaunchTime) < 400) {
            return;
        }
        lastGuardLaunchTime = now;

        showGuardCurtain();

        Intent mpinIntent = new Intent(this, MpinActivity.class);
        mpinIntent.putExtra(MpinActivity.EXTRA_MODE, MpinActivity.MODE_SETTINGS_GUARD);
        mpinIntent.putExtra(MpinActivity.EXTRA_PROTECTED_LABEL, protectedLabel);
        mpinIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_SINGLE_TOP
                | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        startActivity(mpinIntent);

        mainHandler.removeCallbacks(guardLaunchFailsafe);
        mainHandler.postDelayed(guardLaunchFailsafe, 400);
    }

    private String detectProtectedFromEventText(AccessibilityEvent event) {
        String combined = extractEventTextLower(event);
        if (combined.isEmpty()) return null;

        if (isFactoryResetText(combined)) return "Factory Reset";
        if (combined.contains("developer options")) return "Developer Options";
        if (combined.contains("device admin")) return "Device Admin";
        if (combined.contains("accessibility") || combined.contains("gotilo app locker")) return "Accessibility";
        if (combined.contains("gotilo") || combined.contains("uninstall")) return "App Info";
        return null;
    }

    private String detectProtectedFast(String lowerClass, AccessibilityEvent event) {
        if (lowerClass.contains("masterclear") || lowerClass.contains("factoryreset")
                || lowerClass.contains("resetdashboard") || lowerClass.contains("resetoptions")
                || lowerClass.contains("erasealldata") || lowerClass.contains("resetphone")) {
            return "Factory Reset";
        }
        if (lowerClass.contains("accessibilitysettings")) return "Accessibility";
        if (lowerClass.contains("deviceadmin")) return "Device Admin";
        if (lowerClass.contains("developmentsettings")) return "Developer Options";
        if (lowerClass.contains("installedappdetails") || lowerClass.contains("appinfodashboard")
                || lowerClass.contains("uninstalleractivity") || lowerClass.contains("appdetail")) {
            return "App Info";
        }

        String eventText = extractEventTextLower(event);
        if (isFactoryResetText(eventText)) return "Factory Reset";
        if (eventText.contains("developer options")) return "Developer Options";
        if (eventText.contains("device admin")) return "Device Admin";
        if (eventText.contains("accessibility") || eventText.contains("installed apps")) return "Accessibility";
        if (eventText.contains("app info") || eventText.contains("uninstall")) return "App Info";
        return null;
    }

    private boolean isFactoryResetText(String lower) {
        return lower.contains("factory data reset")
                || lower.contains("factory reset")
                || lower.contains("erase all data")
                || lower.contains("delete all data")
                || lower.contains("clear all data")
                || lower.contains("reset phone")
                || lower.contains("reset options")
                || lower.contains("reset all settings")
                || lower.contains("backup and reset")
                || lower.contains("backup & reset")
                || lower.contains("back up and reset");
    }

    private String extractEventTextLower(AccessibilityEvent event) {
        StringBuilder sb = new StringBuilder();
        if (event.getText() != null) {
            for (CharSequence cs : event.getText()) {
                if (cs != null) sb.append(cs).append(' ');
            }
        }
        if (event.getContentDescription() != null) {
            sb.append(event.getContentDescription());
        }
        return sb.toString().toLowerCase();
    }

    private String scanProtectedSettingsTree() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return null;

        boolean[] hits = new boolean[8];
        scanSettingsKeywords(root, hits, 0);
        root.recycle();

        if (hits[0]) return null;
        if (hits[7]) return "Factory Reset";
        if (hits[2]) return "Device Admin";
        if (hits[5] && hits[6]) return "Developer Options";
        if (hits[3] && hits[4]) return "App Info";
        if (hits[1]) return "Accessibility";
        return null;
    }

    private void scanSettingsKeywords(AccessibilityNodeInfo node, boolean[] hits, int depth) {
        if (node == null || depth > 9) return;

        checkSettingsText(node.getText(), hits);
        checkSettingsText(node.getContentDescription(), hits);

        if (hits[0] || hits[7] || hits[2] || (hits[5] && hits[6]) || (hits[3] && hits[4]) || hits[1]) return;

        int childCount = node.getChildCount();
        for (int i = 0; i < childCount; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                scanSettingsKeywords(child, hits, depth + 1);
                child.recycle();
                if (hits[0] || hits[7] || hits[2] || (hits[5] && hits[6]) || (hits[3] && hits[4]) || hits[1]) return;
            }
        }
    }

    private void checkSettingsText(CharSequence cs, boolean[] hits) {
        if (cs == null) return;
        String lower = cs.toString().toLowerCase();

        if (lower.equals("wallpaper and style") || lower.equals("wallpapers and themes")
                || lower.equals("network & internet") || lower.equals("dynamic effects")
                || lower.equals("home screen & lock screen")) {
            hits[0] = true;
            return;
        }
        if (isFactoryResetText(lower)) {
            hits[7] = true;
            return;
        }
        if (lower.equals("installed apps") || lower.equals("downloaded apps")
                || lower.equals("downloaded services")
                || lower.equals("visibility enhancements") || lower.equals("hearing enhancements")
                || lower.contains("gotilo app locker") || lower.contains("use gotilo")) {
            hits[1] = true;
        }
        if (lower.contains("device admin app") || lower.contains("device administrator")
                || lower.contains("deactivate this device admin") || lower.equals("device admin")) {
            hits[2] = true;
        }
        if (lower.equals("app info") || lower.contains("gotilo") || lower.contains("do you want to uninstall")) {
            hits[3] = true;
        }
        if (lower.equals("uninstall") || lower.equals("force stop")
                || lower.contains("do you want to uninstall") || lower.contains("remove this app")) {
            hits[4] = true;
        }
        if (lower.contains("developer options")) {
            hits[5] = true;
        }
        if (lower.contains("usb debugging") || lower.contains("oem unlocking")
                || lower.contains("wireless debugging") || lower.contains("stay awake")
                || lower.contains("select debug app")) {
            hits[6] = true;
        }
    }

    private boolean isUsbScreenSinglePass(AccessibilityNodeInfo node, int depth) {
        if (node == null || depth > 8) return false;

        if (matchesUsbKeyword(node.getText()) || matchesUsbKeyword(node.getContentDescription())) {
            return true;
        }

        int childCount = node.getChildCount();
        for (int i = 0; i < childCount; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                boolean found = isUsbScreenSinglePass(child, depth + 1);
                child.recycle();
                if (found) return true;
            }
        }
        return false;
    }

    private boolean matchesUsbKeyword(CharSequence cs) {
        if (cs == null) return false;
        String lower = cs.toString().toLowerCase();
        return lower.contains("usb preferences") ||
                lower.contains("use usb for") ||
                lower.contains("transferring files") ||
                lower.contains("transfer files") ||
                lower.contains("usb controlled by") ||
                lower.contains("usb tethering") ||
                lower.contains("default usb configuration");
    }

    private boolean isRealPowerMenuTree(AccessibilityNodeInfo root) {
        boolean[] flags = new boolean[2];
        scanPowerMenuFlags(root, flags, 0);
        return flags[0] && flags[1];
    }

    private void scanPowerMenuFlags(AccessibilityNodeInfo node, boolean[] flags, int depth) {
        if (node == null || depth > 10 || (flags[0] && flags[1])) return;

        checkLabelForPowerFlags(node.getText(), flags);
        checkLabelForPowerFlags(node.getContentDescription(), flags);

        if (flags[0] && flags[1]) return;

        int childCount = node.getChildCount();
        for (int i = 0; i < childCount; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                scanPowerMenuFlags(child, flags, depth + 1);
                child.recycle();
                if (flags[0] && flags[1]) return;
            }
        }
    }

    private void checkLabelForPowerFlags(CharSequence cs, boolean[] flags) {
        if (cs == null) return;
        String lower = cs.toString().toLowerCase();
        if (lower.contains("power off") || lower.contains("shut down")) {
            flags[0] = true;
        }
        if (lower.contains("restart") || lower.contains("reboot") ||
                lower.contains("lockdown mode") || lower.contains("side button settings")) {
            flags[1] = true;
        }
    }

    private void turnOffScreenWithAdmin(boolean forceStrongAuth) {
        if (!forceStrongAuth && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            if (performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)) {
                return;
            }
        }

        android.app.admin.DevicePolicyManager dpm =
                (android.app.admin.DevicePolicyManager) getSystemService(Context.DEVICE_POLICY_SERVICE);
        android.content.ComponentName adminComponent =
                new android.content.ComponentName(this, com.gotilo.simtool.service.MyAdminReceiver.class);

        if (dpm != null && dpm.isAdminActive(adminComponent)) {
            try {
                dpm.lockNow();
                return;
            } catch (SecurityException e) {
                Log.e(TAG, "Device Admin lock failed: " + e.getMessage());
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
        }
    }

    private void reportBlockedAppToApi(String packageName) {
        String deviceId = pref.getDeviceId();
        if (deviceId == null) return;

        String appName = getReadableAppName(packageName);
        AppBlockRequest request = new AppBlockRequest(deviceId, appName, packageName);
        ApiService apiService = RetrofitClient.getClient().create(ApiService.class);

        apiService.logBlockedApp(request).enqueue(new Callback<ResponseBody>() {
            @Override
            public void onResponse(@NonNull Call<ResponseBody> call, @NonNull Response<ResponseBody> response) {}
            @Override
            public void onFailure(@NonNull Call<ResponseBody> call, @NonNull Throwable t) {}
        });
    }

    private String getReadableAppName(String packageName) {
        PackageManager pm = getPackageManager();
        try {
            ApplicationInfo info = pm.getApplicationInfo(packageName, 0);
            return pm.getApplicationLabel(info).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return packageName;
        }
    }

    @Override
    public void onInterrupt() {
        Log.e(TAG, "Accessibility Service Interrupted");
    }
}