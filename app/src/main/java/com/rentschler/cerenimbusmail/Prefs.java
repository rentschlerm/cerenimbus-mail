package com.rentschler.cerenimbusmail;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.security.crypto.EncryptedSharedPreferences;
import androidx.security.crypto.MasterKeys;

/** Settings storage. Credentials are kept in Android-Keystore-encrypted preferences. */
public final class Prefs {
    public static final String EMAIL = "email";
    public static final String PASSWORD = "password";
    public static final String HOST = "imapHost";
    public static final String PORT = "imapPort";
    public static final String WEB_URL = "webUrl";
    public static final String AUTO_LOGIN = "autoLogin";
    public static final String TRUST_CERT = "trustCert";
    public static final String MODE = "mode"; // 0 off, 1 every 15 min, 2 instant
    public static final String LAST_UID = "lastUid";
    public static final String UID_VALIDITY = "uidValidity";
    public static final String LAST_CHECK = "lastCheck";
    public static final String LAST_ERROR = "lastError";
    public static final String ERROR_NOTIFIED = "errorNotified";
    public static final String PROMPT_SHOWN = "promptShown";
    public static final String MODE_MIGRATED = "modeMigrated2";

    public static final String DEFAULT_HOST = "mail.cerenimbus.com";
    public static final int DEFAULT_PORT = 993;
    public static final String DEFAULT_WEB_URL = "https://cerenimbus.com/webmail";

    private static SharedPreferences cached;

    private Prefs() {}

    public static synchronized SharedPreferences get(Context c) {
        if (cached != null) return cached;
        Context app = c.getApplicationContext();
        try {
            String alias = MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC);
            cached = EncryptedSharedPreferences.create("secure_prefs", alias, app,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM);
        } catch (Exception e) {
            cached = app.getSharedPreferences("prefs", Context.MODE_PRIVATE);
        }
        return cached;
    }

    public static String email(Context c) { return get(c).getString(EMAIL, "").trim(); }
    public static String password(Context c) { return get(c).getString(PASSWORD, ""); }
    public static String host(Context c) {
        String h = get(c).getString(HOST, "").trim();
        return h.isEmpty() ? DEFAULT_HOST : h;
    }
    public static int port(Context c) { return get(c).getInt(PORT, DEFAULT_PORT); }
    public static String webUrl(Context c) {
        String u = get(c).getString(WEB_URL, "").trim();
        return u.isEmpty() ? DEFAULT_WEB_URL : u;
    }
    public static boolean autoLogin(Context c) { return get(c).getBoolean(AUTO_LOGIN, true); }
    public static boolean trustCert(Context c) { return get(c).getBoolean(TRUST_CERT, false); }
    public static int mode(Context c) { return get(c).getInt(MODE, 2); }

    public static boolean hasAccount(Context c) {
        return !email(c).isEmpty() && !password(c).isEmpty();
    }
}
