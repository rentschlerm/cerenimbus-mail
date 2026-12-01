package com.rentschler.cerenimbusmail;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import java.util.concurrent.TimeUnit;

/** Turns background checking on/off according to the chosen mode. */
public final class Background {
    private static final String WORK = "mail-check";

    private Background() {}

    public static void apply(Context c) {
        Context app = c.getApplicationContext();
        WorkManager wm = WorkManager.getInstance(app);
        int mode = Prefs.mode(app);
        if (mode == 0 || !Prefs.hasAccount(app)) {
            wm.cancelUniqueWork(WORK);
            app.stopService(new Intent(app, IdleService.class));
            return;
        }
        PeriodicWorkRequest req = new PeriodicWorkRequest.Builder(MailWorker.class, 15, TimeUnit.MINUTES)
                .setConstraints(new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build();
        wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, req);
        if (mode == 2) {
            try {
                ContextCompat.startForegroundService(app, new Intent(app, IdleService.class));
            } catch (Exception ignored) {
                // Android may refuse to start it from the background; the 15-minute check still runs.
            }
        } else {
            app.stopService(new Intent(app, IdleService.class));
        }
    }

    /** Runs roughly every 15 minutes (Android's minimum) while the network is available. */
    public static class MailWorker extends Worker {
        public MailWorker(@NonNull Context context, @NonNull WorkerParameters params) {
            super(context, params);
        }

        @NonNull
        @Override
        public Result doWork() {
            try {
                MailChecker.check(getApplicationContext());
            } catch (Exception ignored) {
                // error is saved for the Settings screen; try again next period
            }
            return Result.success();
        }
    }

    public static class BootReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            apply(context);
        }
    }
}
