package com.gotilo.simtool.utils;

import android.content.Context;
import android.content.SharedPreferences;
import android.location.Location;

import java.util.HashSet;
import java.util.Set;

public class DataPref {

    private static final String PREF_NAME = "GotiloDataPref";

    // User & Session Keys
    private static final String KEY_UID = "USER_UID";
    private static final String KEY_USER_NAME = "USER_NAME";
    private static final String KEY_USER_EMAIL = "USER_EMAIL";
    private static final String KEY_FCM_TOKEN = "FCM_TOKEN";
    private static final String KEY_DEVICE_ID = "DEVICE_ID";
    private static final String KEY_PASSWORD_PRIVATIZED = "is_password_privatized";
    private static final String KEY_EXPIRES_AT = "expires_at";

    // MPIN & Stealth Keys
    private static final String KEY_MPIN_HASH = "USER_MPIN_HASH";
    private static final String KEY_HAS_MPIN = "HAS_MPIN";
    private static final String KEY_STEALTH_ICON_ENABLED = "STEALTH_ICON_ENABLED";

    // Security & Lock Keys
    private static final String KEY_IS_KIOSK_LOCKED = "IS_KIOSK_LOCKED";
    private static final String KEY_APP_LOCK_ACTIVE = "app_lock_active";
    private static final String KEY_BLOCKED_APPS = "blocked_apps";
    private static final String KEY_SIREN_ACTIVE = "SIREN_ACTIVE";
    private static final String KEY_PENDING_RECOVERY = "PENDING_RECOVERY";

    // Location & SIM Keys
    private static final String KEY_BASE_LAT = "BASE_LAT";
    private static final String KEY_BASE_LNG = "BASE_LNG";
    private static final String KEY_LAST_SIM_ID = "LAST_SIM_ID";

    // Power Menu Calibration Keys
    private static final String KEY_CALIBRATING_POWER_MENU = "is_calibrating_power_menu";
    private static final String KEY_POWER_MENU_PACKAGE = "power_menu_package";
    private static final String KEY_POWER_MENU_CLASS = "power_menu_class";
    private static final String KEY_POWER_MENU_CALIBRATED = "is_power_menu_calibrated";

    // Power-Loss & Battery Alert Keys
    private static final String KEY_POWER_SESSION_ACTIVE = "POWER_SESSION_ACTIVE";
    private static final String KEY_CLEAN_SHUTDOWN = "CLEAN_SHUTDOWN";
    private static final String KEY_UNAUTHORIZED_SHUTDOWN = "UNAUTHORIZED_SHUTDOWN";
    private static final String KEY_LAST_BATTERY_LEVEL = "LAST_BATTERY_LEVEL";
    private static final String KEY_LAST_ALIVE_TIME = "LAST_ALIVE_TIME";
    private static final String KEY_LAST_BOOT_COUNT = "LAST_BOOT_COUNT";
    private static final String KEY_PENDING_POWER_LOG_REASON = "PENDING_POWER_LOG_REASON";
    private static final String KEY_PENDING_POWER_LOG_TIME = "PENDING_POWER_LOG_TIME";
    private static final String KEY_LOW_BATTERY_ALERT_SENT = "LOW_BATTERY_ALERT_SENT";
    private static final String KEY_LOW_BATTERY_ALERT_ENABLED = "LOW_BATTERY_ALERT_ENABLED";

    // Theft Alarm Keys
    private static final String KEY_SNATCH_ALARM_ENABLED = "SNATCH_ALARM_ENABLED";
    private static final String KEY_POCKET_ALARM_ENABLED = "POCKET_ALARM_ENABLED";
    private static final String KEY_CHARGER_PULL_ALARM_ENABLED = "CHARGER_PULL_ALARM_ENABLED";
    private final Context appContext;
    private final SharedPreferences sharedPreferences;

    public DataPref(Context context) {
        this.appContext = context.getApplicationContext();
        this.sharedPreferences = appContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    // ==========================================
    // USER, DEVICE & LICENSE SESSION
    // ==========================================
    public void saveName(String name) {
        sharedPreferences.edit().putString(KEY_USER_NAME, name).apply();
    }

    public String getName() {
        return sharedPreferences.getString(KEY_USER_NAME, "User");
    }

    public void saveEmail(String email) {
        sharedPreferences.edit().putString(KEY_USER_EMAIL, email).apply();
    }

    public String getEmail() {
        return sharedPreferences.getString(KEY_USER_EMAIL, "");
    }

    public void saveFcmToken(String token) {
        sharedPreferences.edit().putString(KEY_FCM_TOKEN, token).apply();
    }

    public void saveDeviceId(String deviceId) {
        sharedPreferences.edit().putString(KEY_DEVICE_ID, deviceId).apply();
        DirectBootStorage.syncFromDataPref(appContext, this);
    }

    public String getDeviceId() {
        return sharedPreferences.getString(KEY_DEVICE_ID, null);
    }

    public void saveUid(String uid) {
        sharedPreferences.edit().putString(KEY_UID, uid).apply();
        DirectBootStorage.syncFromDataPref(appContext, this);
    }

    public String getUid() {
        return sharedPreferences.getString(KEY_UID, null);
    }

    public void setPasswordPrivatized(boolean isDone) {
        sharedPreferences.edit().putBoolean(KEY_PASSWORD_PRIVATIZED, isDone).apply();
    }

    public boolean isPasswordPrivatized() {
        return sharedPreferences.getBoolean(KEY_PASSWORD_PRIVATIZED, false);
    }

    public void saveExpiresAt(long expiresAt) {
        sharedPreferences.edit().putLong(KEY_EXPIRES_AT, expiresAt).apply();
        DirectBootStorage.syncFromDataPref(appContext, this);
    }

    public long getExpiresAt() {
        return sharedPreferences.getLong(KEY_EXPIRES_AT, 0L);
    }

    public boolean isPlanExpired() {
        long expiresAt = getExpiresAt();
        return expiresAt > 0L && System.currentTimeMillis() > expiresAt;
    }
    public void clear() {
        sharedPreferences.edit().clear().apply();
        DirectBootStorage.clearSession(appContext);
    }

    // ==========================================
    // MPIN & STEALTH ICON
    // ==========================================
    public void saveMpinHash(String mpinHash) {
        sharedPreferences.edit()
                .putString(KEY_MPIN_HASH, mpinHash)
                .putBoolean(KEY_HAS_MPIN, mpinHash != null && !mpinHash.isEmpty())
                .apply();
    }

    public String getMpinHash() {
        return sharedPreferences.getString(KEY_MPIN_HASH, "");
    }

    public boolean hasMpin() {
        String hash = getMpinHash();
        return sharedPreferences.getBoolean(KEY_HAS_MPIN, false) && hash != null && !hash.isEmpty();
    }

    public void clearMpin() {
        sharedPreferences.edit()
                .remove(KEY_MPIN_HASH)
                .putBoolean(KEY_HAS_MPIN, false)
                .apply();
    }

    public void setStealthIconEnabled(boolean enabled) {
        sharedPreferences.edit().putBoolean(KEY_STEALTH_ICON_ENABLED, enabled).apply();
    }

    public boolean isStealthIconEnabled() {
        return sharedPreferences.getBoolean(KEY_STEALTH_ICON_ENABLED, false);
    }

    // ==========================================
    // SECURITY, KIOSK, APP LOCK & SIREN
    // ==========================================

    public void setKioskLocked(boolean isLocked) {
        sharedPreferences.edit().putBoolean(KEY_IS_KIOSK_LOCKED, isLocked).apply();
    }

    public boolean isKioskLocked() {
        return sharedPreferences.getBoolean(KEY_IS_KIOSK_LOCKED, false);
    }

    public void setAppLockActive(boolean isActive) {
        sharedPreferences.edit().putBoolean(KEY_APP_LOCK_ACTIVE, isActive).apply();
    }

    public boolean isAppLockActive() {
        return sharedPreferences.getBoolean(KEY_APP_LOCK_ACTIVE, false);
    }

    public void saveBlockedApps(Set<String> packageNames) {
        sharedPreferences.edit()
                .putStringSet(KEY_BLOCKED_APPS, packageNames != null ? new HashSet<>(packageNames) : new HashSet<>())
                .apply();
    }

    public Set<String> getBlockedApps() {
        Set<String> saved = sharedPreferences.getStringSet(KEY_BLOCKED_APPS, null);
        return saved != null ? new HashSet<>(saved) : new HashSet<>();
    }

    public void setSirenActive(boolean active) {
        sharedPreferences.edit().putBoolean(KEY_SIREN_ACTIVE, active).apply();
    }

    public boolean isSirenActive() {
        return sharedPreferences.getBoolean(KEY_SIREN_ACTIVE, false);
    }

    // ==========================================
    // LOCATION & SIM MONITORING
    // ==========================================
    public void saveBaselineLocation(double lat, double lng) {
        sharedPreferences.edit()
                .putString(KEY_BASE_LAT, String.valueOf(lat))
                .putString(KEY_BASE_LNG, String.valueOf(lng))
                .apply();
    }

    public Location getBaselineLocation() {
        String latStr = sharedPreferences.getString(KEY_BASE_LAT, null);
        String lngStr = sharedPreferences.getString(KEY_BASE_LNG, null);
        if (latStr != null && lngStr != null) {
            try {
                Location loc = new Location("baseline");
                loc.setLatitude(Double.parseDouble(latStr));
                loc.setLongitude(Double.parseDouble(lngStr));
                return loc;
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    public void saveLastSimId(String simId) {
        sharedPreferences.edit().putString(KEY_LAST_SIM_ID, simId).apply();
    }

    public String getLastSimId() {
        return sharedPreferences.getString(KEY_LAST_SIM_ID, "NONE");
    }

    // ==========================================
    // POWER MENU CALIBRATION
    // ==========================================
    public void setPowerMenuCalibrationActive(boolean active) {
        sharedPreferences.edit().putBoolean(KEY_CALIBRATING_POWER_MENU, active).apply();
    }

    public boolean isPowerMenuCalibrationActive() {
        return sharedPreferences.getBoolean(KEY_CALIBRATING_POWER_MENU, false);
    }

    public void savePowerMenuSignature(String packageName, String className) {
        sharedPreferences.edit()
                .putString(KEY_POWER_MENU_PACKAGE, packageName)
                .putString(KEY_POWER_MENU_CLASS, className)
                .putBoolean(KEY_POWER_MENU_CALIBRATED, true)
                .apply();
    }

    public String getPowerMenuPackage() {
        return sharedPreferences.getString(KEY_POWER_MENU_PACKAGE, "");
    }

    public String getPowerMenuClass() {
        return sharedPreferences.getString(KEY_POWER_MENU_CLASS, "");
    }

    // ==========================================
    // BATTERY-PULL & POWER-LOSS DETECTOR
    // ==========================================
    public void markPowerSessionActive(int batteryLevel) {
        sharedPreferences.edit()
                .putBoolean(KEY_POWER_SESSION_ACTIVE, true)
                .putBoolean(KEY_CLEAN_SHUTDOWN, false)
                .putBoolean(KEY_UNAUTHORIZED_SHUTDOWN, false)
                .putInt(KEY_LAST_BATTERY_LEVEL, batteryLevel)
                .putLong(KEY_LAST_ALIVE_TIME, System.currentTimeMillis())
                .apply();
    }

    public void updateLastBatteryLevel(int batteryLevel) {
        sharedPreferences.edit()
                .putInt(KEY_LAST_BATTERY_LEVEL, batteryLevel)
                .putLong(KEY_LAST_ALIVE_TIME, System.currentTimeMillis())
                .apply();
    }

    public void markCleanShutdown(boolean whileLocked, int batteryLevel) {
        // Synchronous commit() ensures flags flush before the device powers off
        sharedPreferences.edit()
                .putBoolean(KEY_CLEAN_SHUTDOWN, true)
                .putBoolean(KEY_UNAUTHORIZED_SHUTDOWN, whileLocked)
                .putInt(KEY_LAST_BATTERY_LEVEL, batteryLevel)
                .commit();
    }

    public boolean isPowerSessionActive() {
        return sharedPreferences.getBoolean(KEY_POWER_SESSION_ACTIVE, false);
    }

    public boolean wasCleanShutdown() {
        return sharedPreferences.getBoolean(KEY_CLEAN_SHUTDOWN, true);
    }

    public boolean wasUnauthorizedShutdown() {
        return sharedPreferences.getBoolean(KEY_UNAUTHORIZED_SHUTDOWN, false);
    }

    public int getLastBatteryLevel() {
        return sharedPreferences.getInt(KEY_LAST_BATTERY_LEVEL, -1);
    }

    public void setLastBootCount(int bootCount) {
        sharedPreferences.edit().putInt(KEY_LAST_BOOT_COUNT, bootCount).commit();
    }

    public int getLastBootCount() {
        return sharedPreferences.getInt(KEY_LAST_BOOT_COUNT, -1);
    }

    public void savePendingPowerLog(String reason, long timestamp) {
        sharedPreferences.edit()
                .putString(KEY_PENDING_POWER_LOG_REASON, reason)
                .putLong(KEY_PENDING_POWER_LOG_TIME, timestamp)
                .commit();
    }

    public String getPendingPowerLogReason() {
        return sharedPreferences.getString(KEY_PENDING_POWER_LOG_REASON, null);
    }

    public boolean hasPendingPowerLog() {
        String reason = getPendingPowerLogReason();
        return reason != null && !reason.isEmpty();
    }

    public void clearPendingPowerLog() {
        sharedPreferences.edit()
                .remove(KEY_PENDING_POWER_LOG_REASON)
                .remove(KEY_PENDING_POWER_LOG_TIME)
                .apply();
    }

    public void setLowBatteryAlertSent(boolean sent) {
        sharedPreferences.edit().putBoolean(KEY_LOW_BATTERY_ALERT_SENT, sent).apply();
    }

    public boolean isLowBatteryAlertSent() {
        return sharedPreferences.getBoolean(KEY_LOW_BATTERY_ALERT_SENT, false);
    }

    public void setLowBatteryAlertEnabled(boolean enabled) {
        sharedPreferences.edit().putBoolean(KEY_LOW_BATTERY_ALERT_ENABLED, enabled).apply();
    }

    public boolean isLowBatteryAlertEnabled() {
        return sharedPreferences.getBoolean(KEY_LOW_BATTERY_ALERT_ENABLED, true);
    }

    // ==========================================
    // THEFT ALARMS (SNATCH, POCKET & CHARGER)
    // ==========================================
    public void setSnatchAlarmEnabled(boolean enabled) {
        sharedPreferences.edit().putBoolean(KEY_SNATCH_ALARM_ENABLED, enabled).apply();
    }

    public boolean isSnatchAlarmEnabled() {
        return sharedPreferences.getBoolean(KEY_SNATCH_ALARM_ENABLED, false);
    }

    public void setPocketAlarmEnabled(boolean enabled) {
        sharedPreferences.edit().putBoolean(KEY_POCKET_ALARM_ENABLED, enabled).apply();
    }

    public boolean isPocketAlarmEnabled() {
        return sharedPreferences.getBoolean(KEY_POCKET_ALARM_ENABLED, false);
    }

    public void setChargerPullAlarmEnabled(boolean enabled) {
        sharedPreferences.edit().putBoolean(KEY_CHARGER_PULL_ALARM_ENABLED, enabled).apply();
    }

    public boolean isChargerPullAlarmEnabled() {
        return sharedPreferences.getBoolean(KEY_CHARGER_PULL_ALARM_ENABLED, false);
    }

    public boolean isAnyMotionAlarmEnabled() {
        return isSnatchAlarmEnabled() || isPocketAlarmEnabled() || isChargerPullAlarmEnabled();
    }
}