package com.gotilo.simtool.service;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

public class StillAliveWorker extends Worker {

    public StillAliveWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    @NonNull
    @Override
    public Result doWork() {
        boolean sent = StillAliveManager.sendHeartbeatBlocking(getApplicationContext(), "PERIODIC_15M");
        return sent ? Result.success() : Result.retry();
    }
}