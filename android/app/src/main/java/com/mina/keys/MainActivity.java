package com.mina.keys;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.ContentValues;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Environment;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Keys: the page runs in a WebView behind a lock that always asks for the fingerprint (or the screen lock)
 * when the app opens and when it comes back after 30 seconds away. Screenshots and the recent-apps preview are blocked.
 */
public class MainActivity extends Activity {
    private static final int PICK = 1, LOCK = 6;
    private WebView web;
    private ValueCallback<Uri[]> fileCallback;
    private LinearLayout lockView;
    private TextView lockMsg;
    private boolean unlocked = false, authing = false;
    private long leftAt = 0;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE);
        web = new WebView(this);
        FrameLayout root = new FrameLayout(this);
        root.addView(web, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        lockView = buildLockView();
        root.addView(lockView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);
        applyBars(isNight());
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        web.addJavascriptInterface(new Bridge(), "Android");
        web.addJavascriptInterface(new M3Update(this, web, "keys"), "M3U");
        web.addJavascriptInterface(new M3Feedback(this, web), "M3");
        web.addJavascriptInterface(new MKNative(this, web), "MKN");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if ("file".equals(u.getScheme())) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) { }
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = cb;
                Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                try { startActivityForResult(Intent.createChooser(i, L("اختار الملف", "Choose a file")), PICK); }
                catch (Exception e) { fileCallback = null; return false; }
                return true;
            }
        });
        if (state != null) web.restoreState(state);
        else web.loadUrl("file:///android_asset/index.html");
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == LOCK) { authing = false; if (res == RESULT_OK) authOk(); else authFailed(L("متفتحش.", "Not opened.")); return; }
        if (req != PICK || fileCallback == null) return;
        Uri[] out = null;
        if (res == RESULT_OK && data != null && data.getData() != null) out = new Uri[]{ data.getData() };
        fileCallback.onReceiveValue(out);
        fileCallback = null;
    }

    /* ---------- the lock screen ---------- */

    private LinearLayout buildLockView() {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setGravity(Gravity.CENTER);
        v.setBackgroundColor(Color.rgb(7, 18, 38));
        v.setClickable(true);
        TextView ic = new TextView(this);
        ic.setText("🔒");
        ic.setTextSize(54);
        ic.setGravity(Gravity.CENTER);
        v.addView(ic);
        TextView t = new TextView(this);
        t.setText("Keys");
        t.setTextColor(Color.rgb(230, 237, 248));
        t.setTextSize(26);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(12), 0, 0);
        v.addView(t);
        lockMsg = new TextView(this);
        lockMsg.setText(L("استخدم البصمة أو قفل الشاشة للفتح.", "Use your fingerprint or screen lock to open."));
        lockMsg.setTextColor(Color.rgb(155, 171, 196));
        lockMsg.setTextSize(15);
        lockMsg.setGravity(Gravity.CENTER);
        lockMsg.setPadding(dp(24), dp(10), dp(24), dp(22));
        v.addView(lockMsg);
        Button b = new Button(this);
        b.setText(L("فتح", "Open"));
        b.setAllCaps(false);
        b.setTextSize(17);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(Color.rgb(4, 18, 43));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.rgb(141, 184, 255));
        bg.setCornerRadius(dp(28));
        b.setBackground(bg);
        b.setStateListAnimator(null);
        b.setPadding(dp(40), 0, dp(40), 0);
        b.setMinWidth(dp(160));
        b.setOnClickListener(x -> auth());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(54));
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        v.addView(b, lp);
        return v;
    }

    /** The language chosen in the app (saved by the page through setLang); before that, the phone's language. */
    private boolean en() {
        String l = getSharedPreferences("keys", MODE_PRIVATE).getString("lang", "");
        if (l.isEmpty()) return !"ar".equals(java.util.Locale.getDefault().getLanguage());
        return "en".equals(l);
    }
    private String L(String ar, String en) { return en() ? en : ar; }

    private int dp(float x) { return Math.round(x * getResources().getDisplayMetrics().density); }

    private boolean deviceSecure() {
        KeyguardManager km = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
        return km != null && km.isDeviceSecure();
    }

    private void auth() {
        if (authing) return;
        if (!deviceSecure()) {
            // no fingerprint and no screen lock on this phone: the app cannot be protected, so it stays closed
            lockMsg.setText(L("الموبايل مفيهوش بصمة ولا قفل شاشة.\nفعّل قفل الشاشة من إعدادات الموبايل الأول، وبعدين افتح التطبيق.", "This phone has no fingerprint or screen lock.\nTurn on a screen lock in the phone settings first, then open the app."));
            return;
        }
        authing = true;
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                BiometricPrompt.Builder b = new BiometricPrompt.Builder(this).setTitle(L("فتح Keys", "Open Keys")).setSubtitle(L("البصمة أو الوجه أو قفل الشاشة", "Fingerprint, face or screen lock"));
                if (Build.VERSION.SDK_INT >= 30) b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK | BiometricManager.Authenticators.DEVICE_CREDENTIAL);
                else if (Build.VERSION.SDK_INT >= 29) b.setDeviceCredentialAllowed(true);
                else b.setNegativeButton(L("إلغاء", "Cancel"), getMainExecutor(), (d, w) -> { authing = false; authFailed(L("متفتحش.", "Not opened.")); });
                b.build().authenticate(new CancellationSignal(), getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
                    @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult r) { authing = false; authOk(); }
                    @Override public void onAuthenticationError(int code, CharSequence msg) { authing = false; authFailed(String.valueOf(msg)); }
                });
            } else {
                KeyguardManager km = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
                Intent i = km.createConfirmDeviceCredentialIntent(L("فتح Keys", "Open Keys"), L("استخدم قفل الشاشة", "Use your screen lock"));
                if (i == null) { authing = false; authFailed(L("مقدرتش أطلب القفل.", "Could not ask for the screen lock.")); return; }
                startActivityForResult(i, LOCK);
            }
        } catch (Exception e) {
            authing = false;
            authFailed(e.getMessage() == null ? L("مقدرتش أطلب البصمة.", "Could not ask for the fingerprint.") : e.getMessage());
        }
    }

    private void authOk() {
        unlocked = true;
        lockView.setVisibility(View.GONE);
        web.evaluateJavascript("window.onUnlock&&window.onUnlock()", null);
    }

    private void authFailed(String why) { lockMsg.setText(why + L("\nدوس فتح عشان تحاول تاني.", "\nTap Open to try again.")); }

    @Override
    protected void onStop() { super.onStop(); leftAt = System.currentTimeMillis(); }

    @Override
    protected void onStart() {
        super.onStart();
        if (leftAt > 0 && System.currentTimeMillis() - leftAt > 30000) unlocked = false;
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!unlocked) { lockView.setVisibility(View.VISIBLE); auth(); }
        else { lockView.setVisibility(View.GONE); web.evaluateJavascript("window.onResumeApp&&window.onResumeApp()", null); }
    }

    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        if (web != null) web.evaluateJavascript("window.onDeviceTheme&&window.onDeviceTheme(" + isNight() + ")", null);
    }

    private boolean isNight() {
        return (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    private void applyBars(boolean dark) {
        int c = dark ? Color.rgb(7, 18, 38) : Color.rgb(241, 244, 249);
        getWindow().setStatusBarColor(c);
        getWindow().setNavigationBarColor(c);
        View d = getWindow().getDecorView();
        int f = d.getSystemUiVisibility();
        int light = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | (Build.VERSION.SDK_INT >= 26 ? View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0);
        d.setSystemUiVisibility(dark ? (f & ~light) : (f | light));
    }

    @Override
    protected void onSaveInstanceState(Bundle out) { super.onSaveInstanceState(out); web.saveState(out); }

    @Override
    public void onBackPressed() {
        web.evaluateJavascript("(function(){try{return !!(window.MK&&MK.back())}catch(e){return false}})()", v -> {
            if ("true".equals(v)) return;
            if (web.canGoBack()) { web.goBack(); return; }
            web.evaluateJavascript("(function(){try{return !!(window.MK&&MK.home())}catch(e){return false}})()", h -> {
                if (!"true".equals(h)) moveTaskToBack(true);
            });
        });
    }

    /* ---------- window.Android ---------- */

    private class Bridge {
        @JavascriptInterface
        public boolean isDark() { return isNight(); }

        @JavascriptInterface
        public void setBars(final String color, final boolean darkIcons) {
            runOnUiThread(() -> {
                try {
                    getWindow().setStatusBarColor(Color.parseColor(color));
                    View d = getWindow().getDecorView();
                    int f = d.getSystemUiVisibility();
                    d.setSystemUiVisibility(darkIcons ? (f | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR) : (f & ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR));
                } catch (Exception ignored) { }
            });
        }

        @JavascriptInterface
        public void setNav(final String color, final boolean darkIcons) {
            runOnUiThread(() -> {
                try {
                    getWindow().setNavigationBarColor(Color.parseColor(color));
                    if (Build.VERSION.SDK_INT >= 26) {
                        View d = getWindow().getDecorView();
                        int f = d.getSystemUiVisibility();
                        d.setSystemUiVisibility(darkIcons ? (f | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR) : (f & ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR));
                    }
                } catch (Exception ignored) { }
            });
        }

        @JavascriptInterface
        public void setLang(String lang) {
            getSharedPreferences("keys", MODE_PRIVATE).edit().putString("lang", "en".equals(lang) ? "en" : "ar").apply();
        }

        /** Saves a backup file in Downloads. */
        @JavascriptInterface
        public String saveFile(String name, String text) {
            try {
                byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues cv = new ContentValues();
                    cv.put(MediaStore.Downloads.DISPLAY_NAME, name);
                    cv.put(MediaStore.Downloads.MIME_TYPE, "application/json");
                    cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                    Uri u = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                    try (OutputStream o = getContentResolver().openOutputStream(u)) { o.write(bytes); }
                    return "Downloads";
                }
                File f = new File(getExternalFilesDir(null), name);
                try (FileOutputStream o = new FileOutputStream(f)) { o.write(bytes); }
                return f.getParent();
            } catch (Exception e) { return ""; }
        }

        /** Opens WhatsApp or the share sheet with a text (the activation code for a customer). */
        @JavascriptInterface
        public void share(final String text) {
            runOnUiThread(() -> {
                try {
                    Intent i = new Intent(Intent.ACTION_SEND);
                    i.setType("text/plain");
                    i.putExtra(Intent.EXTRA_TEXT, text);
                    startActivity(Intent.createChooser(i, L("إرسال الكود", "Send the code")));
                } catch (Exception ignored) { }
            });
        }
    }
}
