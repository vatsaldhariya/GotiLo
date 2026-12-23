package com.gotilo.simtool.screen;

import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.widget.CheckBox;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.gotilo.simtool.R;
import com.gotilo.simtool.utils.StealthModeHelper;

public class AgreementActivity extends AppCompatActivity {

    private static final String PREFS_NAME = "GotiLoPrefs";
    private static final String KEY_AGREEMENT_ACCEPTED = "is_agreement_accepted";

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

        CheckBox cbAgree = findViewById(R.id.cbAgree);
        MaterialButton btnContinue = findViewById(R.id.btnContinue);

        cbAgree.setOnCheckedChangeListener((buttonView, isChecked) -> {
            btnContinue.setEnabled(isChecked);
            btnContinue.setAlpha(isChecked ? 1.0f : 0.4f);
        });

        btnContinue.setOnClickListener(v -> {
            prefs.edit().putBoolean(KEY_AGREEMENT_ACCEPTED, true).apply();
            navigateToNextScreen();
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        StealthModeHelper.applyRecentsVisibility(this, StealthModeHelper.isAppHidden(this));
    }

    private void navigateToNextScreen() {
        Intent intent = new Intent(AgreementActivity.this, LoginActivity.class);
        startActivity(intent);
        finish();
    }
}