package com.gotilo.simtool.utils;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

public class UpdateCheckWorker extends Worker {

    public UpdateCheckWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    @NonNull
    @Override
    public Result doWork() {
        Log.d("GitHubUpdater", "Charging detected! Background UpdateCheckWorker running...");
        GitHubUpdater.checkForUpdateSync(getApplicationContext());
        return Result.success();
    }
}