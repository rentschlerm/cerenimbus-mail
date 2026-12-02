package com.rentschler.cerenimbusmail;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.ComponentActivity;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.core.content.ContextCompat;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

public class MainActivity extends ComponentActivity {
    private WebView web;
    private ProgressBar progress;
    private ValueCallback<Uri[]> fileCallback;
    private int autoLoginTries = 0;
    private long pausedAt = 0;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private final ActivityResultLauncher<Intent> filePicker = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                if (fileCallback != null) {
                    fileCallback.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result.getResultCode(), result.getData()));
                    fileCallback = null;
                }
            });

    private final ActivityResultLauncher<String> notifPermission = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), granted -> {});

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Notifier.ensureChannels(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(0xFF1E3A8A);
        bar.setPadding(dp(14), 0, dp(4), 0);
        TextView title = new TextView(this);
        title.setText("Cerenimbus Mail");
        title.setTextColor(Color.WHITE);
        title.setTextSize(17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        bar.addView(barButton("⟳", v -> web.reload()));
        bar.addView(barButton("📅", v -> openCalendar()));
        bar.addView(barButton("⚙", v -> startActivity(new Intent(this, SettingsActivity.class))));
        root.addView(bar, new LinearLayout.LayoutParams(-1, dp(48)));

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setVisibility(View.GONE);
        root.addView(progress, new LinearLayout.LayoutParams(-1, dp(3)));

        web = new WebView(this);
        root.addView(web, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(root);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setSupportMultipleWindows(true);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(web, true);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                Uri u = req.getUrl();
                String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase(Locale.ROOT);
                if (scheme.equals("http") || scheme.equals("https")) {
                    // Redirects and the webmail's own pages stay in the app; links inside emails open in the browser.
                    if (!req.hasGesture() || isWebmailHost(u)) return false;
                    openExternal(u);
                    return true;
                }
                openExternal(u);
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                progress.setVisibility(View.GONE);
                maybeAutoLogin(url);
                CookieManager.getInstance().flush();
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int p) {
                progress.setVisibility(p < 100 ? View.VISIBLE : View.GONE);
                progress.setProgress(p);
            }

            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = callback;
                try {
                    Intent i = params.createIntent();
                    if (params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE)
                        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                    filePicker.launch(i);
                } catch (ActivityNotFoundException e) {
                    fileCallback = null;
                    return false;
                }
                return true;
            }

            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog, boolean userGesture, Message resultMsg) {
                // target="_blank" links: load webmail pages here, everything else in the browser.
                WebView temp = new WebView(MainActivity.this);
                temp.setWebViewClient(new WebViewClient() {
                    @Override
                    public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                        Uri u = r.getUrl();
                        if (isWebmailHost(u)) web.loadUrl(u.toString());
                        else openExternal(u);
                        v.destroy();
                        return true;
                    }
                });
                WebView.WebViewTransport t = (WebView.WebViewTransport) resultMsg.obj;
                t.setWebView(temp);
                resultMsg.sendToTarget();
                return true;
            }
        });

        web.setDownloadListener((url, userAgent, contentDisposition, mimetype, length) -> {
            String name = URLUtil.guessFileName(url, contentDisposition, mimetype);
            String mt = mimetype == null ? "" : mimetype.toLowerCase(Locale.ROOT);
            if (mt.contains("calendar") || mt.contains("ics") || name.toLowerCase(Locale.ROOT).endsWith(".ics")) {
                importIcs(url, userAgent, name, mimetype);
            } else {
                download(url, userAgent, name, mimetype);
            }
        });

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (web.canGoBack()) web.goBack();
                else moveTaskToBack(true);
            }
        });

        if (savedInstanceState != null) web.restoreState(savedInstanceState);
        else web.loadUrl(Prefs.webUrl(this));

        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this,
                Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (!Prefs.get(this).getBoolean(Prefs.MODE_MIGRATED, false)) {
            // v1.0.2 defaulted to 15-minute checks, which Android delays a lot. Switch to instant once.
            android.content.SharedPreferences.Editor ed = Prefs.get(this).edit().putBoolean(Prefs.MODE_MIGRATED, true);
            if (Prefs.get(this).getInt(Prefs.MODE, 2) == 1) ed.putInt(Prefs.MODE, 2);
            ed.apply();
        }
        Background.apply(this);
        maybeShowSetupPrompt();
    }

    private TextView barButton(String text, View.OnClickListener l) {
        TextView b = new TextView(this);
        b.setText(text);
        b.setTextColor(Color.WHITE);
        b.setTextSize(20);
        b.setGravity(Gravity.CENTER);
        b.setOnClickListener(l);
        TypedValue tv = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true);
        b.setBackgroundResource(tv.resourceId);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(44)));
        return b;
    }

    private void maybeShowSetupPrompt() {
        if (Prefs.hasAccount(this) || Prefs.get(this).getBoolean(Prefs.PROMPT_SHOWN, false)) return;
        Prefs.get(this).edit().putBoolean(Prefs.PROMPT_SHOWN, true).apply();
        new AlertDialog.Builder(this)
                .setTitle("Get new-mail notifications?")
                .setMessage("Enter your company email login once and the app will notify you of new emails, "
                        + "sign you in to webmail automatically, and let you add invites to Google Calendar.")
                .setPositiveButton("Set up", (d, w) -> startActivity(new Intent(this, SettingsActivity.class)))
                .setNegativeButton("Later", null)
                .show();
    }

    private boolean isWebmailHost(Uri u) {
        String host = u.getHost() == null ? "" : u.getHost().toLowerCase(Locale.ROOT);
        if (host.isEmpty()) return false;
        if (host.equals("cerenimbus.com") || host.endsWith(".cerenimbus.com")) return true;
        Uri home = Uri.parse(Prefs.webUrl(this));
        String homeHost = home.getHost() == null ? "" : home.getHost().toLowerCase(Locale.ROOT);
        if (host.equals(homeHost)) return true;
        String imap = Prefs.host(this).toLowerCase(Locale.ROOT);
        if (host.equals(imap)) return true;
        int port = u.getPort();
        return port == 2096 || port == 2095;
    }

    /** Fills the cPanel webmail login form with the saved account (only on the company's own server). */
    private void maybeAutoLogin(String url) {
        if (!Prefs.autoLogin(this) || !Prefs.hasAccount(this) || url == null) return;
        Uri u = Uri.parse(url);
        if (!"https".equalsIgnoreCase(u.getScheme()) || !isWebmailHost(u)) return;
        if (autoLoginTries >= 2) return; // don't loop if the password is wrong
        String js = "(function(){var u=document.getElementById('user'),p=document.getElementById('pass');"
                + "if(!u||!p||u.type==='hidden')return 'none';"
                + "u.value=" + JSONObject.quote(Prefs.email(this)) + ";"
                + "p.value=" + JSONObject.quote(Prefs.password(this)) + ";"
                + "['input','change'].forEach(function(t){u.dispatchEvent(new Event(t,{bubbles:true}));p.dispatchEvent(new Event(t,{bubbles:true}));});"
                + "var b=document.getElementById('login_submit');"
                + "if(b){b.click();return 'submitted';}"
                + "if(u.form){u.form.submit();return 'submitted';}return 'filled';})()";
        ui.postDelayed(() -> web.evaluateJavascript(js, result -> {
            if (result != null && result.contains("submitted")) autoLoginTries++;
            else if (result != null && result.contains("none")) autoLoginTries = 0; // logged in; allow re-login after session expiry
        }), 400);
    }

    private void openExternal(Uri u) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, u));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "No app can open this link", Toast.LENGTH_SHORT).show();
        }
    }

    private void openCalendar() {
        Uri uri = Uri.parse("content://com.android.calendar/time/" + System.currentTimeMillis());
        Intent i = new Intent(Intent.ACTION_VIEW, uri);
        i.setPackage("com.google.android.calendar");
        try {
            startActivity(i);
        } catch (ActivityNotFoundException e) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, uri));
            } catch (ActivityNotFoundException e2) {
                openExternal(Uri.parse("https://calendar.google.com"));
            }
        }
    }

    private void download(String url, String userAgent, String name, String mimetype) {
        try {
            DownloadManager.Request r = new DownloadManager.Request(Uri.parse(url));
            String cookies = CookieManager.getInstance().getCookie(url);
            if (cookies != null) r.addRequestHeader("Cookie", cookies);
            r.addRequestHeader("User-Agent", userAgent);
            r.setMimeType(mimetype);
            r.setTitle(name);
            r.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            r.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name);
            ((DownloadManager) getSystemService(DOWNLOAD_SERVICE)).enqueue(r);
            Toast.makeText(this, "Downloading " + name, Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            openExternal(Uri.parse(url));
        }
    }

    /** A meeting invite (.ics) attachment: read it and open it in the calendar editor. */
    private void importIcs(String url, String userAgent, String name, String mimetype) {
        Toast.makeText(this, "Opening invite in Calendar…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            Ics.Event ev = null;
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                String cookies = CookieManager.getInstance().getCookie(url);
                if (cookies != null) c.setRequestProperty("Cookie", cookies);
                c.setRequestProperty("User-Agent", userAgent);
                c.setConnectTimeout(15000);
                c.setReadTimeout(20000);
                try (InputStream in = c.getInputStream()) {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int r;
                    while ((r = in.read(buf)) != -1 && out.size() < 512 * 1024) out.write(buf, 0, r);
                    ev = Ics.parse(new String(out.toByteArray(), StandardCharsets.UTF_8));
                }
            } catch (Exception ignored) {}
            final Ics.Event found = ev;
            ui.post(() -> {
                if (found != null) {
                    try {
                        startActivity(Ics.insertIntent(found));
                        return;
                    } catch (ActivityNotFoundException ignored) {}
                }
                download(url, userAgent, name, mimetype);
            });
        }).start();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        web.saveState(outState);
    }

    @Override
    protected void onResume() {
        super.onResume();
        web.onResume();
        // cPanel webmail drops idle sessions after a few minutes. If we were away a while,
        // reopen the webmail so the saved login signs us straight back in.
        if (pausedAt > 0 && System.currentTimeMillis() - pausedAt > 4 * 60_000L
                && Prefs.autoLogin(this) && Prefs.hasAccount(this)) {
            autoLoginTries = 0;
            web.loadUrl(Prefs.webUrl(this));
        }
        pausedAt = 0;
    }

    @Override
    protected void onPause() {
        pausedAt = System.currentTimeMillis();
        web.onPause();
        CookieManager.getInstance().flush();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        web.destroy();
        super.onDestroy();
    }
}
