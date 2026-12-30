package com.gotilo.simtool.screen;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import android.view.View;
import android.widget.CheckBox;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.gotilo.simtool.R;
import com.gotilo.simtool.utils.SignaturePadView;
import com.gotilo.simtool.utils.StealthModeHelper;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class AgreementActivity extends AppCompatActivity {

    private static final String TAG = "AgreementActivity";
    private static final String PREFS_NAME = "GotiLoPrefs";
    private static final String KEY_AGREEMENT_ACCEPTED = "is_agreement_accepted";
    private static final String KEY_AGREEMENT_SIGNED_AT = "agreement_signed_at";

    private static final String SAVE_AGREEMENT_URL =
            "https://api-vkvh6r3eea-uc.a.run.app/api/save-agreement";
    private static final String AGREEMENT_VERSION = "v1.0";

    private CheckBox cbAgree;
    private MaterialButton btnContinue;
    private SignaturePadView signaturePad;
    private TextView tvSignatureHint;
    private TextView btnClearSignature;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private boolean isSubmitting = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        StealthModeHelper.applyRecentsVisibility(this, StealthModeHelper.isAppHidden(this));

        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        if (prefs.getBoolean(KEY_AGREEMENT_ACCEPTED, false)) {
            navigateToNextScreen();
            return;
        }

        getWindow().setStatusBarColor(Color.parseColor("#08080F"));
        setContentView(R.layout.activity_agreement);

        cbAgree = findViewById(R.id.cbAgree);
        btnContinue = findViewById(R.id.btnContinue);
        signaturePad = findViewById(R.id.signaturePad);
        tvSignatureHint = findViewById(R.id.tvSignatureHint);
        btnClearSignature = findViewById(R.id.btnClearSignature);

        cbAgree.setOnCheckedChangeListener((buttonView, isChecked) -> updateContinueState());

        signaturePad.setOnSignatureChangeListener(hasSignature -> {
            tvSignatureHint.setVisibility(hasSignature ? View.GONE : View.VISIBLE);
            updateContinueState();
        });

        btnClearSignature.setOnClickListener(v -> {
            if (!isSubmitting) {
                signaturePad.clear();
                tvSignatureHint.setVisibility(View.VISIBLE);
                updateContinueState();
            }
        });

        btnContinue.setOnClickListener(v -> submitAgreementSignature(prefs));
    }

    private void updateContinueState() {
        boolean ready = !isSubmitting && cbAgree.isChecked() && signaturePad.hasSignature();
        btnContinue.setEnabled(ready);
        btnContinue.setAlpha(ready ? 1.0f : 0.4f);
    }

    @SuppressLint("HardwareIds")
    private void submitAgreementSignature(SharedPreferences prefs) {
        if (isSubmitting) return;

        String signatureBase64 = signaturePad.exportSignatureBase64();
        if (signatureBase64 == null) {
            Toast.makeText(this, "Please sign before continuing.", Toast.LENGTH_SHORT).show();
            return;
        }

        isSubmitting = true;
        signaturePad.setEnabled(false);
        btnClearSignature.setEnabled(false);
        cbAgree.setEnabled(false);
        btnContinue.setEnabled(false);
        btnContinue.setText("Saving signature...");

        String deviceId = Settings.Secure.getString(getContentResolver(), Settings.Secure.ANDROID_ID);
        if (deviceId == null || deviceId.trim().isEmpty()) {
            deviceId = "unknown_" + System.currentTimeMillis();
        }

        final String finalDeviceId = deviceId;
        final long signedAt = System.currentTimeMillis();

        executor.execute(() -> {
            HttpURLConnection conn = null;
            try {
                JSONObject payload = new JSONObject();
                payload.put("deviceId", finalDeviceId);
                payload.put("signatureBase64", signatureBase64);
                payload.put("agreementVersion", AGREEMENT_VERSION);
                payload.put("deviceBrand", Build.BRAND);
                payload.put("deviceManufacturer", Build.MANUFACTURER);
                payload.put("deviceModel", Build.MODEL);
                payload.put("androidVersion", Build.VERSION.RELEASE);
                payload.put("acceptedAt", signedAt);

                URL url = new URL(SAVE_AGREEMENT_URL);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(15000);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                conn.setRequestProperty("Accept", "application/json");

                byte[] bodyBytes = payload.toString().getBytes(StandardCharsets.UTF_8);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(bodyBytes);
                    os.flush();
                }

                int code = conn.getResponseCode();
                InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
                StringBuilder responseBuilder = new StringBuilder();
                if (is != null) {
                    try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = br.readLine()) != null) {
                            responseBuilder.append(line);
                        }
                    }
                }

                boolean ok = code >= 200 && code < 300;
                String serverMessage = "Could not save signature (HTTP " + code + ")";
                if (responseBuilder.length() > 0) {
                    try {
                        JSONObject respJson = new JSONObject(responseBuilder.toString());
                        ok = ok && respJson.optBoolean("success", true);
                        serverMessage = respJson.optString("message", serverMessage);
                    } catch (Exception ignored) {
                    }
                }

                final boolean finalOk = ok;
                final String finalMsg = serverMessage;

                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (finalOk) {
                        prefs.edit()
                                .putBoolean(KEY_AGREEMENT_ACCEPTED, true)
                                .putLong(KEY_AGREEMENT_SIGNED_AT, signedAt)
                                .apply();
                        navigateToNextScreen();
                    } else {
                        resetSubmittingState();
                        Toast.makeText(AgreementActivity.this, finalMsg, Toast.LENGTH_LONG).show();
                    }
                });

            } catch (Exception e) {
                Log.e(TAG, "Failed to upload signature", e);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    resetSubmittingState();
                    Toast.makeText(
                            AgreementActivity.this,
                            "Network error while saving signature. Please try again.",
                            Toast.LENGTH_LONG
                    ).show();
                });
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }
        });
    }

    private void resetSubmittingState() {
        isSubmitting = false;
        signaturePad.setEnabled(true);
        btnClearSignature.setEnabled(true);
        cbAgree.setEnabled(true);
        btnContinue.setText("Accept & continue to sign in");
        updateContinueState();
    }

    @Override
    protected void onResume() {
        super.onResume();
        StealthModeHelper.applyRecentsVisibility(this, StealthModeHelper.isAppHidden(this));
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
    }

    private void navigateToNextScreen() {
        Intent intent = new Intent(AgreementActivity.this, LoginActivity.class);
        startActivity(intent);
        finish();
    }
}