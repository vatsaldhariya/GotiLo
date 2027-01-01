package com.gotilo.simtool.api;

import com.gotilo.simtool.model.AppBlockRequest;
import com.gotilo.simtool.model.ChangePasswordModel;
import com.gotilo.simtool.model.EventModel;
import com.gotilo.simtool.model.ForgotPasswordModel;
import com.gotilo.simtool.model.LocationModel;
import com.gotilo.simtool.model.LoginModel;
import com.gotilo.simtool.model.LogoutModel;
import com.gotilo.simtool.model.MediaModel;
import com.gotilo.simtool.model.SimModel;

import java.util.Map;

import okhttp3.ResponseBody;
import retrofit2.Call;
import retrofit2.http.Body;
import retrofit2.http.POST;

public interface ApiService {

    // Authentication & Account Security
    @POST(AppConstants.ENDPOINT_LOGIN)
    Call<LoginModel> loginUser(@Body LoginModel request);

    @POST(AppConstants.ENDPOINT_LOGOUT)
    Call<Void> logoutUser(@Body LogoutModel request);

    @POST(AppConstants.ENDPOINT_CHANGE_PASSWORD)
    Call<ChangePasswordModel> changePassword(@Body ChangePasswordModel request);

    @POST(AppConstants.ENDPOINT_FORGOT_PASSWORD_REQUEST)
    Call<ForgotPasswordModel> requestPasswordReset(@Body ForgotPasswordModel request);

    @POST(AppConstants.ENDPOINT_SET_MPIN)
    Call<ChangePasswordModel> setMpin(@Body Map<String, String> body);

    @POST(AppConstants.ENDPOINT_UPDATE_TOKEN)
    Call<ResponseBody> updateFcmToken(@Body Map<String, String> body);

    // Telemetry, Media & Anti-Theft Events
    @POST(AppConstants.ENDPOINT_SAVE_LOCATION)
    Call<LocationModel> saveLocation(@Body LocationModel request);

    @POST(AppConstants.ENDPOINT_SAVE_MEDIA)
    Call<MediaModel> saveMedia(@Body MediaModel request);

    @POST(AppConstants.ENDPOINT_SAVE_EVENT_DATA)
    Call<EventModel> saveEventData(@Body EventModel request);

    @POST(AppConstants.ENDPOINT_SAVE_SIM_INFO)
    Call<SimModel> saveSimInfo(@Body SimModel request);

    @POST(AppConstants.ENDPOINT_LOG_BLOCKED_APP)
    Call<ResponseBody> logBlockedApp(@Body AppBlockRequest request);
}