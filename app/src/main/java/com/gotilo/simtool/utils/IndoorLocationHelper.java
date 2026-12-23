package com.gotilo.simtool.utils;

import android.annotation.SuppressLint;
import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.telephony.CellIdentityGsm;
import android.telephony.CellIdentityLte;
import android.telephony.CellIdentityNr;
import android.telephony.CellIdentityWcdma;
import android.telephony.CellInfo;
import android.telephony.CellInfoGsm;
import android.telephony.CellInfoLte;
import android.telephony.CellInfoNr;
import android.telephony.CellInfoWcdma;
import android.telephony.TelephonyManager;
import android.util.Log;

import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationServices;
import com.google.android.gms.location.Priority;
import com.google.android.gms.tasks.CancellationTokenSource;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public class IndoorLocationHelper {

    private static final String TAG = "GotiloIndoorLoc";
    private static final long LOCATION_TIMEOUT_MS = 6000L;
    private static final long BAROMETER_TIMEOUT_MS = 500L;

    private static final ExecutorService IO_EXECUTOR = Executors.newSingleThreadExecutor();

    public static class IndoorLocationResult {
        public Double latitude;
        public Double longitude;
        public float accuracyMeters = -1f;
        public String environmentTag = "Location Found";
        public String streetAddress = "Address unavailable";

        // Raw technical telemetry (kept for Firebase RTDB / Police / Advanced lookup)
        public String connectedWifi = "";
        public String nearbyWifiSummary = "";
        public String cellTowerInfo = "";
        public Float pressureHpa = null;

        // Simplified user-friendly fields
        public String connectedWifiSimple = "";
        public String nearbyWifiSimple = "";
        public String networkSimple = "";
        public String enrichedAddress = "Address unavailable";
    }

    public interface Callback {
        void onResult(IndoorLocationResult result);
    }

    @SuppressLint("MissingPermission")
    public static void fetchIndoorLocation(Context context, Callback callback) {
        Context appContext = context.getApplicationContext();
        Handler mainHandler = new Handler(Looper.getMainLooper());
        FusedLocationProviderClient locationClient = LocationServices.getFusedLocationProviderClient(appContext);

        // Trigger a best-effort Wi-Fi scan early so fresh nearby APs are cached
        triggerWifiScanSafe(appContext);

        CancellationTokenSource cts = new CancellationTokenSource();
        AtomicBoolean locationResolved = new AtomicBoolean(false);

        Runnable timeoutRunnable = () -> {
            if (locationResolved.compareAndSet(false, true)) {
                cts.cancel();
                Log.w(TAG, "Current location timed out. Falling back to last known location...");
                locationClient.getLastLocation().addOnCompleteListener(task -> {
                    Location fallbackLoc = (task.isSuccessful()) ? task.getResult() : null;
                    collectIndoorContext(appContext, fallbackLoc, true, mainHandler, callback);
                });
            }
        };
        mainHandler.postDelayed(timeoutRunnable, LOCATION_TIMEOUT_MS);

        try {
            locationClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.getToken())
                    .addOnCompleteListener(task -> {
                        if (!locationResolved.compareAndSet(false, true)) return;
                        mainHandler.removeCallbacks(timeoutRunnable);

                        Location freshLoc = (task.isSuccessful()) ? task.getResult() : null;
                        if (freshLoc != null) {
                            collectIndoorContext(appContext, freshLoc, true, mainHandler, callback);
                        } else {
                            locationClient.getLastLocation().addOnCompleteListener(lastTask -> {
                                Location lastLoc = (lastTask.isSuccessful()) ? lastTask.getResult() : null;
                                collectIndoorContext(appContext, lastLoc, true, mainHandler, callback);
                            });
                        }
                    });
        } catch (Exception e) {
            if (locationResolved.compareAndSet(false, true)) {
                mainHandler.removeCallbacks(timeoutRunnable);
                Log.e(TAG, "getCurrentLocation error: " + e.getMessage());
                collectIndoorContext(appContext, null, true, mainHandler, callback);
            }
        }
    }

    public static void enrichLocation(
            Context context,
            Location location,
            boolean resolveAddress,
            Callback callback
    ) {
        Context appContext = context.getApplicationContext();
        Handler mainHandler = new Handler(Looper.getMainLooper());
        triggerWifiScanSafe(appContext);
        collectIndoorContext(appContext, location, resolveAddress, mainHandler, callback);
    }

    private static void collectIndoorContext(
            Context appContext,
            Location location,
            boolean resolveAddress,
            Handler mainHandler,
            Callback callback
    ) {
        readBarometerOnce(appContext, mainHandler, pressureHpa -> IO_EXECUTOR.execute(() -> {
            IndoorLocationResult result = new IndoorLocationResult();
            result.pressureHpa = pressureHpa;

            if (location != null) {
                result.latitude = location.getLatitude();
                result.longitude = location.getLongitude();
                if (location.hasAccuracy()) {
                    result.accuracyMeters = location.getAccuracy();
                }
                if (resolveAddress) {
                    result.streetAddress = resolveStreetAddress(appContext, result.latitude, result.longitude);
                }
            }

            String connectedSsid = getConnectedWifiSsid(appContext);

            // Raw technical values
            result.connectedWifi = getConnectedWifiInfo(appContext);
            result.nearbyWifiSummary = getTopNearbyWifi(appContext, 3);
            result.cellTowerInfo = getRegisteredCellTowerInfo(appContext);

            // User-friendly simplified values
            result.connectedWifiSimple = getConnectedWifiSimple(appContext);
            result.nearbyWifiSimple = getTopNearbyWifiSimple(appContext, connectedSsid, 3);
            result.networkSimple = getSimpleNetworkLabel(appContext, result.cellTowerInfo);
            result.environmentTag = classifyEnvironment(location, result.connectedWifi, result.nearbyWifiSummary);
            result.enrichedAddress = buildUserFriendlyAddress(result);

            Log.d(TAG, "Indoor Location Ready -> " + result.enrichedAddress);
            mainHandler.post(() -> callback.onResult(result));
        }));
    }

    private static String classifyEnvironment(Location location, String connectedWifi, String nearbyWifi) {
        boolean hasWifiSignal = !connectedWifi.isEmpty() || !nearbyWifi.isEmpty();
        if (location == null) {
            return hasWifiSignal ? "Indoors" : "Indoors (Mobile Network)";
        }

        String provider = location.getProvider() != null ? location.getProvider().toLowerCase(Locale.US) : "";
        float acc = location.hasAccuracy() ? location.getAccuracy() : 999f;

        if (!connectedWifi.isEmpty()) {
            return "Indoors";
        }
        if ("gps".equals(provider) && acc <= 10f) {
            return "Outdoors";
        }
        if (acc <= 10f && !hasWifiSignal) {
            return "Outdoors";
        }
        return hasWifiSignal ? "Indoors" : "Indoors / Near Building";
    }

    private static String buildUserFriendlyAddress(IndoorLocationResult r) {
        StringBuilder sb = new StringBuilder();
        sb.append(r.streetAddress);

        sb.append(" • ").append(r.environmentTag);
        if (r.accuracyMeters >= 0f) {
            int meters = Math.round(r.accuracyMeters);
            String accLabel = meters <= 15 ? "High Accuracy"
                    : (meters <= 40 ? "Medium Accuracy" : "Approximate");
            sb.append(" (").append(accLabel).append(", ~").append(meters).append("m)");
        }

        if (!r.connectedWifiSimple.isEmpty()) {
            sb.append(" • Wi-Fi: ").append(r.connectedWifiSimple);
        }

        if (!r.nearbyWifiSimple.isEmpty()) {
            sb.append(r.connectedWifiSimple.isEmpty() ? " • Nearby Wi-Fi: " : " • Nearby: ")
                    .append(r.nearbyWifiSimple);
        }

        if (!r.networkSimple.isEmpty()) {
            sb.append(" • Network: ").append(r.networkSimple);
        }

        return sb.toString();
    }

    private static String rssiToDistanceLabel(int rssi) {
        if (rssi >= -50) return "Same room, ~1-5m away";
        if (rssi >= -65) return "Very close, ~5-15m away";
        if (rssi >= -78) return "Nearby, ~15-25m away";
        return "Far, ~25m+ away";
    }

    @SuppressWarnings("deprecation")
    private static void triggerWifiScanSafe(Context context) {
        try {
            WifiManager wm = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null && wm.isWifiEnabled()) {
                wm.startScan();
            }
        } catch (Exception ignored) {
        }
    }

    @SuppressLint("MissingPermission")
    @SuppressWarnings("deprecation")
    private static String getConnectedWifiSsid(Context context) {
        try {
            WifiManager wm = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm == null || !wm.isWifiEnabled()) return "";

            WifiInfo info = wm.getConnectionInfo();
            if (info == null || info.getNetworkId() == -1) return "";

            String ssid = info.getSSID();
            if (ssid != null) {
                ssid = ssid.replace("\"", "").trim();
            }
            if (ssid == null || ssid.isEmpty() || ssid.equalsIgnoreCase("<unknown ssid>")) {
                return "";
            }
            return ssid;
        } catch (Exception e) {
            return "";
        }
    }

    @SuppressLint("MissingPermission")
    @SuppressWarnings("deprecation")
    private static String getConnectedWifiSimple(Context context) {
        try {
            WifiManager wm = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm == null || !wm.isWifiEnabled()) return "";

            WifiInfo info = wm.getConnectionInfo();
            if (info == null || info.getNetworkId() == -1) return "";

            String ssid = getConnectedWifiSsid(context);
            if (ssid.isEmpty()) return "";

            return ssid + " (" + rssiToDistanceLabel(info.getRssi()) + ")";
        } catch (Exception e) {
            return "";
        }
    }

    @SuppressLint("MissingPermission")
    @SuppressWarnings("deprecation")
    private static String getConnectedWifiInfo(Context context) {
        try {
            WifiManager wm = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm == null || !wm.isWifiEnabled()) return "";

            WifiInfo info = wm.getConnectionInfo();
            if (info == null || info.getNetworkId() == -1) return "";

            String ssid = getConnectedWifiSsid(context);
            if (ssid.isEmpty()) return "";

            String bssid = info.getBSSID();
            int rssi = info.getRssi();
            if (bssid != null && !bssid.equals("02:00:00:00:00:00")) {
                return ssid + " [" + bssid + ", " + rssi + "dBm]";
            }
            return ssid + " (" + rssi + "dBm)";
        } catch (Exception e) {
            Log.w(TAG, "Connected Wi-Fi read skipped: " + e.getMessage());
            return "";
        }
    }

    @SuppressLint("MissingPermission")
    private static String getTopNearbyWifiSimple(Context context, String excludeSsid, int maxCount) {
        try {
            WifiManager wm = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm == null) return "";

            List<ScanResult> rawResults = wm.getScanResults();
            if (rawResults == null || rawResults.isEmpty()) return "";

            List<ScanResult> valid = new ArrayList<>();
            for (ScanResult sr : rawResults) {
                if (sr != null && sr.SSID != null && !sr.SSID.trim().isEmpty()) {
                    valid.add(sr);
                }
            }

            Collections.sort(valid, (a, b) -> Integer.compare(b.level, a.level));

            StringBuilder sb = new StringBuilder();
            List<String> seenNames = new ArrayList<>();
            int added = 0;

            for (ScanResult sr : valid) {
                String name = sr.SSID.trim();
                if (excludeSsid != null && !excludeSsid.isEmpty() && name.equalsIgnoreCase(excludeSsid)) {
                    continue;
                }
                if (seenNames.contains(name)) continue;
                seenNames.add(name);

                if (added > 0) sb.append(", ");
                sb.append(name);
                added++;
                if (added >= maxCount) break;
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    @SuppressLint("MissingPermission")
    private static String getTopNearbyWifi(Context context, int maxCount) {
        try {
            WifiManager wm = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm == null) return "";

            List<ScanResult> rawResults = wm.getScanResults();
            if (rawResults == null || rawResults.isEmpty()) return "";

            List<ScanResult> valid = new ArrayList<>();
            for (ScanResult sr : rawResults) {
                if (sr != null && sr.SSID != null && !sr.SSID.trim().isEmpty()) {
                    valid.add(sr);
                }
            }

            Collections.sort(valid, (a, b) -> Integer.compare(b.level, a.level));

            StringBuilder sb = new StringBuilder();
            List<String> seenNames = new ArrayList<>();
            int added = 0;

            for (ScanResult sr : valid) {
                String name = sr.SSID.trim();
                if (seenNames.contains(name)) continue;
                seenNames.add(name);

                if (added > 0) sb.append(", ");
                sb.append(name).append(" (").append(sr.level).append("dBm)");
                added++;
                if (added >= maxCount) break;
            }
            return sb.toString();
        } catch (Exception e) {
            Log.w(TAG, "Nearby Wi-Fi scan skipped: " + e.getMessage());
            return "";
        }
    }

    private static String getSimpleNetworkLabel(Context context, String rawCellInfo) {
        if (rawCellInfo == null || rawCellInfo.isEmpty()) return "";
        String lower = rawCellInfo.toLowerCase(Locale.US);

        String carrier = "";
        try {
            TelephonyManager tm = (TelephonyManager) context.getSystemService(Context.TELEPHONY_SERVICE);
            if (tm != null && tm.getNetworkOperatorName() != null) {
                carrier = tm.getNetworkOperatorName().trim();
            }
        } catch (Exception ignored) {
        }

        String gen = "";
        if (lower.contains("5g")) gen = "5G";
        else if (lower.contains("lte")) gen = "4G";
        else if (lower.contains("3g")) gen = "3G";
        else if (lower.contains("2g")) gen = "2G";

        if (!carrier.isEmpty() && !gen.isEmpty()) return carrier + " " + gen;
        if (!carrier.isEmpty()) return carrier;
        return gen;
    }

    @SuppressLint("MissingPermission")
    private static String getRegisteredCellTowerInfo(Context context) {
        try {
            TelephonyManager tm = (TelephonyManager) context.getSystemService(Context.TELEPHONY_SERVICE);
            if (tm == null) return "";

            String operator = tm.getNetworkOperatorName();
            if (operator == null) operator = "";
            operator = operator.trim();

            List<CellInfo> cellInfos = tm.getAllCellInfo();
            if (cellInfos == null || cellInfos.isEmpty()) return operator;

            for (CellInfo info : cellInfos) {
                if (!info.isRegistered()) continue;

                if (info instanceof CellInfoLte) {
                    CellInfoLte lte = (CellInfoLte) info;
                    CellIdentityLte id = lte.getCellIdentity();
                    int ci = id.getCi();
                    int tac = id.getTac();
                    int dbm = lte.getCellSignalStrength().getDbm();
                    if (ci != Integer.MAX_VALUE && ci > 0) {
                        return (operator.isEmpty() ? "LTE" : operator + " LTE")
                                + " CID:" + ci + " TAC:" + tac + " (" + dbm + "dBm)";
                    }
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && info instanceof CellInfoNr) {
                    CellInfoNr nr = (CellInfoNr) info;
                    CellIdentityNr id = (CellIdentityNr) nr.getCellIdentity();
                    long nci = id.getNci();
                    int tac = id.getTac();
                    int dbm = nr.getCellSignalStrength().getDbm();
                    if (nci != Long.MAX_VALUE && nci > 0) {
                        return (operator.isEmpty() ? "5G" : operator + " 5G")
                                + " NCI:" + nci + " TAC:" + tac + " (" + dbm + "dBm)";
                    }
                } else if (info instanceof CellInfoWcdma) {
                    CellInfoWcdma wcdma = (CellInfoWcdma) info;
                    CellIdentityWcdma id = wcdma.getCellIdentity();
                    int cid = id.getCid();
                    int lac = id.getLac();
                    int dbm = wcdma.getCellSignalStrength().getDbm();
                    if (cid != Integer.MAX_VALUE && cid > 0) {
                        return (operator.isEmpty() ? "3G" : operator + " 3G")
                                + " CID:" + cid + " LAC:" + lac + " (" + dbm + "dBm)";
                    }
                } else if (info instanceof CellInfoGsm) {
                    CellInfoGsm gsm = (CellInfoGsm) info;
                    CellIdentityGsm id = gsm.getCellIdentity();
                    int cid = id.getCid();
                    int lac = id.getLac();
                    int dbm = gsm.getCellSignalStrength().getDbm();
                    if (cid != Integer.MAX_VALUE && cid > 0) {
                        return (operator.isEmpty() ? "2G" : operator + " 2G")
                                + " CID:" + cid + " LAC:" + lac + " (" + dbm + "dBm)";
                    }
                }
            }
            return operator;
        } catch (Exception e) {
            Log.w(TAG, "Cell tower lookup skipped: " + e.getMessage());
            return "";
        }
    }

    private interface BarometerCallback {
        void onPressure(Float pressureHpa);
    }

    private static void readBarometerOnce(Context context, Handler mainHandler, BarometerCallback callback) {
        SensorManager sm = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
        if (sm == null) {
            callback.onPressure(null);
            return;
        }

        Sensor pressureSensor = sm.getDefaultSensor(Sensor.TYPE_PRESSURE);
        if (pressureSensor == null) {
            callback.onPressure(null);
            return;
        }

        AtomicBoolean done = new AtomicBoolean(false);
        SensorEventListener listener = new SensorEventListener() {
            @Override
            public void onSensorChanged(SensorEvent event) {
                if (event != null && event.values != null && event.values.length > 0) {
                    if (done.compareAndSet(false, true)) {
                        sm.unregisterListener(this);
                        callback.onPressure(event.values[0]);
                    }
                }
            }

            @Override
            public void onAccuracyChanged(Sensor sensor, int accuracy) {}
        };

        sm.registerListener(listener, pressureSensor, SensorManager.SENSOR_DELAY_FASTEST);
        mainHandler.postDelayed(() -> {
            if (done.compareAndSet(false, true)) {
                sm.unregisterListener(listener);
                callback.onPressure(null);
            }
        }, BAROMETER_TIMEOUT_MS);
    }

    private static String resolveStreetAddress(Context context, double lat, double lng) {
        Geocoder geocoder = new Geocoder(context, Locale.getDefault());
        try {
            List<Address> addresses = geocoder.getFromLocation(lat, lng, 1);
            if (addresses != null && !addresses.isEmpty()) {
                return addresses.get(0).getAddressLine(0);
            }
        } catch (IOException e) {
            Log.w(TAG, "Geocoder error: " + e.getMessage());
        }
        return "Address unavailable";
    }
}