package com.mc.agent;

import android.app.Activity;
import android.content.Context;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.os.Bundle;
import android.util.Log;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import org.json.JSONObject;

/**
 * 设置页：直接展示内嵌设置面板（令牌粘贴、apiKey、模型、端口），
 * 全部通过 NB 桥操作原生，不依赖 HTTP 端口。
 */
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
        wv.addJavascriptInterface(new Bridge(), "NB");
        wv.setWebViewClient(new WebViewClient());
        setContentView(wv);
        String html = Assets.read(this, "web/setup.html");
        wv.loadDataWithBaseURL("http://127.0.0.1/", html == null ? "<h1>setup 页面缺失</h1>" : html, "text/html", "utf-8", null);
    }

    public class Bridge {
        @JavascriptInterface public String state() {
            JSONObject o = new JSONObject();
            try {
                o.put("ok", true).put("version", "1.7.2-apk").put("host", Store2.host()).put("port", Store2.port())
                        .put("model", Store2.model()).put("account", Store2.account())
                        .put("apiKey", mask(Store2.apiKey())).put("adminToken", mask(Store2.adminToken()))
                        .put("authorizationConfigured", !Store2.authorization().isEmpty())
                        .put("identityMode", Store2.identityMode()).put("forceLlm", Store2.forceLlm());
            } catch (Exception ignored) { }
            return o.toString();
        }

        @JavascriptInterface public String saveToken(String raw, String account) {
            try {
                String auth = Auth.extractBasic(raw);
                if (auth == null) return "{\"ok\":false,\"error\":\"没找到合法令牌\"}";
                Store2.set("authorization", auth);
                java.util.Map<String, String> p = Auth.splitBasic(auth);
                if (p.containsKey("account")) Store2.set("account", p.get("account"));
                if (p.containsKey("token")) Store2.set("realToken", p.get("token"));
                return "{\"ok\":true}";
            } catch (Exception e) {
                return "{\"ok\":false,\"error\":\"保存失败\"}";
            }
        }

        @JavascriptInterface public String saveConfig(String apiKey, String adminToken, String model, String port, String identityMode, boolean forceLlm) {
            try {
                if (apiKey != null) Store2.set("apiKey", apiKey);
                if (adminToken != null) Store2.set("adminToken", adminToken);
                if (model != null && !model.isEmpty()) Store2.set("model", model);
                if (port != null && !port.isEmpty()) Store2.set("port", port);
                if (identityMode != null) Store2.set("identityMode", identityMode);
                Store2.set("forceLlm", forceLlm ? "1" : "0");
                return "{\"ok\":true,\"restartRequired\":[\"port\"]}";
            } catch (Exception e) {
                return "{\"ok\":false,\"error\":\"保存失败\"}";
            }
        }

        @JavascriptInterface public String paste() {
            try {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                ClipData cd = cm.getPrimaryClip();
                if (cd != null && cd.getItemCount() > 0) {
                    CharSequence t = cd.getItemAt(0).coerceToText(SetupActivity.this);
                    return t == null ? "" : t.toString();
                }
            } catch (Exception ignored) { }
            return "";
        }
        @JavascriptInterface public String genKey() {
            String k = "sk-" + Long.toHexString(System.nanoTime()) + Long.toHexString(System.currentTimeMillis());
            return k;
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
                android.widget.Toast.makeText(SetupActivity.this, t, android.widget.Toast.LENGTH_SHORT).show();
            } });
        }
    }

    private static String mask(String k) {
        if (k == null || k.isEmpty()) return "";
        return k.length() <= 8 ? k.substring(0, 1) + "***" : k.substring(0, 4) + "…" + k.substring(k.length() - 4);
    }
}
