package com.mc.agent;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/** 调用上游云盘 AI 接口（/api/outer/assistant/chat/v2/add 等），原样解析 SSE。 */
public final class Upstream {

    public static class Frame {
        public String text = "";
        public String reasoning = "";
        public boolean done;
        public String error;
        public String sessionId;
        public String dialogueId;
        public String realModel;
    }

    /** 单次调用：POST JSON，返回响应码与文本。 */
    public static Http.Resp postJson(String url, String authorization, Map<String, String> extraHeaders, String body, int readMs) {
        Http.Resp r = new Http.Resp();
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestMethod("POST");
            c.setConnectTimeout(15000);
            c.setReadTimeout(readMs);
            c.setDoOutput(true);
            c.setUseCaches(false);
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("x-yun-api-version", "v1");
            c.setRequestProperty("x-yun-app-channel", Store2.sourceChannel());
            c.setRequestProperty("x-yun-tid", Store2.uuid());
            c.setRequestProperty("Accept", "text/event-stream");
            if (authorization != null && !authorization.isEmpty()) c.setRequestProperty("Authorization", authorization);
            if (extraHeaders != null) {
                for (Map.Entry<String, String> e : extraHeaders.entrySet())
                    c.setRequestProperty(e.getKey(), e.getValue());
            }
            byte[] b = body.getBytes("UTF-8");
            c.setFixedLengthStreamingMode(b.length);
            OutputStream os0 = c.getOutputStream(); os0.write(b); os0.flush(); os0.close();
            r.code = c.getResponseCode();
            InputStream is = r.code >= 400 ? c.getErrorStream() : c.getInputStream();
            r.body = is == null ? "" : readAll(is);
        } catch (Exception e) {
            r.error = e.getClass().getSimpleName() + ": " + e.getMessage();
        } finally {
            if (c != null) c.disconnect();
        }
        return r;
    }

    private static String readAll(InputStream is) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        try {
            while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
        } finally {
            is.close();
        }
        return new String(bo.toByteArray(), "UTF-8");
    }

    /** 解析 server.mjs 风格的 SSE / 普通 JSON 响应，得到最终回复、思考、sessionId。 */
    public static Frame parseStream(String raw) {
        Frame f = new Frame();
        if (raw == null) return f;
        String[] lines = raw.split("\n", -1);
        StringBuilder out = new StringBuilder();
        StringBuilder rea = new StringBuilder();
        boolean gotAny = false;
        for (String ln : lines) {
            String t = ln.trim();
            if (t.isEmpty() || t.startsWith(":") || t.startsWith("event:") || t.startsWith("id:") || t.startsWith("retry:")) continue;
            String p = t.startsWith("data:") ? t.substring(5).trim() : t;
            if (p.equals("[DONE]")) { f.done = true; continue; }
            if (!p.startsWith("{")) continue;
            JSONObject o;
            try { o = new JSONObject(p); } catch (Exception e) { continue; }
            gotAny = true;
            if (o.optBoolean("success") == false) {
                f.error = o.optString("message", o.optString("code", "upstream error"));
                continue;
            }
            JSONObject d = o.optJSONObject("data");
            if (d == null) continue;
            JSONObject fr = d.optJSONObject("flowResult");
            if (fr == null) fr = new JSONObject();
            String reasoning = fr.optString("reasoningContent", "");
            String outTxt = fr.optString("outContent", "");
            if (outTxt.isEmpty()) outTxt = d.optString("content", d.optString("text", ""));
            if (outTxt.isEmpty()) {
                JSONObject lc = d.optJSONObject("leadCopy");
                if (lc != null) outTxt = lc.optString("promptCopy", lc.optString("titleCopy", ""));
            }
            if (!reasoning.isEmpty()) rea.append(reasoning);
            if (!outTxt.isEmpty()) out.append(outTxt);
            String sid = d.optString("sessionId", "");
            if (!sid.isEmpty()) f.sessionId = sid;
            String did = d.optString("dialogueId", "");
            if (!did.isEmpty()) f.dialogueId = did;
            if (fr.optString("modelType", "").length() > 0) f.realModel = fr.optString("modelType");
            String rawErr = fr.optString("errorMessage", "").trim();
            if (!rawErr.isEmpty() && rawErr.matches("(?i).*(失败|错误|异常|超时|拒绝|无效|error|fail|timeout|denied|invalid).*"))
                f.error = rawErr;
            String finish = fr.optString("finishReason", d.optString("finishReason", ""));
            if ("stop".equalsIgnoreCase(finish) || d.optBoolean("isTypeWriteEnd", false)) f.done = true;
        }
        if (!gotAny) {
            // 可能是普通 JSON（错误响应）
            try {
                JSONObject o = new JSONObject(raw);
                if (o.optBoolean("success") == false) f.error = o.optString("message", o.optString("code", "upstream error"));
            } catch (Exception ignored) { }
        }
        f.text = out.toString();
        f.reasoning = rea.toString();
        return f;
    }

    public static List<String> modelCodes(String authorization) {
        List<String> codes = new ArrayList<String>();
        try {
            Map<String, String> h = new java.util.HashMap<String, String>();
            h.put("x-yun-api-version", "v2");
            JSONObject body = new JSONObject();
            body.put("userId", Store2.userId());
            body.put("sourceChannel", Store2.sourceChannel());
            JSONObject vi = new JSONObject();
            vi.put("h5Version", "3.4.3");
            body.put("versionInfo", vi);
            Http.Resp r = Http.request(Store2.baseUrl() + "/api/outer/assistant/config/get",
                    "POST", authorization, body.toString(), 15000, 15000);
            if (r.ok()) {
                JSONObject j = new JSONObject(r.body);
                if (j.optBoolean("success")) {
                    JSONArray list = j.optJSONObject("data").optJSONArray("modelConfig");
                    for (int i = 0; i < list.length(); i++) {
                        String code = list.getJSONObject(i).optString("code", "");
                        if (!code.isEmpty()) codes.add(code);
                    }
                }
            }
        } catch (Exception ignored) { }
        return codes;
    }
}
