package com.rentschler.cerenimbusmail;

import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

import androidx.core.app.ServiceCompat;

import com.sun.mail.imap.IMAPFolder;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import javax.mail.Folder;
import javax.mail.Store;

/**
 * "Instant" mode: keeps an IMAP IDLE connection open so the server tells us the
 * moment new mail lands, instead of waiting for the 15-minute check.
 */
public class IdleService extends Service {
    private volatile boolean running;
    private Thread worker;
    private volatile Store store;
    private volatile IMAPFolder folder;
    private ScheduledExecutorService keepAlive;

    @Override
    public void onCreate() {
        super.onCreate();
        int type = Build.VERSION.SDK_INT >= 34 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE : 0;
        ServiceCompat.startForeground(this, Notifier.SERVICE_ID, Notifier.serviceNotification(this), type);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (Prefs.mode(this) != 2 || !Prefs.hasAccount(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (worker == null) {
            running = true;
            worker = new Thread(this::loop, "imap-idle");
            worker.start();
            keepAlive = Executors.newSingleThreadScheduledExecutor();
            // Poke the connection every 9 minutes so routers/servers don't drop it silently.
            keepAlive.scheduleWithFixedDelay(() -> {
                IMAPFolder f = folder;
                if (f != null && f.isOpen()) {
                    try { f.getMessageCount(); } catch (Exception ignored) {}
                }
            }, 9, 9, TimeUnit.MINUTES);
        }
        return START_STICKY;
    }

    private void loop() {
        long backoff = 30;
        while (running) {
            try {
                MailChecker.check(this);
                store = MailChecker.connect(this, true);
                IMAPFolder f = (IMAPFolder) store.getFolder("INBOX");
                f.open(Folder.READ_ONLY);
                folder = f;
                backoff = 30;
                int lastCount = f.getMessageCount();
                while (running && f.isOpen()) {
                    f.idle(true); // returns when the server reports a change (or keep-alive pokes it)
                    if (!running) break;
                    int count = f.getMessageCount();
                    if (count > lastCount) MailChecker.check(this);
                    lastCount = count;
                }
            } catch (Exception e) {
                // network change, server restart, etc. — reconnect after a pause
            } finally {
                closeAll();
            }
            if (!running) break;
            try {
                Thread.sleep(backoff * 1000);
            } catch (InterruptedException ie) {
                break;
            }
            backoff = Math.min(backoff * 2, 600);
        }
    }

    private void closeAll() {
        IMAPFolder f = folder;
        folder = null;
        Store s = store;
        store = null;
        try { if (f != null && f.isOpen()) f.close(false); } catch (Exception ignored) {}
        try { if (s != null) s.close(); } catch (Exception ignored) {}
    }

    @Override
    public void onDestroy() {
        running = false;
        if (keepAlive != null) keepAlive.shutdownNow();
        new Thread(this::closeAll).start();
        if (worker != null) worker.interrupt();
        worker = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
