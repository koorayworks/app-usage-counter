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

    private void send(String state) {
        SharedPreferences p = prefs(this);
        String tablet = p.getString("tablet", "");
        String token = p.getString("token", "");
        if (tablet.length() == 0 || token.length() == 0) {
            Log.w(TAG, "tablet/token not configured");
            return;
        }
        HttpURLConnection conn = null;
        try {
            String url = "http://" + tablet + "/event?app="
                    + URLEncoder.encode("YouTube", "UTF-8")
                    + "&state=" + state + "&token=" + token;
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(3000);
            conn.setReadTimeout(3000);
            InputStream in = conn.getInputStream();
            byte[] buf = new byte[256];
            while (in.read(buf) > 0) { }
            in.close();
        } catch (Exception e) {
            Log.e(TAG, "send failed: " + state, e);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
