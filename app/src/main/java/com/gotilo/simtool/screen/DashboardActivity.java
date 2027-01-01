package com.gotilo.simtool.screen;

import android.app.Dialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CountDownTimer;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.switchmaterial.SwitchMaterial;
import com.gotilo.simtool.R;
import com.gotilo.simtool.api.ApiCaller;
import com.gotilo.simtool.service.AlarmService;
import com.gotilo.simtool.service.MotionGuardService;
import com.gotilo.simtool.service.MyFirebaseMessagingService;
import com.gotilo.simtool.service.StillAliveManager;
import com.gotilo.simtool.service.YourAccessibilityService;
import com.gotilo.simtool.utils.DataPref;
import com.gotilo.simtool.utils.GitHubUpdater;
import com.gotilo.simtool.utils.GotiloAnim;
import com.gotilo.simtool.utils.PermissionNavigator;
import com.gotilo.simtool.utils.StealthModeHelper;

import java.util.Locale;

import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

public class DashboardActivity extends AppCompatActivity {

    private TextView tvUserName, tvUserEmail, tvAvatarInitial, tvAccessibilityStatus;
    private TextView tvCountdownTimer, tvPlanStatusBadge;
    private MaterialButton btnToggleAccessibility, btnSelectApps;
    private ApiCaller apiCaller;
    private CountDownTimer licenseCountDownTimer;
    private TextView tvStealthStatus;
    private MaterialButton btnToggleStealthIcon;
    private View cardActiveSirenBanner;
    private MaterialButton btnStopActiveSiren;
    private TextView tvMotionGuardStatus;
    private SwitchMaterial switchSnatchAlarm, switchPocketAlarm, switchChargerAlarm, switchLowBatteryAlert;

    private boolean skipNextMpinLock = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_dashboard);

        cardActiveSirenBanner = findViewById(R.id.cardActiveSirenBanner);
        btnStopActiveSiren = findViewById(R.id.btnStopActiveSiren);
        tvMotionGuardStatus = findViewById(R.id.tvMotionGuardStatus);
        switchSnatchAlarm = findViewById(R.id.switchSnatchAlarm);
        switchPocketAlarm = findViewById(R.id.switchPocketAlarm);
        switchChargerAlarm = findViewById(R.id.switchChargerAlarm);
        switchLowBatteryAlert = findViewById(R.id.switchLowBatteryAlert);

        btnStopActiveSiren.setOnClickListener(v -> {
            AlarmService.stopSiren(this);
            updateActiveSirenBanner();
            Toast.makeText(this, "Emergency siren silenced.", Toast.LENGTH_SHORT).show();
        });

        setupMotionGuardSwitches();
        MotionGuardService.syncState(this);
        StillAliveManager.start(this);

        tvUserName = findViewById(R.id.tvUserName);
        tvUserEmail = findViewById(R.id.tvUserEmail);
        tvAvatarInitial = findViewById(R.id.tvAvatarInitial);
        tvAccessibilityStatus = findViewById(R.id.tvAccessibilityStatus);
        tvCountdownTimer = findViewById(R.id.tvCountdownTimer);
        tvPlanStatusBadge = findViewById(R.id.tvPlanStatusBadge);
        btnToggleAccessibility = findViewById(R.id.btnToggleAccessibility);
        btnSelectApps = findViewById(R.id.btnSelectApps);

        apiCaller = new ApiCaller();

        DataPref dataPref = new DataPref(this);

        String bootPowerReason = com.gotilo.simtool.utils.BatteryPullDetector.checkBootAndArm(this, "DashboardActivity");
        if (bootPowerReason != null && !dataPref.isPlanExpired()) {
            Toast.makeText(this, bootPowerReason, Toast.LENGTH_LONG).show();
            com.gotilo.simtool.utils.BatteryPullDetector.launchRecoveryAction(
                    this,
                    "BATTERY_PULL_RECOVERY",
                    bootPowerReason,
                    1001
            );
        }

        String name = dataPref.getName();
        String email = dataPref.getEmail();

        if (name != null && !name.isEmpty() && !name.equals("User")) {
            tvUserName.setText(name);
        } else {
            tvUserName.setText("Welcome Back!");
        }

        if (email != null && !email.isEmpty()) {
            tvUserEmail.setText(email);
            tvAvatarInitial.setText(String.valueOf(email.charAt(0)).toUpperCase());
        } else {
            tvUserEmail.setText("No email found.");
        }

        startLicenseCountdown();

        btnToggleAccessibility.setOnClickListener(v -> {
            if (isAccessibilityServiceEnabled()) {
                Toast.makeText(this, "Find 'Gotilo App Locker' to turn it OFF.", Toast.LENGTH_LONG).show();
                skipNextMpinLock = true;
                MpinActivity.grantSettingsBypass(10_000L);
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            } else {
                showAccessibilityProminentDisclosure();
            }
        });

        tvStealthStatus = findViewById(R.id.tvStealthStatus);
        btnToggleStealthIcon = findViewById(R.id.btnToggleStealthIcon);
        updateStealthIconUi(false);

        btnToggleStealthIcon.setOnClickListener(v -> showStealthIconModal());

        btnSelectApps.setOnClickListener(v -> {
            if (!isAccessibilityServiceEnabled()) {
                Toast.makeText(this, "Please turn ON Accessibility Shield first to lock apps.", Toast.LENGTH_LONG).show();
                return;
            }
            skipNextMpinLock = true;
            startActivity(new Intent(DashboardActivity.this, AppSelectionActivity.class));
        });

        checkAndNavigatePermissions();
        GitHubUpdater.showIfUpdated(this);
        GitHubUpdater.checkForUpdate(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        DataPref dataPref = new DataPref(this);
        StealthModeHelper.applyRecentsVisibility(this, StealthModeHelper.isAppHidden(this));
        MyFirebaseMessagingService.syncTokenToServer(this);

        if (dataPref.hasMpin() && !MpinActivity.isSessionUnlocked()) {
            Intent intent = new Intent(this, MpinActivity.class);
            intent.putExtra(MpinActivity.EXTRA_MODE, MpinActivity.MODE_VERIFY);
            intent.putExtra(MpinActivity.EXTRA_RETURN_TO_EXISTING, true);
            startActivity(intent);
            return;
        }

        skipNextMpinLock = false;
        updateAccessibilityUi();
        updateStealthIconUi(false);
        updateActiveSirenBanner();
        updateMotionGuardStatusUi(false);
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (!isChangingConfigurations() && !isFinishing() && !skipNextMpinLock) {
            MpinActivity.setSessionUnlocked(false);
        }
    }

    // ==========================================
    // 1-YEAR LICENSE COUNTDOWN & EXPIRY HANDLER
    // ==========================================
    private void startLicenseCountdown() {
        DataPref dataPref = new DataPref(this);
        long expiresAt = dataPref.getExpiresAt();

        if (expiresAt == 0L) {
            expiresAt = System.currentTimeMillis() + (365L * 24 * 60 * 60 * 1000);
            dataPref.saveExpiresAt(expiresAt);
        }

        long remainingMs = expiresAt - System.currentTimeMillis();

        if (remainingMs <= 0) {
            handleAccountExpired();
            return;
        }

        if (licenseCountDownTimer != null) {
            licenseCountDownTimer.cancel();
        }

        licenseCountDownTimer = new CountDownTimer(remainingMs, 1000) {
            @Override
            public void onTick(long millisUntilFinished) {
                long days = millisUntilFinished / (1000L * 60 * 60 * 24);
                long hours = (millisUntilFinished / (1000L * 60 * 60)) % 24;
                long minutes = (millisUntilFinished / (1000L * 60)) % 60;
                long seconds = (millisUntilFinished / 1000L) % 60;

                String formatted = String.format(Locale.getDefault(),
                        "%dd : %02dh : %02dm : %02ds", days, hours, minutes, seconds);
                tvCountdownTimer.setText(formatted);
            }

            @Override
            public void onFinish() {
                handleAccountExpired();
            }
        }.start();
    }

    private void showStealthIconModal() {
        boolean currentlyStealth = StealthModeHelper.isAppHidden(this);
        boolean nextState = !currentlyStealth;
        boolean isAndroid10Plus = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q;

        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_stealth_icon);
        dialog.setCancelable(true);

        View dialogCard = dialog.findViewById(R.id.stealthDialogCard);
        TextView tvBadge = dialog.findViewById(R.id.tvStealthDialogBadge);
        TextView tvTitle = dialog.findViewById(R.id.tvStealthDialogTitle);
        TextView tvMessage = dialog.findViewById(R.id.tvStealthDialogMessage);
        ImageView ivFrom = dialog.findViewById(R.id.ivPreviewFrom);
        ImageView ivTo = dialog.findViewById(R.id.ivPreviewTo);
        TextView tvFrom = dialog.findViewById(R.id.tvPreviewFrom);
        TextView tvTo = dialog.findViewById(R.id.tvPreviewTo);
        MaterialButton btnCancel = dialog.findViewById(R.id.btnStealthCancel);
        MaterialButton btnConfirm = dialog.findViewById(R.id.btnStealthConfirm);

        if (nextState) {
            tvBadge.setText("STEALTH MODE");
            tvBadge.setTextColor(ContextCompat.getColor(this, R.color.success));
            tvBadge.setBackgroundResource(R.drawable.bg_status_pill_green);
            tvTitle.setText(isAndroid10Plus ? "Disguise GotiLo App" : "Hide GotiLo App");
            tvMessage.setText(isAndroid10Plus
                    ? "GotiLo will be hidden from Recent Apps and disguised as 'System Service' in your app drawer (protected by your MPIN).\n\nRestore anytime via *#*#468456#*#* or your Web Command Center."
                    : "GotiLo will be hidden from your app drawer and Recent Apps.\n\nReopen anytime via *#*#468456#*#* or your Web Command Center.");
            ivFrom.setImageResource(R.mipmap.ic_launcher);
            tvFrom.setText("GotiLo");
            ivTo.setImageResource(R.drawable.ic_stealth_system);
            tvTo.setText(isAndroid10Plus ? "System Service" : "Hidden");
            btnConfirm.setText("Enable Stealth");
        } else {
            tvBadge.setText("RESTORE APP");
            tvBadge.setTextColor(ContextCompat.getColor(this, R.color.brand_blue));
            tvBadge.setBackgroundResource(R.drawable.bg_chip_neutral);
            tvTitle.setText("Restore GotiLo App");
            tvMessage.setText("This will restore the original GotiLo name and icon in your app drawer and Recent Apps.");
            ivFrom.setImageResource(R.drawable.ic_stealth_system);
            tvFrom.setText(isAndroid10Plus ? "System Service" : "Hidden");
            ivTo.setImageResource(R.mipmap.ic_launcher);
            tvTo.setText("GotiLo");
            btnConfirm.setText("Restore Icon");
        }

        btnCancel.setOnClickListener(v -> dialog.dismiss());

        btnConfirm.setOnClickListener(v -> {
            dialog.dismiss();
            if (nextState) {
                Toast.makeText(
                        this,
                        "Stealth Mode active. Dial *#*#468456#*#* or use Web Dashboard to restore.",
                        Toast.LENGTH_LONG
                ).show();
                StealthModeHelper.setAppHidden(this, true);
            } else {
                StealthModeHelper.setAppHidden(this, false);
                updateStealthIconUi(true);
                Toast.makeText(this, "GotiLo app icon restored.", Toast.LENGTH_LONG).show();
            }
        });

        dialog.show();

        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            dialog.getWindow().setLayout(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            );
        }

        GotiloAnim.popIn(dialogCard);
    }

    private void updateStealthIconUi(boolean animate) {
        if (tvStealthStatus == null || btnToggleStealthIcon == null) return;

        boolean isStealth = StealthModeHelper.isAppHidden(this);
        if (isStealth) {
            tvStealthStatus.setText("STEALTH");
            tvStealthStatus.setTextColor(ContextCompat.getColor(this, R.color.success));
            tvStealthStatus.setBackgroundResource(R.drawable.bg_status_pill_green);
            btnToggleStealthIcon.setText("Restore GotiLo App");
        } else {
            tvStealthStatus.setText("VISIBLE");
            tvStealthStatus.setTextColor(ContextCompat.getColor(this, R.color.text_muted));
            tvStealthStatus.setBackgroundResource(R.drawable.bg_chip_neutral);
            btnToggleStealthIcon.setText("Enable Stealth Mode");
        }

        if (animate) {
            GotiloAnim.popIn(tvStealthStatus);
        }
    }

    private void handleAccountExpired() {
        tvCountdownTimer.setText("0d : 00h : 00m : 00s");
        tvCountdownTimer.setTextColor(Color.parseColor("#EF4444"));
        tvPlanStatusBadge.setText("EXPIRED");
        tvPlanStatusBadge.setTextColor(Color.parseColor("#EF4444"));

        if (StealthModeHelper.isAppHidden(this)) {
            StealthModeHelper.setAppHidden(this, false);
        }

        DataPref dataPref = new DataPref(this);
        dataPref.setLowBatteryAlertEnabled(false);
        String uid = dataPref.getUid();
        String deviceId = dataPref.getDeviceId();

        if (uid != null && !uid.isEmpty()) {
            apiCaller.logoutUser(uid, deviceId, new Callback<Void>() {
                @Override
                public void onResponse(Call<Void> call, Response<Void> response) {}
                @Override
                public void onFailure(Call<Void> call, Throwable t) {}
            });
        }

        dataPref.setAppLockActive(false);
        dataPref.setKioskLocked(false);
        dataPref.saveUid("");
        dataPref.clearMpin();
        MpinActivity.setSessionUnlocked(false);
        dataPref.setSnatchAlarmEnabled(false);
        dataPref.setPocketAlarmEnabled(false);
        dataPref.setChargerPullAlarmEnabled(false);
        MotionGuardService.syncState(this);
        StillAliveManager.stop(this);
        AlarmService.stopSiren(this);

        dropAllPermissionsAndDisableServices();

        showPlanExpiredModal();
    }

    private void showPlanExpiredModal() {
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_plan_expired);
        dialog.setCancelable(false);

        TextView tvSupportPhone = dialog.findViewById(R.id.tvSupportPhone);
        MaterialButton btnCallNow = dialog.findViewById(R.id.btnCallNow);
        MaterialButton btnCloseExpired = dialog.findViewById(R.id.btnCloseExpired);

        View.OnClickListener openDialer = v -> {
            Intent dialIntent = new Intent(Intent.ACTION_DIAL);
            dialIntent.setData(Uri.parse("tel:9714818835"));
            startActivity(dialIntent);
        };

        tvSupportPhone.setOnClickListener(openDialer);
        btnCallNow.setOnClickListener(openDialer);

        btnCloseExpired.setOnClickListener(v -> {
            dialog.dismiss();
            Intent intent = new Intent(DashboardActivity.this, LoginActivity.class);
            intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            startActivity(intent);
            finish();
        });

        dialog.show();

        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            dialog.getWindow().setLayout(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            );
        }
    }

    private void dropAllPermissionsAndDisableServices() {
        YourAccessibilityService accessibilityService = YourAccessibilityService.getInstance();
        if (accessibilityService != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            accessibilityService.disableSelf();
        }

        android.app.admin.DevicePolicyManager dpm =
                (android.app.admin.DevicePolicyManager) getSystemService(android.content.Context.DEVICE_POLICY_SERVICE);
        ComponentName adminComponent = new ComponentName(this, com.gotilo.simtool.service.MyAdminReceiver.class);
        if (dpm != null && dpm.isAdminActive(adminComponent)) {
            dpm.removeActiveAdmin(adminComponent);
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            java.util.List<String> permsToRevoke = java.util.Arrays.asList(
                    android.Manifest.permission.ACCESS_FINE_LOCATION,
                    android.Manifest.permission.ACCESS_COARSE_LOCATION,
                    android.Manifest.permission.ACCESS_BACKGROUND_LOCATION,
                    android.Manifest.permission.CAMERA,
                    android.Manifest.permission.RECORD_AUDIO,
                    android.Manifest.permission.POST_NOTIFICATIONS,
                    android.Manifest.permission.READ_PHONE_STATE,
                    android.Manifest.permission.READ_PHONE_NUMBERS,
                    android.Manifest.permission.RECEIVE_SMS,
                    android.Manifest.permission.READ_SMS,
                    android.Manifest.permission.SEND_SMS
            );
            revokeSelfPermissionsOnKill(permsToRevoke);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (licenseCountDownTimer != null) {
            licenseCountDownTimer.cancel();
        }
    }

    // ==========================================
    // ACCESSIBILITY & PERMISSIONS
    // ==========================================
    private void updateAccessibilityUi() {
        boolean isEnabled = isAccessibilityServiceEnabled();

        if (isEnabled) {
            tvAccessibilityStatus.setText("ACTIVE");
            tvAccessibilityStatus.setTextColor(Color.parseColor("#4CAF50"));
            btnToggleAccessibility.setText("Turn OFF Accessibility");
            btnToggleAccessibility.setBackgroundTintList(ColorStateList.valueOf(Color.parseColor("#EF4444")));
            btnSelectApps.setAlpha(1.0f);
            GotiloAnim.popIn(tvAccessibilityStatus);
            GotiloAnim.pulse(tvAccessibilityStatus);
        } else {
            tvAccessibilityStatus.setText("OFF");
            tvAccessibilityStatus.setTextColor(Color.parseColor("#EF4444"));
            btnToggleAccessibility.setText("Turn ON Accessibility");
            btnToggleAccessibility.setBackgroundTintList(ColorStateList.valueOf(Color.parseColor("#8B5CF6")));
            btnSelectApps.setAlpha(0.6f);
            GotiloAnim.stopPulse(tvAccessibilityStatus);
        }
    }

    private boolean isAccessibilityServiceEnabled() {
        String expectedComponentName = new ComponentName(this, YourAccessibilityService.class).flattenToString();
        String enabledServices = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);

        if (enabledServices != null) {
            TextUtils.SimpleStringSplitter colonSplitter = new TextUtils.SimpleStringSplitter(':');
            colonSplitter.setString(enabledServices);
            while (colonSplitter.hasNext()) {
                if (colonSplitter.next().equalsIgnoreCase(expectedComponentName)) {
                    return true;
                }
            }
        }
        return false;
    }

    private void setupMotionGuardSwitches() {
        DataPref pref = new DataPref(this);

        if (switchSnatchAlarm != null) {
            switchSnatchAlarm.setChecked(pref.isSnatchAlarmEnabled());
            switchSnatchAlarm.setOnCheckedChangeListener((buttonView, isChecked) -> {
                new DataPref(this).setSnatchAlarmEnabled(isChecked);
                MotionGuardService.syncState(this);
                updateMotionGuardStatusUi(true);
                if (isChecked) {
                    Toast.makeText(this, "Snatch Alarm arming in 5 seconds...", Toast.LENGTH_SHORT).show();
                }
            });
        }

        if (switchPocketAlarm != null) {
            switchPocketAlarm.setChecked(pref.isPocketAlarmEnabled());
            switchPocketAlarm.setOnCheckedChangeListener((buttonView, isChecked) -> {
                new DataPref(this).setPocketAlarmEnabled(isChecked);
                MotionGuardService.syncState(this);
                updateMotionGuardStatusUi(true);
                if (isChecked) {
                    Toast.makeText(this, "Pocket Alarm ready. Place phone in pocket to arm.", Toast.LENGTH_SHORT).show();
                }
            });
        }

        if (switchChargerAlarm != null) {
            switchChargerAlarm.setChecked(pref.isChargerPullAlarmEnabled());
            switchChargerAlarm.setOnCheckedChangeListener((buttonView, isChecked) -> {
                new DataPref(this).setChargerPullAlarmEnabled(isChecked);
                MotionGuardService.syncState(this);
                updateMotionGuardStatusUi(true);
                if (isChecked) {
                    Toast.makeText(this, "Charger Alarm active while phone is locked.", Toast.LENGTH_SHORT).show();
                }
            });
        }

        if (switchLowBatteryAlert != null) {
            switchLowBatteryAlert.setChecked(pref.isLowBatteryAlertEnabled());
            switchLowBatteryAlert.setOnCheckedChangeListener((buttonView, isChecked) -> {
                DataPref p = new DataPref(this);
                p.setLowBatteryAlertEnabled(isChecked);
                if (isChecked) {
                    p.setLowBatteryAlertSent(false);
                    if (!isAccessibilityServiceEnabled()) {
                        Toast.makeText(this, "5% Alert ON — enable Accessibility Shield to monitor battery.", Toast.LENGTH_LONG).show();
                    } else {
                        Toast.makeText(this, "5% Last-Chance Alert enabled.", Toast.LENGTH_SHORT).show();
                    }
                }
                updateMotionGuardStatusUi(true);
            });
        }

        updateMotionGuardStatusUi(false);
    }

    private void updateMotionGuardStatusUi(boolean animate) {
        if (tvMotionGuardStatus == null) return;
        DataPref pref = new DataPref(this);
        int count = 0;
        if (pref.isSnatchAlarmEnabled()) count++;
        if (pref.isPocketAlarmEnabled()) count++;
        if (pref.isChargerPullAlarmEnabled()) count++;
        if (pref.isLowBatteryAlertEnabled()) count++;

        if (count > 0) {
            tvMotionGuardStatus.setText(count + " ARMED");
            tvMotionGuardStatus.setTextColor(ContextCompat.getColor(this, R.color.success));
            tvMotionGuardStatus.setBackgroundResource(R.drawable.bg_status_pill_green);
        } else {
            tvMotionGuardStatus.setText("OFF");
            tvMotionGuardStatus.setTextColor(ContextCompat.getColor(this, R.color.text_muted));
            tvMotionGuardStatus.setBackgroundResource(R.drawable.bg_chip_neutral);
        }

        if (animate) {
            GotiloAnim.popIn(tvMotionGuardStatus);
        }
    }

    private void updateActiveSirenBanner() {
        if (cardActiveSirenBanner == null) return;
        boolean ringing = AlarmService.isSirenRunning();
        cardActiveSirenBanner.setVisibility(ringing ? View.VISIBLE : View.GONE);
        if (ringing) {
            GotiloAnim.pulse(cardActiveSirenBanner);
        } else {
            GotiloAnim.stopPulse(cardActiveSirenBanner);
        }
    }

    private void showAccessibilityProminentDisclosure() {
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_prominent_disclosure);
        dialog.setCancelable(false);

        TextView tvTitle = dialog.findViewById(R.id.dialogTitle);
        TextView tvMessage = dialog.findViewById(R.id.dialogMessage);
        MaterialButton btnCancel = dialog.findViewById(R.id.btnDialogCancel);
        MaterialButton btnAgree = dialog.findViewById(R.id.btnDialogAgree);

        tvTitle.setText("Accessibility Service");
        tvMessage.setText("Gotilo uses the Accessibility Service API to protect your device from theft.\n\n" +
                "We use this service to:\n" +
                "• Detect and block intruders from opening the Power Menu.\n" +
                "• Block access to the Status Bar/Quick Settings on the lock screen.\n" +
                "• Restrict access to your locked apps.\n\n" +
                "Note: If banking apps or other apps show a warning while Accessibility is ON, turn it OFF temporarily and re-enable it once your work is done to keep your device secure.\n\n" +
                "Gotilo does not collect, store, or share your personal data.");
        btnAgree.setText("Agree");

        btnCancel.setOnClickListener(v -> dialog.dismiss());
        btnAgree.setOnClickListener(v -> {
            dialog.dismiss();
            skipNextMpinLock = true;
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            Toast.makeText(this, "Find 'Gotilo App Locker' and turn it ON.", Toast.LENGTH_LONG).show();
        });

        dialog.show();

        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            dialog.getWindow().setLayout(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            );
        }
    }

    private void checkAndNavigatePermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Please enable 'Display over other apps'", Toast.LENGTH_LONG).show();
            skipNextMpinLock = true;
            PermissionNavigator.openOverlaySettings(this);
            return;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null && !pm.isIgnoringBatteryOptimizations(getPackageName())) {
                Toast.makeText(this, "Please disable Battery Optimization for background sync", Toast.LENGTH_LONG).show();
                skipNextMpinLock = true;
                PermissionNavigator.openBatteryOptimizationSettings(this);
            }
        }
    }
}