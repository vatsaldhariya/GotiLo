package com.gotilo.simtool.service;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.work.Constraints;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import com.gotilo.simtool.utils.BatteryPullDetector;
import com.gotilo.simtool.utils.DataPref;
import com.gotilo.simtool.utils.DirectBootStorage;

public class PostBootRecoveryWorker extends Worker {

    private static final String TAG = "GotiloTwoStepBoot";
    private static final String UNIQUE_WORK_NAME = "gotilo_step2_boot_recovery";

    public PostBootRecoveryWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    /**
     * Queues Step 2 online sync/recovery to run as soon as internet is available.
     */
    public static void enqueue(Context context) {
        Constraints constraints = new Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build();

        OneTimeWorkRequest request = new OneTimeWorkRequest.Builder(PostBootRecoveryWorker.class)
                .setConstraints(constraints)
                .build();

        WorkManager.getInstance(context.getApplicationContext())
                .enqueueUniqueWork(UNIQUE_WORK_NAME, ExistingWorkPolicy.REPLACE, request);

        Log.d(TAG, "Step 2 online recovery worker queued.");
    }

    @NonNull
    @Override
    public Result doWork() {
        Context context = getApplicationContext();
        DataPref pref = new DataPref(context);

        if (pref.isPlanExpired() || pref.getUid() == null || pref.getUid().isEmpty()) {
            DirectBootStorage.clearStep2Pending(context);
            return Result.success();
        }

        // 1. Push a confirmed post-unlock heartbeat to RTDB
        boolean heartbeatSent = StillAliveManager.sendHeartbeatBlocking(context, "POST_BOOT_STEP2");
        if (!heartbeatSent) {
            Log.w(TAG, "Step 2 heartbeat failed (will retry when network stabilizes).");
            return Result.retry();
        }

        // 2. If Step 1 didn't get online before unlock, ensure recovery media/GPS runs now
        if (DirectBootStorage.isStep2Pending(context)) {
            if (pref.hasPendingPowerLog()) {
                String pendingReason = pref.getPendingPowerLogReason();
                Log.w(TAG, "Step 2 Worker: Retrying pending power-loss recovery -> " + pendingReason);
                BatteryPullDetector.launchRecoveryAction(
                        context,
                        "BATTERY_PULL_RECOVERY",
                        pendingReason,
                        1001
                );
            } else if (!DirectBootStorage.wasStep1Sent(context)) {
                Log.w(TAG, "Step 2 Worker: Step 1 missed network, triggering SYNC_RECOVERY now.");
                BatteryPullDetector.launchRecoveryAction(
                        context,
                        "SYNC_RECOVERY",
                        "RESTART_STEP2_UNLOCKED_SYNC",
                        1001
                );
            }
            DirectBootStorage.clearStep2Pending(context);
        }

        Log.d(TAG, "Step 2 online recovery completed cleanly.");
        return Result.success();
    }
}