package jp.kooray.counter;

import android.app.Notification;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.wifi.WifiManager;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public class TrackerService extends Service {
    private static final String TAG = "Counter";
    public static final int PORT = 8765;
    private Db db;
    private ServerSocket server;
    private volatile boolean running;
    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;

    public static String token(Context c) {
        SharedPreferences p = c.getSharedPreferences("counter", MODE_PRIVATE);
        String t = p.getString("token", null);
        if (t == null) {
            t = UUID.randomUUID().toString().substring(0, 8);
            p.edit().putString("token", t).apply();
        }
        return t;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        db = new Db(this);
        token(this);

        Notification.Builder b = new Notification.Builder(this)
                .setContentTitle("使用時間カウンタ")
                .setContentText("記録中")
                .setSmallIcon(android.R.drawable.ic_dialog_info);
        startForeground(1, b.build());

        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "counter:cpu");
        wakeLock.acquire();
        WifiManager wm = (WifiManager) getApplicationContext()
                .getSystemService(Context.WIFI_SERVICE);
        wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "counter:wifi");
        wifiLock.acquire();

        running = true;
        new Thread(new Runnable() {
            public void run() { serve(); }
        }, "http").start();
        new Thread(new Runnable() {
            public void run() {
                while (running) {
                    try {
                        Thread.sleep(10000);
                        db.closeStale(System.currentTimeMillis(), 25000);
                        chargeControl();
                        screenControl();
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            }
        }, "stale").start();
    }

    private Boolean chargingOn = null;
    private volatile long lastEventMs = System.currentTimeMillis();
    // Updated by MainActivity on resume / touch, so manually waking the
    // tablet to look at it or press the break button is not undone by the
    // idle screen-off within seconds.
    public static volatile long lastInteractionMs = System.currentTimeMillis();

    /** Keep battery between 75-80% while plugged in (bypass-ish). */
    private void chargeControl() {
        try {
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.FileReader("/sys/class/power_supply/Battery/capacity"));
            int cap = Integer.parseInt(r.readLine().trim());
            r.close();
            Boolean want = null;
            if (cap >= 80) want = Boolean.FALSE;
            else if (cap <= 75) want = Boolean.TRUE;
            if (want != null && !want.equals(chargingOn)) {
                Process proc = Runtime.getRuntime().exec(new String[]{
                        "su", "-c",
                        "echo " + (want ? "1" : "0")
                                + " > /sys/class/hw_power/charger/charge_data/enable_charger"});
                proc.waitFor();
                chargingOn = want;
                Log.i(TAG, "charge " + (want ? "on" : "off") + " cap=" + cap);
            }
        } catch (Exception e) {
            Log.e(TAG, "chargeControl", e);
        }
    }

    private boolean isInteractive() {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        return pm != null && pm.isInteractive();
    }

    /** Sender includes epoch seconds; fix tablet clock if off by >60s. */
    private void syncTime(String ts) {
        if (ts == null) return;
        try {
            long senderMs = Long.parseLong(ts) * 1000L;
            long now = System.currentTimeMillis();
            if (Math.abs(senderMs - now) > 60000L) {
                java.text.SimpleDateFormat f = new java.text.SimpleDateFormat(
                        "MMddHHmmyyyy.ss", java.util.Locale.US);
                f.setTimeZone(java.util.TimeZone.getTimeZone("Asia/Tokyo"));
                String cmd = "date " + f.format(new java.util.Date(senderMs));
                Runtime.getRuntime().exec(new String[]{"su", "-c", cmd}).waitFor();
                Log.i(TAG, "clock synced: " + cmd);
            }
        } catch (Exception ignored) {}
    }

    private void wakeScreen() {
        // Ask the system instead of trusting a cached flag: the user may
        // have turned the screen on/off with the power button meanwhile.
        if (!isInteractive()) {
            try {
                // KEYCODE_WAKEUP alone did not wake this tablet; a wake
                // lock with ACQUIRE_CAUSES_WAKEUP does.
                PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                PowerManager.WakeLock wl = pm.newWakeLock(
                        PowerManager.FULL_WAKE_LOCK
                                | PowerManager.ACQUIRE_CAUSES_WAKEUP
                                | PowerManager.ON_AFTER_RELEASE,
                        "counter:wake");
                wl.acquire(10000L);
            } catch (Exception ignored) {}
            try {
                Runtime.getRuntime().exec(new String[]{
                        "su", "-c", "input keyevent 224"});
            } catch (Exception ignored) {}
        }
    }

    /** Screen off after 3 min without Fire TV / Windows requests. */
    private void screenControl() {
        long now = System.currentTimeMillis();
        long breakEndAt = getSharedPreferences("counter", MODE_PRIVATE)
                .getLong("breakEndAt", 0);
        if (breakEndAt > now) {
            // Keep the countdown visible. The break-end alarm runs from
            // MainActivity's ticker, which stops when the screen is off,
            // so turning off mid-break would also silence the alarm.
            return;
        }
        if (breakEndAt > 0 && now - breakEndAt < 60000L) {
            // Break just ended while the screen was off (e.g. power button):
            // wake so the alarm can actually fire.
            wakeScreen();
            return;
        }
        long lastActivityMs = Math.max(lastEventMs, lastInteractionMs);
        if (isInteractive() && now - lastActivityMs > 180000L) {
            try {
                Runtime.getRuntime().exec(new String[]{
                        "su", "-c", "input keyevent 223"});
                Log.i(TAG, "screen off (idle)");
            } catch (Exception ignored) {}
        }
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
        try { if (server != null) server.close(); } catch (Exception ignored) {}
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
        super.onDestroy();
    }

    private void serve() {
        try {
            server = new ServerSocket(PORT);
            Log.i(TAG, "listening on " + PORT);
            while (running) {
                final Socket s = server.accept();
                new Thread(new Runnable() {
                    public void run() { handle(s); }
                }).start();
            }
        } catch (Exception e) {
            Log.e(TAG, "server error", e);
        }
    }

    private void handle(Socket s) {
        try {
            BufferedReader in = new BufferedReader(
                    new InputStreamReader(s.getInputStream(), "UTF-8"));
            String line = in.readLine();
            if (line == null) { s.close(); return; }
            String[] parts = line.split(" ");
            String path = parts.length > 1 ? parts[1] : "/";
            // drain headers
            String h;
            int contentLength = 0;
            while ((h = in.readLine()) != null && h.length() > 0) {
                if (h.toLowerCase().startsWith("content-length:")) {
                    contentLength = Integer.parseInt(h.substring(15).trim());
                }
            }
            String body = "";
            if (contentLength > 0) {
                char[] buf = new char[contentLength];
                int read = 0;
                while (read < contentLength) {
                    int n = in.read(buf, read, contentLength - read);
                    if (n < 0) break;
                    read += n;
                }
                body = new String(buf, 0, read);
            }

            String query = "";
            int q = path.indexOf('?');
            if (q >= 0) {
                query = path.substring(q + 1);
                path = path.substring(0, q);
            }
            Map<String, String> params = parseParams(query);
            params.putAll(parseParams(body));

            String response;
            String type = "text/plain; charset=utf-8";
            int code = 200;
            if ("/event".equals(path)) {
                if (!token(this).equals(params.get("token"))) {
                    code = 403;
                    response = "bad token";
                } else {
                    String app = params.get("app");
                    String state = params.get("state");
                    if (app == null || state == null) {
                        code = 400;
                        response = "missing app/state";
                    } else {
                        syncTime(params.get("ts"));
                        db.event(app, state, System.currentTimeMillis());
                        lastEventMs = System.currentTimeMillis();
                        wakeScreen();
                        response = "ok";
                    }
                }
            } else if ("/ping".equals(path)) {
                String nonce = params.get("nonce");
                if (nonce == null) {
                    response = "app-usage-counter";
                } else {
                    response = "app-usage-counter:" + hmac(token(this), nonce);
                }
            } else if ("/update".equals(path)) {
                if (!token(this).equals(params.get("token"))) {
                    code = 403;
                    response = "bad token";
                } else {
                    try {
                        byte[] apk = android.util.Base64.decode(body.trim(),
                                android.util.Base64.DEFAULT);
                        java.io.File f = new java.io.File(
                                getExternalFilesDir(null), "update.apk");
                        java.io.FileOutputStream fos =
                                new java.io.FileOutputStream(f);
                        fos.write(apk);
                        fos.close();
                        Runtime.getRuntime().exec(new String[]{
                                "su", "-c",
                                "sleep 2; pm install -r " + f.getAbsolutePath()
                                        + "; am start -n jp.kooray.counter/.MainActivity"});
                        response = "updating " + apk.length;
                    } catch (Exception e) {
                        code = 500;
                        response = "update failed: " + e;
                    }
                }
            } else if ("/api/summary".equals(path)) {
                type = "application/json; charset=utf-8";
                response = summaryJson();
            } else if ("/sessions.csv".equals(path)) {
                type = "text/csv; charset=utf-8";
                response = db.sessionsCsv();
            } else {
                response = "counter ok";
            }

            byte[] bytes = response.getBytes("UTF-8");
            OutputStream out = s.getOutputStream();
            String head = "HTTP/1.1 " + code + " OK\r\n" +
                    "Content-Type: " + type + "\r\n" +
                    "Content-Length: " + bytes.length + "\r\n" +
                    "Connection: close\r\n\r\n";
            out.write(head.getBytes("UTF-8"));
            out.write(bytes);
            out.flush();
            s.close();
        } catch (Exception e) {
            Log.e(TAG, "handle error", e);
            try { s.close(); } catch (Exception ignored) {}
        }
    }

    private Map<String, String> parseParams(String s) {
        Map<String, String> m = new HashMap<String, String>();
        if (s == null || s.length() == 0) return m;
        for (String pair : s.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                try {
                    m.put(URLDecoder.decode(pair.substring(0, eq), "UTF-8"),
                            URLDecoder.decode(pair.substring(eq + 1), "UTF-8"));
                } catch (Exception ignored) {}
            }
        }
        return m;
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

    private String summaryJson() {
        long now = System.currentTimeMillis();
        long dayStart = Db.jstDayStart(now);
        Map<String, Long> today = db.totals(dayStart, dayStart + 86400000L, now);
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Long> e : today.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append('"').append(e.getKey()).append("\":").append(e.getValue());
        }
        sb.append('}');
        return sb.toString();
    }
}
