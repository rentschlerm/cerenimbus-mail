package com.rentschler.cerenimbusmail;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import android.net.Network;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import androidx.core.app.ServiceCompat;

import com.sun.mail.imap.IMAPFolder;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import javax.mail.Folder;
import javax.mail.Store;

/**
 * "Instant" mode: keeps an IMAP IDLE connection open so the server tells us the
 * moment new mail lands, instead of waiting for a periodic check.
 *
 * Mobile networks silently drop idle connections after a few minutes, so the
 * connection is poked every 4 minutes and any connection that stops answering
 * is abandoned after 5 minutes and reopened (with a fresh inbox check).
 */
public class IdleService extends Service {
    private static final long KEEPALIVE_MIN = 4;

    private volatile boolean running;
    private Thread worker;
    private volatile Store store;
    private volatile IMAPFolder folder;
    private ScheduledExecutorService keepAlive;
    private ConnectivityManager.NetworkCallback netCallback;
    private PowerManager.WakeLock wakeLock;

    @Override
    public void onCreate() {
        super.onCreate();
        int type = Build.VERSION.SDK_INT >= 34 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE : 0;
        ServiceCompat.startForeground(this, Notifier.SERVICE_ID, Notifier.serviceNotification(this), type);
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CerenimbusMail:check");
        wakeLock.setReferenceCounted(false);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (Prefs.mode(this) != 2 || !Prefs.hasAccount(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (worker == null || !worker.isAlive()) {
            running = true;
            worker = new Thread(this::loop, "imap-idle");
            worker.start();
            keepAlive = Executors.newSingleThreadScheduledExecutor();
            keepAlive.scheduleWithFixedDelay(this::poke, KEEPALIVE_MIN, KEEPALIVE_MIN, TimeUnit.MINUTES);
            watchNetwork();
        }
        return START_STICKY;
    }

    /** Sends a NOOP; this also ends the current IDLE so a dead connection gets noticed. */
    private void poke() {
        IMAPFolder f = folder;
        if (f != null && f.isOpen()) {
            try { f.getMessageCount(); } catch (Exception ignored) {}
        }
    }

    /** When the phone switches Wi-Fi/mobile data, drop the old connection and reconnect right away. */
    private void watchNetwork() {
        if (netCallback != null) return;
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            netCallback = new ConnectivityManager.NetworkCallback() {
                private Network current;

                @Override
                public void onAvailable(Network network) {
                    if (current != null && !current.equals(network)) restartConnection();
                    current = network;
                }

                @Override
                public void onLost(Network network) {
                    if (network.equals(current)) current = null;
                }
            };
            cm.registerDefaultNetworkCallback(netCallback);
        } catch (Exception ignored) {
            netCallback = null;
        }
    }

    private void restartConnection() {
        new Thread(this::closeAll).start(); // makes idle() throw; the loop reconnects quickly
        Thread w = worker;
        if (w != null) w.interrupt();       // cut a reconnect back-off short
    }

    private void loop() {
        long backoff = 15;
        while (running) {
            try {
                checkWithWakeLock();
                store = MailChecker.connect(this, true);
                IMAPFolder f = (IMAPFolder) store.getFolder("INBOX");
                f.open(Folder.READ_ONLY);
                folder = f;
                backoff = 15;
                int lastCount = f.getMessageCount();
                while (running && f.isOpen()) {
                    f.idle(true); // returns when the server reports a change, or on keep-alive
                    if (!running) break;
                    int count = f.getMessageCount();
                    if (count > lastCount) checkWithWakeLock();
                    lastCount = count;
                }
            } catch (Exception e) {
                // network change, dead connection, server restart — reconnect after a pause
            } finally {
                closeAll();
            }
            if (!running) break;
            try {
                Thread.sleep(backoff * 1000);
            } catch (InterruptedException ie) {
                if (!running) break;
            }
            backoff = Math.min(backoff * 2, 300);
        }
    }

    private void checkWithWakeLock() {
        try {
            wakeLock.acquire(90_000L); // keep the CPU awake long enough to fetch and notify
            MailChecker.check(this);
        } catch (Exception ignored) {
        } finally {
            try { if (wakeLock.isHeld()) wakeLock.release(); } catch (Exception ignored) {}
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
        if (netCallback != null) {
            try {
                ((ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE)).unregisterNetworkCallback(netCallback);
            } catch (Exception ignored) {}
            netCallback = null;
        }
        new Thread(this::closeAll).start();
        if (worker != null) worker.interrupt();
        worker = null;
        try { if (wakeLock != null && wakeLock.isHeld()) wakeLock.release(); } catch (Exception ignored) {}
        super.onDestroy();
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        // Swiping the app away from Recents: make sure the alarm watchdog brings us back.
        Background.scheduleWatchdog(this);
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
