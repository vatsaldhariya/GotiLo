package com.gotilo.simtool.api;

public final class AppConstants {

    public static final String BASE_URL = "https://api-vkvh6r3eea-uc.a.run.app/api/";

    // Authentication & Account Security Endpoints
    public static final String ENDPOINT_LOGIN = "login";
    public static final String ENDPOINT_LOGOUT = "logout";
    public static final String ENDPOINT_CHANGE_PASSWORD = "change-password";
    public static final String ENDPOINT_FORGOT_PASSWORD_REQUEST = "forgot-password-request";
    public static final String ENDPOINT_SET_MPIN = "set-mpin";
    public static final String ENDPOINT_UPDATE_TOKEN = "update-token";

    // Telemetry, Media & Anti-Theft Endpoints
    public static final String ENDPOINT_SAVE_LOCATION = "saveLocation";
    public static final String ENDPOINT_SAVE_MEDIA = "saveMedia";
    public static final String ENDPOINT_SAVE_EVENT_DATA = "saveEventData";
    public static final String ENDPOINT_SAVE_SIM_INFO = "saveSimInfo";
    public static final String ENDPOINT_LOG_BLOCKED_APP = "logBlockedApp";
}