package com.rentschler.cerenimbusmail;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

import java.text.DateFormat;
import java.util.Date;
import java.util.List;

public final class Notifier {
    public static final String CH_MAIL = "mail";
    public static final String CH_SERVICE = "service";
    public static final String CH_ALERT = "alerts";
    public static final int SERVICE_ID = 1;
    private static final int SUMMARY_ID = 2;
    private static final int PROBLEM_ID = 3;
    private static final String GROUP = "com.rentschler.cerenimbusmail.MAIL";
    private static final int COLOR = 0xFF1E3A8A;

    private Notifier() {}

    public static void ensureChannels(Context c) {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        NotificationChannel mail = new NotificationChannel(CH_MAIL, "New email", NotificationManager.IMPORTANCE_HIGH);
        mail.setDescription("A notification for each new email");
        nm.createNotificationChannel(mail);
        NotificationChannel svc = new NotificationChannel(CH_SERVICE, "Instant mail connection", NotificationManager.IMPORTANCE_MIN);
        svc.setDescription("Shown while instant notifications are on. You can hide this channel.");
        svc.setShowBadge(false);
        nm.createNotificationChannel(svc);
        NotificationChannel alert = new NotificationChannel(CH_ALERT, "Account problems", NotificationManager.IMPORTANCE_DEFAULT);
        nm.createNotificationChannel(alert);
    }

    private static PendingIntent openApp(Context c, int req) {
        Intent i = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(c, req, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    public static void notifyMail(Context c, List<MailChecker.NewMail> mails, int unread) {
        ensureChannels(c);
        NotificationManagerCompat nm = NotificationManagerCompat.from(c);
        if (!nm.areNotificationsEnabled()) return;
        DateFormat df = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT);
        int shown = 0;
        for (int i = mails.size() - 1; i >= 0 && shown < 8; i--, shown++) {
            MailChecker.NewMail m = mails.get(i);
            int base = (int) (m.uid % 100000) * 2 + 10;
            String text = m.subject;
            String big = m.subject;
            Intent cal;
            String calLabel;
            if (m.invite != null) {
                String when = m.invite.allDay
                        ? DateFormat.getDateInstance(DateFormat.MEDIUM).format(new Date(m.invite.start)) + " (all day)"
                        : df.format(new Date(m.invite.start));
                text = "📅 " + m.invite.title + " · " + when;
                big = m.subject + "\n\n📅 Invite: " + m.invite.title + "\n" + when
                        + (m.invite.location.isEmpty() ? "" : "\n📍 " + m.invite.location);
                cal = Ics.insertIntent(m.invite);
                calLabel = "Add invite to Calendar";
            } else {
                cal = Ics.insertFromEmail(m.subject, m.from);
                calLabel = "Add to Calendar";
            }
            PendingIntent calPi = PendingIntent.getActivity(c, base + 1, cal,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            NotificationCompat.Builder b = new NotificationCompat.Builder(c, CH_MAIL)
                    .setSmallIcon(R.drawable.ic_notify)
                    .setColor(COLOR)
                    .setContentTitle(m.from)
                    .setContentText(text)
                    .setStyle(new NotificationCompat.BigTextStyle().bigText(big))
                    .setCategory(NotificationCompat.CATEGORY_EMAIL)
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setAutoCancel(true)
                    .setGroup(GROUP)
                    .setContentIntent(openApp(c, base))
                    .addAction(0, calLabel, calPi);
            post(nm, (int) (m.uid % 1000000) + 100, b.build());
        }
        if (mails.size() > 1) {
            NotificationCompat.InboxStyle style = new NotificationCompat.InboxStyle()
                    .setSummaryText(unread + " unread");
            for (int i = mails.size() - 1; i >= 0 && i >= mails.size() - 6; i--) {
                style.addLine(mails.get(i).from + "  " + mails.get(i).subject);
            }
            Notification summary = new NotificationCompat.Builder(c, CH_MAIL)
                    .setSmallIcon(R.drawable.ic_notify)
                    .setColor(COLOR)
                    .setContentTitle(mails.size() + " new emails")
                    .setContentText(unread + " unread in Inbox")
                    .setStyle(style)
                    .setGroup(GROUP)
                    .setGroupSummary(true)
                    .setAutoCancel(true)
                    .setContentIntent(openApp(c, 5))
                    .build();
            post(nm, SUMMARY_ID, summary);
        }
    }

    public static void notifyProblem(Context c, String title, String text) {
        ensureChannels(c);
        NotificationManagerCompat nm = NotificationManagerCompat.from(c);
        if (!nm.areNotificationsEnabled()) return;
        Intent i = new Intent(c, SettingsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(c, 6, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new NotificationCompat.Builder(c, CH_ALERT)
                .setSmallIcon(R.drawable.ic_notify)
                .setColor(COLOR)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build();
        post(nm, PROBLEM_ID, n);
    }

    public static Notification serviceNotification(Context c) {
        ensureChannels(c);
        return new NotificationCompat.Builder(c, CH_SERVICE)
                .setSmallIcon(R.drawable.ic_notify)
                .setColor(COLOR)
                .setContentTitle("Instant mail notifications on")
                .setContentText("Long-press to hide this notification")
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setOngoing(true)
                .setShowWhen(false)
                .setContentIntent(openApp(c, 7))
                .build();
    }

    private static void post(NotificationManagerCompat nm, int id, Notification n) {
        try {
            nm.notify(id, n);
        } catch (SecurityException ignored) {
            // notification permission not granted
        }
    }
}
