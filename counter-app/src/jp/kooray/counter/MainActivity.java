package jp.kooray.counter;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.os.Handler;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class MainActivity extends Activity {
    private Db db;
    private TextView body;
    private TextView totalView;
    private TextView weekBody;
    private LinearLayout page1;
    private LinearLayout page2;
    private TextView breakView;
    private long breakEndAt = 0;
    private long breakFrozenTotal = -1;
    private long breakOffsetSec = 0;
    // Display window (max of JST day start and display-reset time) that
    // breakOffsetSec belongs to. A new day or a display reset starts a new
    // window, so yesterday's break must not suppress today's counter.
    private long breakWindowStart = 0;
    private Handler handler = new Handler();
    private Runnable ticker = new Runnable() {
        public void run() {
            refresh();
            handler.postDelayed(this, 2000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        db = new Db(this);
        loadBreakState();
        startService(new Intent(this, TrackerService.class));
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(16, 18, 24));
        root.setPadding(32, 16, 32, 12);

        TextView title = new TextView(this);
        title.setText("今日の使用時間");
        title.setTextColor(Color.WHITE);
        title.setTextSize(20);
        root.addView(title);

        android.widget.FrameLayout pages = new android.widget.FrameLayout(this);
        root.addView(pages, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        page1 = new LinearLayout(this);
        page1.setOrientation(LinearLayout.VERTICAL);
        totalView = new TextView(this);
        totalView.setTextColor(Color.rgb(255, 209, 102));
        totalView.setTextSize(245);
        totalView.setSingleLine(true);
        totalView.setGravity(Gravity.CENTER);
        page1.addView(totalView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 2f));
        ScrollView scroll = new ScrollView(this);
        body = new TextView(this);
        body.setTextColor(Color.rgb(230, 233, 240));
        body.setTextSize(26);
        body.setLineSpacing(6, 1.15f);
        scroll.addView(body);
        page1.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        pages.addView(page1);

        page2 = new LinearLayout(this);
        page2.setOrientation(LinearLayout.VERTICAL);
        page2.setVisibility(View.GONE);
        ScrollView scroll2 = new ScrollView(this);
        weekBody = new TextView(this);
        weekBody.setTextColor(Color.rgb(230, 233, 240));
        weekBody.setTextSize(26);
        weekBody.setLineSpacing(6, 1.2f);
        scroll2.addView(weekBody);
        page2.addView(scroll2);
        pages.addView(page2);

        breakView = new TextView(this);
        breakView.setTextColor(Color.rgb(120, 220, 160));
        breakView.setTextSize(200);
        breakView.setGravity(Gravity.CENTER);
        breakView.setBackgroundColor(Color.rgb(16, 18, 24));
        breakView.setVisibility(breakEndAt > System.currentTimeMillis()
                ? View.VISIBLE : View.GONE);
        pages.addView(breakView);

        final android.view.GestureDetector gd = new android.view.GestureDetector(
                this, new android.view.GestureDetector.SimpleOnGestureListener() {
            public boolean onFling(android.view.MotionEvent e1,
                    android.view.MotionEvent e2, float vx, float vy) {
                if (e1 == null || e2 == null) return false;
                float dx = e2.getX() - e1.getX();
                if (Math.abs(dx) > 120 && Math.abs(vx) > 200) {
                    boolean showWeek = dx > 0;
                    page2.setVisibility(showWeek ? View.VISIBLE : View.GONE);
                    page1.setVisibility(showWeek ? View.GONE : View.VISIBLE);
                    return true;
                }
                return false;
            }
        });
        root.setOnTouchListener(new View.OnTouchListener() {
            public boolean onTouch(View v, android.view.MotionEvent e) {
                return gd.onTouchEvent(e);
            }
        });

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(Gravity.CENTER_VERTICAL);
        Button breakBtn = new Button(this);
        breakBtn.setText("休憩");
        breakBtn.setTextSize(40);
        breakBtn.setPadding(72, 36, 72, 36);
        breakBtn.setBackgroundColor(Color.rgb(46, 160, 90));
        breakBtn.setTextColor(Color.WHITE);
        breakBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (breakEndAt > 0) {
                    normalizeBreakWindow();
                    breakView.setVisibility(View.GONE);
                    endBreak();
                    refresh();
                    return;
                }
                final String[] choices = {"5分", "10分", "15分", "30分", "60分"};
                final int[] mins = {5, 10, 15, 30, 60};
                new android.app.AlertDialog.Builder(MainActivity.this)
                        .setTitle("休憩時間")
                        .setItems(choices,
                                new android.content.DialogInterface.OnClickListener() {
                            public void onClick(android.content.DialogInterface d, int w) {
                                normalizeBreakWindow();
                                breakEndAt = System.currentTimeMillis()
                                        + mins[w] * 60000L;
                                breakFrozenTotal = currentTotalSec();
                                saveBreakState();
                                breakView.setVisibility(View.VISIBLE);
                                refresh();
                            }
                        })
                        .show();
            }
        });
        buttons.addView(breakBtn);
        View spacer = new View(this);
        buttons.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        Button reset = new Button(this);
        reset.setText("リセット");
        reset.setTextSize(12);
        reset.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                final android.widget.EditText input =
                        new android.widget.EditText(MainActivity.this);
                input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER
                        | android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD);
                final String pin = getSharedPreferences("counter", MODE_PRIVATE)
                        .getString("resetPin", null);
                new android.app.AlertDialog.Builder(MainActivity.this)
                        .setMessage(pin == null
                                ? "リセット用パスワードを設定してください"
                                : "パスワードを入れてください")
                        .setView(input)
                        .setPositiveButton("OK",
                                new android.content.DialogInterface.OnClickListener() {
                            public void onClick(android.content.DialogInterface d, int w) {
                                String entered = input.getText().toString();
                                if (pin == null) {
                                    if (entered.length() < 4) return;
                                    getSharedPreferences("counter", MODE_PRIVATE)
                                            .edit().putString("resetPin", entered)
                                            .putLong("displayResetAt",
                                                    System.currentTimeMillis())
                                            .apply();
                                    refresh();
                                } else if (pin.equals(entered)) {
                                    getSharedPreferences("counter", MODE_PRIVATE)
                                            .edit().putLong("displayResetAt",
                                                    System.currentTimeMillis())
                                            .apply();
                                    refresh();
                                }
                            }
                        })
                        .setNegativeButton("やめる", null)
                        .show();
            }
        });
        buttons.addView(reset);
        Button settings = new Button(this);
        settings.setText("設定");
        settings.setTextSize(12);
        settings.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS));
            }
        });
        buttons.addView(settings);
        root.addView(buttons);

        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        TrackerService.lastInteractionMs = System.currentTimeMillis();
        handler.post(ticker);
    }

    @Override
    public void onUserInteraction() {
        super.onUserInteraction();
        TrackerService.lastInteractionMs = System.currentTimeMillis();
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(ticker);
    }

    private String ip() {
        try {
            WifiManager wm = (WifiManager) getApplicationContext()
                    .getSystemService(WIFI_SERVICE);
            WifiInfo info = wm.getConnectionInfo();
            int ip = info.getIpAddress();
            if (ip == 0) return "Wi-Fi未接続";
            return String.format(Locale.US, "%d.%d.%d.%d",
                    ip & 0xff, (ip >> 8) & 0xff, (ip >> 16) & 0xff, (ip >> 24) & 0xff);
        } catch (Exception e) {
            return "?";
        }
    }

    private static String fmtDur(long sec) {
        long h = sec / 3600;
        long m = (sec % 3600) / 60;
        long s = sec % 60;
        if (h > 0) return h + "時間" + m + "分";
        if (m > 0) return m + "分" + s + "秒";
        return s + "秒";
    }

    private long currentTotalSec() {
        long now = System.currentTimeMillis();
        long dayStart = Db.jstDayStart(now);
        long resetAt = getSharedPreferences("counter", MODE_PRIVATE)
                .getLong("displayResetAt", 0);
        long from = Math.max(dayStart, resetAt);
        long total = 0;
        for (Long v : db.totals(from, dayStart + 86400000L, now).values()) total += v;
        return total;
    }

    private android.content.SharedPreferences prefs() {
        return getSharedPreferences("counter", MODE_PRIVATE);
    }

    private long displayWindowStart(long now) {
        return Math.max(Db.jstDayStart(now),
                prefs().getLong("displayResetAt", 0));
    }

    private void loadBreakState() {
        android.content.SharedPreferences p = prefs();
        breakEndAt = p.getLong("breakEndAt", 0);
        breakFrozenTotal = p.getLong("breakFrozenTotal", -1);
        breakOffsetSec = p.getLong("breakOffsetSec", 0);
        breakWindowStart = p.getLong("breakWindowStart", 0);
        normalizeBreakWindow();
        // A break that expired while the app was not running is finished
        // silently (no alarm), but its viewing time stays excluded.
        if (breakEndAt > 0 && breakEndAt <= System.currentTimeMillis()) {
            endBreak();
        }
    }

    private void saveBreakState() {
        prefs().edit()
                .putLong("breakEndAt", breakEndAt)
                .putLong("breakFrozenTotal", breakFrozenTotal)
                .putLong("breakOffsetSec", breakOffsetSec)
                .putLong("breakWindowStart", breakWindowStart)
                .apply();
    }

    // When the display window moves (midnight or password reset), the old
    // break offset no longer applies. A break still running is re-based on
    // the new window so viewing during it stays excluded there too.
    private void normalizeBreakWindow() {
        long window = displayWindowStart(System.currentTimeMillis());
        if (breakWindowStart == window) return;
        breakWindowStart = window;
        breakOffsetSec = 0;
        if (breakEndAt > window) {
            // The break was already running when this window began, so all
            // usage in the new window so far happened during the break.
            breakFrozenTotal = 0;
        } else if (breakEndAt > 0) {
            // The break ended before this window began; exclude nothing.
            breakFrozenTotal = currentTotalSec();
        }
        saveBreakState();
    }

    private void endBreak() {
        if (breakFrozenTotal >= 0) {
            breakOffsetSec += Math.max(0, currentTotalSec() - breakFrozenTotal);
            breakFrozenTotal = -1;
        }
        breakEndAt = 0;
        saveBreakState();
    }

    private void refresh() {
        normalizeBreakWindow();
        long now = System.currentTimeMillis();
        long dayStart = Db.jstDayStart(now);
        long resetAt = getSharedPreferences("counter", MODE_PRIVATE)
                .getLong("displayResetAt", 0);
        long dispFrom = Math.max(dayStart, resetAt);
        Map<String, Long> today = db.totals(dispFrom, dayStart + 86400000L, now);
        List<String> active = db.activeApps();

        SimpleDateFormat dayFmt = new SimpleDateFormat("M月d日 (E)", Locale.JAPANESE);
        dayFmt.setTimeZone(Db.JST);
        SimpleDateFormat hm = new SimpleDateFormat("HH:mm", Locale.JAPANESE);
        hm.setTimeZone(Db.JST);

        if (breakEndAt > 0) {
            long remain = (breakEndAt - now + 999) / 1000;
            if (remain <= 0) {
                breakView.setVisibility(View.GONE);
                endBreak();
                // Give the user 3 min with the alarm/total before idle-off.
                TrackerService.lastInteractionMs = now;
                try {
                    android.media.RingtoneManager.getRingtone(
                            MainActivity.this,
                            android.media.RingtoneManager.getDefaultUri(
                                    android.media.RingtoneManager.TYPE_ALARM))
                            .play();
                } catch (Exception ignored) {}
            } else {
                breakView.setText(String.format(Locale.US, "%d:%02d",
                        remain / 60, remain % 60));
            }
        }
        long totalSec = 0;
        for (Long v : today.values()) totalSec += v;
        long shownSec = breakEndAt > 0 && breakFrozenTotal >= 0
                ? Math.max(0, breakFrozenTotal - breakOffsetSec)
                : Math.max(0, totalSec - breakOffsetSec);
        totalView.setText(String.format(Locale.US, "%d:%02d:%02d",
                shownSec / 3600, (shownSec % 3600) / 60, shownSec % 60));

        StringBuilder sb = new StringBuilder();
        sb.append(dayFmt.format(new Date(now))).append("  ")
                .append(hm.format(new Date(now))).append("\n\n");

        if (today.isEmpty()) {
            sb.append("まだ記録がありません\n");
        } else {
            for (Map.Entry<String, Long> e : today.entrySet()) {
                sb.append(e.getKey()).append("  ")
                        .append(fmtDur(e.getValue()));
                if (active.contains(e.getKey())) sb.append("  ●計測中");
                sb.append("\n");
            }
        }

        sb.append("\n― 直近の記録 ―\n");
        List<Db.Session> recent = db.recent(10);
        if (recent.isEmpty()) sb.append("なし\n");
        for (Db.Session s : recent) {
            sb.append(hm.format(new Date(s.startMs))).append("〜");
            if (s.endMs == 0) {
                sb.append("計測中");
            } else {
                sb.append(hm.format(new Date(s.endMs)))
                        .append(" (").append(fmtDur((s.endMs - s.startMs) / 1000)).append(")");
            }
            sb.append("  ").append(s.app).append("\n");
        }

        body.setText(sb.toString());
        sb = new StringBuilder();
        sb.append("― 直近7日 ―\n");
        SimpleDateFormat md = new SimpleDateFormat("M/d", Locale.JAPANESE);
        md.setTimeZone(Db.JST);
        for (int i = 6; i >= 0; i--) {
            long from = dayStart - i * 86400000L;
            Map<String, Long> t = db.totals(from, from + 86400000L, now);
            sb.append(md.format(new Date(from))).append("  ");
            if (t.isEmpty()) {
                sb.append("-\n");
            } else {
                boolean first = true;
                for (Map.Entry<String, Long> e : t.entrySet()) {
                    if (!first) sb.append(" / ");
                    first = false;
                    sb.append(e.getKey()).append(" ").append(fmtDur(e.getValue()));
                }
                sb.append("\n");
            }
        }

        weekBody.setText(sb.toString());
        sb = new StringBuilder();
        sb.append("\nこのタブレット: ").append(ip())
                .append(":").append(TrackerService.PORT)
                .append("  トークン: ").append(TrackerService.token(this))
                .append("\n");
        body.append(sb.toString());
    }
}
