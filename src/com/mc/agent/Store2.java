package com.mc.agent;

import android.content.Context;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.UUID;

/** 全局配置读写（SQLite）。 */
public final class Store2 {
    private static Store s;

    public static synchronized void init(Context c) {
        if (s == null) s = new Store(c.getApplicationContext());
    }

    public static String get(String k, String def) {
        if (s == null) return def;
        String v = s.get(k, def);
        return v;
    }

    public static void set(String k, String v) {
        if (s == null) return;
        s.set(k, v);
    }

    public static String authorization() { return get("authorization", ""); }
    public static String account() { return get("account", ""); }
    public static String userId() { return get("userId", ""); }
    public static String apiKey() { return get("apiKey", ""); }
    public static String adminToken() { return get("adminToken", ""); }
    public static String baseUrl() {
        String b = get("baseUrl", "https://ai.yun.139.com");
        while (b.endsWith("/")) b = b.substring(0, b.length() - 1);
        return b;
    }
    public static String sourceChannel() { return get("sourceChannel", "101"); }
    public static String model() { return get("model", "huoshan_deepseek_v4_1_flash"); }
    public static int port() {
        try { return Integer.parseInt(get("port", "8787").trim()); } catch (Exception e) { return 8787; }
    }
    public static String host() { return get("host", "0.0.0.0"); }
    public static boolean forceLlm() { return "1".equals(get("forceLlm", "1")); }
    public static String identityMode() { return get("identityMode", "always"); }
    public static String sessions() { return get("sessions", "{}"); }
    public static void setSessions(String json) { set("sessions", json == null ? "{}" : json); }

    public static String uuid() { return UUID.randomUUID().toString(); }

    public static String localIso() {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US);
        return f.format(new Date());
    }
}
