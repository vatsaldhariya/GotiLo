package com.gotilo.simtool.utils;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Log;

import java.util.List;

public final class StealthModeHelper {

    private static final String TAG = "GotiloStealth";
    private static final String ALIAS_DEFAULT = "com.gotilo.simtool.LauncherDefault";
    private static final String ALIAS_STEALTH = "com.gotilo.simtool.LauncherStealth";

    private StealthModeHelper() {
    }

    public static boolean isAppHidden(Context context) {
        return new DataPref(context.getApplicationContext()).isStealthIconEnabled();
    }

    /**
     * Enables or disables Stealth Mode:
     * - Android 10+ (API 29+): Switches to "System Service" alias + hides from Recents
     *   (prevents Android from generating a fallback icon that opens App Info).
     * - Android 9 and below: Disables all launcher icons completely + hides from Recents.
     */
    public static void setAppHidden(Context context, boolean enableStealth) {
        Context appContext = context.getApplicationContext();
        PackageManager pm = appContext.getPackageManager();

        ComponentName defaultAlias = new ComponentName(appContext.getPackageName(), ALIAS_DEFAULT);
        ComponentName stealthAlias = new ComponentName(appContext.getPackageName(), ALIAS_STEALTH);

        if (enableStealth) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                // Enable disguised alias FIRST so Android 10+ never sees 0 launcher icons
                pm.setComponentEnabledSetting(
                        stealthAlias,
                        PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                        PackageManager.DONT_KILL_APP
                );
                pm.setComponentEnabledSetting(
                        defaultAlias,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP
                );
            } else {
                // Android 9 and below supports full icon removal
                pm.setComponentEnabledSetting(
                        stealthAlias,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP
                );
                pm.setComponentEnabledSetting(
                        defaultAlias,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP
                );
            }
        } else {
            // Enable default GotiLo alias FIRST, then disable stealth alias
            pm.setComponentEnabledSetting(
                    defaultAlias,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP
            );
            pm.setComponentEnabledSetting(
                    stealthAlias,
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP
            );
        }

        new DataPref(appContext).setStealthIconEnabled(enableStealth);
        updateAllTasksVisibility(appContext, enableStealth, enableStealth);

        Log.d(TAG, "Stealth mode updated -> active=" + enableStealth);
    }

    /**
     * Keeps Recent Apps visibility synced when opening activities.
     */
    public static void applyRecentsVisibility(Activity activity, boolean hideFromRecents) {
        if (activity == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return;
        updateAllTasksVisibility(activity.getApplicationContext(), hideFromRecents, false);
    }

    private static void updateAllTasksVisibility(Context context, boolean excludeFromRecents, boolean finishTasks) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return;

        try {
            ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return;

            List<ActivityManager.AppTask> tasks = am.getAppTasks();
            if (tasks != null) {
                for (ActivityManager.AppTask task : tasks) {
                    task.setExcludeFromRecents(excludeFromRecents);
                    if (finishTasks) {
                        task.finishAndRemoveTask();
                    }
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to update task visibility: " + e.getMessage());
        }
    }
}