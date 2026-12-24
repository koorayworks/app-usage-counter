package jp.kooray.firetvwatch;

import android.app.Notification;
import android.app.Service;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.HashSet;
import java.util.Set;

public class WatchService extends Service {
    private static final String TAG = "FireTvWatch";
    private static final Set<String> YOUTUBE = new HashSet<String>();
    static {
        YOUTUBE.add("com.google.android.youtube.tv");
        YOUTUBE.add("com.amazon.firetv.youtube");
        YOUTUBE.add("com.amazon.firetv.youtube.tv");
        YOUTUBE.add("com.google.android.youtube");
    }

    private volatile boolean running;
    private boolean active;
    private long lastBeat;
    // Last known foreground package. UsageEvents only reports transitions,
    // so this must be retained between polls: if we only look at events in a
    // recent window, a YouTube session longer than the window would look
    // like it ended when its MOVE_TO_FOREGROUND event ages out.
    private String lastForeground;
    private long lastForegroundEventMs;

    public static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("watch", MODE_PRIVATE);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        Notification.Builder b = new Notification.Builder(this)
                .setContentTitle("YouTube監視")
                .setContentText("記録中")
                .setSmallIcon(android.R.drawable.ic_dialog_info);
        startForeground(1, b.build());
        running = true;
        new Thread(new Runnable() {
            public void run() { loop(); }
        }, "watch").start();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        running = false;
        if (active) send("stop");
        super.onDestroy();
    }

    private String foregroundPackage() {
        UsageStatsManager usm = (UsageStatsManager)
                getSystemService(Context.USAGE_STATS_SERVICE);
        long now = System.currentTimeMillis();
        UsageEvents events = usm.queryEvents(now - 120000, now);
        UsageEvents.Event e = new UsageEvents.Event();
        while (events.hasNextEvent()) {
            events.getNextEvent(e);
            long ts = e.getTimeStamp();
            if (ts < lastForegroundEventMs) continue;
            if (e.getEventType() == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                lastForegroundEventMs = ts;
                lastForeground = e.getPackageName();
            } else if (e.getEventType() == UsageEvents.Event.MOVE_TO_BACKGROUND
                    && e.getPackageName() != null
                    && e.getPackageName().equals(lastForeground)) {
                lastForegroundEventMs = ts;
                lastForeground = null;
            }
        }
        return lastForeground;
    }

    private void loop() {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        while (running) {
            try {
                String fg = foregroundPackage();
                boolean watching = pm.isInteractive() && fg != null && YOUTUBE.contains(fg);
                long now = System.currentTimeMillis();
                if (watching && !active) {
                    active = true;
                    lastBeat = now;
                    send("start");
                    Log.i(TAG, "youtube start fg=" + fg);
                } else if (watching && now - lastBeat >= 5000) {
                    lastBeat = now;
                    send("heartbeat");
                } else if (!watching && active) {
                    active = false;
                    send("stop");
                    Log.i(TAG, "youtube stop fg=" + fg);
                }
                Thread.sleep(3000);
            } catch (InterruptedException e) {
                return;
            } catch (Exception e) {
                Log.e(TAG, "loop error", e);
                try { Thread.sleep(5000); } catch (InterruptedException ie) { return; }
            }
        }
    }

    private boolean trySend(String tablet, String token, String state) {
        HttpURLConnection conn = null;
        try {
            String url = "http://" + tablet + "/event?app="
                    + URLEncoder.encode("YouTube", "UTF-8")
                    + "&state=" + state + "&ts=" + (System.currentTimeMillis() / 1000L) + "&token=" + token;
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(2000);
            conn.setReadTimeout(2000);
            InputStream in = conn.getInputStream();
            byte[] buf = new byte[256];
            while (in.read(buf) > 0) { }
            in.close();
            return conn.getResponseCode() == 200;
        } catch (Exception e) {
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** Scan the local /24 for the counter tablet (GET /ping). */
    private String discover(final String token) {
        try {
            java.util.Enumeration<java.net.NetworkInterface> ifs =
                    java.net.NetworkInterface.getNetworkInterfaces();
            String prefix = null;
            while (ifs.hasMoreElements() && prefix == null) {
                java.util.Enumeration<java.net.InetAddress> addrs =
                        ifs.nextElement().getInetAddresses();
                while (addrs.hasMoreElements()) {
                    java.net.InetAddress a = addrs.nextElement();
                    String ip = a.getHostAddress();
                    if (!a.isLoopbackAddress() && ip.indexOf(':') < 0
                            && ip.startsWith("192.168.")) {
                        prefix = ip.substring(0, ip.lastIndexOf('.') + 1);
                        break;
                    }
                }
            }
            if (prefix == null) return null;
            final String pre = prefix;
            final String[] found = new String[1];
            Thread[] threads = new Thread[32];
            for (int t = 0; t < threads.length; t++) {
                final int start = t * 8 + 1;
                threads[t] = new Thread(new Runnable() {
                    public void run() {
                        for (int i = start; i < start + 8 && i < 255; i++) {
                            if (found[0] != null) return;
                            String host = pre + i;
                            HttpURLConnection c = null;
                            try {
                                String nonce = String.valueOf(
                                        System.nanoTime()) + host;
                                c = (HttpURLConnection) new URL(
                                        "http://" + host + ":8765/ping?nonce="
                                                + nonce).openConnection();
                                c.setConnectTimeout(300);
                                c.setReadTimeout(300);
                                InputStream in = c.getInputStream();
                                byte[] buf = new byte[256];
                                int n = in.read(buf);
                                in.close();
                                String expected = "app-usage-counter:"
                                        + hmac(token, nonce);
                                if (n > 0 && expected.equals(
                                        new String(buf, 0, n, "UTF-8").trim())) {
                                    found[0] = host + ":8765";
                                    return;
                                }
                            } catch (Exception ignored) {
                            } finally {
                                if (c != null) c.disconnect();
                            }
                        }
                    }
                });
                threads[t].start();
            }
            for (Thread th : threads) th.join(5000);
            if (found[0] != null) {
                prefs(this).edit().putString("tablet", found[0]).apply();
                Log.i(TAG, "discovered tablet " + found[0]);
            }
            return found[0];
        } catch (Exception e) {
            Log.e(TAG, "discover failed", e);
            return null;
        }
    }

    static String hmac(String key, String data) {
        try {
            javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(new javax.crypto.spec.SecretKeySpec(
                    key.getBytes("UTF-8"), "HmacSHA256"));
            byte[] raw = mac.doFinal(data.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : raw) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private void send(String state) {
        SharedPreferences p = prefs(this);
        String tablet = p.getString("tablet", "");
        String token = p.getString("token", "");
        if (token.length() == 0) {
            Log.w(TAG, "token not configured");
            return;
        }
        if (tablet.length() > 0 && trySend(tablet, token, state)) return;
        String found = discover(token);
        if (found != null) trySend(found, token, state);
    }
}
