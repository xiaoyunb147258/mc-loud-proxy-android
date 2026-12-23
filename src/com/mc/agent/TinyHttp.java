package com.mc.agent;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 极简 HTTP/1.1 服务器（仅用 java.net.ServerSocket），替代 Android 上不存在的
 * com.sun.net.httpserver。支持方法、路径、头、按 Content-Length 读请求体，
 * 响应支持 Content-Length 与连接关闭。
 */
public final class TinyHttp {
    public interface Handler { void handle(Req req, Res res) throws Exception; }

    public static final class Req {
        public String method;
        public String path;
        public String query;
        public Map<String, String> headers = new HashMap<String, String>();
        public Map<String, String> params = new HashMap<String, String>();
        public byte[] body = new byte[0];
        public String remoteAddress;

        public String header(String k) { return headers.get(k.toLowerCase(Locale.US)); }
        public String bodyText() {
            try { return new String(body, "UTF-8"); } catch (Exception e) { return ""; }
        }
    }

    public static final class Res {
        public int code = 200;
        public String contentType = "text/plain; charset=utf-8";
        public boolean chunked = false;
        public boolean cors = true;
        public final ByteArrayOutputStream out = new ByteArrayOutputStream();
        private boolean sent = false;

        public void send(int code, String type, String body) {
            this.code = code;
            if (type != null) this.contentType = type;
            this.chunked = false;
            try { this.out.reset(); this.out.write(body == null ? new byte[0] : body.getBytes("UTF-8")); }
            catch (Exception ignored) { }
        }
        public void write(byte[] b) throws IOException { out.write(b); }
        public void write(String s) throws IOException { out.write(s.getBytes("UTF-8")); }
    }

    private ServerSocket socket;
    private Thread acceptThread;
    private volatile boolean running;
    private final Handler handler;

    public TinyHttp(Handler h) { this.handler = h; }

    public void start(int port, String bind) throws IOException {
        socket = new ServerSocket(port, 64, InetAddress.getByName(bind));
        running = true;
        acceptThread = new Thread(new Runnable() {
            public void run() {
                while (running) {
                    try {
                        final Socket s = socket.accept();
                        Thread t = new Thread(new Runnable() { public void run() { serve(s); } });
                        t.setDaemon(true);
                        t.start();
                    } catch (Exception e) {
                        if (!running) break;
                    }
                }
            }
        }, "tinyhttp-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    public void stop() {
        running = false;
        try { if (socket != null) socket.close(); } catch (Exception ignored) { }
    }

    private void serve(Socket s) {
        try {
            s.setSoTimeout(30000);
            InputStream in = s.getInputStream();
            OutputStream os = s.getOutputStream();

            // 读请求头（到空行）
            ByteArrayOutputStream head = new ByteArrayOutputStream();
            int b;
            int state = 0;
            while ((b = in.read()) != -1) {
                head.write(b);
                if (b == '\r') state = 1;
                else if (b == '\n' && state == 1) {
                    state = 2;
                } else if (b == '\n' && state == 2) break; // \r\n\r\n 结束
                else if (b == '\n') state = 0;
                else if (b == '\r') state = 1;
                else state = 0;
            }
            String headStr = new String(head.toByteArray(), "UTF-8");

            Req req = new Req();
            String[] lines = headStr.split("\r?\n");
            if (lines.length == 0 || lines[0].trim().isEmpty()) { s.close(); return; }
            String[] rl = lines[0].split(" ");
            if (rl.length < 2) { s.close(); return; }
            req.method = rl[0].toUpperCase(Locale.US);
            String target = rl[1];
            int qi = target.indexOf('?');
            if (qi >= 0) { req.path = target.substring(0, qi); req.query = target.substring(qi + 1); }
            else { req.path = target; req.query = ""; }
            req.remoteAddress = s.getInetAddress().getHostAddress();
            for (int i = 1; i < lines.length; i++) {
                int c = lines[i].indexOf(':');
                if (c > 0) req.headers.put(lines[i].substring(0, c).trim().toLowerCase(Locale.US),
                        lines[i].substring(c + 1).trim());
            }
            if (req.query != null && !req.query.isEmpty()) {
                for (String kv : req.query.split("&")) {
                    int e = kv.indexOf('=');
                    if (e > 0) req.params.put(kv.substring(0, e), kv.substring(e + 1));
                    else if (e < 0) req.params.put(kv, "");
                }
            }

            int cl = 0;
            String cls = req.header("content-length");
            if (cls != null) { try { cl = Integer.parseInt(cls.trim()); } catch (Exception ignored) { } }
            if (cl > 0) {
                byte[] buf = new byte[cl];
                int got = 0;
                while (got < cl) {
                    int n = in.read(buf, got, cl - got);
                    if (n < 0) break;
                    got += n;
                }
                if (got == cl) req.body = buf;
            } else if ("chunked".equalsIgnoreCase(req.header("transfer-encoding"))) {
                req.body = readChunked(in);
            }

            Res res = new Res();
            try {
                handler.handle(req, res);
            } catch (Exception e) {
                res.send(500, "application/json; charset=utf-8",
                        "{\"error\":{\"message\":\"" + String.valueOf(e.getMessage()).replace("\"", "'") + "\"}}");
            }
            if (!res.chunked) {
                byte[] body = res.out.toByteArray();
                StringBuilder sb = new StringBuilder();
                sb.append("HTTP/1.1 ").append(res.code).append(" ").append(statusText(res.code)).append("\r\n");
                sb.append("Content-Type: ").append(res.contentType).append("\r\n");
                sb.append("Content-Length: ").append(body.length).append("\r\n");
                sb.append("Connection: close\r\n");
                if (res.cors) sb.append("Access-Control-Allow-Origin: *\r\n");
                sb.append("\r\n");
                os.write(sb.toString().getBytes("UTF-8"));
                os.write(body);
                os.flush();
            } else {
                // 分块传输：向输出流写入分块
                StringBuilder sb = new StringBuilder();
                sb.append("HTTP/1.1 ").append(res.code).append(" ").append(statusText(res.code)).append("\r\n");
                sb.append("Content-Type: ").append(res.contentType).append("\r\n");
                sb.append("Transfer-Encoding: chunked\r\n");
                sb.append("Connection: close\r\n");
                if (res.cors) sb.append("Access-Control-Allow-Origin: *\r\n");
                sb.append("\r\n");
                os.write(sb.toString().getBytes("UTF-8"));
                byte[] all = res.out.toByteArray();
                int off = 0;
                while (off < all.length) {
                    int len = Math.min(4096, all.length - off);
                    os.write((Integer.toHexString(len) + "\r\n").getBytes("UTF-8"));
                    os.write(all, off, len);
                    os.write("\r\n".getBytes("UTF-8"));
                    os.flush();
                    off += len;
                }
                os.write("0\r\n\r\n".getBytes("UTF-8"));
                os.flush();
            }
        } catch (Exception ignored) {
            // 连接断开即可
        } finally {
            try { s.close(); } catch (Exception ignored) { }
        }
    }

    private static byte[] readChunked(InputStream in) {
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            while (true) {
                StringBuilder line = new StringBuilder();
                int b;
                while ((b = in.read()) != -1 && b != '\n') line.append((char) b);
                String sz = line.toString().trim();
                if (sz.isEmpty()) continue;
                int len;
                try { len = Integer.parseInt(sz.split(";")[0].trim(), 16); } catch (Exception e) { break; }
                if (len <= 0) break;
                byte[] buf = new byte[len];
                int got = 0;
                while (got < len) { int n = in.read(buf, got, len - got); if (n < 0) break; got += n; }
                bo.write(buf, 0, got);
                in.read(); in.read(); // CRLF
            }
            return bo.toByteArray();
        } catch (Exception e) { return new byte[0]; }
    }

    private static String statusText(int code) {
        switch (code) {
            case 200: return "OK";
            case 204: return "No Content";
            case 400: return "Bad Request";
            case 401: return "Unauthorized";
            case 403: return "Forbidden";
            case 404: return "Not Found";
            case 500: return "Internal Server Error";
            case 502: return "Bad Gateway";
            default: return "Unknown";
        }
    }
}
