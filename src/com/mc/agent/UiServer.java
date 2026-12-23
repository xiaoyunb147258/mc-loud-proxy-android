package com.mc.agent;

import android.content.Context;
import java.util.Map;
import org.json.JSONObject;

/** UI 本地接口（固定 8788，仅回环）：/ui /app/state /app/toggle /overlay /battery /copy /setup-config。 */
public final class UiServer {
    private static TinyHttp http;
    private static Context appCtx;

    private UiServer() { }

    public static synchronized void start(Context c) {
        appCtx = c.getApplicationContext();
        if (http != null) return;
        try {
            http = new TinyHttp(new TinyHttp.Handler() {
                public void handle(TinyHttp.Req req, TinyHttp.Res res) throws Exception {
                    serve(req, res);
                }
            });
            http.start(8788, "127.0.0.1");
        } catch (Exception e) {
            http = null;
            // 8788 被占用时换一个端口重试（页面以 127.0.0.1 为 base，端口需在页面里知道）
            try {
                http = new TinyHttp(new TinyHttp.Handler() {
                    public void handle(TinyHttp.Req req, TinyHttp.Res res) throws Exception {
                        serve(req, res);
                    }
                });
                http.start(8789, "127.0.0.1");
            } catch (Exception e2) {
                http = null;
            }
        }
    }

    public static synchronized int port() {
        return http == null ? 0 : 8788;
    }

    public static synchronized void stop() {
        if (http != null) {
            try { http.stop(); } catch (Exception ignored) { }
            http = null;
        }
    }

    private static void serve(TinyHttp.Req req, TinyHttp.Res res) throws Exception {
        String path = req.path;
        String m = req.method;

        if (path.equals("/ui") || path.equals("/")) {
            String html = Assets.read(appCtx, "web/index.html");
            if (html == null || html.isEmpty()) html = "<h1>UI 资源缺失</h1>";
            res.send(200, "text/html; charset=utf-8", html);
            return;
        }
        if (path.equals("/app/state") && "GET".equals(m)) {
            JSONObject o = new JSONObject();
            String port = String.valueOf(Store2.port());
            o.put("running", ProxyService.isRunning());
            o.put("local", NetUtil.loopback(port));
            o.put("lan", NetUtil.lanUrl(appCtx, port));
            o.put("port", port);
            o.put("model", Store2.model());
            o.put("account", Store2.account());
            o.put("tokenConfigured", !Store2.authorization().isEmpty());
            o.put("apiKey", mask(Store2.apiKey()));
            o.put("overlay", canOverlay(appCtx));
            o.put("battery", ignoreBattery(appCtx));
            res.send(200, "application/json; charset=utf-8", o.toString());
            return;
        }
        if (path.equals("/app/toggle") && "POST".equals(m)) {
            if (ProxyService.isRunning()) ProxyService.stop(appCtx);
            else ProxyService.start(appCtx);
            JSONObject o = new JSONObject();
            o.put("running", ProxyService.isRunning());
            res.send(200, "application/json; charset=utf-8", o.toString());
            return;
        }
        if (path.equals("/setup/config") && "POST".equals(m)) {
            JSONObject b = new JSONObject();
            try { b = new JSONObject(req.bodyText()); } catch (Exception ignored) { }
            if (b.has("apiKey")) Store2.set("apiKey", b.optString("apiKey"));
            if (b.has("model")) Store2.set("model", b.optString("model"));
            if (b.has("port")) { try { Store2.set("port", String.valueOf(b.getInt("port"))); } catch (Exception ignored) { } }
            if (b.has("adminToken")) Store2.set("adminToken", b.optString("adminToken"));
            res.send(200, "application/json; charset=utf-8", "{\"ok\":true}");
            return;
        }
        if (path.equals("/setup") && "POST".equals(m)) {
            JSONObject b = new JSONObject();
            try { b = new JSONObject(req.bodyText()); } catch (Exception ignored) { }
            String raw = b.optString("text", b.optString("authorization", ""));
            String auth = Auth.extractBasic(raw);
            String token = b.optString("token", "");
            if (auth == null && !token.isEmpty()) auth = Auth.fromLogin(b.optString("account", ""), token, null);
            if (auth != null) {
                Store2.set("authorization", auth);
                Map<String, String> p = Auth.splitBasic(auth);
                if (p.containsKey("account")) Store2.set("account", p.get("account"));
                res.send(200, "application/json; charset=utf-8", "{\"ok\":true}");
            } else {
                res.send(400, "application/json; charset=utf-8", "{\"error\":\"invalid token\"}");
            }
            return;
        }
        if (path.equals("/overlay") && "POST".equals(m)) {
            openOverlay();
            res.send(200, "application/json; charset=utf-8", "{\"ok\":true}");
            return;
        }
        if (path.equals("/battery") && "POST".equals(m)) {
            openBattery();
            res.send(200, "application/json; charset=utf-8", "{\"ok\":true}");
            return;
        }
        if (path.equals("/copy") && "POST".equals(m)) {
            try {
                android.content.ClipboardManager cm = (android.content.ClipboardManager)
                        appCtx.getSystemService(Context.CLIPBOARD_SERVICE);
                cm.setPrimaryClip(android.content.ClipData.newPlainText("mcproxy", req.bodyText()));
                res.send(200, "application/json; charset=utf-8", "{\"ok\":true}");
            } catch (Exception e) {
                res.send(200, "application/json; charset=utf-8", "{\"ok\":false}");
            }
            return;
        }
        res.send(404, "application/json; charset=utf-8", "{\"error\":\"not found\"}");
    }

    private static void openOverlay() {
        try {
            android.content.Intent i = new android.content.Intent(
                    android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    android.net.Uri.parse("package:" + appCtx.getPackageName()));
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            appCtx.startActivity(i);
        } catch (Exception e) {
            try {
                android.content.Intent i = new android.content.Intent(
                        android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.parse("package:" + appCtx.getPackageName()));
                i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                appCtx.startActivity(i);
            } catch (Exception ignored) { }
        }
    }

    private static void openBattery() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 23) {
                android.content.Intent i = new android.content.Intent(
                        android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        android.net.Uri.parse("package:" + appCtx.getPackageName()));
                i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                appCtx.startActivity(i);
                return;
            }
        } catch (Exception ignored) { }
        try {
            android.content.Intent i = new android.content.Intent(
                    android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            appCtx.startActivity(i);
        } catch (Exception ignored) { }
    }

    private static boolean canOverlay(Context c) {
        try { return android.provider.Settings.canDrawOverlays(c); } catch (Exception e) { return false; }
    }

    private static boolean ignoreBattery(Context c) {
        try {
            android.os.PowerManager pm = (android.os.PowerManager) c.getSystemService(Context.POWER_SERVICE);
            return android.os.Build.VERSION.SDK_INT >= 23 && pm.isIgnoringBatteryOptimizations(c.getPackageName());
        } catch (Exception e) { return false; }
    }

    private static String mask(String k) {
        if (k == null || k.isEmpty()) return "";
        return k.length() <= 8 ? k.substring(0, 1) + "***" : k.substring(0, 4) + "…" + k.substring(k.length() - 4);
    }
}
