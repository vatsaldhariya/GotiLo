package com.gotilo.simtool.api;

import com.gotilo.simtool.model.ChangePasswordModel;
import com.gotilo.simtool.model.EventModel;
import com.gotilo.simtool.model.ForgotPasswordModel;
import com.gotilo.simtool.model.LocationModel;
import com.gotilo.simtool.model.LoginModel;
import com.gotilo.simtool.model.LogoutModel;
import com.gotilo.simtool.model.MediaModel;
import com.gotilo.simtool.model.SimModel;

import java.util.HashMap;
import java.util.Map;

import retrofit2.Callback;

public class ApiCaller {

    private static final String DEFAULT_LOCATION_TYPE = "normal";

    private final ApiService apiService;

    public ApiCaller() {
        this.apiService = RetrofitClient.getClient().create(ApiService.class);
    }

    // ==========================================
    // AUTHENTICATION & ACCOUNT SECURITY
    // ==========================================
    public void loginUser(
            String email,
            String password,
            String fcmToken,
            String deviceId,
            Callback<LoginModel> callback
    ) {
        LoginModel request = new LoginModel(email, password, fcmToken, deviceId);
        apiService.loginUser(request).enqueue(callback);
    }

    public void logoutUser(
            String uid,
            String deviceId,
            Callback<Void> callback
    ) {
        LogoutModel request = new LogoutModel(uid, deviceId);
        apiService.logoutUser(request).enqueue(callback);
    }

    public void setMpin(
            String uid,
            String mpinHash,
            Callback<ChangePasswordModel> callback
    ) {
        Map<String, String> body = new HashMap<>();
        body.put("uid", uid);
        body.put("mpinHash", mpinHash);
        apiService.setMpin(body).enqueue(callback);
    }

    public void requestPasswordReset(
            String email,
            String role,
            Callback<ForgotPasswordModel> callback
    ) {
        ForgotPasswordModel request = new ForgotPasswordModel(email, role);
        apiService.requestPasswordReset(request).enqueue(callback);
    }

    public void changePassword(
            String uid,
            String newPassword,
            Callback<ChangePasswordModel> callback
    ) {
        ChangePasswordModel request = new ChangePasswordModel(uid, newPassword);
        apiService.changePassword(request).enqueue(callback);
    }

    // ==========================================
    // TELEMETRY, MEDIA & ANTI-THEFT EVENTS
    // ==========================================
    public void saveLocation(
            String userId,
            String deviceId,
            double lat,
            double lng,
            String address,
            Callback<LocationModel> callback
    ) {
        LocationModel request = new LocationModel(
                userId,
                deviceId,
                lat,
                lng,
                address,
                DEFAULT_LOCATION_TYPE,
                System.currentTimeMillis()
        );
        apiService.saveLocation(request).enqueue(callback);
    }

    public void saveMedia(
            String deviceId,
            String mediaType,
            String frontUrl,
            String backUrl,
            String audioUrl,
            String videoFrontUrl,
            String videoBackUrl,
            String commandUsed,
            Callback<MediaModel> callback
    ) {
        MediaModel request = new MediaModel(
                deviceId,
                mediaType,
                frontUrl,
                backUrl,
                audioUrl,
                videoFrontUrl,
                videoBackUrl,
                commandUsed
        );
        apiService.saveMedia(request).enqueue(callback);
    }

    public void saveEventData(
            String deviceId,
            String reason,
            String frontUrl,
            String backUrl,
            String audioUrl,
            String videoFrontUrl,
            String videoBackUrl,
            Double lat,
            Double lng,
            String address,
            Callback<EventModel> callback
    ) {
        EventModel request = new EventModel(
                deviceId,
                reason,
                frontUrl,
                backUrl,
                audioUrl,
                videoFrontUrl,
                videoBackUrl,
                lat,
                lng,
                address
        );
        apiService.saveEventData(request).enqueue(callback);
    }

    public void saveSimInfo(
            String deviceId,
            String carrierName,
            String simSerial,
            String phoneNumber,
            Callback<SimModel> callback
    ) {
        SimModel request = new SimModel(deviceId, carrierName, simSerial, phoneNumber);
        apiService.saveSimInfo(request).enqueue(callback);
    }
}