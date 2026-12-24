package com.gotilo.simtool.model;

import android.os.Build;

import com.google.gson.annotations.SerializedName;

public class LoginModel {
    @SerializedName("email")
    private String email;

    @SerializedName("password")
    private String password;

    @SerializedName("fcmToken")
    private String fcmToken;

    @SerializedName("deviceId")
    private String deviceId;

    @SerializedName("deviceBrand")
    private String deviceBrand;

    @SerializedName("deviceManufacturer")
    private String deviceManufacturer;

    @SerializedName("deviceModel")
    private String deviceModel;

    @SerializedName("message")
    private String message;

    @SerializedName("uid")
    private String uid;

    @SerializedName("userData")
    private UserData userData;

    public LoginModel() {}

    public LoginModel(String email, String password, String fcmToken, String deviceId) {
        this.email = email;
        this.password = password;
        this.fcmToken = fcmToken;
        this.deviceId = deviceId;
        this.deviceBrand = Build.BRAND != null ? Build.BRAND : "";
        this.deviceManufacturer = Build.MANUFACTURER != null ? Build.MANUFACTURER : "";
        this.deviceModel = Build.MODEL != null ? Build.MODEL : "";
    }

    public String getMessage() { return message; }
    public String getUid() { return uid; }
    public UserData getUserData() { return userData; }

    public static class UserData {
        @SerializedName("deviceId")
        private String deviceId;

        @SerializedName("email")
        private String email;

        @SerializedName("name")
        private String name;

        @SerializedName("mpinHash")
        private String mpinHash;

        @SerializedName("hasMpin")
        private boolean hasMpin;

        @SerializedName("isPasswordPrivatized")
        private Boolean isPasswordPrivatized;

        @SerializedName("expiresAt")
        private Long expiresAt;

        @SerializedName("allowedBrand")
        private String allowedBrand;

        @SerializedName("allowedModel")
        private String allowedModel;

        public String getDeviceId() {
            return deviceId;
        }

        public String getName() {
            return name;
        }

        public boolean isPasswordPrivatized() {
            return isPasswordPrivatized != null && isPasswordPrivatized;
        }

        public Long getExpiresAt() {
            return expiresAt;
        }

        public String getMpinHash() {
            return mpinHash;
        }
    }
}