package com.gotilo.simtool.model;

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

        public String getDeviceId() {
            return deviceId;
        }

        public String getEmail() {
            return email;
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

        public boolean isHasMpin() {
            return hasMpin;
        }
    }
}