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

/**
 * 主界面：UI 直接来自 assets/web/index.html（loadDataWithBaseURL，不依赖任何本地端口），
 * 原生交互通过 NB 桥接或 UiServer(8788) 的 /app/* 接口完成。
 */
public class MainActivity extends Activity {
    private static final String TAG = "McProxy";
    private WebView wv;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Store2.init(this);
        try {
            UiServer.start(this);
        } catch (Throwable t) {
            Log.e(TAG, "UiServer start failed", t);
        }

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
            @Override public void onPageFinished(WebView v, String url) { }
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
            // 用 http://127.0.0.1/ 作为 base，页面里的 fetch('/app/state') 会打到 UiServer 的 8788
            wv.loadDataWithBaseURL("http://127.0.0.1/", html, "text/html", "utf-8", null);
        }
    }

    @Override protected void onDestroy() {
        try { UiServer.stop(); } catch (Throwable ignored) { }
        super.onDestroy();
    }

    public class Bridge {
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
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
            } catch (Exception ignored) { }
        }
        @JavascriptInterface public void copyText(String t) {
            try {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                cm.setPrimaryClip(ClipData.newPlainText("mcproxy", t));
            } catch (Exception ignored) { }
        }
        @JavascriptInterface public void toast(String t) {
            runOnUiThread(new Runnable() { public void run() {
                android.widget.Toast.makeText(MainActivity.this, t, android.widget.Toast.LENGTH_SHORT).show();
            } });
        }
    }
}
