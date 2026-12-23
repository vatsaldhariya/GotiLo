package com.gotilo.simtool.service;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.location.Location;
import android.os.Build;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationCallback;
import com.google.android.gms.location.LocationRequest;
import com.google.android.gms.location.LocationResult;
import com.google.android.gms.location.LocationServices;
import com.google.android.gms.location.Priority;
import com.google.firebase.database.DatabaseReference;
import com.google.firebase.database.FirebaseDatabase;
import com.gotilo.simtool.R;
import com.gotilo.simtool.utils.DataPref;
import com.gotilo.simtool.utils.IndoorLocationHelper;

import java.util.HashMap;
import java.util.Map;

public class LiveTrackingService extends Service {

    private static final String TAG = "LiveTracking";
    public static final String CHANNEL_ID = "LiveTrackingChannel";
    private static final int NOTIFICATION_ID = 102;
    private static final long INDOOR_REFRESH_INTERVAL_MS = 15_000L;

    private FusedLocationProviderClient fusedLocationClient;
    private LocationCallback locationCallback;
    private DatabaseReference liveRef;
    private boolean isTracking = false;

    // Smart Throttle Variables
    private Location baselineLocation;
    private long lastDbWriteTime = 0L;
    private long lastIndoorRefreshTime = 0L;
    private boolean isRefreshingIndoor = false;
    private IndoorLocationHelper.IndoorLocationResult cachedIndoorInfo = null;
    private DataPref dataPref;

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this);
        dataPref = new DataPref(this);

        // Load the last saved baseline if the service restarted
        baselineLocation = dataPref.getBaselineLocation();

        locationCallback = new LocationCallback() {
            @Override
            public void onLocationResult(@NonNull LocationResult locationResult) {
                Location currentLocation = locationResult.getLastLocation();
                if (currentLocation != null) {
                    handleSmartUpload(currentLocation);
                }
            }
        };
    }

    private void handleSmartUpload(Location currentLocation) {
        long currentTime = System.currentTimeMillis();
        long timeSinceLastWrite = currentTime - lastDbWriteTime;

        // First upload: establish baseline and immediately enrich with Indoor Location
        if (baselineLocation == null) {
            baselineLocation = currentLocation;
            dataPref.saveBaselineLocation(currentLocation.getLatitude(), currentLocation.getLongitude());

            Log.d(TAG, "New Baseline Established. Initial Indoor + GPS Upload.");
            lastDbWriteTime = currentTime;
            uploadWithIndoorContext(currentLocation, true);
            return;
        }

        float distanceInMeters = currentLocation.distanceTo(baselineLocation);

        if (distanceInMeters > 20f) {
            // FAST MODE: Phone moved more than 20 meters -> upload every 1 second
            if (timeSinceLastWrite >= 1000L) {
                Log.d(TAG, "Target Moving (" + Math.round(distanceInMeters) + "m). Uploading 1s interval.");
                baselineLocation = currentLocation;
                dataPref.saveBaselineLocation(currentLocation.getLatitude(), currentLocation.getLongitude());
                lastDbWriteTime = currentTime;

                boolean refreshIndoor = (currentTime - lastIndoorRefreshTime) >= INDOOR_REFRESH_INTERVAL_MS;
                uploadWithIndoorContext(currentLocation, refreshIndoor);
            }
        } else {
            // SLOW MODE: Phone stationary (within 20m) -> upload every 7 seconds
            if (timeSinceLastWrite >= 7000L) {
                Log.d(TAG, "Target Stationary. Uploading 7s interval.");
                lastDbWriteTime = currentTime;

                boolean refreshIndoor = cachedIndoorInfo == null
                        || (currentTime - lastIndoorRefreshTime) >= INDOOR_REFRESH_INTERVAL_MS;
                uploadWithIndoorContext(currentLocation, refreshIndoor);
            }
        }
    }

    private void uploadWithIndoorContext(Location location, boolean forceRefreshIndoor) {
        if (forceRefreshIndoor && !isRefreshingIndoor) {
            isRefreshingIndoor = true;
            lastIndoorRefreshTime = System.currentTimeMillis();

            IndoorLocationHelper.enrichLocation(this, location, true, result -> {
                isRefreshingIndoor = false;
                cachedIndoorInfo = result;
                pushToFirebase(location, result);
            });
        } else {
            pushToFirebase(location, cachedIndoorInfo);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getStringExtra("ACTION") : null;
        Log.d(TAG, "onStartCommand received action: " + action);

        if ("STOP_TRACKING".equals(action) || "STOP_LOCATION".equals(action)) {
            Log.d(TAG, "Stopping Live Tracking Service...");
            stopTracking();
            return START_NOT_STICKY;
        }

        if (!startForegroundSafe()) {
            stopSelf();
            return START_NOT_STICKY;
        }

        String deviceId = dataPref.getDeviceId();
        if (deviceId == null || deviceId.isEmpty()) {
            deviceId = Settings.Secure.getString(getContentResolver(), Settings.Secure.ANDROID_ID);
        }

        String safeDeviceId = deviceId.replaceAll("[.#$\\[\\]]", "_");

        liveRef = FirebaseDatabase.getInstance()
                .getReference("live_tracking")
                .child(safeDeviceId);

        if (!isTracking) {
            startLocationUpdates();
        }

        return START_STICKY;
    }

    private boolean startForegroundSafe() {
        try {
            Notification notification = buildNotification();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                );
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
            return true;
        } catch (SecurityException e) {
            Log.e(TAG, "Foreground location service blocked by OS: " + e.getMessage());
            return false;
        }
    }

    @SuppressLint("MissingPermission")
    private void startLocationUpdates() {
        // Immediate indoor + GPS snapshot before the continuous stream warms up
        IndoorLocationHelper.fetchIndoorLocation(this, result -> {
            cachedIndoorInfo = result;
            lastIndoorRefreshTime = System.currentTimeMillis();
            if (result.latitude != null && result.longitude != null) {
                Location loc = new Location("indoor_init");
                loc.setLatitude(result.latitude);
                loc.setLongitude(result.longitude);
                if (result.accuracyMeters >= 0f) {
                    loc.setAccuracy(result.accuracyMeters);
                }
                baselineLocation = loc;
                dataPref.saveBaselineLocation(result.latitude, result.longitude);
                lastDbWriteTime = System.currentTimeMillis();
                pushToFirebase(loc, result);
            }
        });

        // 1-Second High-Accuracy Fused Loop (combines GPS + Wi-Fi + Cell)
        LocationRequest locationRequest = new LocationRequest.Builder(
                Priority.PRIORITY_HIGH_ACCURACY, 1000L)
                .setMinUpdateIntervalMillis(1000L)
                .build();

        try {
            fusedLocationClient.requestLocationUpdates(locationRequest, locationCallback, Looper.getMainLooper());
            isTracking = true;
            Log.d(TAG, "Live tracking updates started with Indoor Location support.");
        } catch (SecurityException e) {
            Log.e(TAG, "Location permission missing: " + e.getMessage());
            stopSelf();
        } catch (Exception e) {
            Log.e(TAG, "Error starting location updates: " + e.getMessage());
            stopSelf();
        }
    }

    private void pushToFirebase(Location location, @Nullable IndoorLocationHelper.IndoorLocationResult indoor) {
        if (liveRef == null || location == null) return;

        Map<String, Object> map = new HashMap<>();
        map.put("latitude", location.getLatitude());
        map.put("longitude", location.getLongitude());
        map.put("accuracy", location.hasAccuracy() ? Math.round(location.getAccuracy()) : -1);
        map.put("updatedAt", System.currentTimeMillis());

        if (indoor != null) {
            map.put("environment", indoor.environmentTag);
            map.put("address", indoor.enrichedAddress);
            map.put("streetAddress", indoor.streetAddress);
            if (!indoor.connectedWifi.isEmpty()) {
                map.put("connectedWifi", indoor.connectedWifi);
            }
            if (!indoor.nearbyWifiSummary.isEmpty()) {
                map.put("nearbyWifi", indoor.nearbyWifiSummary);
            }
            if (!indoor.cellTowerInfo.isEmpty()) {
                map.put("cellTower", indoor.cellTowerInfo);
            }
            if (indoor.pressureHpa != null) {
                map.put("pressureHpa", indoor.pressureHpa);
            }
        }

        liveRef.setValue(map).addOnFailureListener(e ->
                Log.e(TAG, "Failed to update Firebase RTDB", e)
        );
    }

    private void stopTracking() {
        if (fusedLocationClient != null && locationCallback != null) {
            fusedLocationClient.removeLocationUpdates(locationCallback);
            Log.d(TAG, "Location updates removed.");
        }
        isTracking = false;
        isRefreshingIndoor = false;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } else {
            stopForeground(true);
        }
        stopSelf();
    }

    private Notification buildNotification() {
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("GotiLo Live Tracking")
                .setContentText("Monitoring GPS & Indoor Location...")
                .setSmallIcon(R.drawable.ic_shield_check)
                .setOngoing(true)
                .setSilent(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build();
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "Live Location Service",
                    NotificationManager.IMPORTANCE_LOW
            );
            channel.setDescription("Used for continuous real-time background tracking");
            channel.setSound(null, null);

            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) {
                manager.createNotificationChannel(channel);
            }
        }
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        stopTracking();
        super.onDestroy();
    }
}