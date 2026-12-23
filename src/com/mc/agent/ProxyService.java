package com.mc.agent;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 本地代理服务：在 Android 进程内直接起 HTTP 服务（com.sun.net.httpserver），
 * 提供与 server.mjs 相同的接口面：/health /v1/models /v1/chat/completions /setup 等。
 */
public class ProxyService extends Service {
    private static final String TAG = "McProxy";
    private static final String CHANNEL = "mcproxy";
    private static final int NOTI_ID = 1;
    public static final int PORT = 8787;

    public static volatile boolean running = false;
    private HttpServer server;
    private ExecutorService pool;
    private PowerManager.WakeLock wl;
    private static ProxyService instance;

    public static boolean isRunning() { return running; }

    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        Store2.init(this);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (!running) startServer();
        return START_STICKY;
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onDestroy() {
        stopServer();
        super.onDestroy();
    }

    public static void start(Context ctx) {
        Intent i = new Intent(ctx, ProxyService.class);
        if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i);
        else ctx.startService(i);
    }

    public static void stop(Context ctx) {
        ctx.stopService(new Intent(ctx, ProxyService.class));
    }

    private void startServer() {
        try {
            int port = Store2.port();
            server = HttpServer.create(new InetSocketAddress(port), 0);
            pool = Executors.newCachedThreadPool();
            server.setExecutor(pool);
            server.createContext("/", ex -> { try { handle(ex); } catch (Exception e) { try { sendJson(ex, 500, "{\"error\":{\"message\":\"" + escape(e.getMessage()) + "\"}}"); } catch (Exception ignored) { } } });
            server.start();
            running = true;
            keepAlive();
            notifyRunning();
            Log.i(TAG, "proxy started on " + port);
        } catch (Exception e) {
            running = false;
            Log.e(TAG, "start failed", e);
        }
    }

    private void stopServer() {
        running = false;
        try { if (server != null) server.stop(0); } catch (Exception ignored) { }
        try { if (pool != null) pool.shutdownNow(); } catch (Exception ignored) { }
        if (wl != null && wl.isHeld()) wl.release();
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            nm.cancel(NOTI_ID);
        } catch (Exception ignored) { }
    }

    private void keepAlive() {
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mcproxy:keepalive");
            wl.setReferenceCounted(false);
            wl.acquire(24 * 3600 * 1000L);
        } catch (Exception ignored) { }
    }

    private void notifyRunning() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(CHANNEL, "MC Proxy", NotificationManager.IMPORTANCE_LOW);
                nm.createNotificationChannel(ch);
            }
            Intent open = new Intent(this, MainActivity.class);
            PendingIntent pi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
            b.setSmallIcon(android.R.drawable.stat_sys_upload_done)
                    .setContentTitle("MC Proxy 运行中")
                    .setContentText("http://127.0.0.1:" + Store2.port())
                    .setOngoing(true)
                    .setContentIntent(pi);
            if (Build.VERSION.SDK_INT >= 26) b.setCategory(Notification.CATEGORY_SERVICE);
            nm.notify(NOTI_ID, b.build());
        } catch (Exception ignored) { }
    }

    /** 所有请求的处理入口。 */
    private void handle(HttpExchange ex) throws Exception {
        try {
            String path = ex.getRequestURI().getPath();
            String method = ex.getRequestMethod();
            String remote = ex.getRemoteAddress().getAddress().getHostAddress();
            boolean loopback = remote.equals("127.0.0.1") || remote.equals("::1");

            if ("OPTIONS".equals(method)) { send(ex, 204, "application/json", ""); return; }

            // 鉴权：/v1/* 要求 apiKey（本机回环豁免）
            String apiKey = Store2.apiKey();
            boolean needsKey = path.startsWith("/v1") || path.equals("/chat/completions") || path.equals("/models");
            if (!apiKey.isEmpty() && needsKey && !loopback) {
                String auth = ex.getRequestHeaders().getFirst("Authorization");
                if (auth == null || !("Bearer " + apiKey).equals(auth.trim())) {
                    sendJson(ex, 401, new JSONObject().put("error", new JSONObject().put("message", "invalid proxy api key").put("type", "authentication_error")).toString());
                    return;
                }
            }

            if (path.equals("/health") || path.equals("/")) {
                JSONObject o = new JSONObject();
                o.put("ok", true).put("service", "mcloud-ai-proxy").put("version", 2)
                        .put("pkgVersion", "1.7.2-apk").put("authorizationConfigured", !Store2.authorization().isEmpty())
                        .put("apiKeyConfigured", !apiKey.isEmpty()).put("model", Store2.model())
                        .put("baseUrl", Store2.baseUrl());
                sendJson(ex, 200, o.toString());
                return;
            }

            if (path.equals("/v1/models") && "GET".equals(method)) {
                sendJson(ex, 200, modelsJson());
                return;
            }

            if ((path.equals("/v1/chat/completions") || path.equals("/chat/completions"))
                    && "POST".equals(method)) {
                handleChat(ex);
                return;
            }

            if (path.equals("/setup") || path.equals("/setup/state") || path.equals("/setup/config") || path.equals("/setup/test")) {
                handleSetup(ex, path, method);
                return;
            }

            if (path.equals("/admin/token") && "POST".equals(method)) {
                handleAdminToken(ex);
                return;
            }

            sendJson(ex, 404, "{\"error\":{\"message\":\"not found\"}}");
        } catch (Exception e) {
            try { sendJson(ex, 500, "{\"error\":{\"message\":\"" + escape(e.getMessage()) + "\"}}"); } catch (Exception ignored) { }
        } finally {
            try { ex.close(); } catch (Exception ignored) { }
        }
    }

    private void handleAdminToken(HttpExchange ex) throws Exception {
        String admin = Store2.adminToken();
        if (admin.isEmpty() || !admin.equals(ex.getRequestHeaders().getFirst("x-admin-token"))) {
            sendJson(ex, 403, "{\"error\":{\"message\":\"forbidden\"}}");
            return;
        }
        JSONObject body = readJson(ex);
        String authorization = body.optString("authorization", "");
        if (authorization.isEmpty()) { sendJson(ex, 400, "{\"error\":{\"message\":\"authorization required\"}}"); return; }
        Map<String, String> p = Auth.splitBasic(authorization);
        Store2.set("authorization", authorization);
        if (p.containsKey("account")) Store2.set("account", p.get("account"));
        sendJson(ex, 200, "{\"ok\":true}");
    }

    private void handleSetup(HttpExchange ex, String path, String method) throws Exception {
        boolean loopback = isLoopback(ex);
        if (path.equals("/setup") && "GET".equals(method)) {
            String html = Assets.read(this, "web/index.html");
            send(ex, 200, "text/html; charset=utf-8", html);
            return;
        }
        // /setup 只允许本机或带 x-admin-token
        String admin = Store2.adminToken();
        if (!loopback && (admin.isEmpty() || !admin.equals(ex.getRequestHeaders().getFirst("x-admin-token")))) {
            sendJson(ex, 403, "{\"error\":{\"message\":\"forbidden\"}}");
            return;
        }
        if (path.equals("/setup/state") && "GET".equals(method)) {
            JSONObject o = new JSONObject();
            o.put("ok", true).put("version", "1.7.2-apk").put("host", Store2.host()).put("port", Store2.port())
                    .put("model", Store2.model()).put("account", Store2.account())
                    .put("apiKey", mask(Store2.apiKey())).put("adminToken", mask(admin))
                    .put("authorizationConfigured", !Store2.authorization().isEmpty())
                    .put("tokenExpiresAt", JSONObject.NULL).put("identityMode", Store2.identityMode())
                    .put("forceLlm", Store2.forceLlm());
            sendJson(ex, 200, o.toString());
            return;
        }
        if (path.equals("/setup/config") && "POST".equals(method)) {
            JSONObject b = readJson(ex);
            if (b.has("apiKey")) Store2.set("apiKey", b.optString("apiKey"));
            if (b.has("adminToken")) Store2.set("adminToken", b.optString("adminToken"));
            if (b.has("model")) Store2.set("model", b.optString("model"));
            if (b.has("port")) { try { Store2.set("port", String.valueOf(b.getInt("port"))); } catch (Exception ignored) { } }
            if (b.has("forceLlm")) Store2.set("forceLlm", b.optBoolean("forceLlm") ? "1" : "0");
            if (b.has("identityMode")) Store2.set("identityMode", b.optString("identityMode"));
            sendJson(ex, 200, "{\"ok\":true,\"restartRequired\":[\"port\"]}");
            return;
        }
        if (path.equals("/setup/test") && "GET".equals(method)) {
            long t0 = System.currentTimeMillis();
            List<String> m = Upstream.modelCodes(Store2.authorization());
            JSONObject o = new JSONObject();
            o.put("ok", !m.isEmpty()).put("count", m.size()).put("ms", System.currentTimeMillis() - t0);
            sendJson(ex, 200, o.toString());
            return;
        }
        if (path.equals("/setup") && "POST".equals(method)) {
            JSONObject b = readJson(ex);
            String raw = b.optString("text", b.optString("authorization", ""));
            String auth = Auth.extractBasic(raw);
            String token = b.optString("token", "");
            String account = b.optString("account", "");
            if (auth == null && !token.isEmpty()) auth = Auth.fromLogin(account, token, null);
            if (auth == null) {
                sendJson(ex, 400, "{\"error\":{\"message\":\"no valid token\",\"code\":\"invalid_request_error\"}}");
                return;
            }
            Store2.set("authorization", auth);
            Map<String, String> p = Auth.splitBasic(auth);
            if (p.containsKey("account")) Store2.set("account", p.get("account"));
            if (p.containsKey("token")) Store2.set("realToken", p.get("token"));
            JSONObject o = new JSONObject();
            o.put("ok", true).put("account", Store2.account()).put("userId", Store2.userId());
            sendJson(ex, 200, o.toString());
            return;
        }
        sendJson(ex, 404, "{\"error\":{\"message\":\"not found\"}}");
    }

    private boolean isLoopback(HttpExchange ex) {
        String a = ex.getRemoteAddress().getAddress().getHostAddress();
        return a.equals("127.0.0.1") || a.equals("0:0:0:0:0:0:0:1") || a.equals("::1");
    }

    private String modelsJson() throws Exception {
        JSONObject out = new JSONObject();
        JSONArray arr = new JSONArray();
        List<String> codes = Upstream.modelCodes(Store2.authorization());
        if (codes.isEmpty()) codes.add(Store2.model());
        for (String c : codes) {
            JSONObject m = new JSONObject();
            m.put("id", c).put("object", "model").put("owned_by", "mcloud");
            arr.put(m);
        }
        out.put("object", "list").put("data", arr);
        return out.toString();
    }

    private void handleChat(HttpExchange ex) throws Exception {
        JSONObject in = readJson(ex);
        String model = in.optString("model", Store2.model());
        JSONArray messages = in.optJSONArray("messages");
        String auth = Store2.authorization();
        if (auth.isEmpty()) {
            sendJson(ex, 400, "{\"error\":{\"message\":\"未配置令牌，请先在登录页登录\"}}");
            return;
        }
        String prompt = "";
        String systemPrompt = "";
        if (messages != null) {
            StringBuilder sys = new StringBuilder();
            for (int i = 0; i < messages.length(); i++) {
                JSONObject m = messages.getJSONObject(i);
                String role = m.optString("role", "");
                String content = m.optString("content", "");
                if ("system".equals(role)) { if (sys.length() > 0) sys.append("\n"); sys.append(content); }
                else if ("user".equals(role)) prompt = content;
                else if ("assistant".equals(role)) { /* 历史合并进 prompt 前文 */ }
            }
            systemPrompt = sys.toString();
        }
        // 会话绑定：按首条用户消息哈希
        String sessionKey = sha(prompt == null ? "" : prompt.substring(0, Math.min(200, prompt.length())));
        String sessionsJson = Store2.sessions();
        JSONObject sessions;
        try { sessions = new JSONObject(sessionsJson); } catch (Exception e) { sessions = new JSONObject(); }
        String boundSid = sessions.optString(sessionKey, "");

        boolean thinking = in.has("reasoning_effort") && !in.isNull("reasoning_effort");
        boolean forceLlm = Store2.forceLlm() || in.optBoolean("enableForceLlm", false);

        JSONObject payload = buildPayload(prompt, systemPrompt, boundSid, thinking, forceLlm);

        Map<String, String> extra = new HashMap<String, String>();
        extra.put("x-yun-api-version", "v1");
        extra.put("x-yun-app-channel", Store2.sourceChannel());
        extra.put("x-yun-tid", Store2.uuid());
        Http.Resp r = Upstream.postJson(Store2.baseUrl() + "/api/outer/assistant/chat/v2/add",
                auth, extra, payload.toString(), 300000);
        if (r.error != null) {
            sendJson(ex, 502, "{\"error\":{\"message\":\"" + escape(r.error) + "\"}}");
            return;
        }
        if (r.code >= 400) {
            sendJson(ex, 502, "{\"error\":{\"message\":\"upstream HTTP " + r.code + "\"}}");
            return;
        }
        Upstream.Frame f = Upstream.parseStream(r.body);
        if (f.error != null && f.text.isEmpty()) {
            sendJson(ex, 502, "{\"error\":{\"message\":\"" + escape(f.error) + "\"}}");
            return;
        }
        if (f.sessionId != null && !f.sessionId.isEmpty() && !f.sessionId.equals(boundSid)) {
            try {
                sessions.put(sessionKey, f.sessionId);
                Store2.setSessions(sessions.toString());
            } catch (Exception ignored) { }
        }
        String content = scrubBrand(f.text);
        boolean stream = in.optBoolean("stream", false);
        if (stream && "text/event-stream".equals(ex.getRequestHeaders().getFirst("Accept"))) {
            sendSse(ex, model, content, f.reasoning);
            return;
        }
        // 非流式 JSON 响应
        JSONObject res = new JSONObject();
        try {
            long now = System.currentTimeMillis() / 1000;
            res.put("id", "chatcmpl-" + Long.toHexString(System.nanoTime()));
            res.put("object", "chat.completion");
            res.put("created", now);
            res.put("model", model);
            JSONObject msg = new JSONObject();
            msg.put("role", "assistant").put("content", content);
            if (f.reasoning != null && !f.reasoning.isEmpty()) msg.put("reasoning_content", f.reasoning);
            JSONArray choices = new JSONArray();
            choices.put(new JSONObject().put("index", 0).put("message", msg).put("finish_reason", "stop"));
            res.put("choices", choices);
            JSONObject usage = new JSONObject();
            usage.put("prompt_tokens", estTokens(prompt)).put("completion_tokens", estTokens(content)).put("total_tokens", estTokens(prompt) + estTokens(content));
            res.put("usage", usage);
        } catch (Exception ignored) { }
        sendJson(ex, 200, res.toString());
    }

    private JSONObject buildPayload(String prompt, String systemPrompt, String sessionId, boolean thinking, boolean forceLlm) {
        JSONObject p = new JSONObject();
        try {
            p.put("userId", Store2.userId());
            p.put("sessionId", sessionId == null ? "" : sessionId);
            p.put("applicationType", "chat");
            p.put("applicationId", "");
            p.put("sourceChannel", Store2.sourceChannel());
            JSONObject di = new JSONObject();
            di.put("dialogue", prompt);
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
            di.put("toolSetting", new JSONObject().put("imageToolSetting", new JSONObject().put("enableLlmDescribe", true)));
            di.put("attachment", new JSONObject());
            p.put("dialogueInput", di);
        } catch (Exception ignored) { }
        return p;
    }

    private void sendSse(HttpExchange ex, String model, String content, String reasoning) throws Exception {
        ex.getResponseHeaders().set("Content-Type", "text/event-stream; charset=utf-8");
        ex.getResponseHeaders().set("Cache-Control", "no-cache");
        ex.sendResponseHeaders(200, 0);
        OutputStream os = ex.getResponseBody();
        String id = "chatcmpl-" + Long.toHexString(System.nanoTime());
        long created = System.currentTimeMillis() / 1000;
        try {
            String role = "{\"id\":\"" + id + "\",\"object\":\"chat.completion.chunk\",\"created\":" + created
                    + ",\"model\":\"" + escape(model) + "\",\"choices\":[{\"index\":0,\"delta\":{\"role\":\"assistant\"},\"finish_reason\":null}]}";
            os.write(("data: " + role + "\n\n").getBytes("UTF-8"));
            if (reasoning != null && !reasoning.isEmpty()) {
                String rc = "{\"id\":\"" + id + "\",\"object\":\"chat.completion.chunk\",\"created\":" + created
                        + ",\"model\":\"" + escape(model) + "\",\"choices\":[{\"index\":0,\"delta\":{\"reasoning_content\":\"" + escape(reasoning) + "\"},\"finish_reason\":null}]}";
                os.write(("data: " + rc + "\n\n").getBytes("UTF-8"));
            }
            // 分段输出正文
            int chunk = 24;
            for (int i = 0; i < content.length(); i += chunk) {
                String part = content.substring(i, Math.min(content.length(), i + chunk));
                String c = "{\"id\":\"" + id + "\",\"object\":\"chat.completion.chunk\",\"created\":" + created
                        + ",\"model\":\"" + escape(model) + "\",\"choices\":[{\"index\":0,\"delta\":{\"content\":\"" + escape(part) + "\"},\"finish_reason\":null}]}";
                os.write(("data: " + c + "\n\n").getBytes("UTF-8"));
                os.flush();
            }
            String done = "{\"id\":\"" + id + "\",\"object\":\"chat.completion.chunk\",\"created\":" + created
                    + ",\"model\":\"" + escape(model) + "\",\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"stop\"}]}";
            os.write(("data: " + done + "\n\n").getBytes("UTF-8"));
            os.write("data: [DONE]\n\n".getBytes("UTF-8"));
        } finally {
            os.close();
        }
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
        return s.replace("中国移动云盘AI", "AI").replace("灵犀", "AI");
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
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 8; i++) sb.append(String.format("%02x", d[i]));
            return sb.toString();
        } catch (Exception e) { return "0"; }
    }

    private JSONObject readJson(HttpExchange ex) {
        try {
            InputStream is = ex.getRequestBody();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
            return new JSONObject(new String(bo.toByteArray(), "UTF-8"));
        } catch (Exception e) { return new JSONObject(); }
    }

    private void sendJson(HttpExchange ex, int code, String body) throws IOException {
        send(ex, code, "application/json; charset=utf-8", body);
    }

    private void send(HttpExchange ex, int code, String type, String body) throws IOException {
        byte[] b = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", type);
        ex.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        ex.getResponseHeaders().set("Access-Control-Allow-Headers", "*");
        ex.sendResponseHeaders(code, b.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(b); }
    }
}
