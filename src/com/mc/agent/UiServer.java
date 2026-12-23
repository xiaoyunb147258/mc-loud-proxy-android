package com.mc.agent;

import android.content.Context;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import org.json.JSONObject;

/** 给内嵌 UI 提供本地小接口（固定端口 8788，仅回环）：/ui /app/state /app/toggle /overlay /battery /copy。 */
public final class UiServer {
    private static HttpServer server;
    private static Context appCtx;

    private UiServer() { }

    public static synchronized void start(Context c) {
        appCtx = c.getApplicationContext();
        if (server != null) return;
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 8788), 0);
            server.createContext("/", UiServer::handle);
            server.start();
        } catch (Exception e) {
            server = null;
        }
    }

    public static synchronized void stop() {
        if (server != null) {
            try { server.stop(0); } catch (Exception ignored) { }
            server = null;
        }
    }

    private static void handle(HttpExchange ex) {
        try {
            String path = ex.getRequestURI().getPath();
            String method = ex.getRequestMethod();

            if (path.equals("/ui") || path.equals("/")) {
                send(ex, 200, "text/html; charset=utf-8", Assets.read(appCtx, "web/index.html"));
                return;
            }
            if (path.equals("/app/state") && "GET".equals(method)) {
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
                send(ex, 200, "application/json; charset=utf-8", o.toString());
                return;
            }
            if (path.equals("/app/toggle") && "POST".equals(method)) {
                if (ProxyService.isRunning()) ProxyService.stop(appCtx);
                else ProxyService.start(appCtx);
                JSONObject o = new JSONObject();
                o.put("running", ProxyService.isRunning());
                send(ex, 200, "application/json; charset=utf-8", o.toString());
                return;
            }
            if (path.equals("/overlay") && "POST".equals(method)) {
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
                send(ex, 200, "application/json; charset=utf-8", "{\"ok\":true}");
                return;
            }
            if (path.equals("/battery") && "POST".equals(method)) {
                try {
                    if (android.os.Build.VERSION.SDK_INT >= 23) {
                        android.content.Intent i = new android.content.Intent(
                                android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                android.net.Uri.parse("package:" + appCtx.getPackageName()));
                        i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                        appCtx.startActivity(i);
                    } else {
                        android.content.Intent i = new android.content.Intent(
                                android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
                        i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                        appCtx.startActivity(i);
                    }
                } catch (Exception e) {
                    try {
                        android.content.Intent i = new android.content.Intent(
                                android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                android.net.Uri.parse("package:" + appCtx.getPackageName()));
                        i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                        appCtx.startActivity(i);
                    } catch (Exception ignored) { }
                }
                send(ex, 200, "application/json; charset=utf-8", "{\"ok\":true}");
                return;
            }
            if (path.equals("/copy") && "POST".equals(method)) {
                String t = readText(ex);
                JSONObject o = new JSONObject();
                try {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager)
                            appCtx.getSystemService(Context.CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("mcproxy", t));
                    o.put("ok", true);
                } catch (Exception e) {
                    o.put("ok", false);
                }
                send(ex, 200, "application/json; charset=utf-8", o.toString());
                return;
            }
            send(ex, 404, "application/json; charset=utf-8", "{\"error\":\"not found\"}");
        } catch (Exception e) {
            try { send(ex, 500, "application/json; charset=utf-8", "{\"error\":\"internal\"}"); } catch (Exception ignored) { }
        } finally {
            try { ex.close(); } catch (Exception ignored) { }
        }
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

    private static String readText(HttpExchange ex) {
        try {
            InputStream is = ex.getRequestBody();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
            return new String(bo.toByteArray(), "UTF-8");
        } catch (Exception e) { return ""; }
    }

    private static void send(HttpExchange ex, int code, String type, String body) throws IOException {
        byte[] b = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", type);
        ex.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        ex.sendResponseHeaders(code, b.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(b); }
    }
}
