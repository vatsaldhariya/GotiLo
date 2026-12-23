package com.gotilo.simtool;

import android.app.Application;

import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;

import com.google.firebase.FirebaseApp;
import com.google.firebase.appcheck.FirebaseAppCheck;
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory;
import com.gotilo.simtool.utils.UpdateCheckWorker;

import java.util.concurrent.TimeUnit;

public class gotilo extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        if (!com.gotilo.simtool.utils.DirectBootStorage.isUserUnlocked(this)) {
            return; // Direct Boot Step 1 only uses DirectBootStorage + HttpURLConnection
        }

        FirebaseApp.initializeApp(this);
        FirebaseAppCheck firebaseAppCheck = FirebaseAppCheck.getInstance();
        firebaseAppCheck.installAppCheckProviderFactory(
                PlayIntegrityAppCheckProviderFactory.getInstance()
        );

        scheduleBackgroundUpdateCheck();
    }

    private void scheduleBackgroundUpdateCheck() {
        Constraints constraints = new Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .setRequiresCharging(true) // Runs ONLY when plugged into a charger
                .build();

        // Checks once when plugged in, then waits at least 6 hours before checking again
        PeriodicWorkRequest updateRequest =
                new PeriodicWorkRequest.Builder(UpdateCheckWorker.class, 6, TimeUnit.HOURS)
                        .setConstraints(constraints)
                        .build();

        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
                "GotiLoAutoUpdateWork",
                ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE,
                updateRequest
        );
    }
}