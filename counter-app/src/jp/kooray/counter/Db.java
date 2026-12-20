package jp.kooray.counter;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;

public class Db extends SQLiteOpenHelper {
    public static final TimeZone JST = TimeZone.getTimeZone("Asia/Tokyo");

    public Db(Context c) {
        super(c, "counter.db", null, 1);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE sessions (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "app TEXT NOT NULL," +
                "start_ms INTEGER NOT NULL," +
                "end_ms INTEGER," +
                "last_seen_ms INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX idx_sessions_app_start ON sessions(app, start_ms)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldV, int newV) {
    }

    public synchronized void event(String app, String state, long now) {
        SQLiteDatabase db = getWritableDatabase();
        if ("start".equals(state) || "heartbeat".equals(state)) {
            Cursor cur = db.rawQuery(
                    "SELECT id FROM sessions WHERE app=? AND end_ms IS NULL ORDER BY id DESC LIMIT 1",
                    new String[]{app});
            long id = -1;
            if (cur.moveToFirst()) id = cur.getLong(0);
            cur.close();
            if (id < 0) {
                ContentValues v = new ContentValues();
                v.put("app", app);
                v.put("start_ms", now);
                v.put("last_seen_ms", now);
                db.insert("sessions", null, v);
            } else {
                ContentValues v = new ContentValues();
                v.put("last_seen_ms", now);
                db.update("sessions", v, "id=?", new String[]{String.valueOf(id)});
            }
        } else if ("stop".equals(state)) {
            ContentValues v = new ContentValues();
            v.put("end_ms", now);
            v.put("last_seen_ms", now);
            db.update("sessions", v, "app=? AND end_ms IS NULL", new String[]{app});
        }
    }

    /** Close open sessions whose heartbeat stopped long ago (PC sleep/off). */
    public synchronized void resetAll() {
        getWritableDatabase().delete("sessions", null, null);
    }

    public synchronized void closeStale(long now, long timeoutMs) {
        SQLiteDatabase db = getWritableDatabase();
        Cursor cur = db.rawQuery(
                "SELECT id,last_seen_ms FROM sessions WHERE end_ms IS NULL", null);
        while (cur.moveToNext()) {
            long id = cur.getLong(0);
            long last = cur.getLong(1);
            if (now - last > timeoutMs) {
                ContentValues v = new ContentValues();
                v.put("end_ms", last);
                db.update("sessions", v, "id=?", new String[]{String.valueOf(id)});
            }
        }
        cur.close();
    }

    public static long jstDayStart(long ms) {
        Calendar cal = Calendar.getInstance(JST);
        cal.setTimeInMillis(ms);
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        return cal.getTimeInMillis();
    }

    /** Seconds per app overlapping [fromMs, toMs). Open sessions count up to now. */
    public synchronized Map<String, Long> totals(long fromMs, long toMs, long now) {
        Map<String, Long> out = new LinkedHashMap<String, Long>();
        SQLiteDatabase db = getReadableDatabase();
        Cursor cur = db.rawQuery(
                "SELECT app,start_ms,end_ms,last_seen_ms FROM sessions " +
                        "WHERE start_ms < ? AND (end_ms IS NULL OR end_ms > ?)",
                new String[]{String.valueOf(toMs), String.valueOf(fromMs)});
        while (cur.moveToNext()) {
            String app = cur.getString(0);
            long start = cur.getLong(1);
            long end = cur.isNull(2) ? Math.min(now, cur.getLong(3) + 15000) : cur.getLong(2);
            long s = Math.max(start, fromMs);
            long e = Math.min(end, toMs);
            if (e > s) {
                Long prev = out.get(app);
                out.put(app, (prev == null ? 0 : prev) + (e - s) / 1000);
            }
        }
        cur.close();
        return out;
    }

    public static class Session {
        public String app;
        public long startMs;
        public long endMs; // 0 = open
    }

    public synchronized List<Session> recent(int limit) {
        List<Session> out = new ArrayList<Session>();
        SQLiteDatabase db = getReadableDatabase();
        Cursor cur = db.rawQuery(
                "SELECT app,start_ms,end_ms FROM sessions ORDER BY start_ms DESC LIMIT ?",
                new String[]{String.valueOf(limit)});
        while (cur.moveToNext()) {
            Session s = new Session();
            s.app = cur.getString(0);
            s.startMs = cur.getLong(1);
            s.endMs = cur.isNull(2) ? 0 : cur.getLong(2);
            out.add(s);
        }
        cur.close();
        return out;
    }

    public synchronized List<String> activeApps() {
        List<String> out = new ArrayList<String>();
        SQLiteDatabase db = getReadableDatabase();
        Cursor cur = db.rawQuery(
                "SELECT DISTINCT app FROM sessions WHERE end_ms IS NULL", null);
        while (cur.moveToNext()) out.add(cur.getString(0));
        cur.close();
        return out;
    }

    public synchronized String sessionsCsv() {
        StringBuilder sb = new StringBuilder("app,start_jst,end_jst,minutes\n");
        java.text.SimpleDateFormat fmt =
                new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
        fmt.setTimeZone(JST);
        SQLiteDatabase db = getReadableDatabase();
        Cursor cur = db.rawQuery(
                "SELECT app,start_ms,end_ms FROM sessions ORDER BY start_ms", null);
        while (cur.moveToNext()) {
            long start = cur.getLong(1);
            long end = cur.isNull(2) ? 0 : cur.getLong(2);
            sb.append(cur.getString(0)).append(',')
                    .append(fmt.format(new java.util.Date(start))).append(',')
                    .append(end == 0 ? "" : fmt.format(new java.util.Date(end))).append(',')
                    .append(end == 0 ? "" : String.valueOf((end - start) / 60000))
                    .append('\n');
        }
        cur.close();
        return sb.toString();
    }
}
