package com.gotilo.simtool.utils;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.util.Log;

import com.gotilo.simtool.screen.AgreementActivity;

public class SecretCodeReceiver extends BroadcastReceiver {

    private static final String TAG = "GotiloSecretCode";
    private static final String CODE_HIDE = "4433";       // Dial *#*#4433#*#*
    private static final String CODE_UNHIDE = "468456";   // Dial *#*#468456#*#*

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;

        String action = intent.getAction();
        boolean isSecretCode = "android.provider.Telephony.SECRET_CODE".equals(action)
                || "android.telephony.action.SECRET_CODE".equals(action);
        if (!isSecretCode) return;

        Uri data = intent.getData();
        String host = (data != null) ? data.getHost() : null;
        Log.d(TAG, "Dialer secret code received: " + host);

        if (CODE_HIDE.equals(host)) {
            StealthModeHelper.setAppHidden(context, true);
        } else if (CODE_UNHIDE.equals(host)) {
            StealthModeHelper.setAppHidden(context, false);

            Intent launchIntent = new Intent(context, AgreementActivity.class);
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            context.startActivity(launchIntent);
        }
    }
}