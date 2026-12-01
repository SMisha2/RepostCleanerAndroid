package com.example.repostcleaner;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.content.ContentValues;

import org.json.JSONArray;
import org.json.JSONObject;
import java.util.Set;

public final class TaskStore extends SQLiteOpenHelper {
    private static final String DB = "repost-cleaner.db";
    private static final int VERSION = 2;

    public TaskStore(Context context) { super(context, DB, null, VERSION); }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE reposts (" +
                "video_id TEXT PRIMARY KEY, creator TEXT, description TEXT, url TEXT, " +
                "status TEXT NOT NULL DEFAULT 'pending', error TEXT NOT NULL DEFAULT '', page INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE TABLE meta (k TEXT PRIMARY KEY, v TEXT NOT NULL)");
        db.execSQL("CREATE TABLE scan_cursors (cursor TEXT PRIMARY KEY)");
        put(db, "mode", "idle");
        put(db, "message", "Войди в TikTok, затем запусти сканирование.");
        put(db, "paused_from", "");
        put(db, "total", "0");
        put(db, "removed", "0");
        put(db, "failed", "0");
        put(db, "sec_uid", "");
        put(db, "scan_started_at", "");
        put(db, "scan_completed_at", "");
    }

    private static void put(SQLiteDatabase db, String key, String value) {
        ContentValues cv = new ContentValues();
        cv.put("k", key); cv.put("v", value);
        db.insertWithOnConflict("meta", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            db.execSQL("CREATE TABLE IF NOT EXISTS scan_cursors (cursor TEXT PRIMARY KEY)");
            put(db, "scan_started_at", "");
            put(db, "scan_completed_at", "");
        }
    }

    /** Cursor is marked complete only after its page has been committed. */
    public synchronized boolean hasCompletedScanCursor(String cursor) {
        if (cursor == null || cursor.isEmpty()) return false;
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT 1 FROM scan_cursors WHERE cursor=? LIMIT 1", new String[]{cursor})) {
            return c.moveToFirst();
        }
    }

    public synchronized void markScanCursorCompleted(String cursor) {
        if (cursor == null || cursor.isEmpty()) return;
        ContentValues values = new ContentValues();
        values.put("cursor", cursor);
        getWritableDatabase().insertWithOnConflict(
                "scan_cursors", null, values, SQLiteDatabase.CONFLICT_IGNORE);
    }

    public synchronized void set(String key, String value) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try { put(db, key, value == null ? "" : value); db.setTransactionSuccessful(); }
        finally { db.endTransaction(); }
    }

    public synchronized String get(String key, String fallback) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT v FROM meta WHERE k=?", new String[]{key})) {
            return c.moveToFirst() ? c.getString(0) : fallback;
        }
    }

    public synchronized void setMode(String mode, String message) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            put(db, "mode", mode);
            put(db, "message", message);
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }

    public synchronized boolean setModeIfCurrent(String expectedMode, String newMode, String message) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            if (!expectedMode.equals(getInside(db, "mode"))) return false;
            put(db, "mode", newMode);
            put(db, "message", message == null ? "" : message);
            if ("scanned".equals(newMode)) put(db, "scan_completed_at", String.valueOf(System.currentTimeMillis()));
            db.setTransactionSuccessful();
            return true;
        } finally {
            db.endTransaction();
        }
    }

    private String getInside(SQLiteDatabase db, String key) {
        try (Cursor c = db.rawQuery("SELECT v FROM meta WHERE k=?", new String[]{key})) {
            return c.moveToFirst() ? c.getString(0) : "";
        }
    }

    public synchronized void pause(String message) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            String mode = getInside(db, "mode");
            if (!"paused".equals(mode)) put(db, "paused_from", mode);
            put(db, "mode", "paused");
            put(db, "message", message);
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }

    public synchronized String resume() {
        String previous = get("paused_from", "deleting");
        if (!"scanning".equals(previous) && !"deleting".equals(previous)) previous = "deleting";
        set("mode", previous);
        set("message", "Продолжаю работу…");
        return previous;
    }

    public synchronized void beginScan(String secUid) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("reposts", null, null);
            db.delete("scan_cursors", null, null);
            put(db, "sec_uid", secUid);
            put(db, "scan_sec_uid", secUid);
            put(db, "scan_account", getInside(db, "account"));
            put(db, "mode", "scanning");
            put(db, "message", "Сканирую репосты…");
            put(db, "total", "0");
            put(db, "removed", "0");
            put(db, "failed", "0");
            put(db, "scan_cursor", "0");
            put(db, "scan_started_at", String.valueOf(System.currentTimeMillis()));
            put(db, "scan_completed_at", "");
            put(db, "scan_page", "0");
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }

    public synchronized int addPage(JSONArray items, int page, String nextCursor) {
        SQLiteDatabase db = getWritableDatabase();
        int added = 0;
        db.beginTransaction();
        try {
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item == null) {
                    throw new IllegalArgumentException("TikTok returned a malformed repost row; scan page was not committed.");
                }
                String id = item.optString("id", "");
                if (id.trim().isEmpty() || "null".equalsIgnoreCase(id)) {
                    throw new IllegalArgumentException("TikTok returned a repost without a stable video ID; scan page was not committed.");
                }
                ContentValues cv = new ContentValues();
                cv.put("video_id", id);
                cv.put("creator", item.optString("creator", ""));
                cv.put("description", item.optString("description", ""));
                cv.put("url", item.optString("url", ""));
                cv.put("status", "pending");
                cv.put("error", "");
                cv.put("page", page);
                long result = db.insertWithOnConflict("reposts", null, cv, SQLiteDatabase.CONFLICT_IGNORE);
                if (result != -1) added++;
            }
            int total = count(db, "SELECT COUNT(*) FROM reposts", null);
            put(db, "total", String.valueOf(total));
            put(db, "scan_page", String.valueOf(page));
            put(db, "scan_cursor", nextCursor);
            put(db, "message", "Найдено репостов: " + total);
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
        return added;
    }

    private int count(SQLiteDatabase db, String sql, String[] args) {
        try (Cursor c = db.rawQuery(sql, args)) { return c.moveToFirst() ? c.getInt(0) : 0; }
    }

    public synchronized JSONObject nextPending() {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            JSONObject result = null;
            try (Cursor c = db.rawQuery("SELECT video_id,creator,description,url FROM reposts WHERE status='pending' ORDER BY page, rowid LIMIT 1", null)) {
                if (c.moveToFirst()) {
                    String id = c.getString(0);
                    ContentValues cv = new ContentValues(); cv.put("status", "removing");
                    db.update("reposts", cv, "video_id=?", new String[]{id});
                    result = new JSONObject();
                    result.put("id", id);
                    result.put("creator", c.getString(1));
                    result.put("description", c.getString(2));
                    result.put("url", c.getString(3));
                }
            }
            db.setTransactionSuccessful();
            return result;
        } catch (org.json.JSONException jsonError) {
            throw new IllegalStateException("Could not read the repost queue.", jsonError);
        } finally { db.endTransaction(); }
    }

    public synchronized void resetInterrupted() {
        // A process can die after TikTok accepted a POST but before SQLite was
        // updated. Never replay an item left in "removing": its outcome is unknown.
        // Move it to "submitted" and let the full-list verification decide.
        ContentValues cv = new ContentValues();
        cv.put("status", "submitted");
        cv.put("error", "Приложение было прервано во время запроса. Требуется сверка с полным списком TikTok.");
        getWritableDatabase().update("reposts", cv, "status='removing'", null);
        refreshCounts();
    }

    public synchronized void mark(String id, String status, String error) {
        ContentValues cv = new ContentValues();
        cv.put("status", status); cv.put("error", error == null ? "" : error);
        getWritableDatabase().update("reposts", cv, "video_id=?", new String[]{id});
        refreshCounts();
    }

    public synchronized void refreshCounts() {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            put(db, "total", String.valueOf(count(db, "SELECT COUNT(*) FROM reposts", null)));
            put(db, "removed", String.valueOf(count(db, "SELECT COUNT(*) FROM reposts WHERE status='removed'", null)));
            put(db, "failed", String.valueOf(count(db, "SELECT COUNT(*) FROM reposts WHERE status='failed'", null)));
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }


    public synchronized void applyVerification(Set<String> presentIds) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try (Cursor c = db.rawQuery(
                "SELECT video_id FROM reposts WHERE status IN ('submitted','removing')", null)) {
            while (c.moveToNext()) {
                String id = c.getString(0);
                ContentValues cv = new ContentValues();
                if (presentIds.contains(id)) {
                    cv.put("status", "failed");
                    cv.put("error", "TikTok всё ещё показывает этот репост после полной проверки.");
                } else {
                    cv.put("status", "removed");
                    cv.put("error", "");
                }
                db.update("reposts", cv, "video_id=?", new String[]{id});
            }
            // Never infer success for an item whose removal request was not submitted.
            // Existing "failed" rows remain failed even if they are absent from this list.
            put(db, "removed", String.valueOf(count(db, "SELECT COUNT(*) FROM reposts WHERE status='removed'", null)));
            put(db, "failed", String.valueOf(count(db, "SELECT COUNT(*) FROM reposts WHERE status='failed'", null)));
            put(db, "total", String.valueOf(count(db, "SELECT COUNT(*) FROM reposts", null)));
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }

    public synchronized int getCount(String status) {
        if (status == null) return count(getReadableDatabase(), "SELECT COUNT(*) FROM reposts", null);
        return count(getReadableDatabase(), "SELECT COUNT(*) FROM reposts WHERE status=?", new String[]{status});
    }

    public synchronized JSONArray failedItems(int limit) {
        JSONArray items = new JSONArray();
        int safeLimit = Math.max(1, Math.min(limit, 100));
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT creator,description,error,url FROM reposts WHERE status='failed' ORDER BY page,rowid LIMIT ?",
                new String[]{String.valueOf(safeLimit)})) {
            while (c.moveToNext()) {
                JSONObject item = new JSONObject();
                item.put("creator", c.getString(0));
                item.put("description", c.getString(1));
                item.put("error", c.getString(2));
                item.put("url", c.getString(3));
                items.put(item);
            }
        } catch (Exception ignored) { }
        return items;
    }

    public synchronized JSONObject state() {
        JSONObject out = new JSONObject();
        try {
            out.put("mode", get("mode", "idle"));
            out.put("message", get("message", ""));
            out.put("total", getCount(null));
            out.put("removed", getCount("removed"));
            out.put("failed", getCount("failed"));
            out.put("pending", getCount("pending") + getCount("removing") + getCount("submitted"));
            out.put("submitted", getCount("submitted"));
            out.put("secUid", get("sec_uid", ""));
            out.put("scanPage", Integer.parseInt(get("scan_page", "0")));
            out.put("scanStartedAt", get("scan_started_at", ""));
            out.put("scanCompletedAt", get("scan_completed_at", ""));
        } catch (Exception ignored) { }
        return out;
    }
}
