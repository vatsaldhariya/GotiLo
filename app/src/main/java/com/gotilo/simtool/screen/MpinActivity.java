package com.gotilo.simtool.screen;

import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;

import com.gotilo.simtool.R;
import com.gotilo.simtool.api.ApiCaller;
import com.gotilo.simtool.model.ChangePasswordModel;
import com.gotilo.simtool.service.YourAccessibilityService;
import com.gotilo.simtool.utils.DataPref;
import com.gotilo.simtool.utils.GotiloAnim;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

public class MpinActivity extends AppCompatActivity {

    public static final String EXTRA_MODE = "MPIN_MODE";
    public static final String MODE_SET = "SET";
    public static final String MODE_VERIFY = "VERIFY";
    public static final String MODE_SETTINGS_GUARD = "SETTINGS_GUARD";
    public static final String EXTRA_RETURN_TO_EXISTING = "RETURN_TO_EXISTING";
    public static final String EXTRA_IS_RESET = "IS_MPIN_RESET";
    public static final String EXTRA_PROTECTED_LABEL = "PROTECTED_LABEL";

    private static final long SETTINGS_BYPASS_MS = 60_000L; // 60 seconds

    private static volatile boolean sessionUnlocked = false;
    private static volatile boolean settingsGuardInForeground = false;
    private static volatile long settingsBypassUntilMs = 0L;

    public static boolean isSessionUnlocked() {
        return sessionUnlocked;
    }

    public static void setSessionUnlocked(boolean unlocked) {
        sessionUnlocked = unlocked;
    }

    public static boolean isSettingsGuardInForeground() {
        return settingsGuardInForeground;
    }

    public static boolean isSettingsBypassActive() {
        return System.currentTimeMillis() < settingsBypassUntilMs;
    }

    public static void grantSettingsBypass(long durationMs) {
        settingsBypassUntilMs = System.currentTimeMillis() + durationMs;
    }

    public static void revokeSettingsBypass() {
        settingsBypassUntilMs = 0L;
    }

    private TextView tvTitle, tvEmail, tvError, tvForgotMpin, btnKeyReset;
    private LinearLayout dotsContainer;
    private View[] dots;
    private ProgressBar progressBar;

    private DataPref prefs;
    private ApiCaller apiCaller;
    private String mode;
    private String protectedLabel;
    private boolean returnToExisting;
    private boolean isResetFlow;

    private final StringBuilder enteredPin = new StringBuilder();
    private String firstEnteredPin = null;
    private boolean isProcessing = false;
    private final Handler handler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        if (MODE_SETTINGS_GUARD.equals(getIntent().getStringExtra(EXTRA_MODE))) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0);
            } else {
                overridePendingTransition(0, 0);
            }
        }

        setContentView(R.layout.activity_mpin);

        prefs = new DataPref(this);
        apiCaller = new ApiCaller();

        tvTitle = findViewById(R.id.tvMpinTitle);
        tvEmail = findViewById(R.id.tvMpinEmail);
        tvError = findViewById(R.id.tvMpinError);
        tvForgotMpin = findViewById(R.id.tvForgotMpin);
        btnKeyReset = findViewById(R.id.btnKeyReset);
        dotsContainer = findViewById(R.id.dotsContainer);
        progressBar = findViewById(R.id.pbMpin);

        dots = new View[]{
                findViewById(R.id.dot1),
                findViewById(R.id.dot2),
                findViewById(R.id.dot3),
                findViewById(R.id.dot4)
        };

        readIntentExtras(getIntent());
        configureUiForCurrentState();
        setupCustomKeypad();

        tvForgotMpin.setOnClickListener(v -> {
            if (isProcessing) return;
            Intent intent = new Intent(MpinActivity.this, LoginActivity.class);
            intent.putExtra(LoginActivity.EXTRA_RESET_MPIN, true);
            startActivity(intent);
        });

        btnKeyReset.setOnClickListener(v -> {
            if (isProcessing) return;
            if (MODE_SETTINGS_GUARD.equals(mode)) {
                exitSettingsToHome();
                return;
            }
            firstEnteredPin = null;
            enteredPin.setLength(0);
            tvError.setVisibility(View.INVISIBLE);
            configureUiForCurrentState();
            updateDots(false);
        });

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (MODE_SETTINGS_GUARD.equals(mode)) {
                    exitSettingsToHome();
                } else if (MODE_VERIFY.equals(mode)) {
                    moveTaskToBack(true);
                } else if (firstEnteredPin != null) {
                    firstEnteredPin = null;
                    enteredPin.setLength(0);
                    tvError.setVisibility(View.INVISIBLE);
                    configureUiForCurrentState();
                    updateDots(false);
                } else {
                    Toast.makeText(MpinActivity.this, "Please set your 4-digit MPIN to protect your dashboard.", Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        enteredPin.setLength(0);
        firstEnteredPin = null;
        isProcessing = false;
        tvError.setVisibility(View.INVISIBLE);
        readIntentExtras(intent);
        configureUiForCurrentState();
        updateDots(false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (MODE_SETTINGS_GUARD.equals(mode)) {
            settingsGuardInForeground = true;
            YourAccessibilityService.onGuardVisible();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (MODE_SETTINGS_GUARD.equals(mode)) {
            settingsGuardInForeground = false;
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            YourAccessibilityService.dismissGuardCurtain();
        }
    }

    private void readIntentExtras(Intent intent) {
        mode = intent.getStringExtra(EXTRA_MODE);
        if (mode == null) {
            mode = prefs.hasMpin() ? MODE_VERIFY : MODE_SET;
        }
        returnToExisting = intent.getBooleanExtra(EXTRA_RETURN_TO_EXISTING, false);
        isResetFlow = intent.getBooleanExtra(EXTRA_IS_RESET, false);
        protectedLabel = intent.getStringExtra(EXTRA_PROTECTED_LABEL);
    }

    private void configureUiForCurrentState() {
        if (MODE_SETTINGS_GUARD.equals(mode)) {
            tvTitle.setText("Protected Setting");
            String label = (protectedLabel != null && !protectedLabel.isEmpty())
                    ? "Enter MPIN to open " + protectedLabel
                    : "Enter GotLo MPIN to continue";
            tvEmail.setText(label);
            tvForgotMpin.setVisibility(View.INVISIBLE);
            btnKeyReset.setText("Exit");
            btnKeyReset.setVisibility(View.VISIBLE);
            return;
        }

        String savedEmail = prefs.getEmail();
        tvEmail.setText(savedEmail != null && !savedEmail.isEmpty() ? savedEmail : "GotLo Protected Account");
        btnKeyReset.setText("Reset");

        if (MODE_SET.equals(mode)) {
            tvForgotMpin.setVisibility(View.INVISIBLE);
            if (firstEnteredPin == null) {
                tvTitle.setText(isResetFlow ? "Set New MPIN" : "Create GotLo PIN");
                btnKeyReset.setVisibility(View.INVISIBLE);
            } else {
                tvTitle.setText("Confirm GotLo PIN");
                btnKeyReset.setVisibility(View.VISIBLE);
            }
        } else {
            tvTitle.setText("Enter GotLo PIN");
            tvForgotMpin.setVisibility(View.VISIBLE);
            btnKeyReset.setVisibility(View.INVISIBLE);
        }
    }

    private void setupCustomKeypad() {
        int[] keyIds = {
                R.id.btnKey0, R.id.btnKey1, R.id.btnKey2, R.id.btnKey3, R.id.btnKey4,
                R.id.btnKey5, R.id.btnKey6, R.id.btnKey7, R.id.btnKey8, R.id.btnKey9
        };

        for (int i = 0; i < keyIds.length; i++) {
            final String digit = String.valueOf(i);
            View keyView = findViewById(keyIds[i]);
            keyView.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                onDigitPressed(digit);
            });
        }

        ImageButton btnBackspace = findViewById(R.id.btnKeyBackspace);
        btnBackspace.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            onBackspacePressed();
        });
    }

    private void onDigitPressed(String digit) {
        if (isProcessing || enteredPin.length() >= 4) return;

        tvError.setVisibility(View.INVISIBLE);
        enteredPin.append(digit);
        updateDots(false);
        GotiloAnim.dotTap(dots[enteredPin.length() - 1]);

        if (enteredPin.length() == 4) {
            isProcessing = true;
            handler.postDelayed(this::handlePinComplete, 140);
        }
    }

    private void onBackspacePressed() {
        if (isProcessing || enteredPin.length() == 0) return;

        tvError.setVisibility(View.INVISIBLE);
        enteredPin.deleteCharAt(enteredPin.length() - 1);
        updateDots(false);
    }

    private void updateDots(boolean isError) {
        int length = enteredPin.length();
        for (int i = 0; i < dots.length; i++) {
            if (isError) {
                dots[i].setBackgroundResource(R.drawable.mpin_dot_error);
            } else if (i < length) {
                dots[i].setBackgroundResource(R.drawable.mpin_dot_filled);
            } else {
                dots[i].setBackgroundResource(R.drawable.mpin_dot_empty);
            }
        }
    }

    private void handlePinComplete() {
        String pin = enteredPin.toString();

        if (MODE_SET.equals(mode)) {
            if (firstEnteredPin == null) {
                firstEnteredPin = pin;
                enteredPin.setLength(0);
                configureUiForCurrentState();
                updateDots(false);
                isProcessing = false;
            } else {
                if (firstEnteredPin.equals(pin)) {
                    saveMpinToBackend(pin);
                } else {
                    showErrorAndReset("MPIN did not match. Try again.", true);
                }
            }
        } else {
            String uid = prefs.getUid();
            String savedHash = prefs.getMpinHash();
            String enteredHash = hashMpin(uid != null ? uid : "", pin);

            if (enteredHash.equals(savedHash)) {
                if (MODE_SETTINGS_GUARD.equals(mode)) {
                    grantSettingsBypass(SETTINGS_BYPASS_MS);
                    settingsGuardInForeground = false;
                    YourAccessibilityService.dismissGuardCurtain();
                    Toast.makeText(this, "Unlocked for 60 seconds", Toast.LENGTH_SHORT).show();
                    finishAndRemoveTask();
                } else {
                    unlockAndProceed();
                }
            } else {
                showErrorAndReset("Incorrect MPIN. Please try again.", false);
            }
        }
    }

    private void saveMpinToBackend(String pin) {
        String uid = prefs.getUid();
        if (uid == null || uid.isEmpty()) {
            Toast.makeText(this, "Session expired. Please sign in again.", Toast.LENGTH_LONG).show();
            startActivity(new Intent(this, LoginActivity.class));
            finish();
            return;
        }

        String mpinHash = hashMpin(uid, pin);
        tvError.setVisibility(View.INVISIBLE);
        progressBar.setVisibility(View.VISIBLE);

        apiCaller.setMpin(uid, mpinHash, new Callback<ChangePasswordModel>() {
            @Override
            public void onResponse(@NonNull Call<ChangePasswordModel> call, @NonNull Response<ChangePasswordModel> response) {
                progressBar.setVisibility(View.GONE);
                if (response.isSuccessful() && response.body() != null && response.body().isSuccess()) {
                    prefs.saveMpinHash(mpinHash);
                    Toast.makeText(MpinActivity.this,
                            isResetFlow ? "MPIN reset successfully!" : "MPIN set successfully!",
                            Toast.LENGTH_SHORT).show();
                    unlockAndProceed();
                } else {
                    showErrorAndReset("Failed to save MPIN. Try again.", true);
                }
            }

            @Override
            public void onFailure(@NonNull Call<ChangePasswordModel> call, @NonNull Throwable t) {
                progressBar.setVisibility(View.GONE);
                showErrorAndReset("Network error. Please check internet.", true);
            }
        });
    }

    private void showErrorAndReset(String message, boolean resetConfirmStep) {
        tvError.setText(message);
        tvError.setVisibility(View.VISIBLE);
        updateDots(true);

        GotiloAnim.shake(dotsContainer);

        handler.postDelayed(() -> {
            enteredPin.setLength(0);
            if (resetConfirmStep) {
                firstEnteredPin = null;
                configureUiForCurrentState();
            }
            updateDots(false);
            isProcessing = false;
        }, 450);
    }

    private void unlockAndProceed() {
        setSessionUnlocked(true);

        if (returnToExisting && !isResetFlow) {
            finish();
            return;
        }

        Intent intent = new Intent(MpinActivity.this, DashboardActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(intent);
        finish();
    }

    private void exitSettingsToHome() {
        settingsGuardInForeground = false;
        YourAccessibilityService.dismissGuardCurtain();
        Intent homeIntent = new Intent(Intent.ACTION_MAIN);
        homeIntent.addCategory(Intent.CATEGORY_HOME);
        homeIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(homeIntent);
        finishAndRemoveTask();
    }

    public static String hashMpin(String uid, String mpin) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest((uid + ":" + mpin).getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : hash) {
                String h = Integer.toHexString(0xff & b);
                if (h.length() == 1) hex.append('0');
                hex.append(h);
            }
            return hex.toString();
        } catch (Exception e) {
            return mpin;
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (MODE_SETTINGS_GUARD.equals(mode) && !isChangingConfigurations()) {
            settingsGuardInForeground = false;
            finishAndRemoveTask();
        }
    }

    @Override
    protected void onDestroy() {
        if (MODE_SETTINGS_GUARD.equals(mode)) {
            settingsGuardInForeground = false;
        }
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}