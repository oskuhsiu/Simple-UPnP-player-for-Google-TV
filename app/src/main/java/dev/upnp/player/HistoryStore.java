package dev.upnp.player;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class HistoryStore extends SQLiteOpenHelper {
    private static final String COLUMNS = "udn, object_id, title, position, duration, last_played, completed, parent_id";
    private static final String FOLDER_INDEX = "CREATE INDEX history_folder ON history (udn, parent_id, last_played)";

    public static final class Record {
        public final String udn, objectId, title, parentId;
        public final long position, duration, lastPlayed;
        public final boolean completed;

        Record(Cursor row) {
            udn = row.getString(0);
            objectId = row.getString(1);
            title = row.getString(2);
            position = row.getLong(3);
            duration = row.getLong(4);
            lastPlayed = row.getLong(5);
            completed = row.getInt(6) != 0;
            parentId = row.getString(7);
        }
    }

    public HistoryStore(Context context) {
        super(context, "history.db", null, 2);
    }

    @Override public void onCreate(SQLiteDatabase database) {
        database.execSQL("CREATE TABLE history (udn TEXT NOT NULL, object_id TEXT NOT NULL, title TEXT NOT NULL, position INTEGER NOT NULL, duration INTEGER NOT NULL, last_played INTEGER NOT NULL, completed INTEGER NOT NULL, parent_id TEXT, PRIMARY KEY (udn, object_id))");
        database.execSQL(FOLDER_INDEX);
    }

    @Override public void onUpgrade(SQLiteDatabase database, int oldVersion, int newVersion) {
        if (oldVersion != 1 || newVersion != 2) {
            throw new IllegalStateException("Unsupported history database upgrade");
        }
        database.execSQL("ALTER TABLE history ADD COLUMN parent_id TEXT");
        database.execSQL(FOLDER_INDEX);
        int flags = Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING;
        try (Cursor rows = database.rawQuery("SELECT rowid, object_id, title FROM history", null)) {
            while (rows.moveToNext()) {
                String id = rows.getString(1);
                if (!id.matches("[A-Za-z0-9_-]+") || id.length() % 4 == 1) continue;
                String path = new String(Base64.decode(id, flags), StandardCharsets.UTF_8);
                int slash = path.lastIndexOf('/');
                if (!path.startsWith("/") || !path.substring(slash + 1).trim().equals(rows.getString(2))
                        || !Base64.encodeToString(path.getBytes(StandardCharsets.UTF_8), flags).equals(id)) continue;
                String parent = slash == 0 ? "0"
                        : Base64.encodeToString(path.substring(0, slash).getBytes(StandardCharsets.UTF_8), flags);
                database.execSQL("UPDATE history SET parent_id = ? WHERE rowid = ?", new Object[]{parent, rows.getLong(0)});
            }
        }
    }

    public List<Record> recentFolders(int limit) {
        List<Record> records = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().rawQuery("SELECT " + COLUMNS
                + " FROM history AS item WHERE parent_id IS NOT NULL AND NOT EXISTS ("
                + "SELECT 1 FROM history AS newer WHERE newer.udn = item.udn AND newer.parent_id = item.parent_id"
                + " AND (newer.last_played > item.last_played"
                + " OR (newer.last_played = item.last_played AND newer.rowid > item.rowid)))"
                + " ORDER BY last_played DESC, rowid DESC LIMIT ?", new String[]{String.valueOf(limit)})) {
            while (cursor.moveToNext()) records.add(new Record(cursor));
        }
        return records;
    }

    public Record recentUnfinished() {
        try (Cursor cursor = getReadableDatabase().rawQuery("SELECT " + COLUMNS
                + " FROM history WHERE completed = 0 ORDER BY last_played DESC, rowid DESC LIMIT 1", null)) {
            return cursor.moveToFirst() ? new Record(cursor) : null;
        }
    }

    public Map<String, Record> forFolder(String udn, String parentId) {
        Map<String, Record> records = new HashMap<>();
        try (Cursor cursor = getReadableDatabase().rawQuery("SELECT " + COLUMNS
                + " FROM history WHERE udn = ? AND parent_id = ?", new String[]{udn, parentId})) {
            while (cursor.moveToNext()) {
                Record record = new Record(cursor);
                records.put(record.objectId, record);
            }
        }
        return records;
    }

    public void rememberFolder(String udn, List<UpnpClient.Item> items) {
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT 1 FROM history WHERE udn = ? AND parent_id IS NULL LIMIT 1", new String[]{udn})) {
            if (!cursor.moveToFirst()) return;
        }
        SQLiteDatabase database = getWritableDatabase();
        database.beginTransaction();
        try {
            for (UpnpClient.Item item : items) {
                if (!item.folder) {
                    database.execSQL("UPDATE history SET parent_id = ? WHERE udn = ? AND object_id = ? AND parent_id IS NULL",
                            new Object[]{item.parentId, udn, item.id});
                }
            }
            database.setTransactionSuccessful();
        } finally {
            database.endTransaction();
        }
    }

    public Record find(String udn, String objectId) {
        try (Cursor cursor = getReadableDatabase().rawQuery("SELECT " + COLUMNS
                + " FROM history WHERE udn = ? AND object_id = ?", new String[]{udn, objectId})) {
            return cursor.moveToFirst() ? new Record(cursor) : null;
        }
    }

    public void save(String udn, UpnpClient.Item item, long position, long duration, boolean completed) {
        ContentValues values = new ContentValues();
        values.put("udn", udn);
        values.put("object_id", item.id);
        values.put("title", item.title);
        values.put("parent_id", item.parentId);
        values.put("position", Math.max(0, position));
        values.put("duration", Math.max(0, duration));
        values.put("last_played", System.currentTimeMillis());
        values.put("completed", completed ? 1 : 0);
        if (getWritableDatabase().insertWithOnConflict("history", null, values, SQLiteDatabase.CONFLICT_REPLACE) == -1) {
            throw new IllegalStateException("Could not save playback history");
        }
    }
}
