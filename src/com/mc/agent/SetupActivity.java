package com.mc.agent;

import android.app.Activity;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/** 设置页：加载本地服务的 /setup 页面（含令牌粘贴、apiKey、模型、端口等）。 */
public class SetupActivity extends Activity {
    private WebView wv;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Store2.init(this);
        wv = new WebView(this);
        WebSettings s = wv.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        wv.setVerticalScrollBarEnabled(true);
        wv.setWebViewClient(new WebViewClient());
        setContentView(wv);
        if (ProxyService.isRunning()) {
            wv.loadUrl("http://127.0.0.1:" + Store2.port() + "/setup");
        } else {
            // 服务没启动时展示内置设置页，通过 8788 的原生接口操作
            wv.loadUrl("http://127.0.0.1:8788/ui#settings");
        }
    }

    @Override public void onBackPressed() {
        if (wv != null && wv.canGoBack()) wv.goBack(); else super.onBackPressed();
    }
}
