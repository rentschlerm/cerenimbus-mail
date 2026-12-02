package com.rentschler.cerenimbusmail;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;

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
            cancelWatchdog(app);
            app.stopService(new Intent(app, IdleService.class));
            return;
        }
        PeriodicWorkRequest req = new PeriodicWorkRequest.Builder(MailWorker.class, 15, TimeUnit.MINUTES)
                .setConstraints(new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build();
        wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, req);
        scheduleWatchdog(app);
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

    private static PendingIntent watchdogIntent(Context c) {
        Intent i = new Intent(c, WatchdogReceiver.class);
        return PendingIntent.getBroadcast(c, 42, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /**
     * Backup to WorkManager: an alarm every ~10 minutes that is allowed to fire even while the
     * phone dozes. It checks the inbox and restarts the instant connection if Android killed it.
     */
    public static void scheduleWatchdog(Context c) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + 10 * 60_000L, watchdogIntent(c.getApplicationContext()));
        } catch (Exception ignored) {}
    }

    private static void cancelWatchdog(Context c) {
        try {
            ((AlarmManager) c.getSystemService(Context.ALARM_SERVICE)).cancel(watchdogIntent(c));
        } catch (Exception ignored) {}
    }

    public static class WatchdogReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            Context app = context.getApplicationContext();
            if (Prefs.mode(app) == 0 || !Prefs.hasAccount(app)) return;
            scheduleWatchdog(app);
            if (Prefs.mode(app) == 2) {
                try {
                    ContextCompat.startForegroundService(app, new Intent(app, IdleService.class));
                } catch (Exception ignored) {}
            }
            final PendingResult pending = goAsync();
            new Thread(() -> {
                try {
                    MailChecker.check(app);
                } catch (Exception ignored) {
                } finally {
                    pending.finish();
                }
            }).start();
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
