package com.mc.agent;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import org.json.JSONObject;

/**
 * 主界面：UI 来自 assets/web/index.html（loadDataWithBaseURL），所有交互走 NB JavaScript 桥
 * 直接调用原生（不依赖任何本地端口，避免白屏/按钮无响应）。
 */
public class MainActivity extends Activity {
    private static final String TAG = "McProxy";
    private WebView wv;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Store2.init(this);

        wv = new WebView(this);
        WebSettings s = wv.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setBuiltInZoomControls(false);
        wv.setVerticalScrollBarEnabled(true);
        wv.setBackgroundColor(0xFFFFFFFF);
        wv.addJavascriptInterface(new Bridge(), "NB");
        wv.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, String url) {
                if (url == null) return false;
                if (url.startsWith("http://127.0.0.1:") || url.startsWith("file:")) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Exception ignored) { }
                return true;
            }
        });
        setContentView(wv);

        String html = Assets.read(this, "web/index.html");
        if (html == null || html.isEmpty()) {
            wv.loadDataWithBaseURL("http://127.0.0.1/", "<h1>UI 资源缺失</h1>", "text/html", "utf-8", null);
        } else {
            wv.loadDataWithBaseURL("http://127.0.0.1/", html, "text/html", "utf-8", null);
        }
    }

    @Override public void onResume() {
        super.onResume();
        Store2.init(this);
    }

    /** 状态 JSON，供 JS 调用。 */
    public class Bridge {
        @JavascriptInterface public String state() {
            JSONObject o = new JSONObject();
            try {
                String port = String.valueOf(Store2.port());
                o.put("running", ProxyService.isRunning());
                o.put("local", NetUtil.loopback(port));
                o.put("lan", NetUtil.lanUrl(MainActivity.this, port));
                o.put("port", port);
                o.put("model", Store2.model());
                o.put("account", Store2.account());
                o.put("tokenConfigured", !Store2.authorization().isEmpty());
                o.put("apiKey", mask(Store2.apiKey()));
                o.put("overlay", canOverlay(MainActivity.this));
                o.put("battery", ignoreBattery(MainActivity.this));
            } catch (Exception ignored) { }
            return o.toString();
        }

        @JavascriptInterface public void toggle() {
            if (ProxyService.isRunning()) ProxyService.stop(MainActivity.this);
            else ProxyService.start(MainActivity.this);
        }

        @JavascriptInterface public void openLogin() {
            try { startActivity(new Intent(MainActivity.this, LoginActivity.class)); } catch (Exception ignored) { }
        }
        @JavascriptInterface public void openSetup() {
            try { startActivity(new Intent(MainActivity.this, SetupActivity.class)); } catch (Exception ignored) { }
        }
        @JavascriptInterface public void openOverlaySettings() {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                try { startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))); } catch (Exception ignored) { }
            }
        }
        @JavascriptInterface public void openBatterySettings() {
            try {
                if (Build.VERSION.SDK_INT >= 23) {
                    startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())));
                    return;
                }
            } catch (Exception ignored) { }
            try { startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); } catch (Exception ignored) { }
        }
        @JavascriptInterface public void openAppDetails() {
            try { startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))); } catch (Exception ignored) { }
        }
        @JavascriptInterface public void copyText(String t) {
            try {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                cm.setPrimaryClip(ClipData.newPlainText("mcproxy", t));
                toast("已复制");
            } catch (Exception ignored) { }
        }
        @JavascriptInterface public void toast(String t) {
            runOnUiThread(new Runnable() { public void run() {
                android.widget.Toast.makeText(MainActivity.this, t, android.widget.Toast.LENGTH_SHORT).show();
            } });
        }
    }

    private static boolean canOverlay(Context c) {
        try { return Settings.canDrawOverlays(c); } catch (Exception e) { return false; }
    }
    private static boolean ignoreBattery(Context c) {
        try {
            android.os.PowerManager pm = (android.os.PowerManager) c.getSystemService(Context.POWER_SERVICE);
            return Build.VERSION.SDK_INT >= 23 && pm.isIgnoringBatteryOptimizations(c.getPackageName());
        } catch (Exception e) { return false; }
    }
    private static String mask(String k) {
        if (k == null || k.isEmpty()) return "";
        return k.length() <= 8 ? k.substring(0, 1) + "***" : k.substring(0, 4) + "…" + k.substring(k.length() - 4);
    }
}
