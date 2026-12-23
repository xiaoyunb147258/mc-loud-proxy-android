package com.mc.agent;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** 最小 HTTP 客户端（仅标准库）。 */
public final class Http {
    private Http() { }

    public static class Resp {
        public int code;
        public String body;
        public String error;
        public boolean ok() { return error == null && code >= 200 && code < 300; }
    }

    public static Resp request(String url, String method, String token, String body, int connectMs, int readMs) {
        Resp r = new Resp();
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestMethod(method);
            c.setConnectTimeout(connectMs);
            c.setReadTimeout(readMs);
            c.setUseCaches(false);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            c.setRequestProperty("Accept", "application/json, text/event-stream, */*");
            c.setRequestProperty("User-Agent", "mc-loud-proxy-apk/1.0");
            String t = token == null ? "" : token.trim();
            if (!t.isEmpty()) c.setRequestProperty("Authorization", t);
            if (body != null) {
                c.setDoOutput(true);
                byte[] b = body.getBytes("UTF-8");
                c.setFixedLengthStreamingMode(b.length);
                OutputStream os = c.getOutputStream();
                os.write(b);
                os.close();
            }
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
}
