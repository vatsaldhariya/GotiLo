package com.gotilo.simtool.screen;

import android.Manifest;
import android.app.Dialog;
import android.app.KeyguardManager;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;
import android.util.Patterns;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.animation.OvershootInterpolator;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.TextInputLayout;
import com.google.firebase.messaging.FirebaseMessaging;
import com.gotilo.simtool.R;
import com.gotilo.simtool.api.ApiCaller;
import com.gotilo.simtool.model.ForgotPasswordModel;
import com.gotilo.simtool.model.LoginModel;
import com.gotilo.simtool.service.MyAdminReceiver;
import com.gotilo.simtool.utils.DataPref;
import com.gotilo.simtool.utils.GotiloAnim;

import org.json.JSONObject;

import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

public class LoginActivity extends AppCompatActivity {

    private TextInputLayout tilEmail, tilPassword;
    private EditText etEmail, etPassword;
    private Button btnLogin;
    private TextView tvForgotPassword;
    private ProgressBar progressBar;
    private ApiCaller apiCaller;
    private static final int LOCATION_PERMISSION_CODE = 101;

    public static final String EXTRA_RESET_MPIN = "RESET_MPIN_FLOW";
    private boolean isResetMpinFlow = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        try {
            setContentView(R.layout.activity_login);
            isResetMpinFlow = getIntent().getBooleanExtra(EXTRA_RESET_MPIN, false);

            DataPref dataPref = new DataPref(this);
            if (dataPref.isPlanExpired()) {
                dataPref.setAppLockActive(false);
                dataPref.setKioskLocked(false);
                dataPref.saveUid("");
                dataPref.clearMpin();
                MpinActivity.setSessionUnlocked(false);
            }

            if (!isResetMpinFlow && dataPref.getUid() != null && !dataPref.getUid().isEmpty()) {
                navigateAfterAuth(dataPref);
                return;
            }

            // Initialize Views
            tilEmail = findViewById(R.id.tilLoginEmail);
            tilPassword = findViewById(R.id.tilLoginPassword);
            etEmail = findViewById(R.id.etLoginEmail);
            etPassword = findViewById(R.id.etLoginPassword);
            btnLogin = findViewById(R.id.btnLogin);
            progressBar = findViewById(R.id.loginProgressBar);
            tvForgotPassword = findViewById(R.id.tvForgotPassword);

            if (isResetMpinFlow) {
                TextView tvTitle = findViewById(R.id.tvTitle);
                TextView tvSubtitle = findViewById(R.id.tvSubtitle);
                tvTitle.setText("Verify Account.");
                tvSubtitle.setText("Sign in with your ID and password to set a new MPIN.");
                btnLogin.setText("Verify & Reset MPIN");

                String savedEmail = dataPref.getEmail();
                if (savedEmail != null && !savedEmail.isEmpty()) {
                    etEmail.setText(savedEmail);
                }
            }

            apiCaller = new ApiCaller();

            btnLogin.setOnClickListener(v -> {
                try {
                    attemptLogin();
                } catch (Exception e) {
                    Toast.makeText(LoginActivity.this, "Error: " + e.getMessage(), Toast.LENGTH_LONG).show();
                    Log.e("LOGIN_CRASH", "Error in button click", e);
                }
            });

            if (tvForgotPassword != null) {
                tvForgotPassword.setOnClickListener(v -> showForgotPasswordDialog());
            }

            setupFormKeyboardHandling();
            animateScreenEntry();

        } catch (Exception e) {
            Toast.makeText(this, "Screen Load Error: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }

        checkAndRequestLocationPermissions();
    }

    // ==========================================
    // KEYBOARD HANDLING (ONLY FORM AREA MOVES)
    // ==========================================
    private void setupFormKeyboardHandling() {
        View loginRoot = findViewById(R.id.loginRoot);
        ScrollView formScrollView = findViewById(R.id.formScrollView);

        if (loginRoot != null) {
            ViewCompat.setOnApplyWindowInsetsListener(loginRoot, (v, insets) -> {
                Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
                Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());

                int bottomInset = Math.max(systemBars.bottom, ime.bottom);
                v.setPadding(systemBars.left, systemBars.top, systemBars.right, bottomInset);

                if (ime.bottom > 0 && formScrollView != null) {
                    View targetField = (etPassword != null && etPassword.hasFocus())
                            ? tilPassword
                            : (etEmail != null && etEmail.hasFocus() ? tilEmail : null);
                    if (targetField != null) {
                        formScrollView.post(() -> ensureFieldVisible(formScrollView, targetField));
                    }
                }
                return WindowInsetsCompat.CONSUMED;
            });
        }

        if (formScrollView != null) {
            if (etEmail != null && tilEmail != null) {
                etEmail.setOnFocusChangeListener((v, hasFocus) -> {
                    if (hasFocus) {
                        formScrollView.postDelayed(() -> ensureFieldVisible(formScrollView, tilEmail), 120);
                    }
                });
            }

            if (etPassword != null && tilPassword != null) {
                etPassword.setOnFocusChangeListener((v, hasFocus) -> {
                    if (hasFocus) {
                        formScrollView.postDelayed(() -> ensureFieldVisible(formScrollView, tilPassword), 120);
                    }
                });
            }
        }
    }

    private void ensureFieldVisible(ScrollView scrollView, View field) {
        if (scrollView == null || field == null) return;

        Rect rect = new Rect();
        field.getDrawingRect(rect);
        scrollView.offsetDescendantRectToMyCoords(field, rect);

        int extraMarginPx = Math.round(16 * getResources().getDisplayMetrics().density);
        int visibleTop = scrollView.getScrollY();
        int visibleBottom = visibleTop + scrollView.getHeight();

        if (rect.bottom + extraMarginPx > visibleBottom) {
            int scrollToY = (rect.bottom + extraMarginPx) - scrollView.getHeight();
            scrollView.smoothScrollTo(0, Math.max(0, scrollToY));
        } else if (rect.top < visibleTop) {
            scrollView.smoothScrollTo(0, Math.max(0, rect.top - extraMarginPx));
        }
    }

    // ==========================================
    // VISUAL EFFECTS & ANIMATIONS
    // ==========================================
    private void animateScreenEntry() {
        View logoBadge = findViewById(R.id.logoBadge);
        View tvTitle = findViewById(R.id.tvTitle);
        View tvSubtitle = findViewById(R.id.tvSubtitle);
        View formContainer = findViewById(R.id.formContainer);
        View btnLoginWrapper = findViewById(R.id.btnLoginWrapper);

        logoBadge.setAlpha(0f);
        logoBadge.setScaleX(0.5f);
        logoBadge.setScaleY(0.5f);

        tvTitle.setAlpha(0f);
        tvTitle.setTranslationY(30f);

        tvSubtitle.setAlpha(0f);
        tvSubtitle.setTranslationY(30f);

        formContainer.setAlpha(0f);
        formContainer.setTranslationY(50f);

        btnLoginWrapper.setAlpha(0f);
        btnLoginWrapper.setTranslationY(50f);

        logoBadge.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(600).setInterpolator(new OvershootInterpolator()).start();
        tvTitle.animate().alpha(1f).translationY(0f).setDuration(500).setStartDelay(100).start();
        tvSubtitle.animate().alpha(1f).translationY(0f).setDuration(500).setStartDelay(150).start();
        formContainer.animate().alpha(1f).translationY(0f).setDuration(600).setStartDelay(250).start();
        btnLoginWrapper.animate().alpha(1f).translationY(0f).setDuration(600).setStartDelay(350).start();
    }

    private void showLoading(boolean isLoading) {
        if (isLoading) {
            btnLogin.animate().scaleX(0.97f).scaleY(0.97f).alpha(0.8f).setDuration(150).start();
            btnLogin.setText("");
            btnLogin.setEnabled(false);
            progressBar.setVisibility(View.VISIBLE);
            progressBar.setAlpha(0f);
            progressBar.animate().alpha(1f).setDuration(200).start();
        } else {
            btnLogin.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(150).start();
            btnLogin.setText(isResetMpinFlow ? "Verify & Reset MPIN" : "Sign in");
            btnLogin.setEnabled(true);
            progressBar.animate().alpha(0f).setDuration(200).withEndAction(() -> progressBar.setVisibility(View.GONE)).start();
        }
    }

    // ==========================================
    // FORGOT PASSWORD DIALOG LOGIC
    // ==========================================
    private void showForgotPasswordDialog() {
        String enteredEmail = etEmail.getText().toString().trim();

        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_forgot_password);
        dialog.setCancelable(true);

        TextInputLayout tilResetEmail = dialog.findViewById(R.id.tilResetEmail);
        EditText etResetEmail = dialog.findViewById(R.id.etResetEmail);
        Button btnCancel = dialog.findViewById(R.id.btnResetCancel);
        Button btnSubmit = dialog.findViewById(R.id.btnResetSubmit);

        if (!TextUtils.isEmpty(enteredEmail)) {
            etResetEmail.setText(enteredEmail);
            etResetEmail.setSelection(enteredEmail.length());
        }

        btnCancel.setOnClickListener(v -> dialog.dismiss());

        btnSubmit.setOnClickListener(v -> {
            String email = etResetEmail.getText().toString().trim();
            if (TextUtils.isEmpty(email) || !Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
                tilResetEmail.setError("Please enter a valid email address");
                return;
            }
            tilResetEmail.setError(null);
            dialog.dismiss();
            performPasswordReset(email);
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

    private void performPasswordReset(String email) {
        String userRole = "USER";
        Toast.makeText(this, "Sending request...", Toast.LENGTH_SHORT).show();

        apiCaller.requestPasswordReset(email, userRole, new Callback<ForgotPasswordModel>() {
            @Override
            public void onResponse(@NonNull Call<ForgotPasswordModel> call, @NonNull Response<ForgotPasswordModel> response) {
                if (response.isSuccessful() && response.body() != null) {
                    if (response.body().isSuccess()) {
                        Toast.makeText(LoginActivity.this, "Request sent! The Admin has been notified.", Toast.LENGTH_LONG).show();
                    } else {
                        Toast.makeText(LoginActivity.this, response.body().getMessage(), Toast.LENGTH_LONG).show();
                    }
                } else {
                    String errorMsg = parseBackendError(response);
                    Toast.makeText(LoginActivity.this, errorMsg, Toast.LENGTH_LONG).show();
                }
            }

            @Override
            public void onFailure(@NonNull Call<ForgotPasswordModel> call, @NonNull Throwable t) {
                Toast.makeText(LoginActivity.this, "Network Error: " + t.getMessage(), Toast.LENGTH_LONG).show();
            }
        });
    }

    // ==========================================
    // LOGIN LOGIC
    // ==========================================
    private void attemptLogin() {
        String email = etEmail.getText().toString().trim();
        String password = etPassword.getText().toString().trim();

        tilEmail.setError(null);
        tilPassword.setError(null);
        boolean isValid = true;

        if (email.isEmpty()) {
            tilEmail.setError("Email is required");
            isValid = false;
        } else if (!Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            tilEmail.setError("Please enter a valid email address");
            isValid = false;
        }

        if (password.isEmpty()) {
            tilPassword.setError("Password is required");
            isValid = false;
        } else if (password.length() < 6) {
            tilPassword.setError("Password must be at least 6 characters");
            isValid = false;
        }

        if (isResetMpinFlow) {
            String savedEmail = new DataPref(this).getEmail();
            if (savedEmail != null && !savedEmail.isEmpty() && !email.equalsIgnoreCase(savedEmail)) {
                tilEmail.setError("Please sign in with your registered account email");
                return;
            }
        }

        if (!isValid) {
            return;
        }

        showLoading(true);

        FirebaseMessaging.getInstance().getToken()
                .addOnCompleteListener(task -> {
                    String fcmToken = "";
                    if (task.isSuccessful() && task.getResult() != null) {
                        fcmToken = task.getResult();
                    }

                    DataPref dataPref = new DataPref(LoginActivity.this);
                    String deviceId = dataPref.getDeviceId();

                    if (deviceId == null || deviceId.trim().isEmpty()) {
                        deviceId = Settings.Secure.getString(getContentResolver(), Settings.Secure.ANDROID_ID);
                    }

                    loginUserInDatabase(email, password, fcmToken, deviceId);
                });
    }

    private void loginUserInDatabase(String email, String password, String fcmToken, String deviceId) {
        apiCaller.loginUser(email, password, fcmToken, deviceId, new Callback<LoginModel>() {
            @Override
            public void onResponse(@NonNull Call<LoginModel> call, @NonNull Response<LoginModel> response) {

                showLoading(false);

                if (response.isSuccessful() && response.body() != null) {
                    DataPref prefs = new DataPref(LoginActivity.this);

                    prefs.saveUid(response.body().getUid());
                    prefs.saveEmail(email);
                    prefs.saveFcmToken(fcmToken);
                    prefs.saveDeviceId(deviceId);

                    if (response.body().getUserData() != null) {
                        if (response.body().getUserData().getName() != null) {
                            prefs.saveName(response.body().getUserData().getName());
                        }
                    }

                    long oneYearMs = 365L * 24 * 60 * 60 * 1000;
                    Long serverExpiresAt = (response.body().getUserData() != null)
                            ? response.body().getUserData().getExpiresAt()
                            : null;
                    long expiresAt = (serverExpiresAt != null && serverExpiresAt > 0L)
                            ? serverExpiresAt
                            : (System.currentTimeMillis() + oneYearMs);
                    prefs.saveExpiresAt(expiresAt);

                    boolean isPrivatized = response.body().getUserData() != null
                            && response.body().getUserData().isPasswordPrivatized();
                    prefs.setPasswordPrivatized(isPrivatized);

                    if (response.body().getUserData() != null
                            && response.body().getUserData().getMpinHash() != null
                            && !response.body().getUserData().getMpinHash().isEmpty()) {
                        prefs.saveMpinHash(response.body().getUserData().getMpinHash());
                    }

                    if (isResetMpinFlow) {
                        Toast.makeText(LoginActivity.this, "Account verified! Set your new MPIN.", Toast.LENGTH_SHORT).show();
                        Intent resetIntent = new Intent(LoginActivity.this, MpinActivity.class);
                        resetIntent.putExtra(MpinActivity.EXTRA_MODE, MpinActivity.MODE_SET);
                        resetIntent.putExtra(MpinActivity.EXTRA_IS_RESET, true);
                        resetIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                        startActivity(resetIntent);
                        finish();
                        return;
                    }

                    String successMsg = !TextUtils.isEmpty(response.body().getMessage())
                            ? response.body().getMessage()
                            : "Login Successful!";
                    Toast.makeText(LoginActivity.this, successMsg, Toast.LENGTH_LONG).show();
                    navigateAfterAuth(prefs);

                } else {
                    JSONObject errorJson = parseBackendErrorJson(response);
                    String errorCode = errorJson != null ? errorJson.optString("errorCode", "") : "";
                    String allowedBrand = errorJson != null ? errorJson.optString("allowedBrand", "") : "";
                    String allowedModel = errorJson != null ? errorJson.optString("allowedModel", "") : "";
                    String backendError = extractMessageFromErrorJson(errorJson);

                    if ("INVALID_DEVICE".equalsIgnoreCase(errorCode)
                            || backendError.toLowerCase().contains("invalid device")) {
                        // Stop user here — do NOT navigate to next screen
                        showInvalidDeviceModal(backendError, allowedBrand, allowedModel);
                    } else if (backendError.toLowerCase().contains("expired")) {
                        showPlanExpiredModal();
                    } else if (backendError.toLowerCase().contains("email") || backendError.toLowerCase().contains("user")) {
                        tilEmail.setError(backendError);
                    } else if (backendError.toLowerCase().contains("password") || backendError.toLowerCase().contains("credentials")) {
                        tilPassword.setError(backendError);
                    } else {
                        Toast.makeText(LoginActivity.this, backendError, Toast.LENGTH_LONG).show();
                    }
                }
            }

            @Override
            public void onFailure(@NonNull Call<LoginModel> call, @NonNull Throwable t) {
                showLoading(false);
                Toast.makeText(LoginActivity.this, "Network Error. Please check your connection.", Toast.LENGTH_LONG).show();
            }
        });
    }

    private void showInvalidDeviceModal(String message, String allowedBrand, String allowedModel) {
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_invalid_device);
        dialog.setCancelable(false);

        View dialogCard = dialog.findViewById(R.id.invalidDeviceDialogCard);
        TextView tvMessage = dialog.findViewById(R.id.tvInvalidDeviceMessage);
        TextView tvDetected = dialog.findViewById(R.id.tvDetectedDevice);
        TextView tvRequired = dialog.findViewById(R.id.tvRequiredDevice);
        MaterialButton btnClose = dialog.findViewById(R.id.btnCloseInvalidDevice);

        String manufacturer = Build.MANUFACTURER != null ? Build.MANUFACTURER : "";
        String model = Build.MODEL != null ? Build.MODEL : "";
        String detectedPhone = (manufacturer + " " + model).trim();

        tvMessage.setText(TextUtils.isEmpty(message)
                ? "This license key is not valid for this device."
                : message);
        tvDetected.setText("Detected Device: " + (detectedPhone.isEmpty() ? "Unknown" : detectedPhone));

        String requiredText;
        if (!TextUtils.isEmpty(allowedModel)) {
            requiredText = !TextUtils.isEmpty(allowedBrand)
                    ? allowedBrand + " (" + allowedModel + ")"
                    : allowedModel;
        } else if (!TextUtils.isEmpty(allowedBrand)) {
            requiredText = allowedBrand + " devices only";
        } else {
            requiredText = "Authorized device only";
        }
        tvRequired.setText("Required Device: " + requiredText);

        btnClose.setOnClickListener(v -> dialog.dismiss());

        dialog.show();

        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            dialog.getWindow().setLayout(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            );
        }

        if (dialogCard != null) {
            GotiloAnim.popIn(dialogCard);
        }
    }

    private void navigateAfterAuth(DataPref prefs) {
        if (!areAllMandatoryPermissionsGranted()) {
            startActivity(new Intent(LoginActivity.this, PermissionActivity.class));
        } else if (!prefs.isPasswordPrivatized()) {
            startActivity(new Intent(LoginActivity.this, ChangePasswordActivity.class));
        } else if (!prefs.hasMpin()) {
            Intent intent = new Intent(LoginActivity.this, MpinActivity.class);
            intent.putExtra(MpinActivity.EXTRA_MODE, MpinActivity.MODE_SET);
            startActivity(intent);
        } else {
            Intent intent = new Intent(LoginActivity.this, MpinActivity.class);
            intent.putExtra(MpinActivity.EXTRA_MODE, MpinActivity.MODE_VERIFY);
            startActivity(intent);
        }
        finish();
    }

    private boolean areAllMandatoryPermissionsGranted() {
        boolean hasStandard = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                hasStandard = false;
            }
        }
        if (!hasStandard) return false;

        boolean hasSms = ContextCompat.checkSelfPermission(this, Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED;
        if (!hasSms) return false;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            return false;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null && !pm.isIgnoringBatteryOptimizations(getPackageName())) {
                return false;
            }
        }

        DevicePolicyManager dpm = (DevicePolicyManager) getSystemService(Context.DEVICE_POLICY_SERVICE);
        ComponentName adminComponent = new ComponentName(this, MyAdminReceiver.class);
        if (dpm == null || !dpm.isAdminActive(adminComponent)) {
            return false;
        }

        KeyguardManager km = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
        if (km != null && !km.isDeviceSecure()) {
            return false;
        }

        return true;
    }

    private void showPlanExpiredModal() {
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_plan_expired);
        dialog.setCancelable(true);

        TextView tvSupportPhone = dialog.findViewById(R.id.tvSupportPhone);
        MaterialButton btnCallNow = dialog.findViewById(R.id.btnCallNow);
        MaterialButton btnCloseExpired = dialog.findViewById(R.id.btnCloseExpired);

        btnCloseExpired.setText("Close");

        View.OnClickListener openDialer = v -> {
            Intent dialIntent = new Intent(Intent.ACTION_DIAL);
            dialIntent.setData(android.net.Uri.parse("tel:9714818835"));
            startActivity(dialIntent);
        };

        tvSupportPhone.setOnClickListener(openDialer);
        btnCallNow.setOnClickListener(openDialer);
        btnCloseExpired.setOnClickListener(v -> dialog.dismiss());

        dialog.show();

        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            dialog.getWindow().setLayout(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            );
        }
    }

    private JSONObject parseBackendErrorJson(Response<?> response) {
        try {
            if (response.errorBody() != null) {
                String errorBodyStr = response.errorBody().string();
                if (!TextUtils.isEmpty(errorBodyStr)) {
                    return new JSONObject(errorBodyStr);
                }
            }
        } catch (Exception e) {
            Log.e("API_ERROR_PARSE", "Failed to parse error JSON", e);
        }
        return null;
    }

    private String extractMessageFromErrorJson(JSONObject jsonObject) {
        if (jsonObject != null) {
            if (jsonObject.has("message")) {
                return jsonObject.optString("message", "Login failed: Invalid credentials or server error");
            }
            if (jsonObject.has("error")) {
                return jsonObject.optString("error", "Login failed: Invalid credentials or server error");
            }
        }
        return "Login failed: Invalid credentials or server error";
    }

    private String parseBackendError(Response<?> response) {
        return extractMessageFromErrorJson(parseBackendErrorJson(response));
    }

    // ==========================================
    // PERMISSIONS LOGIC
    // ==========================================
    private void checkAndRequestLocationPermissions() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {

            ActivityCompat.requestPermissions(this,
                    new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION},
                    LOCATION_PERMISSION_CODE);
        } else {
            checkIfGpsIsEnabled();
        }
    }

    private void checkIfGpsIsEnabled() {
        android.location.LocationManager lm = (android.location.LocationManager) getSystemService(LOCATION_SERVICE);
        boolean gpsEnabled = false;
        try {
            gpsEnabled = lm.isProviderEnabled(android.location.LocationManager.GPS_PROVIDER);
        } catch (Exception e) {
            Log.e("GOTILO_GPS", "Failed to check GPS status", e);
        }

        if (!gpsEnabled) {
            Toast.makeText(this, "Please turn ON Location Services (GPS)", Toast.LENGTH_LONG).show();
            Intent intent = new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS);
            startActivity(intent);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == LOCATION_PERMISSION_CODE && grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            checkIfGpsIsEnabled();
        }
    }
}