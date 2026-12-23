package com.mc.agent;

import android.content.Context;
import java.io.IOException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import org.json.JSONObject;

/**
 * 本地 HTTP 服务（TinyHttp 实现），提供与 server.mjs 相同面的接口：
 * /health /v1/models /v1/chat/completions /setup /setup/state /setup/config /setup/test /admin/token
 */
public final class ProxyServer {
    private static TinyHttp http;
    private static Context appCtx;

    private ProxyServer() { }

    public static synchronized boolean isRunning() {
        return http != null;
    }

    public static synchronized boolean start(Context ctx) {
        appCtx = ctx.getApplicationContext();
        if (http != null) return true;
        try {
            http = new TinyHttp(new TinyHttp.Handler() {
                public void handle(TinyHttp.Req req, TinyHttp.Res res) throws Exception {
                    serve(req, res);
                }
            });
            http.start(Store2.port(), Store2.host());
            return true;
        } catch (Exception e) {
            http = null;
            return false;
        }
    }

    public static synchronized void stop() {
        if (http != null) {
            http.stop();
            http = null;
        }
    }

    private static boolean isLoopback(TinyHttp.Req req) {
        String a = req.remoteAddress;
        return a != null && (a.equals("127.0.0.1") || a.equals("::1") || a.equals("0:0:0:0:0:0:0:1"));
    }

    private static void serve(TinyHttp.Req req, TinyHttp.Res res) throws Exception {
        String path = req.path;
        String m = req.method;

        if ("OPTIONS".equals(m)) { res.send(204, "text/plain", ""); return; }

        // 鉴权：/v1 面需要 apiKey（本机回环豁免）
        String apiKey = Store2.apiKey();
        boolean needsKey = path.startsWith("/v1") || path.equals("/chat/completions")
                || path.equals("/models") || path.equals("/files") || path.equals("/raw");
        if (!apiKey.isEmpty() && needsKey && !isLoopback(req)) {
            String a = req.header("authorization");
            if (a == null || !a.trim().equals("Bearer " + apiKey)) {
                res.send(401, "application/json; charset=utf-8",
                        "{\"error\":{\"message\":\"invalid proxy api key\",\"type\":\"authentication_error\"}}");
                return;
            }
        }

        if ((path.equals("/health") || path.equals("/")) && ("GET".equals(m) || "HEAD".equals(m))) {
            JSONObject o = new JSONObject();
            o.put("ok", true).put("service", "mcloud-ai-proxy").put("version", 2)
                    .put("pkgVersion", "1.7.2-apk").put("authorizationConfigured", !Store2.authorization().isEmpty())
                    .put("apiKeyConfigured", !apiKey.isEmpty()).put("model", Store2.model())
                    .put("baseUrl", Store2.baseUrl()).put("userIdConfigured", !Store2.userId().isEmpty());
            res.send(200, "application/json; charset=utf-8", o.toString());
            return;
        }

        if ((path.equals("/v1/models") || path.equals("/models")) && "GET".equals(m)) {
            res.send(200, "application/json; charset=utf-8", modelsJson());
            return;
        }

        if ((path.equals("/v1/chat/completions") || path.equals("/chat/completions")
                || path.equals("/v1") || path.equals("/")) && "POST".equals(m)) {
            handleChat(req, res);
            return;
        }

        if (path.equals("/setup") || path.startsWith("/setup/")) {
            handleSetup(req, res);
            return;
        }

        if (path.equals("/admin/token") && "POST".equals(m)) {
            handleAdminToken(req, res);
            return;
        }

        res.send(404, "application/json; charset=utf-8", "{\"error\":{\"message\":\"not found\"}}");
    }

    private static void handleAdminToken(TinyHttp.Req req, TinyHttp.Res res) throws Exception {
        String admin = Store2.adminToken();
        if (admin.isEmpty() || !admin.equals(req.header("x-admin-token"))) {
            res.send(403, "application/json; charset=utf-8", "{\"error\":{\"message\":\"forbidden\"}}");
            return;
        }
        JSONObject b = readJson(req);
        String authorization = b.optString("authorization", "");
        if (authorization.isEmpty()) {
            res.send(400, "application/json; charset=utf-8", "{\"error\":{\"message\":\"authorization required\"}}");
            return;
        }
        Map<String, String> p = Auth.splitBasic(authorization);
        Store2.set("authorization", authorization);
        if (p.containsKey("account")) Store2.set("account", p.get("account"));
        res.send(200, "application/json; charset=utf-8", "{\"ok\":true}");
    }

    private static void handleSetup(TinyHttp.Req req, TinyHttp.Res res) throws Exception {
        String path = req.path;
        String m = req.method;

        if (path.equals("/setup") && "GET".equals(m)) {
            res.send(200, "text/html; charset=utf-8", Assets.read(appCtx, "web/index.html"));
            return;
        }

        // 其余 /setup* 只允许本机或带 x-admin-token
        String admin = Store2.adminToken();
        if (!isLoopback(req) && (admin.isEmpty() || !admin.equals(req.header("x-admin-token")))) {
            res.send(403, "application/json; charset=utf-8",
                    "{\"error\":{\"message\":\"需要本机访问，或提供正确的 x-admin-token\"}}");
            return;
        }

        if (path.equals("/setup/state") && "GET".equals(m)) {
            JSONObject o = new JSONObject();
            o.put("ok", true).put("version", "1.7.2-apk").put("host", Store2.host()).put("port", Store2.port())
                    .put("model", Store2.model()).put("account", Store2.account())
                    .put("apiKey", mask(Store2.apiKey())).put("adminToken", mask(admin))
                    .put("authorizationConfigured", !Store2.authorization().isEmpty())
                    .put("tokenExpiresAt", JSONObject.NULL).put("identityMode", Store2.identityMode())
                    .put("forceLlm", Store2.forceLlm());
            res.send(200, "application/json; charset=utf-8", o.toString());
            return;
        }

        if (path.equals("/setup/config") && "POST".equals(m)) {
            JSONObject b = readJson(req);
            if (b.has("apiKey")) Store2.set("apiKey", b.optString("apiKey"));
            if (b.has("adminToken")) Store2.set("adminToken", b.optString("adminToken"));
            if (b.has("model")) Store2.set("model", b.optString("model"));
            if (b.has("port")) { try { Store2.set("port", String.valueOf(b.getInt("port"))); } catch (Exception ignored) { } }
            if (b.has("forceLlm")) Store2.set("forceLlm", b.optBoolean("forceLlm") ? "1" : "0");
            if (b.has("identityMode")) Store2.set("identityMode", b.optString("identityMode"));
            res.send(200, "application/json; charset=utf-8", "{\"ok\":true,\"restartRequired\":[\"port\"]}");
            return;
        }

        if (path.equals("/setup/test") && "GET".equals(m)) {
            long t0 = System.currentTimeMillis();
            java.util.List<String> models = Upstream.modelCodes(Store2.authorization());
            JSONObject o = new JSONObject();
            o.put("ok", !models.isEmpty()).put("count", models.size()).put("ms", System.currentTimeMillis() - t0);
            res.send(200, "application/json; charset=utf-8", o.toString());
            return;
        }

        if (path.equals("/setup") && "POST".equals(m)) {
            JSONObject b = readJson(req);
            String raw = b.optString("text", b.optString("authorization", ""));
            String auth = Auth.extractBasic(raw);
            String token = b.optString("token", "");
            String account = b.optString("account", "");
            if (auth == null && !token.isEmpty()) auth = Auth.fromLogin(account, token, null);
            if (auth == null) {
                res.send(400, "application/json; charset=utf-8",
                        "{\"error\":{\"message\":\"没找到合法的令牌\",\"code\":\"invalid_request_error\"}}");
                return;
            }
            Store2.set("authorization", auth);
            Map<String, String> p = Auth.splitBasic(auth);
            if (p.containsKey("account")) Store2.set("account", p.get("account"));
            if (p.containsKey("token")) Store2.set("realToken", p.get("token"));
            JSONObject o = new JSONObject();
            o.put("ok", true).put("account", Store2.account()).put("userId", Store2.userId());
            res.send(200, "application/json; charset=utf-8", o.toString());
            return;
        }

        res.send(404, "application/json; charset=utf-8", "{\"error\":{\"message\":\"not found\"}}");
    }

    private static String modelsJson() throws Exception {
        JSONObject out = new JSONObject();
        org.json.JSONArray arr = new org.json.JSONArray();
        java.util.List<String> codes = Upstream.modelCodes(Store2.authorization());
        if (codes.isEmpty()) codes.add(Store2.model());
        for (String c : codes) {
            JSONObject o = new JSONObject();
            o.put("id", c).put("object", "model").put("owned_by", "mcloud");
            arr.put(o);
        }
        out.put("object", "list").put("data", arr);
        return out.toString();
    }

    private static void handleChat(TinyHttp.Req req, TinyHttp.Res res) throws Exception {
        JSONObject in = readJson(req);
        String model = in.optString("model", Store2.model());
        String auth = Store2.authorization();
        if (auth.isEmpty()) {
            res.send(400, "application/json; charset=utf-8",
                    "{\"error\":{\"message\":\"未配置令牌，请先在登录页登录\"}}");
            return;
        }
        System.out.println("[mcproxy] chat request model=" + model);

        StringBuilder sys = new StringBuilder();
        String prompt = "";
        org.json.JSONArray messages = in.optJSONArray("messages");
        if (messages != null) {
            for (int i = 0; i < messages.length(); i++) {
                JSONObject ms = messages.getJSONObject(i);
                String role = ms.optString("role", "");
                String content = ms.optString("content", "");
                if ("system".equals(role)) { if (sys.length() > 0) sys.append("\n"); sys.append(content); }
                else if ("user".equals(role)) prompt = content;
            }
        }
        String sessionKey = sha(prompt);
        JSONObject sessions;
        try { sessions = new JSONObject(Store2.sessions()); } catch (Exception e) { sessions = new JSONObject(); }
        String boundSid = sessions.optString(sessionKey, "");
        boolean thinking = in.has("reasoning_effort") && !in.isNull("reasoning_effort");
        boolean forceLlm = Store2.forceLlm() || in.optBoolean("enableForceLlm", false);

        JSONObject payload = buildPayload(prompt, sys.toString(), boundSid, thinking, forceLlm);
        Map<String, String> extra = new HashMap<String, String>();
        extra.put("x-yun-api-version", "v1");
        extra.put("x-yun-app-channel", Store2.sourceChannel());
        extra.put("x-yun-tid", Store2.uuid());

        Http.Resp r = Upstream.postJson(Store2.baseUrl() + "/api/outer/assistant/chat/v2/add",
                auth, extra, payload.toString(), 300000);
        if (r.error != null) {
            res.send(502, "application/json; charset=utf-8", "{\"error\":{\"message\":\"" + escape(r.error) + "\"}}");
            return;
        }
        if (r.code >= 400) {
            res.send(502, "application/json; charset=utf-8",
                    "{\"error\":{\"message\":\"upstream HTTP " + r.code + "\"}}");
            return;
        }
        Upstream.Frame f = Upstream.parseStream(r.body);
        if (f.error != null && (f.text == null || f.text.isEmpty())) {
            res.send(502, "application/json; charset=utf-8", "{\"error\":{\"message\":\"" + escape(f.error) + "\"}}");
            return;
        }
        if (f.sessionId != null && !f.sessionId.isEmpty() && !f.sessionId.equals(boundSid)) {
            try { sessions.put(sessionKey, f.sessionId); Store2.setSessions(sessions.toString()); } catch (Exception ignored) { }
        }
        String content = scrubBrand(f.text);
        boolean stream = in.optBoolean("stream", false);
        if (stream) {
            sendSse(req, res, model, content, f.reasoning);
            return;
        }

        JSONObject out = new JSONObject();
        long now = System.currentTimeMillis() / 1000;
        out.put("id", "chatcmpl-" + Long.toHexString(System.nanoTime()));
        out.put("object", "chat.completion");
        out.put("created", now);
        out.put("model", model);
        JSONObject msg = new JSONObject();
        msg.put("role", "assistant").put("content", content);
        if (f.reasoning != null && !f.reasoning.isEmpty()) msg.put("reasoning_content", f.reasoning);
        org.json.JSONArray choices = new org.json.JSONArray();
        choices.put(new JSONObject().put("index", 0).put("message", msg).put("finish_reason", "stop"));
        out.put("choices", choices);
        JSONObject usage = new JSONObject();
        usage.put("prompt_tokens", estTokens(prompt));
        usage.put("completion_tokens", estTokens(content));
        usage.put("total_tokens", estTokens(prompt) + estTokens(content));
        out.put("usage", usage);
        res.send(200, "application/json; charset=utf-8", out.toString());
    }

    private static JSONObject buildPayload(String prompt, String systemPrompt, String sessionId,
                                           boolean thinking, boolean forceLlm) throws Exception {
        JSONObject p = new JSONObject();
        p.put("userId", Store2.userId());
        p.put("sessionId", sessionId == null ? "" : sessionId);
        p.put("applicationType", "chat");
        p.put("applicationId", "");
        p.put("sourceChannel", Store2.sourceChannel());
        JSONObject di = new JSONObject();
        di.put("dialogue", prompt == null ? "" : prompt);
        di.put("prompt", systemPrompt == null ? "" : systemPrompt);
        di.put("inputTime", Store2.localIso());
        di.put("enableForceLlm", forceLlm);
        di.put("enableModelThinking", thinking);
        di.put("enableAllNetworkSearch", false);
        di.put("enableKnowledgeAndNetworkSearch", false);
        di.put("enableRegenerate", false);
        JSONObject vi = new JSONObject();
        vi.put("h5Version", "2.4.2");
        di.put("versionInfo", vi);
        di.put("extInfo", "{}");
        di.put("sortInfo", new JSONObject());
        di.put("toolSetting", new JSONObject().put("imageToolSetting",
                new JSONObject().put("enableLlmDescribe", true)));
        di.put("attachment", new JSONObject());
        p.put("dialogueInput", di);
        return p;
    }

    private static void sendSse(TinyHttp.Req req, TinyHttp.Res res, String model, String content, String reasoning) throws Exception {
        res.chunked = true;
        res.send(200, "text/event-stream; charset=utf-8", "");
        String id = "chatcmpl-" + Long.toHexString(System.nanoTime());
        long created = System.currentTimeMillis() / 1000;
        res.write("data: " + new JSONObject()
                .put("id", id).put("object", "chat.completion.chunk")
                .put("created", created).put("model", model)
                .put("choices", new org.json.JSONArray().put(new JSONObject()
                        .put("index", 0)
                        .put("delta", new JSONObject().put("role", "assistant"))
                        .put("finish_reason", JSONObject.NULL))).toString() + "\n\n");
        if (reasoning != null && !reasoning.isEmpty()) {
            res.write("data: " + new JSONObject()
                    .put("id", id).put("object", "chat.completion.chunk")
                    .put("created", created).put("model", model)
                    .put("choices", new org.json.JSONArray().put(new JSONObject()
                            .put("index", 0)
                            .put("delta", new JSONObject().put("reasoning_content", reasoning))
                            .put("finish_reason", JSONObject.NULL))).toString() + "\n\n");
        }
        int chunk = 24;
        for (int i = 0; i < content.length(); i += chunk) {
            String part = content.substring(i, Math.min(content.length(), i + chunk));
            res.write("data: " + new JSONObject()
                    .put("id", id).put("object", "chat.completion.chunk")
                    .put("created", created).put("model", model)
                    .put("choices", new org.json.JSONArray().put(new JSONObject()
                            .put("index", 0)
                            .put("delta", new JSONObject().put("content", part))
                            .put("finish_reason", JSONObject.NULL))).toString() + "\n\n");
        }
        res.write("data: " + new JSONObject()
                .put("id", id).put("object", "chat.completion.chunk")
                .put("created", created).put("model", model)
                .put("choices", new org.json.JSONArray().put(new JSONObject()
                        .put("index", 0)
                        .put("delta", new JSONObject())
                        .put("finish_reason", "stop"))).toString() + "\n\n");
        res.write("data: [DONE]\n\n");
    }

    private static JSONObject readJson(TinyHttp.Req req) {
        try {
            String t = req.bodyText();
            if (t == null || t.trim().isEmpty()) return new JSONObject();
            return new JSONObject(t);
        } catch (Exception e) { return new JSONObject(); }
    }

    private static int estTokens(String s) {
        if (s == null) return 0;
        int cjk = 0, other = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 0x4E00 && c <= 0x9FFF) cjk++; else other++;
        }
        return cjk + (other / 4);
    }

    private static String scrubBrand(String s) {
        if (s == null) return "";
        return s.replace("中国移动云盘AI助手", "AI").replace("中国移动云盘", "云盘").replace("灵犀", "AI");
    }

    private static String escape(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c)); else sb.append(c);
            }
        }
        return sb.toString();
    }

    private static String mask(String k) {
        if (k == null || k.isEmpty()) return "";
        return k.length() <= 8 ? k.substring(0, 1) + "***" : k.substring(0, 4) + "…" + k.substring(k.length() - 4);
    }

    private static String sha(String s) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest((s == null ? "" : s).getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 8; i++) sb.append(String.format("%02x", d[i]));
            return sb.toString();
        } catch (Exception e) { return "0"; }
    }
}
