package com.gotilo.simtool.screen;

import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.widget.CheckBox;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.gotilo.simtool.R;
import com.gotilo.simtool.screen.PermissionActivity;

public class AgreementActivity extends AppCompatActivity {

    private static final String PREFS_NAME = "GotiLoPrefs";
    private static final String KEY_AGREEMENT_ACCEPTED = "is_agreement_accepted";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // 1. Check if the user already accepted the agreement on a previous launch
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        if (prefs.getBoolean(KEY_AGREEMENT_ACCEPTED, false)) {
            navigateToNextScreen();
            return;
        }

        // 2. Match status bar color to the dark theme
        getWindow().setStatusBarColor(Color.parseColor("#08080F"));

        // 3. Show the agreement screen on first launch
        setContentView(R.layout.activity_agreement);

        CheckBox cbAgree = findViewById(R.id.cbAgree);
        MaterialButton btnContinue = findViewById(R.id.btnContinue);

        // Enable button only when the checkbox is ticked
        cbAgree.setOnCheckedChangeListener((buttonView, isChecked) -> {
            btnContinue.setEnabled(isChecked);
            btnContinue.setAlpha(isChecked ? 1.0f : 0.4f);
        });

        // Save acceptance and move to the next screen
        btnContinue.setOnClickListener(v -> {
            prefs.edit().putBoolean(KEY_AGREEMENT_ACCEPTED, true).apply();
            navigateToNextScreen();
        });
    }

    private void navigateToNextScreen() {
        // Replace LoginActivity.class with your actual next screen if different
        Intent intent = new Intent(AgreementActivity.this, LoginActivity.class);
        startActivity(intent);
        finish();
    }
}