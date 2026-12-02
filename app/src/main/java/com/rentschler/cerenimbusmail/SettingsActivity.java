package com.rentschler.cerenimbusmail;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.activity.ComponentActivity;

import java.text.DateFormat;
import java.util.Date;

public class SettingsActivity extends ComponentActivity {
    private EditText email, password, host, port, webUrl;
    private CheckBox autoLogin, trustCert;
    private RadioGroup mode;
    private TextView status;
    private Button save;
    private TextView batteryStatus;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        SharedPreferences p = Prefs.get(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        TextView header = new TextView(this);
        header.setText("‹  Notifications & account");
        header.setTextColor(Color.WHITE);
        header.setTextSize(18);
        header.setTypeface(Typeface.DEFAULT_BOLD);
        header.setBackgroundColor(0xFF1E3A8A);
        header.setPadding(dp(16), dp(14), dp(16), dp(14));
        header.setOnClickListener(v -> finish());
        root.addView(header);

        ScrollView scroll = new ScrollView(this);
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(18), dp(12), dp(18), dp(32));
        scroll.addView(form);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        form.addView(note("Your company email login. It's stored encrypted on this phone and used only to talk to your mail server."));
        email = field(form, "Email address", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, Prefs.email(this));
        email.setHint("you@cerenimbus.com");
        password = field(form, "Password", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, Prefs.password(this));

        form.addView(section("New-mail notifications"));
        mode = new RadioGroup(this);
        mode.addView(radio(0, "Off"));
        mode.addView(radio(1, "Every 10–15 minutes (lighter on battery, can be delayed)"));
        mode.addView(radio(2, "Instant — recommended (keeps a small silent notification)"));
        mode.check(1000 + Prefs.mode(this));
        form.addView(mode);

        Button battery = new Button(this);
        battery.setText("Let it run in the background");
        battery.setAllCaps(false);
        battery.setOnClickListener(v -> askBatteryExemption());
        form.addView(battery);
        batteryStatus = note("");
        form.addView(batteryStatus);

        Button autostart = new Button(this);
        autostart.setText("Phone's Auto-start setting");
        autostart.setAllCaps(false);
        autostart.setOnClickListener(v -> openAutostart());
        form.addView(autostart);
        form.addView(note("Xiaomi, Oppo, Vivo, Realme, Huawei and Samsung phones stop apps in the background on their own. "
                + "Turn ON Auto-start for Cerenimbus Mail, and set Battery to \"No restrictions\" / \"Unrestricted\". "
                + "Also don't swipe the app away from Recents (on Xiaomi you can lock it there)."));

        autoLogin = new CheckBox(this);
        autoLogin.setText("Sign in to webmail automatically");
        autoLogin.setChecked(Prefs.autoLogin(this));
        form.addView(autoLogin);

        form.addView(section("Server (usually no need to change)"));
        host = field(form, "IMAP server", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, Prefs.host(this));
        port = field(form, "IMAP port (SSL)", InputType.TYPE_CLASS_NUMBER, String.valueOf(Prefs.port(this)));
        webUrl = field(form, "Webmail address", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, Prefs.webUrl(this));
        trustCert = new CheckBox(this);
        trustCert.setText("Allow certificate mismatch (only if connecting fails with a certificate error)");
        trustCert.setChecked(Prefs.trustCert(this));
        form.addView(trustCert);

        save = new Button(this);
        save.setText("Save & test connection");
        save.setAllCaps(false);
        save.setTextColor(Color.WHITE);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF2563EB);
        bg.setCornerRadius(dp(10));
        save.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(52));
        lp.topMargin = dp(18);
        form.addView(save, lp);
        save.setOnClickListener(v -> saveAndTest());

        status = new TextView(this);
        status.setPadding(0, dp(14), 0, 0);
        status.setTextSize(14);
        form.addView(status);
        showStatus(p);

        setContentView(root);
    }

    private void showStatus(SharedPreferences p) {
        long last = p.getLong(Prefs.LAST_CHECK, 0);
        String err = p.getString(Prefs.LAST_ERROR, null);
        StringBuilder sb = new StringBuilder();
        if (last > 0) sb.append("Last successful check: ")
                .append(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(new Date(last)));
        if (err != null) sb.append(sb.length() > 0 ? "\n" : "").append("Last problem: ").append(err);
        status.setTextColor(err != null ? 0xFFB91C1C : 0xFF374151);
        status.setText(sb.toString());
    }

    private void saveAndTest() {
        String e = email.getText().toString().trim();
        String pw = password.getText().toString();
        int prt;
        try { prt = Integer.parseInt(port.getText().toString().trim()); } catch (Exception ex) { prt = Prefs.DEFAULT_PORT; }
        int m = mode.getCheckedRadioButtonId() - 1000;
        if (m < 0) m = 1;

        SharedPreferences p = Prefs.get(this);
        boolean accountChanged = !e.equalsIgnoreCase(Prefs.email(this)) || !host.getText().toString().trim().equalsIgnoreCase(Prefs.host(this));
        SharedPreferences.Editor ed = p.edit()
                .putString(Prefs.EMAIL, e)
                .putString(Prefs.PASSWORD, pw)
                .putString(Prefs.HOST, host.getText().toString().trim())
                .putInt(Prefs.PORT, prt)
                .putString(Prefs.WEB_URL, webUrl.getText().toString().trim())
                .putBoolean(Prefs.AUTO_LOGIN, autoLogin.isChecked())
                .putBoolean(Prefs.TRUST_CERT, trustCert.isChecked())
                .putInt(Prefs.MODE, m);
        if (accountChanged) ed.remove(Prefs.LAST_UID).remove(Prefs.UID_VALIDITY);
        ed.apply();

        if (e.isEmpty() || pw.isEmpty()) {
            Background.apply(this);
            status.setTextColor(0xFFB91C1C);
            status.setText("Enter your email and password to get notifications.");
            return;
        }
        save.setEnabled(false);
        status.setTextColor(0xFF374151);
        status.setText("Connecting to " + Prefs.host(this) + "…");
        final int chosen = m;
        new Thread(() -> {
            String result = MailChecker.test(this);
            ui.post(() -> {
                save.setEnabled(true);
                boolean ok = result.startsWith("Connected");
                status.setTextColor(ok ? 0xFF047857 : 0xFFB91C1C);
                status.setText(chosen == 0 && ok ? "Connected ✓ (notifications are turned off)" : result);
                Background.apply(this);
            });
        }).start();
    }

    @SuppressLint("BatteryLife")
    private void askBatteryExemption() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (Build.VERSION.SDK_INT >= 23 && !pm.isIgnoringBatteryOptimizations(getPackageName())) {
                startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                        .setData(Uri.parse("package:" + getPackageName())));
            } else {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                        .setData(Uri.parse("package:" + getPackageName())));
            }
        } catch (Exception ex) {
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        }
    }

    /** Opens the manufacturer's auto-start / background manager, falling back to app info. */
    private void openAutostart() {
        String[][] targets = {
                {"com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"},
                {"com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"},
                {"com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"},
                {"com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity"},
                {"com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"},
                {"com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"},
                {"com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"},
                {"com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"},
                {"com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity"},
                {"com.asus.mobilemanager", "com.asus.mobilemanager.autostart.AutoStartActivity"},
        };
        for (String[] t : targets) {
            try {
                Intent i = new Intent().setClassName(t[0], t[1]).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                return;
            } catch (Exception ignored) {}
        }
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .setData(Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        }
    }

    private TextView section(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(15);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(0xFF1E3A8A);
        t.setPadding(0, dp(22), 0, dp(4));
        return t;
    }

    private TextView note(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(13);
        t.setTextColor(0xFF6B7280);
        t.setPadding(0, dp(4), 0, dp(4));
        return t;
    }

    private RadioButton radio(int id, String text) {
        RadioButton r = new RadioButton(this);
        r.setId(1000 + id);
        r.setText(text);
        return r;
    }

    private EditText field(LinearLayout parent, String label, int inputType, String value) {
        TextView l = new TextView(this);
        l.setText(label);
        l.setTextSize(13);
        l.setTextColor(0xFF374151);
        l.setPadding(0, dp(12), 0, 0);
        parent.addView(l);
        EditText e = new EditText(this);
        e.setInputType(inputType);
        e.setSingleLine(true);
        e.setText(value);
        e.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(e, new LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT));
        return e;
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (status != null) showStatus(Prefs.get(this));
        if (batteryStatus != null) {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            boolean ok = Build.VERSION.SDK_INT < 23 || pm.isIgnoringBatteryOptimizations(getPackageName());
            batteryStatus.setTextColor(ok ? 0xFF047857 : 0xFFB91C1C);
            batteryStatus.setText(ok ? "✓ Background running allowed" : "⚠ Battery saver can hold notifications — tap the button above and choose Allow");
        }
        View v = getCurrentFocus();
        if (v == null && email != null && email.getText().length() == 0) email.requestFocus();
    }
}
