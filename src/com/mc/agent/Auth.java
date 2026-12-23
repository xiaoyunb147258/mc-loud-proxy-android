package com.mc.agent;

import android.util.Base64;
import java.util.HashMap;
import java.util.Map;

/** 构造 Basic 认证串：与上游 TokenCatcher / server.mjs 的格式一致。 */
public final class Auth {
    private Auth() { }

    /** 解析 TokenCatcher 推送的 JSON 或整段文本，得到 Basic 串；失败返回 null。 */
    public static String fromLogin(String account, String token, String authHeader) {
        if (authHeader != null && authHeader.startsWith("Basic ")) return authHeader.trim();
        if (token == null || token.length() < 8) return null;
        String acc = (account == null ? "" : account.trim());
        if (acc.isEmpty()) acc = "";
        String raw = "mobile:" + acc + ":" + token;
        return "Basic " + Base64.encodeToString(raw.getBytes(), Base64.NO_WRAP);
    }

    /** 从任意文本里提取像 Basic 串的部分（手动粘贴备用）。 */
    public static String extractBasic(String text) {
        if (text == null) return null;
        String t = text.replaceAll("\\s+", " ").trim();
        int i = t.indexOf("Basic ");
        if (i >= 0) {
            String rest = t.substring(i + 6).trim();
            int sp = rest.indexOf(' ');
            if (sp > 0) rest = rest.substring(0, sp);
            rest = rest.replaceAll("[^A-Za-z0-9+/=]", "");
            if (rest.length() > 12) return "Basic " + rest;
        }
        // 也接受纯 base64 串
        String only = t.replaceAll("[^A-Za-z0-9+/=]", "");
        if (only.length() > 20 && only.contains("=")) {
            try {
                String dec = new String(Base64.decode(only, Base64.DEFAULT), "UTF-8");
                if (dec.contains(":")) return "Basic " + only;
            } catch (Exception ignored) { }
        }
        return null;
    }

    public static Map<String, String> splitBasic(String basic) {
        Map<String, String> m = new HashMap<String, String>();
        try {
            String dec = new String(Base64.decode(basic.substring(6).trim(), Base64.DEFAULT), "UTF-8");
            String[] p = dec.split(":");
            if (p.length >= 3) { m.put("prefix", p[0]); m.put("account", p[1]); m.put("token", p[2]); }
        } catch (Exception ignored) { }
        return m;
    }
}
