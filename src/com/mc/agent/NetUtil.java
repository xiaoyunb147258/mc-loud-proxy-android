package com.mc.agent;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;

/** 获取本机（回环）与局域网 IPv4 地址。 */
public final class NetUtil {
    private NetUtil() { }

    public static String loopback(String port) {
        return "http://127.0.0.1:" + port;
    }

    public static String lanIp(Context ctx) {
        try {
            WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                WifiInfo wi = wm.getConnectionInfo();
                if (wi != null && wi.getIpAddress() != 0) {
                    int ip = wi.getIpAddress();
                    String s = (ip & 0xFF) + "." + ((ip >> 8) & 0xFF) + "."
                            + ((ip >> 16) & 0xFF) + "." + ((ip >> 24) & 0xFF);
                    if (!s.startsWith("0.")) return s;
                }
            }
        } catch (Exception ignored) { }
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                String name = ni.getName();
                if (name != null && (name.startsWith("rmnet") || name.startsWith("dummy"))) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && !a.isLoopbackAddress() && a.isSiteLocalAddress())
                        return a.getHostAddress();
                }
            }
        } catch (Exception ignored) { }
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkInfo ni = cm == null ? null : cm.getActiveNetworkInfo();
            if (ni != null && ni.getType() != ConnectivityManager.TYPE_WIFI) return null;
        } catch (Exception ignored) { }
        return null;
    }

    public static String lanUrl(Context ctx, String port) {
        String ip = lanIp(ctx);
        return ip == null ? null : "http://" + ip + ":" + port;
    }
}
