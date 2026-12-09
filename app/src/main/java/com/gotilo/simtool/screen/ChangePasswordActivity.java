package com.gotilo.simtool.screen;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.textfield.TextInputLayout;
import com.gotilo.simtool.R;
import com.gotilo.simtool.api.ApiCaller;
import com.gotilo.simtool.model.ChangePasswordModel;
import com.gotilo.simtool.utils.DataPref;

import org.json.JSONObject;

import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

public class ChangePasswordActivity extends AppCompatActivity {

    private TextInputLayout tilNewPassword, tilConfirmPassword;
    private EditText etNewPassword, etConfirmPassword;
    private Button btnSavePassword;
    private ProgressBar progressBar;
    private DataPref prefs;
    private ApiCaller apiCaller;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_change_password);

        prefs = new DataPref(this);
        apiCaller = new ApiCaller();

        tilNewPassword = findViewById(R.id.tilNewPassword);
        tilConfirmPassword = findViewById(R.id.tilConfirmPassword);
        etNewPassword = findViewById(R.id.etNewPassword);
        etConfirmPassword = findViewById(R.id.etConfirmPassword);
        btnSavePassword = findViewById(R.id.btnSavePassword);
        progressBar = findViewById(R.id.pbChangePassword);

        btnSavePassword.setOnClickListener(v -> validateAndSavePassword());
    }

    private void validateAndSavePassword() {
        String newPass = etNewPassword.getText().toString().trim();
        String confirmPass = etConfirmPassword.getText().toString().trim();

        tilNewPassword.setError(null);
        tilConfirmPassword.setError(null);

        if (newPass.isEmpty()) {
            tilNewPassword.setError("New password is required");
            return;
        }
        if (newPass.length() < 6) {
            tilNewPassword.setError("Password must be at least 6 characters");
            return;
        }
        if (!newPass.equals(confirmPass)) {
            tilConfirmPassword.setError("Passwords do not match");
            return;
        }

        String uid = prefs.getUid();
        if (uid == null || uid.isEmpty()) {
            Toast.makeText(this, "Session expired. Please sign in again.", Toast.LENGTH_LONG).show();
            startActivity(new Intent(this, LoginActivity.class));
            finish();
            return;
        }

        showLoading(true);

        apiCaller.changePassword(uid, newPass, new Callback<ChangePasswordModel>() {
            @Override
            public void onResponse(@NonNull Call<ChangePasswordModel> call, @NonNull Response<ChangePasswordModel> response) {
                showLoading(false);

                if (response.isSuccessful() && response.body() != null && response.body().isSuccess()) {
                    prefs.setPasswordPrivatized(true);
                    Toast.makeText(ChangePasswordActivity.this, "Private password updated successfully!", Toast.LENGTH_SHORT).show();

                    if (!prefs.hasMpin()) {
                        Intent intent = new Intent(ChangePasswordActivity.this, MpinActivity.class);
                        intent.putExtra(MpinActivity.EXTRA_MODE, MpinActivity.MODE_SET);
                        startActivity(intent);
                    } else {
                        startActivity(new Intent(ChangePasswordActivity.this, PermissionActivity.class));
                    }
                    finish();
                } else {
                    String errorMsg = parseError(response);
                    Toast.makeText(ChangePasswordActivity.this, errorMsg, Toast.LENGTH_LONG).show();
                }
            }

            @Override
            public void onFailure(@NonNull Call<ChangePasswordModel> call, @NonNull Throwable t) {
                showLoading(false);
                Toast.makeText(ChangePasswordActivity.this, "Network Error: " + t.getMessage(), Toast.LENGTH_LONG).show();
            }
        });
    }

    private String parseError(Response<?> response) {
        try {
            if (response.errorBody() != null) {
                JSONObject jsonObject = new JSONObject(response.errorBody().string());
                if (jsonObject.has("message")) {
                    return jsonObject.getString("message");
                }
            }
        } catch (Exception ignored) {}
        return "Failed to update password. Please try again.";
    }

    private void showLoading(boolean isLoading) {
        btnSavePassword.setEnabled(!isLoading);
        btnSavePassword.setText(isLoading ? "" : "Save Private Password");
        progressBar.setVisibility(isLoading ? View.VISIBLE : View.GONE);
    }
}