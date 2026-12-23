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

/** 前台服务：启动本地代理（ProxyServer），保持进程与屏幕外运行。 */
public class ProxyService extends Service {
    private static final String TAG = "McProxy";
    private static final String CHANNEL = "mcproxy";
    private static final int NOTI_ID = 1;
    private PowerManager.WakeLock wl;
    private static volatile boolean started = false;

    public static boolean isRunning() {
        return started && ProxyServer.isRunning();
    }

    public static void start(Context ctx) {
        Intent i = new Intent(ctx, ProxyService.class);
        if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i);
        else ctx.startService(i);
    }

    public static void stop(Context ctx) {
        ctx.stopService(new Intent(ctx, ProxyService.class));
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        Store2.init(this);
        startForeground(NOTI_ID, buildNotification());
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mcproxy:keepalive");
            wl.setReferenceCounted(false);
            wl.acquire();
        } catch (Exception ignored) { }
        if (!ProxyServer.isRunning()) {
            boolean ok = ProxyServer.start(this);
            if (!ok) {
                Log.e(TAG, "ProxyServer start failed");
                android.widget.Toast.makeText(getApplicationContext(),
                        "启动失败：端口 " + Store2.port() + " 可能被占用", android.widget.Toast.LENGTH_LONG).show();
            }
        }
        started = true;
        return START_STICKY;
    }

    @Override public void onDestroy() {
        started = false;
        ProxyServer.stop();
        if (wl != null && wl.isHeld()) wl.release();
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            nm.cancel(NOTI_ID);
        } catch (Exception ignored) { }
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    private Notification buildNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, "MC Proxy", NotificationManager.IMPORTANCE_LOW));
        }
        Intent open = new Intent(this, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
        b.setSmallIcon(android.R.drawable.stat_sys_upload_done)
                .setContentTitle("MC Proxy 运行中")
                .setContentText("http://127.0.0.1:" + Store2.port() + "/v1")
                .setOngoing(true)
                .setContentIntent(pi);
        if (Build.VERSION.SDK_INT >= 26) b.setCategory(Notification.CATEGORY_SERVICE);
        return b.build();
    }
}
