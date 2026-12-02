package com.gotilo.simtool.model;

import com.google.gson.annotations.SerializedName;

public class ChangePasswordModel {

    @SerializedName("uid")
    private String uid;

    @SerializedName("newPassword")
    private String newPassword;

    @SerializedName("success")
    private boolean success;

    @SerializedName("message")
    private String message;

    public ChangePasswordModel(String uid, String newPassword) {
        this.uid = uid;
        this.newPassword = newPassword;
    }

    public boolean isSuccess() {
        return success;
    }

    public String getMessage() {
        return message;
    }
}