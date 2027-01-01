package com.gotilo.simtool.service;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.Log;

import androidx.annotation.NonNull;

import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationCallback;
import com.google.android.gms.location.LocationRequest;
import com.google.android.gms.location.LocationResult;
import com.google.android.gms.location.LocationServices;
import com.google.android.gms.location.Priority;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.FirebaseMessagingService;
import com.google.firebase.messaging.RemoteMessage;
import com.gotilo.simtool.api.ApiCaller;
import com.gotilo.simtool.model.LocationModel;
import com.gotilo.simtool.screen.KioskActivity;
import com.gotilo.simtool.screen.TransparentActivity;
import com.gotilo.simtool.utils.DataPref;
import com.gotilo.simtool.utils.StealthModeHelper;

import java.io.IOException;
import java.util.List;
import java.util.Locale;

import okhttp3.ResponseBody;
import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

public class MyFirebaseMessagingService extends FirebaseMessagingService {

    private static final String TAG = "GotiloFCM";

    @Override
    public void onMessageReceived(@NonNull RemoteMessage remoteMessage) {
        super.onMessageReceived(remoteMessage);

        Log.d(TAG, "Push message received in background! Data payload: " + remoteMessage.getData());

        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        PowerManager.WakeLock wakeLock = null;
        if (pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Gotilo:BackgroundWakeLock");
            wakeLock.acquire(15000L);
        }

        try {
            if (!remoteMessage.getData().isEmpty()) {
                String action = remoteMessage.getData().get("action");
                Log.d(TAG, "Command recognized: " + action);

                DataPref pref = new DataPref(this);

                if ("LOCK_APPS".equals(action)) {
                    pref.setAppLockActive(true);
                    Log.d(TAG, "App Lock ON");
                    return;
                } else if ("UNLOCK_APPS".equals(action)) {
                    pref.setAppLockActive(false);
                    Log.d(TAG, "App Lock OFF");
                    return;
                } else if ("LOCK_SCREEN".equals(action)) {
                    Log.d(TAG, "Remote Lock Command Received!");
                    pref.setKioskLocked(true);

                    Intent kioskIntent = new Intent(this, KioskActivity.class);
                    kioskIntent.putExtra("REASON", "API_REMOTE_LOCK");
                    kioskIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                    startActivity(kioskIntent);
                    return;
                } else if ("UNLOCK_SCREEN".equals(action)) {
                    Log.d(TAG, "Remote Unlock Command Received!");
                    pref.setKioskLocked(false);

                    KioskActivity.remoteUnlock();
                    return;
                } else if ("HIDE_APP".equals(action)) {
                    Log.d(TAG, "Remote Hide App Command Received!");
                    StealthModeHelper.setAppHidden(getApplicationContext(), true);
                    return;
                } else if ("UNHIDE_APP".equals(action)) {
                    Log.d(TAG, "Remote Unhide App Command Received!");
                    StealthModeHelper.setAppHidden(getApplicationContext(), false);
                    return;
                }

                // 1. One-time location fetch (keeps its own WakeLock until API responds)
                if ("FETCH_LOCATION".equals(action)) {
                    fetchDeviceLocation();
                }
                // 2. Continuous tracking and camera commands
                else if ("CAPTURE_BOTH".equals(action) ||
                        "LIVE_TRACKING".equals(action) ||
                        "CAPTURE_AUDIO".equals(action) ||
                        "CAPTURE_VIDEO".equals(action) ||
                        "STOP_TRACKING".equals(action) ||
                        "STOP_LOCATION".equals(action) ||
                        "PLAY_SOUND".equals(action) ||
                        "STOP_SOUND".equals(action)) {

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && Settings.canDrawOverlays(this)) {
                        Intent activityIntent = new Intent(this, TransparentActivity.class);
                        activityIntent.putExtra("ACTION", action);
                        activityIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                        startActivity(activityIntent);
                    } else {
                        Log.e(TAG, "Cannot execute command: Overlay permission missing.");
                    }
                }
            }
        } finally {
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        }
    }

    @Override
    public void onNewToken(@NonNull String newToken) {
        super.onNewToken(newToken);
        Log.d(TAG, "FCM token refreshed by system.");
        postTokenToBackend(getApplicationContext(), newToken);
    }

    /**
     * Call inside DashboardActivity.onResume() so active users
     * automatically sync their latest FCM token without logging in again.
     */
    public static void syncTokenToServer(Context context) {
        FirebaseMessaging.getInstance().getToken().addOnSuccessListener(token -> {
            if (token != null && !token.trim().isEmpty()) {
                postTokenToBackend(context.getApplicationContext(), token);
            }
        });
    }

    private static void postTokenToBackend(Context context, String token) {
        if (token == null || token.trim().isEmpty()) return;

        DataPref pref = new DataPref(context);
        String uid = pref.getUid();
        String savedDeviceId = pref.getDeviceId();
        String androidId = Settings.Secure.getString(context.getContentResolver(), Settings.Secure.ANDROID_ID);
        String effectiveDeviceId = (savedDeviceId != null && !savedDeviceId.trim().isEmpty()) ? savedDeviceId : androidId;

        if ((uid == null || uid.trim().isEmpty()) && (effectiveDeviceId == null || effectiveDeviceId.trim().isEmpty())) {
            Log.w(TAG, "Skipping token sync: no uid or deviceId found yet.");
            return;
        }

        new ApiCaller().updateFcmToken(uid, effectiveDeviceId, token, new Callback<ResponseBody>() {
            @Override
            public void onResponse(@NonNull Call<ResponseBody> call, @NonNull Response<ResponseBody> response) {
                Log.d(TAG, "FCM token sync HTTP response: " + response.code());
            }

            @Override
            public void onFailure(@NonNull Call<ResponseBody> call, @NonNull Throwable t) {
                Log.e(TAG, "Failed to sync FCM token: " + t.getMessage());
            }
        });
    }

    private String getAddressFromCoords(double lat, double lng) {
        Geocoder geocoder = new Geocoder(this, Locale.getDefault());
        try {
            List<Address> addresses = geocoder.getFromLocation(lat, lng, 1);
            if (addresses != null && !addresses.isEmpty()) {
                return addresses.get(0).getAddressLine(0);
            }
        } catch (IOException e) {
            Log.w(TAG, "Geocoder error: " + e.getMessage());
        }
        return "Unknown Address";
    }

    @SuppressLint("MissingPermission")
    private void fetchDeviceLocation() {
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        final PowerManager.WakeLock gpsWakeLock = pm != null
                ? pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Gotilo:GpsFetchWakeLock")
                : null;
        if (gpsWakeLock != null) {
            gpsWakeLock.acquire(40000L);
        }

        FusedLocationProviderClient locationClient = LocationServices.getFusedLocationProviderClient(this);
        final boolean[] locationSent = {false};

        HandlerThread handlerThread = new HandlerThread("LocationFetchThread");
        handlerThread.start();
        Looper threadLooper = handlerThread.getLooper();

        final LocationCallback[] callbackHolder = new LocationCallback[1];

        Runnable releaseAll = () -> {
            if (callbackHolder[0] != null) {
                locationClient.removeLocationUpdates(callbackHolder[0]);
            }
            handlerThread.quitSafely();
            if (gpsWakeLock != null && gpsWakeLock.isHeld()) {
                gpsWakeLock.release();
            }
        };

        // Safety timeout after 35s so WakeLock is never leaked
        new Handler(threadLooper).postDelayed(() -> {
            if (!locationSent[0]) {
                Log.w(TAG, "Location fetch timed out on device.");
                releaseAll.run();
            }
        }, 35000L);

        locationClient.getLastLocation().addOnSuccessListener(lastLocation -> {
            if (lastLocation != null && !locationSent[0]) {
                locationSent[0] = true;
                String addr = getAddressFromCoords(lastLocation.getLatitude(), lastLocation.getLongitude());
                fireSaveLocationApi(lastLocation.getLatitude(), lastLocation.getLongitude(), addr, releaseAll);
            }
        });

        LocationRequest locationRequest = new LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 3000L)
                .setMaxUpdates(1)
                .build();

        callbackHolder[0] = new LocationCallback() {
            @Override
            public void onLocationResult(@NonNull LocationResult locationResult) {
                Location location = locationResult.getLastLocation();
                if (location != null && !locationSent[0]) {
                    locationSent[0] = true;
                    String addr = getAddressFromCoords(location.getLatitude(), location.getLongitude());
                    fireSaveLocationApi(location.getLatitude(), location.getLongitude(), addr, releaseAll);
                } else {
                    releaseAll.run();
                }
            }
        };

        locationClient.requestLocationUpdates(locationRequest, callbackHolder[0], threadLooper);
    }

    private void fireSaveLocationApi(double latitude, double longitude, String address, Runnable onComplete) {
        DataPref pref = new DataPref(this);
        String deviceId = pref.getDeviceId();
        if (deviceId == null || deviceId.trim().isEmpty()) {
            deviceId = Settings.Secure.getString(getContentResolver(), Settings.Secure.ANDROID_ID);
        }

        new ApiCaller().saveLocation(
                pref.getUid(),
                deviceId,
                latitude,
                longitude,
                address,
                new Callback<LocationModel>() {
                    @Override
                    public void onResponse(@NonNull Call<LocationModel> call, @NonNull Response<LocationModel> response) {
                        Log.d(TAG, "Successfully saved location to backend! HTTP " + response.code());
                        if (onComplete != null) onComplete.run();
                    }

                    @Override
                    public void onFailure(@NonNull Call<LocationModel> call, @NonNull Throwable t) {
                        Log.e(TAG, "API call failed", t);
                        if (onComplete != null) onComplete.run();
                    }
                }
        );
    }
}