package com.gotilo.simtool.screen;

import android.Manifest;
import android.app.KeyguardManager;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.TextUtils;
import android.widget.Button;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.gotilo.simtool.R;
import com.gotilo.simtool.service.MyAdminReceiver;
import com.gotilo.simtool.service.YourAccessibilityService;
import com.gotilo.simtool.utils.DataPref;

public class PermissionActivity extends AppCompatActivity {

    private android.app.Dialog lockScreenDialog;
    private DataPref pref;
    private Button btnStandardPerms, btnSmsPerms, btnOverlayPerm, btnBatteryPerm, btnInstallPerm, btnAppLockerPerm, btnDeviceAdminPerm, btnContinue;

    private static final int REQ_CODE_INSTALL = 2005;
    private static final int REQ_CODE_OVERLAY = 2001;
    private static final int REQ_CODE_BATTERY = 2002;
    private static final int REQ_CODE_ACCESSIBILITY = 2003;
    private static final int REQ_CODE_DEVICE_ADMIN = 2004;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // SKIP PERMISSION SCREEN if all mandatory permissions are already enabled
        if (areAllMandatoryPermissionsGranted()) {
            navigateToLogin();
            return;
        }

        setContentView(R.layout.activity_permission);
        pref = new DataPref(this);

        btnStandardPerms = findViewById(R.id.btnStandardPerms);
        btnSmsPerms = findViewById(R.id.btnSmsPerms);
        btnOverlayPerm = findViewById(R.id.btnOverlayPerm);
        btnBatteryPerm = findViewById(R.id.btnBatteryPerm);
        btnAppLockerPerm = findViewById(R.id.btnAppLockerPerm);
        btnDeviceAdminPerm = findViewById(R.id.btnDeviceAdminPerm);
        btnContinue = findViewById(R.id.btnContinue);
        btnInstallPerm = findViewById(R.id.btnInstallPerm);

        btnInstallPerm.setOnClickListener(v -> requestInstallPermission());
        btnStandardPerms.setOnClickListener(v -> requestStandardPermissions());
        btnSmsPerms.setOnClickListener(v -> requestSmsPermissions());
        btnOverlayPerm.setOnClickListener(v -> requestOverlayPermission());
        btnBatteryPerm.setOnClickListener(v -> requestBatteryPermission());
        btnAppLockerPerm.setOnClickListener(v -> requestAccessibilityPermission());
        btnDeviceAdminPerm.setOnClickListener(v -> requestDeviceAdminPermission());
        btnContinue.setOnClickListener(v -> navigateToLogin());

        checkLockScreenSecurity();
    }

    @Override
    protected void onResume() {
        super.onResume();
        checkLockScreenSecurity();
        new Handler(Looper.getMainLooper()).postDelayed(this::checkAllPermissionsAndUpdateUi, 200);
    }

    // ==========================================
    // MANDATORY PERMISSION CHECKER (EXCLUDES ACCESSIBILITY)
    // ==========================================
    private boolean areAllMandatoryPermissionsGranted() {
        // 1. Standard Permissions
        boolean hasStandard = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                hasStandard = false;
            }
        }
        if (!hasStandard) return false;

        // 2. SMS Permissions
        boolean hasSms = ContextCompat.checkSelfPermission(this, Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED;
        if (!hasSms) return false;

        // 3. Overlay Permission
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            return false;
        }

        // 4. Battery Optimization
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null && !pm.isIgnoringBatteryOptimizations(getPackageName())) {
                return false;
            }
        }

        // 5. Device Admin
        if (!isDeviceAdminActive()) return false;

        // 6. Lock Screen Security
        KeyguardManager km = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
        if (km != null && !km.isDeviceSecure()) return false;

        if (!isInstallPermissionGranted()) return false;

        return true;
    }

    // ==========================================
    // PERMISSION REQUEST METHODS
    // ==========================================
    private void requestStandardPermissions() {
        String[] perms;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms = new String[]{
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                    Manifest.permission.CAMERA,
                    Manifest.permission.RECORD_AUDIO,
                    Manifest.permission.POST_NOTIFICATIONS,
                    Manifest.permission.READ_PHONE_STATE,
                    Manifest.permission.READ_PHONE_NUMBERS
            };
        } else {
            perms = new String[]{
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                    Manifest.permission.CAMERA,
                    Manifest.permission.RECORD_AUDIO
            };
        }
        ActivityCompat.requestPermissions(this, perms, 100);
    }

    private void requestSmsPermissions() {
        String[] smsPerms = new String[]{
                Manifest.permission.RECEIVE_SMS,
                Manifest.permission.READ_SMS,
                Manifest.permission.SEND_SMS
        };
        ActivityCompat.requestPermissions(this, smsPerms, 103);
    }

    private void requestBackgroundLocation() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "Please select 'Allow all the time' for live tracking.", Toast.LENGTH_LONG).show();
                ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.ACCESS_BACKGROUND_LOCATION}, 101);
            }
        }
    }

    private void requestOverlayPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            try {
                Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()));
                startActivityForResult(intent, REQ_CODE_OVERLAY);
            } catch (Exception e) {
                Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION);
                startActivityForResult(intent, REQ_CODE_OVERLAY);
            }
        }
    }

    private void requestBatteryPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null && !pm.isIgnoringBatteryOptimizations(getPackageName())) {
                try {
                    Intent intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                    intent.setData(Uri.parse("package:" + getPackageName()));
                    startActivityForResult(intent, REQ_CODE_BATTERY);
                } catch (Exception e) {
                    Intent intent = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
                    startActivityForResult(intent, REQ_CODE_BATTERY);
                }
            }
        }
    }

    private boolean isInstallPermissionGranted() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            return getPackageManager().canRequestPackageInstalls();
        }
        return true;
    }

    private void requestInstallPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !getPackageManager().canRequestPackageInstalls()) {
            try {
                Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName()));
                startActivityForResult(intent, REQ_CODE_INSTALL);
            } catch (Exception e) {
                Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES);
                startActivityForResult(intent, REQ_CODE_INSTALL);
            }
        }
    }

    private void requestAccessibilityPermission() {
        if (!isAccessibilityServiceEnabled()) {
            showAccessibilityProminentDisclosure();
        }
    }

    private void requestDeviceAdminPermission() {
        if (!isDeviceAdminActive()) {
            showDeviceAdminProminentDisclosure();
        }
    }

    // ==========================================
    // PROMINENT DISCLOSURE DIALOGS
    // ==========================================
    private void showAccessibilityProminentDisclosure() {
        String title = "Accessibility Service (Optional)";
        String message = "Gotilo uses the Accessibility Service API to add extra anti-theft protection.\n\n" +
                "We use this service to:\n" +
                "• Detect and block intruders from opening the Power Menu.\n" +
                "• Block access to the Status Bar/Quick Settings on the lock screen.\n" +
                "• Restrict access to your locked apps.\n\n" +
                "Gotilo does not use this service to collect, store, or share your personal data.";

        showCustomProminentDisclosure(title, message, "Agree", () -> {
            Intent intent = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
            startActivityForResult(intent, REQ_CODE_ACCESSIBILITY);
            Toast.makeText(this, "Please find 'Gotilo App Locker' and turn it ON.", Toast.LENGTH_LONG).show();
        });
    }

    private void showDeviceAdminProminentDisclosure() {
        String title = "Device Admin Required";
        String message = "Gotilo requires Device Administrator privileges to secure your phone.\n\n" +
                "We use this permission strictly to instantly lock your device screen if unauthorized access, tampering, or theft is detected.\n\n" +
                "To uninstall the app later, you must disable this permission first.";

        showCustomProminentDisclosure(title, message, "Enable", () -> {
            ComponentName adminComponent = new ComponentName(this, MyAdminReceiver.class);
            Intent intent = new Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN);
            intent.putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, adminComponent);
            intent.putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, "Gotilo needs to force-lock the screen if an intruder tries to tamper with the device.");
            startActivityForResult(intent, REQ_CODE_DEVICE_ADMIN);
        });
    }

    private void showCustomProminentDisclosure(String title, String message, String positiveBtnText, Runnable onAgree) {
        android.app.Dialog dialog = new android.app.Dialog(this);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_prominent_disclosure);
        dialog.setCancelable(false);

        android.widget.TextView tvTitle = dialog.findViewById(R.id.dialogTitle);
        android.widget.TextView tvMessage = dialog.findViewById(R.id.dialogMessage);
        com.google.android.material.button.MaterialButton btnCancel = dialog.findViewById(R.id.btnDialogCancel);
        com.google.android.material.button.MaterialButton btnAgree = dialog.findViewById(R.id.btnDialogAgree);

        tvTitle.setText(title);
        tvMessage.setText(message);
        btnAgree.setText(positiveBtnText);

        btnCancel.setOnClickListener(v -> dialog.dismiss());
        btnAgree.setOnClickListener(v -> {
            dialog.dismiss();
            onAgree.run();
        });

        dialog.show();

        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
            dialog.getWindow().setLayout(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            );
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 100) {
            requestBackgroundLocation();
        }
        new Handler(Looper.getMainLooper()).postDelayed(this::checkAllPermissionsAndUpdateUi, 200);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        new Handler(Looper.getMainLooper()).postDelayed(this::checkAllPermissionsAndUpdateUi, 200);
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

    private boolean isDeviceAdminActive() {
        DevicePolicyManager dpm = (DevicePolicyManager) getSystemService(Context.DEVICE_POLICY_SERVICE);
        ComponentName adminComponent = new ComponentName(this, MyAdminReceiver.class);
        return dpm != null && dpm.isAdminActive(adminComponent);
    }

    private void checkAllPermissionsAndUpdateUi() {
        boolean allMandatoryGranted = true;

        android.content.res.ColorStateList colorSuccess = android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#4CAF50"));
        android.content.res.ColorStateList colorDisabled = android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#9E9E9E"));

        // 1. Standard
        boolean hasStandard = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                hasStandard = false;
            }
        }
        if (hasStandard) {
            btnStandardPerms.setText("✓ Standard Permissions Granted");
            btnStandardPerms.setEnabled(false);
            btnStandardPerms.setBackgroundTintList(colorSuccess);
        }// 6. Install Unknown Apps
        if (isInstallPermissionGranted()) {
            btnInstallPerm.setText("✓ App Updates Allowed");
            btnInstallPerm.setEnabled(false);
            btnInstallPerm.setBackgroundTintList(colorSuccess);
        } else {
            allMandatoryGranted = false;
        }

        // 2. SMS
        boolean hasSms = ContextCompat.checkSelfPermission(this, Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED;
        if (hasSms) {
            btnSmsPerms.setText("✓ SMS Permissions Granted");
            btnSmsPerms.setEnabled(false);
            btnSmsPerms.setBackgroundTintList(colorSuccess);
        } else {
            allMandatoryGranted = false;
        }

        // 3. Overlay
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (Settings.canDrawOverlays(this)) {
                btnOverlayPerm.setText("✓ Overlay Permission Granted");
                btnOverlayPerm.setEnabled(false);
                btnOverlayPerm.setBackgroundTintList(colorSuccess);
            } else {
                allMandatoryGranted = false;
            }
        }

        // 4. Battery
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null && pm.isIgnoringBatteryOptimizations(getPackageName())) {
                btnBatteryPerm.setText("✓ Battery Saver Disabled");
                btnBatteryPerm.setEnabled(false);
                btnBatteryPerm.setBackgroundTintList(colorSuccess);
            } else {
                allMandatoryGranted = false;
            }
        }

        // 5. Device Admin
        if (isDeviceAdminActive()) {
            btnDeviceAdminPerm.setText("✓ Device Admin Active");
            btnDeviceAdminPerm.setEnabled(false);
            btnDeviceAdminPerm.setBackgroundTintList(colorSuccess);
        } else {
            allMandatoryGranted = false;
        }

        // 6. Accessibility (OPTIONAL - does NOT block Continue button)
        if (isAccessibilityServiceEnabled()) {
            btnAppLockerPerm.setText("✓ Accessibility Enabled");
            btnAppLockerPerm.setEnabled(false);
            btnAppLockerPerm.setBackgroundTintList(colorSuccess);
        }

        // Continue Button
        if (allMandatoryGranted) {
            btnContinue.setEnabled(true);
            btnContinue.setText("Continue to Login");
            btnContinue.setBackgroundTintList(null);
        } else {
            btnContinue.setEnabled(false);
            btnContinue.setText("Grant Required Permissions to Continue");
            btnContinue.setBackgroundTintList(colorDisabled);
        }
    }

    private void checkLockScreenSecurity() {
        KeyguardManager keyguardManager = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);

        if (keyguardManager != null && !keyguardManager.isDeviceSecure()) {
            if (lockScreenDialog != null && lockScreenDialog.isShowing()) {
                return;
            }

            lockScreenDialog = new android.app.Dialog(this);
            lockScreenDialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
            lockScreenDialog.setContentView(R.layout.dialog_lock_screen);
            lockScreenDialog.setCancelable(false);

            Button btnExit = lockScreenDialog.findViewById(R.id.btnDialogExit);
            Button btnSetPassword = lockScreenDialog.findViewById(R.id.btnDialogSetPassword);

            btnExit.setOnClickListener(v -> {
                lockScreenDialog.dismiss();
                finish();
            });

            btnSetPassword.setOnClickListener(v -> {
                startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS));
                lockScreenDialog.dismiss();
            });

            lockScreenDialog.show();

            if (lockScreenDialog.getWindow() != null) {
                lockScreenDialog.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
                lockScreenDialog.getWindow().setLayout(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                );
            }
        } else {
            if (lockScreenDialog != null && lockScreenDialog.isShowing()) {
                lockScreenDialog.dismiss();
            }
        }
    }

    private void navigateToLogin() {
        Intent intent = new Intent(PermissionActivity.this, LoginActivity.class);
        startActivity(intent);
        finish();
    }
}