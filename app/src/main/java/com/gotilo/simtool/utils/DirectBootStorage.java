package com.gotilo.simtool.utils;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.UserManager;

public final class DirectBootStorage {

    private static final String PREF_DE_NAME = "GotiloDirectBootPref";

    private static final String KEY_UID = "DE_UID";
    private static final String KEY_DEVICE_ID = "DE_DEVICE_ID";
    private static final String KEY_EXPIRES_AT = "DE_EXPIRES_AT";
    private static final String KEY_PENDING_STEP2 = "DE_PENDING_STEP2_RECOVERY";
    private static final String KEY_STEP1_BOOT_TIME = "DE_STEP1_BOOT_TIME";
    private static final String KEY_STEP1_SENT = "DE_STEP1_SENT";
    private static final String KEY_LAST_STEP1_BOOT = "DE_LAST_STEP1_BOOT";
    private static final String KEY_LAST_STEP2_BOOT = "DE_LAST_STEP2_BOOT";

    private DirectBootStorage() {
    }

    public static boolean isUserUnlocked(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            return true;
        }
        UserManager um = (UserManager) context.getSystemService(Context.USER_SERVICE);
        return um == null || um.isUserUnlocked();
    }

    private static SharedPreferences getPrefs(Context context) {
        Context appContext = context.getApplicationContext();
        Context storageContext = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N)
                ? appContext.createDeviceProtectedStorageContext()
                : appContext;
        return storageContext.getSharedPreferences(PREF_DE_NAME, Context.MODE_PRIVATE);
    }

    /**
     * Mirrors essential session fields from DataPref into Device-Protected storage.
     * Call only when user storage is unlocked.
     */
    public static void syncFromDataPref(Context context, DataPref pref) {
        if (!isUserUnlocked(context) || pref == null) return;
        getPrefs(context).edit()
                .putString(KEY_UID, pref.getUid() != null ? pref.getUid() : "")
                .putString(KEY_DEVICE_ID, pref.getDeviceId() != null ? pref.getDeviceId() : "")
                .putLong(KEY_EXPIRES_AT, pref.getExpiresAt())
                .apply();
    }

    public static void clearSession(Context context) {
        getPrefs(context).edit()
                .remove(KEY_UID)
                .remove(KEY_DEVICE_ID)
                .remove(KEY_EXPIRES_AT)
                .putBoolean(KEY_PENDING_STEP2, false)
                .apply();
    }

    public static String getUid(Context context) {
        return getPrefs(context).getString(KEY_UID, "");
    }

    public static String getDeviceId(Context context) {
        return getPrefs(context).getString(KEY_DEVICE_ID, "");
    }

    public static boolean isPlanExpired(Context context) {
        long expiresAt = getPrefs(context).getLong(KEY_EXPIRES_AT, 0L);
        return expiresAt > 0L && System.currentTimeMillis() > expiresAt;
    }

    public static boolean hasActiveAccount(Context context) {
        String uid = getUid(context);
        String deviceId = getDeviceId(context);
        return !isPlanExpired(context)
                && uid != null && !uid.isEmpty()
                && deviceId != null && !deviceId.isEmpty();
    }

    // ---- Step 1 / Step 2 Coordination Flags ----

    public static void markStep1Triggered(Context context, long bootTime, boolean alertSent) {
        getPrefs(context).edit()
                .putBoolean(KEY_PENDING_STEP2, true)
                .putLong(KEY_STEP1_BOOT_TIME, bootTime)
                .putBoolean(KEY_STEP1_SENT, alertSent)
                .putLong(KEY_LAST_STEP1_BOOT, bootTime)
                .commit();
    }

    public static void updateStep1Sent(Context context, boolean alertSent) {
        getPrefs(context).edit().putBoolean(KEY_STEP1_SENT, alertSent).commit();
    }

    public static boolean wasStep1Sent(Context context) {
        return getPrefs(context).getBoolean(KEY_STEP1_SENT, false);
    }

    public static boolean isStep2Pending(Context context) {
        return getPrefs(context).getBoolean(KEY_PENDING_STEP2, false);
    }

    public static void clearStep2Pending(Context context) {
        getPrefs(context).edit()
                .putBoolean(KEY_PENDING_STEP2, false)
                .putBoolean(KEY_STEP1_SENT, false)
                .apply();
    }

    public static long getLastStep1BootTime(Context context) {
        return getPrefs(context).getLong(KEY_LAST_STEP1_BOOT, 0L);
    }

    public static long getLastStep2BootTime(Context context) {
        return getPrefs(context).getLong(KEY_LAST_STEP2_BOOT, 0L);
    }

    public static void setLastStep2BootTime(Context context, long bootTime) {
        getPrefs(context).edit().putLong(KEY_LAST_STEP2_BOOT, bootTime).apply();
    }
}