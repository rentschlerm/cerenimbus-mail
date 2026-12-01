package com.rentschler.cerenimbusmail;

import android.content.Context;
import android.content.SharedPreferences;

import com.sun.mail.imap.IMAPFolder;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;

import javax.mail.Address;
import javax.mail.AuthenticationFailedException;
import javax.mail.FetchProfile;
import javax.mail.Flags;
import javax.mail.Folder;
import javax.mail.Message;
import javax.mail.Multipart;
import javax.mail.Part;
import javax.mail.Session;
import javax.mail.Store;
import javax.mail.UIDFolder;
import javax.mail.internet.InternetAddress;
import javax.net.ssl.SSLException;

/** Talks to the cPanel IMAP server: finds new unread mail and reads meeting invites. */
public final class MailChecker {

    public static final class NewMail {
        public long uid;
        public String from = "";
        public String subject = "";
        public Ics.Event invite;
    }

    private static final Object LOCK = new Object();

    private MailChecker() {}

    public static Store connect(Context c, boolean longTimeout) throws Exception {
        String host = Prefs.host(c);
        int port = Prefs.port(c);
        Properties props = new Properties();
        props.put("mail.store.protocol", "imaps");
        props.put("mail.imaps.host", host);
        props.put("mail.imaps.port", String.valueOf(port));
        props.put("mail.imaps.connectiontimeout", "20000");
        props.put("mail.imaps.timeout", longTimeout ? "1200000" : "45000");
        if (Prefs.trustCert(c)) {
            props.put("mail.imaps.ssl.trust", "*");
            props.put("mail.imaps.ssl.checkserveridentity", "false");
        } else {
            props.put("mail.imaps.ssl.checkserveridentity", "true");
        }
        Session session = Session.getInstance(props);
        Store store = session.getStore("imaps");
        store.connect(host, port, Prefs.email(c), Prefs.password(c));
        return store;
    }

    /** Used by the Settings screen. Returns a human-readable result and sets the "seen up to" marker. */
    public static String test(Context c) {
        synchronized (LOCK) {
            Store store = null;
            try {
                store = connect(c, false);
                IMAPFolder inbox = (IMAPFolder) store.getFolder("INBOX");
                inbox.open(Folder.READ_ONLY);
                int unread = inbox.getUnreadMessageCount();
                baseline(c, inbox);
                inbox.close(false);
                Prefs.get(c).edit()
                        .putLong(Prefs.LAST_CHECK, System.currentTimeMillis())
                        .remove(Prefs.LAST_ERROR)
                        .putBoolean(Prefs.ERROR_NOTIFIED, false)
                        .apply();
                return "Connected ✓  " + unread + " unread in Inbox. You'll be notified of new mail from now on.";
            } catch (Exception e) {
                String msg = friendlyError(e);
                Prefs.get(c).edit().putString(Prefs.LAST_ERROR, msg).apply();
                return "Couldn't connect: " + msg;
            } finally {
                closeQuietly(store);
            }
        }
    }

    /** Checks for mail that arrived since the last check and posts notifications. */
    public static void check(Context c) throws Exception {
        if (!Prefs.hasAccount(c)) return;
        synchronized (LOCK) {
            SharedPreferences p = Prefs.get(c);
            Store store = null;
            List<NewMail> fresh = new ArrayList<>();
            int unread = 0;
            try {
                store = connect(c, false);
                IMAPFolder inbox = (IMAPFolder) store.getFolder("INBOX");
                inbox.open(Folder.READ_ONLY);
                unread = inbox.getUnreadMessageCount();
                long validity = inbox.getUIDValidity();
                long lastUid = p.getLong(Prefs.LAST_UID, 0);
                long lastValidity = p.getLong(Prefs.UID_VALIDITY, -1);

                if (lastUid <= 0 || lastValidity != validity) {
                    baseline(c, inbox);
                } else {
                    Message[] msgs = inbox.getMessagesByUID(lastUid + 1, UIDFolder.LASTUID);
                    if (msgs != null && msgs.length > 0) {
                        FetchProfile fp = new FetchProfile();
                        fp.add(FetchProfile.Item.ENVELOPE);
                        fp.add(FetchProfile.Item.FLAGS);
                        fp.add(FetchProfile.Item.CONTENT_INFO);
                        fp.add(UIDFolder.FetchProfileItem.UID);
                        inbox.fetch(msgs, fp);
                        long maxUid = lastUid;
                        for (Message m : msgs) {
                            if (m == null) continue;
                            long uid = inbox.getUID(m);
                            if (uid <= lastUid) continue;
                            if (uid > maxUid) maxUid = uid;
                            if (m.isSet(Flags.Flag.SEEN)) continue; // already read elsewhere
                            fresh.add(describe(m, uid));
                        }
                        p.edit().putLong(Prefs.LAST_UID, maxUid).apply();
                    }
                }
                inbox.close(false);
                p.edit().putLong(Prefs.LAST_CHECK, System.currentTimeMillis())
                        .remove(Prefs.LAST_ERROR)
                        .putBoolean(Prefs.ERROR_NOTIFIED, false)
                        .apply();
            } catch (Exception e) {
                String msg = friendlyError(e);
                p.edit().putString(Prefs.LAST_ERROR, msg).apply();
                if (e instanceof AuthenticationFailedException && !p.getBoolean(Prefs.ERROR_NOTIFIED, false)) {
                    Notifier.notifyProblem(c, "Can't sign in to your mail", msg + " Tap to fix in Settings.");
                    p.edit().putBoolean(Prefs.ERROR_NOTIFIED, true).apply();
                }
                throw e;
            } finally {
                closeQuietly(store);
            }
            if (!fresh.isEmpty()) Notifier.notifyMail(c, fresh, unread);
        }
    }

    private static void baseline(Context c, IMAPFolder inbox) throws Exception {
        long next = inbox.getUIDNext();
        long last;
        if (next > 0) {
            last = next - 1;
        } else {
            int count = inbox.getMessageCount();
            last = count > 0 ? inbox.getUID(inbox.getMessage(count)) : 0;
        }
        Prefs.get(c).edit()
                .putLong(Prefs.LAST_UID, Math.max(last, 1))
                .putLong(Prefs.UID_VALIDITY, inbox.getUIDValidity())
                .apply();
    }

    private static NewMail describe(Message m, long uid) {
        NewMail n = new NewMail();
        n.uid = uid;
        try {
            Address[] from = m.getFrom();
            if (from != null && from.length > 0) {
                if (from[0] instanceof InternetAddress) {
                    InternetAddress ia = (InternetAddress) from[0];
                    n.from = ia.getPersonal() != null && !ia.getPersonal().isEmpty() ? ia.getPersonal() : ia.getAddress();
                } else {
                    n.from = from[0].toString();
                }
            }
        } catch (Exception ignored) {}
        try {
            String s = m.getSubject();
            n.subject = s == null ? "(no subject)" : s;
        } catch (Exception e) {
            n.subject = "(no subject)";
        }
        try {
            String ics = findIcs(m, 0);
            if (ics != null) n.invite = Ics.parse(ics);
        } catch (Exception ignored) {}
        if (n.from.isEmpty()) n.from = "New email";
        return n;
    }

    private static String findIcs(Part p, int depth) throws Exception {
        if (depth > 6) return null;
        String ct = p.getContentType() == null ? "" : p.getContentType().toLowerCase(Locale.ROOT);
        String fn = null;
        try { fn = p.getFileName(); } catch (Exception ignored) {}
        boolean isIcs = ct.startsWith("text/calendar") || ct.startsWith("application/ics")
                || (fn != null && fn.toLowerCase(Locale.ROOT).endsWith(".ics"));
        if (isIcs) {
            try (InputStream in = p.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int r;
                while ((r = in.read(buf)) != -1 && out.size() < 512 * 1024) out.write(buf, 0, r);
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        }
        if (p.isMimeType("multipart/*")) {
            Object content = p.getContent();
            if (content instanceof Multipart) {
                Multipart mp = (Multipart) content;
                for (int i = 0; i < mp.getCount(); i++) {
                    String found = findIcs(mp.getBodyPart(i), depth + 1);
                    if (found != null) return found;
                }
            }
        }
        return null;
    }

    public static String friendlyError(Throwable e) {
        Throwable t = e;
        for (int i = 0; i < 6 && t != null; i++) {
            if (t instanceof AuthenticationFailedException) return "Wrong email or password.";
            if (t instanceof UnknownHostException) return "Server not found — check the IMAP server name or your internet.";
            if (t instanceof SocketTimeoutException) return "The mail server took too long to answer.";
            if (t instanceof ConnectException) return "Couldn't reach the mail server (port blocked or server down).";
            if (t instanceof SSLException || (t.getMessage() != null && t.getMessage().toLowerCase(Locale.ROOT).contains("certificate")))
                return "Security certificate problem. Try the server name your host gave you, or tick \"Allow certificate mismatch\".";
            t = t.getCause();
        }
        String m = e.getMessage();
        return m == null ? e.getClass().getSimpleName() : m;
    }

    private static void closeQuietly(Store s) {
        if (s == null) return;
        try { s.close(); } catch (Exception ignored) {}
    }
}
