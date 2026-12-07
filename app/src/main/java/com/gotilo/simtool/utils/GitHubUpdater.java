package com.gotilo.simtool.utils;

import android.app.Activity;
import android.app.Dialog;
import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.Settings;
import android.util.Log;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;

import com.google.android.material.button.MaterialButton;
import com.gotilo.simtool.R;
import com.gotilo.simtool.screen.TransparentActivity;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

public class GitHubUpdater {

    private static final String TAG = "GitHubUpdater";
    private static final String GITHUB_API_URL =
            "https://api.github.com/repos/vatsaldhariya/GotiLo/releases/latest";

    private static final String PREF_NAME = "gotilo_update_prefs";
    private static final String KEY_LAST_VERSION_CODE = "last_version_code";
    private static final String KEY_NOTES_PREFIX = "release_notes_";
    private static volatile boolean isChecking = false;

    public static void showIfUpdated(Activity activity) {
        try {
            PackageInfo pInfo = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0);
            long currentCode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    ? pInfo.getLongVersionCode()
                    : pInfo.versionCode;
            String currentName = pInfo.versionName != null ? pInfo.versionName : "1.0";

            SharedPreferences prefs = activity.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
            long lastCode = prefs.getLong(KEY_LAST_VERSION_CODE, -1L);

            if (lastCode == -1L) {
                prefs.edit().putLong(KEY_LAST_VERSION_CODE, currentCode).apply();
                return;
            }

            if (currentCode > lastCode) {
                prefs.edit().putLong(KEY_LAST_VERSION_CODE, currentCode).apply();

                String savedNotes = prefs.getString(KEY_NOTES_PREFIX + currentName,
                        "• Anti-theft shields & background sync optimized\n• Bug fixes and performance improvements");

                showAppUpdatedDialog(activity, currentName, currentCode, savedNotes);
            }
        } catch (Exception e) {
            Log.e(TAG, "Error checking post-update status: " + e.getMessage(), e);
        }
    }

    private static void showAppUpdatedDialog(Activity activity, String versionName, long versionCode, String releaseNotes) {
        Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_app_updated);
        dialog.setCancelable(false);

        TextView tvVersion = dialog.findViewById(R.id.tvUpdatedVersion);
        TextView tvNotes = dialog.findViewById(R.id.tvReleaseNotes);
        MaterialButton btnClose = dialog.findViewById(R.id.btnCloseUpdated);

        tvVersion.setText("Version " + versionName + " (Build " + versionCode + ")");
        tvNotes.setText(releaseNotes);

        btnClose.setOnClickListener(v -> dialog.dismiss());

        dialog.show();

        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            dialog.getWindow().setLayout(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            );
        }
    }

    // Use this from DashboardActivity and YourAccessibilityService (spawns background thread)
    public static void checkForUpdate(Context context) {
        new Thread(() -> checkForUpdateSync(context)).start();
    }

    // Use this from UpdateCheckWorker (already runs on a background thread)
    public static void checkForUpdateSync(Context context) {
        if (isChecking) {
            Log.d(TAG, "Update check already in progress, skipping duplicate call.");
            return;
        }
        isChecking = true;

        Context appContext = context.getApplicationContext();
        Log.d(TAG, "checkForUpdate started silently");

        try {
            URL url = new URL(GITHUB_API_URL);
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            conn.setRequestProperty("User-Agent", "GotiLo-Android-App");

            int responseCode = conn.getResponseCode();
            Log.d(TAG, "GitHub API Response Code: " + responseCode);
            if (responseCode != 200) return;

            BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream()));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) sb.append(line);
            reader.close();

            JSONObject release = new JSONObject(sb.toString());
            String latestTag = release.getString("tag_name").replaceFirst("^[vV]", "").trim();
            String releaseBody = release.optString("body", "").trim();

            PackageInfo pInfo = appContext.getPackageManager().getPackageInfo(appContext.getPackageName(), 0);
            String currentVersion = pInfo.versionName != null ? pInfo.versionName.trim() : "0.0";

            Log.d(TAG, "Installed: " + currentVersion + " | GitHub Latest: " + latestTag);

            if (isNewerVersion(latestTag, currentVersion)) {
                if (!releaseBody.isEmpty()) {
                    appContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                            .edit()
                            .putString(KEY_NOTES_PREFIX + latestTag, releaseBody)
                            .apply();
                }

                JSONArray assets = release.getJSONArray("assets");
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject asset = assets.getJSONObject(i);
                    if (asset.getString("name").endsWith(".apk")) {
                        String apkUrl = asset.getString("browser_download_url");
                        Log.d(TAG, "New update found! Launching TransparentActivity...");

                        Intent transparentIntent = new Intent(appContext, TransparentActivity.class);
                        transparentIntent.putExtra("ACTION", "APP_UPDATE");
                        transparentIntent.putExtra("APK_URL", apkUrl);
                        transparentIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                        appContext.startActivity(transparentIntent);
                        break;
                    }
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Update check failed: " + e.getMessage(), e);
        } finally {
            isChecking = false;
        }
    }

    private static boolean isNewerVersion(String latestVersion, String currentVersion) {
        String[] latestParts = latestVersion.split("\\.");
        String[] currentParts = currentVersion.split("\\.");
        int length = Math.max(latestParts.length, currentParts.length);

        for (int i = 0; i < length; i++) {
            int latestNum = i < latestParts.length ? parseIntSafe(latestParts[i]) : 0;
            int currentNum = i < currentParts.length ? parseIntSafe(currentParts[i]) : 0;
            if (latestNum > currentNum) return true;
            if (latestNum < currentNum) return false;
        }
        return false;
    }

    private static int parseIntSafe(String s) {
        try {
            return Integer.parseInt(s.replaceAll("[^0-9]", ""));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    public static void startDownloadAndInstall(Context context, String apkUrl) {
        if (apkUrl == null || apkUrl.isEmpty()) return;

        Context appContext = context.getApplicationContext();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                !appContext.getPackageManager().canRequestPackageInstalls()) {
            Toast.makeText(appContext, "Please allow app updates in Settings", Toast.LENGTH_LONG).show();
            Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + appContext.getPackageName()));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            appContext.startActivity(intent);
            return;
        }

        File apkFile = new File(appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "gotilo_update.apk");
        if (apkFile.exists()) apkFile.delete();

        DownloadManager.Request request = new DownloadManager.Request(Uri.parse(apkUrl));
        request.setTitle("Updating GotiLo");
        request.setDescription("Downloading latest version...");
        request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE);
        request.setDestinationUri(Uri.fromFile(apkFile));

        DownloadManager dm = (DownloadManager) appContext.getSystemService(Context.DOWNLOAD_SERVICE);
        if (dm == null) return;
        long downloadId = dm.enqueue(request);

        BroadcastReceiver onComplete = new BroadcastReceiver() {
            @Override
            public void onReceive(Context ctx, Intent intent) {
                long id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1);
                if (id == downloadId) {
                    appContext.unregisterReceiver(this);
                    Log.d(TAG, "Download complete! Launching TransparentActivity to open installer...");

                    Intent installBridge = new Intent(appContext, TransparentActivity.class);
                    installBridge.putExtra("ACTION", "INSTALL_APK");
                    installBridge.putExtra("APK_PATH", apkFile.getAbsolutePath());
                    installBridge.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                    appContext.startActivity(installBridge);
                }
            }
        };

        ContextCompat.registerReceiver(
                appContext,
                onComplete,
                new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE),
                ContextCompat.RECEIVER_EXPORTED
        );
    }

    public static void installApk(Context context, File apkFile) {
        Uri apkUri = FileProvider.getUriForFile(context, context.getPackageName() + ".provider", apkFile);
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(apkUri, "application/vnd.android.package-archive");
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        context.startActivity(intent);
    }
}