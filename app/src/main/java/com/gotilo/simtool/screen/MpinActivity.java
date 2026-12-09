package com.gotilo.simtool.screen;

import android.animation.ObjectAnimator;
import android.content.Intent;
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
import com.gotilo.simtool.utils.DataPref;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

public class MpinActivity extends AppCompatActivity {

    public static final String EXTRA_MODE = "MPIN_MODE";
    public static final String MODE_SET = "SET";
    public static final String MODE_VERIFY = "VERIFY";
    public static final String EXTRA_RETURN_TO_EXISTING = "RETURN_TO_EXISTING";
    public static final String EXTRA_IS_RESET = "IS_MPIN_RESET";

    private static volatile boolean sessionUnlocked = false;

    public static boolean isSessionUnlocked() {
        return sessionUnlocked;
    }

    public static void setSessionUnlocked(boolean unlocked) {
        sessionUnlocked = unlocked;
    }

    private TextView tvTitle, tvEmail, tvError, tvForgotMpin, btnKeyReset;
    private LinearLayout dotsContainer;
    private View[] dots;
    private ProgressBar progressBar;

    private DataPref prefs;
    private ApiCaller apiCaller;
    private String mode;
    private boolean returnToExisting;
    private boolean isResetFlow;

    private final StringBuilder enteredPin = new StringBuilder();
    private String firstEnteredPin = null; // Used for 2-step Set + Confirm flow
    private boolean isProcessing = false;
    private final Handler handler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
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

        mode = getIntent().getStringExtra(EXTRA_MODE);
        if (mode == null) {
            mode = prefs.hasMpin() ? MODE_VERIFY : MODE_SET;
        }
        returnToExisting = getIntent().getBooleanExtra(EXTRA_RETURN_TO_EXISTING, false);
        isResetFlow = getIntent().getBooleanExtra(EXTRA_IS_RESET, false);

        String savedEmail = prefs.getEmail();
        tvEmail.setText(savedEmail != null && !savedEmail.isEmpty() ? savedEmail : "GotiLo Protected Account");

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
            firstEnteredPin = null;
            enteredPin.setLength(0);
            tvError.setVisibility(View.INVISIBLE);
            configureUiForCurrentState();
            updateDots(false);
        });

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (MODE_VERIFY.equals(mode)) {
                    moveTaskToBack(true);
                } else if (firstEnteredPin != null) {
                    // Go back from Confirm step to Enter New PIN step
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

    private void configureUiForCurrentState() {
        if (MODE_SET.equals(mode)) {
            tvForgotMpin.setVisibility(View.INVISIBLE);
            if (firstEnteredPin == null) {
                tvTitle.setText(isResetFlow ? "Set New MPIN" : "Create GotiLo PIN");
                btnKeyReset.setVisibility(View.INVISIBLE);
            } else {
                tvTitle.setText("Confirm GotiLo PIN");
                btnKeyReset.setVisibility(View.VISIBLE);
            }
        } else {
            tvTitle.setText("Enter GotiLo PIN");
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

        if (enteredPin.length() == 4) {
            isProcessing = true;
            // Short pause so user clearly sees the 4th dot fill before advancing
            handler.postDelayed(this::handlePinComplete, 160);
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
                // Step 1 done -> move to Step 2 (Confirm PIN)
                firstEnteredPin = pin;
                enteredPin.setLength(0);
                configureUiForCurrentState();
                updateDots(false);
                isProcessing = false;
            } else {
                // Step 2 -> verify both entries match
                if (firstEnteredPin.equals(pin)) {
                    saveMpinToBackend(pin);
                } else {
                    showErrorAndReset("MPIN did not match. Try again.", true);
                }
            }
        } else {
            // Verify mode
            String uid = prefs.getUid();
            String savedHash = prefs.getMpinHash();
            String enteredHash = hashMpin(uid != null ? uid : "", pin);

            if (enteredHash.equals(savedHash)) {
                unlockAndProceed();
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

        ObjectAnimator shake = ObjectAnimator.ofFloat(
                dotsContainer, "translationX",
                0f, 22f, -22f, 16f, -16f, 8f, -8f, 0f
        );
        shake.setDuration(380);
        shake.start();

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
    protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacksAndMessages(null);
    }
}