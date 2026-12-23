package com.mc.agent;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/** 内置网页登录页：加载原项目使用的云盘网页登录入口，抓取登录响应中的令牌并推送给本地服务。 */
public class LoginActivity extends Activity {
    private WebView wv;

    private static final String HOME = "https://yun.139.com/w/#/";

    private static final String JS =
        "javascript:(function(){"
      + "if(window.__mcHook)return;window.__mcHook=1;"
      + "var seen={};"
      + "function send(o){try{var s=JSON.stringify(o);if(seen[s])return;seen[s]=1;MB.post(s);}catch(e){}}"
      + "function isTok(v){return typeof v==='string'&&v.length>16&&(v.indexOf('|')>0||/^Basic\\s/.test(v));}"
      + "function phone(){try{var i=document.querySelectorAll('input');for(var j=0;j<i.length;j++){var v=i[j].value||'';if(/^1[3-9]\\d{9}$/.test(v)){try{localStorage.setItem('__mcPhone',v);}catch(e){}return v;}}}catch(e){}"
      + "try{var s=localStorage.getItem('__mcPhone');if(s)return s;}catch(e){}return '';}"
      + "function scan(o,d){if(!o||typeof o!=='object'||d>3)return;"
      + "try{if(isTok(o.token))send({token:o.token,account:phone()});"
      + "else if(isTok(o.authToken))send({token:o.authToken,account:phone()});}catch(e){}"
      + "for(var k in o){try{if(o[k]&&typeof o[k]==='object')scan(o[k],d+1);}catch(e){}}"
      + "}"
      + "var P=JSON.parse;JSON.parse=function(t,r){var o=P.call(this,t,r);try{scan(o,0);}catch(e){}return o;};"
      + "var F=window.fetch;if(F){window.fetch=function(){try{var a=arguments,b=a[1];if(b&&b.headers){var h=b.headers;var v=(h.get?h.get('authorization'):h.authorization);if(v&&/^Basic\\s/.test(v))send({authorization:v});}}catch(e){}return F.apply(this,a);};}"
      + "var X=XMLHttpRequest.prototype.setRequestHeader;"
      + "XMLHttpRequest.prototype.setRequestHeader=function(k,v){try{if(/^authorization$/i.test(k)&&/^Basic\\s/.test(v))send({authorization:v});}catch(e){}return X.apply(this,arguments);};"
      + "})()";

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Store2.init(this);
        wv = new WebView(this);
        WebSettings s = wv.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setLoadWithOverviewMode(false);
        s.setUseWideViewPort(false);
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setUserAgentString("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                + "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36");
        wv.setBackgroundColor(0xFFFFFFFF);
        wv.setVerticalScrollBarEnabled(true);
        wv.setHorizontalScrollBarEnabled(false);
        wv.addJavascriptInterface(new Bridge(), "MB");
        wv.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView v, String url) {
                v.loadUrl(JS);
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v, String url) {
                return false;
            }
        });
        setContentView(wv);
        wv.loadUrl(HOME);
    }

    @Override public void onBackPressed() {
        if (wv != null && wv.canGoBack()) wv.goBack(); else super.onBackPressed();
    }

    private void forward(final String payload) {
        new Thread(new Runnable() {
            public void run() {
                boolean ok = false;
                // 1) 直接写本地配置（不依赖代理是否运行）
                try {
                    org.json.JSONObject o = new org.json.JSONObject(payload);
                    String token = o.optString("token", "");
                    String account = o.optString("account", "");
                    String authHeader = o.optString("authorization", "");
                    String auth = Auth.extractBasic(authHeader != null && !authHeader.isEmpty() ? authHeader : "");
                    if (auth == null && !token.isEmpty()) auth = Auth.fromLogin(account, token, null);
                    if (auth != null) {
                        Store2.init(LoginActivity.this);
                        Store2.set("authorization", auth);
                        java.util.Map<String, String> p = Auth.splitBasic(auth);
                        if (p.containsKey("account")) Store2.set("account", p.get("account"));
                        if (p.containsKey("token")) Store2.set("realToken", p.get("token"));
                        ok = true;
                    }
                } catch (Exception ignored) { }
                // 2) 同时推给代理的 /setup（若代理已在运行，保持一致）
                try {
                    Http.Resp r = Http.request("http://127.0.0.1:" + Store2.port() + "/setup", "POST", null, payload, 3000, 5000);
                    if (r.code == 200) ok = true;
                } catch (Exception ignored) { }
                final boolean done = ok;
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (done) {
                            android.widget.Toast.makeText(LoginActivity.this, "令牌已写入代理 ✓", android.widget.Toast.LENGTH_LONG).show();
                            finish();
                        } else {
                            android.widget.Toast.makeText(LoginActivity.this, "未收到令牌，若已登录可稍后重试", android.widget.Toast.LENGTH_SHORT).show();
                        }
                    }
                });
            }
        }).start();
    }

    public class Bridge {
        @android.webkit.JavascriptInterface
        public void post(String s) { forward(s); }
    }
}
