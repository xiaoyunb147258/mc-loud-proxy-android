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
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/** 主界面：WebView 加载内嵌 UI（assets/web/index.html），通过 /app/* 原生接口控制网关。 */
public class MainActivity extends Activity {
    private WebView wv;

    private static final String PAGE_URL = "http://127.0.0.1:8788/ui";

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Store2.init(this);
        wv = new WebView(this);
        WebSettings s = wv.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setBuiltInZoomControls(false);
        wv.setVerticalScrollBarEnabled(true);
        wv.addJavascriptInterface(new Bridge(), "NB");
        wv.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, String url) {
                if (url.startsWith("http://127.0.0.1:")) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Exception ignored) { }
                return true;
            }
        });
        setContentView(wv);
        UiServer.start(this);
        wv.loadUrl("http://127.0.0.1:8788/ui");
    }

    @Override protected void onDestroy() {
        try { UiServer.stop(); } catch (Exception ignored) { }
        super.onDestroy();
    }

    public class Bridge {
        @JavascriptInterface public void openLogin() {
            startActivity(new Intent(MainActivity.this, LoginActivity.class));
        }
        @JavascriptInterface public void openSetup() {
            startActivity(new Intent(MainActivity.this, SetupActivity.class));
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
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("mcproxy", t));
        }
        @JavascriptInterface public void toast(String t) {
            runOnUiThread(new Runnable() { public void run() { android.widget.Toast.makeText(MainActivity.this, t, android.widget.Toast.LENGTH_SHORT).show(); } });
        }
    }
}
