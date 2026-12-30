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
import android.database.Cursor;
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

    // Tracks which GitHub release was downloaded & installed so it never loops
    private static final String KEY_PENDING_RELEASE_ID = "pending_release_id";
    private static final String KEY_PENDING_TAG = "pending_tag";
    private static final String KEY_PENDING_BASE_CODE = "pending_base_code";
    private static final String KEY_INSTALLED_RELEASE_ID = "installed_release_id";
    private static final String KEY_INSTALLED_TAG = "installed_tag";

    // Cooldown so multiple background triggers don't spam the update prompt
    private static final String KEY_LAST_PROMPT_TIME = "last_prompt_time";
    private static final String KEY_LAST_PROMPT_RELEASE_ID = "last_prompt_release_id";
    private static final long PROMPT_COOLDOWN_MS = 6L * 60L * 60L * 1000L; // 6 hours
    private static final long DOWNLOAD_LOCK_TIMEOUT_MS = 10L * 60L * 1000L; // 10 minutes

    private static volatile boolean isChecking = false;
    private static volatile boolean isDownloading = false;
    private static volatile long downloadStartedAt = 0L;

    public static void showIfUpdated(Activity activity) {
        try {
            PackageInfo pInfo = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0);
            long currentCode = getVersionCode(pInfo);
            String currentName = pInfo.versionName != null ? pInfo.versionName : "1.0";

            reconcileInstalledRelease(activity.getApplicationContext(), currentCode);

            SharedPreferences prefs = activity.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
            long lastCode = prefs.getLong(KEY_LAST_VERSION_CODE, -1L);

            if (lastCode == -1L) {
                prefs.edit().putLong(KEY_LAST_VERSION_CODE, currentCode).commit();
                return;
            }

            if (currentCode > lastCode) {
                prefs.edit().putLong(KEY_LAST_VERSION_CODE, currentCode).commit();

                String savedNotes = prefs.getString(KEY_NOTES_PREFIX + currentName,
                        "• Anti-theft shields & background sync optimized\n• Bug fixes and performance improvements");

                showAppUpdatedDialog(activity, currentName, currentCode, savedNotes);
            }
        } catch (Exception e) {
            Log.e(TAG, "Error checking post-update status: " + e.getMessage(), e);
        }
    }

    /**
     * If versionCode increased after we launched an update for a GitHub release,
     * mark that release ID and tag as permanently installed.
     */
    private static void reconcileInstalledRelease(Context appContext, long currentCode) {
        SharedPreferences prefs = appContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        long pendingReleaseId = prefs.getLong(KEY_PENDING_RELEASE_ID, -1L);
        long pendingBaseCode = prefs.getLong(KEY_PENDING_BASE_CODE, -1L);
        String pendingTag = prefs.getString(KEY_PENDING_TAG, "");

        if (pendingReleaseId != -1L && pendingBaseCode != -1L && currentCode > pendingBaseCode) {
            prefs.edit()
                    .putLong(KEY_INSTALLED_RELEASE_ID, pendingReleaseId)
                    .putString(KEY_INSTALLED_TAG, pendingTag)
                    .remove(KEY_PENDING_RELEASE_ID)
                    .remove(KEY_PENDING_TAG)
                    .remove(KEY_PENDING_BASE_CODE)
                    .apply();
            Log.d(TAG, "Marked release " + pendingTag + " (ID " + pendingReleaseId + ") as installed.");
        }
    }

    private static long getVersionCode(PackageInfo pInfo) {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                ? pInfo.getLongVersionCode()
                : pInfo.versionCode;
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
        checkForUpdate(context, false);
    }

    // Pass force = true only for an explicit "Check for Updates" button
    public static void checkForUpdate(Context context, boolean force) {
        new Thread(() -> checkForUpdateSync(context, force)).start();
    }

    // Use this from UpdateCheckWorker (already runs on a background thread)
    public static void checkForUpdateSync(Context context) {
        checkForUpdateSync(context, false);
    }

    public static void checkForUpdateSync(Context context, boolean force) {
        if (isChecking) {
            Log.d(TAG, "Update check already in progress, skipping duplicate call.");
            return;
        }
        if (isDownloading && (System.currentTimeMillis() - downloadStartedAt) < DOWNLOAD_LOCK_TIMEOUT_MS) {
            Log.d(TAG, "APK download already in progress, skipping check.");
            return;
        }
        isChecking = true;

        Context appContext = context.getApplicationContext();
        HttpURLConnection conn = null;
        Log.d(TAG, "checkForUpdate started silently");

        try {
            PackageInfo pInfo = appContext.getPackageManager().getPackageInfo(appContext.getPackageName(), 0);
            long currentCode = getVersionCode(pInfo);
            String currentVersion = pInfo.versionName != null ? pInfo.versionName.trim() : "0.0";

            reconcileInstalledRelease(appContext, currentCode);

            URL url = new URL(GITHUB_API_URL);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            conn.setRequestProperty("User-Agent", "GotiLo-Android-App");

            int responseCode = conn.getResponseCode();
            Log.d(TAG, "GitHub API Response Code: " + responseCode);
            if (responseCode != 200) return;

            StringBuilder sb = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) sb.append(line);
            }

            JSONObject release = new JSONObject(sb.toString());
            long releaseId = release.optLong("id", -1L);
            String latestTag = release.getString("tag_name").replaceFirst("^[vV]", "").trim();
            String releaseBody = release.optString("body", "").trim();

            SharedPreferences prefs = appContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
            long installedReleaseId = prefs.getLong(KEY_INSTALLED_RELEASE_ID, -1L);
            String installedTag = prefs.getString(KEY_INSTALLED_TAG, "");

            Log.d(TAG, "Installed: " + currentVersion + " (Build " + currentCode + ") | GitHub Latest: "
                    + latestTag + " (ID " + releaseId + ")");

            // 1. Stop immediately if this exact GitHub release was already installed
            if ((releaseId > 0 && releaseId == installedReleaseId)
                    || (!installedTag.isEmpty() && latestTag.equalsIgnoreCase(installedTag))) {
                Log.d(TAG, "Latest GitHub release is already installed. Skipping update.");
                return;
            }

            // 2. Standard semantic version comparison
            if (!isNewerVersion(latestTag, currentVersion)) {
                Log.d(TAG, "App is already up to date.");
                return;
            }

            // 3. Apply cooldown so background services/workers don't re-prompt repeatedly
            if (!force) {
                long lastPromptTime = prefs.getLong(KEY_LAST_PROMPT_TIME, 0L);
                long lastPromptReleaseId = prefs.getLong(KEY_LAST_PROMPT_RELEASE_ID, -1L);
                if (releaseId == lastPromptReleaseId
                        && (System.currentTimeMillis() - lastPromptTime) < PROMPT_COOLDOWN_MS) {
                    Log.d(TAG, "Update prompt recently shown for release ID " + releaseId + ". Cooldown active.");
                    return;
                }
            }

            SharedPreferences.Editor editor = prefs.edit()
                    .putLong(KEY_PENDING_RELEASE_ID, releaseId)
                    .putString(KEY_PENDING_TAG, latestTag)
                    .putLong(KEY_PENDING_BASE_CODE, currentCode)
                    .putLong(KEY_LAST_PROMPT_TIME, System.currentTimeMillis())
                    .putLong(KEY_LAST_PROMPT_RELEASE_ID, releaseId);

            if (!releaseBody.isEmpty()) {
                editor.putString(KEY_NOTES_PREFIX + latestTag, releaseBody);
            }
            editor.apply();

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
        } catch (Exception e) {
            Log.e(TAG, "Update check failed: " + e.getMessage(), e);
        } finally {
            if (conn != null) conn.disconnect();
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
            String digits = s.replaceAll("[^0-9]", "");
            return digits.isEmpty() ? 0 : Integer.parseInt(digits);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    public static void startDownloadAndInstall(Context context, String apkUrl) {
        if (apkUrl == null || apkUrl.isEmpty()) return;

        if (isDownloading && (System.currentTimeMillis() - downloadStartedAt) < DOWNLOAD_LOCK_TIMEOUT_MS) {
            Log.d(TAG, "Download already active, ignoring duplicate request.");
            return;
        }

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

        isDownloading = true;
        downloadStartedAt = System.currentTimeMillis();
        long downloadId = dm.enqueue(request);

        BroadcastReceiver onComplete = new BroadcastReceiver() {
            @Override
            public void onReceive(Context ctx, Intent intent) {
                long id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1);
                if (id != downloadId) return;

                try {
                    appContext.unregisterReceiver(this);
                } catch (IllegalArgumentException ignored) {}

                isDownloading = false;

                boolean succeeded = false;
                DownloadManager.Query query = new DownloadManager.Query().setFilterById(downloadId);
                try (Cursor cursor = dm.query(query)) {
                    if (cursor != null && cursor.moveToFirst()) {
                        int statusIdx = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS);
                        int status = statusIdx >= 0 ? cursor.getInt(statusIdx) : -1;
                        succeeded = (status == DownloadManager.STATUS_SUCCESSFUL);
                    }
                } catch (Exception e) {
                    Log.e(TAG, "Error checking download status: " + e.getMessage());
                }

                if (!succeeded || !apkFile.exists()) {
                    Log.e(TAG, "Update APK download failed or file missing.");
                    return;
                }

                Log.d(TAG, "Download complete! Launching TransparentActivity to open installer...");
                Intent installBridge = new Intent(appContext, TransparentActivity.class);
                installBridge.putExtra("ACTION", "INSTALL_APK");
                installBridge.putExtra("APK_PATH", apkFile.getAbsolutePath());
                installBridge.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                appContext.startActivity(installBridge);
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