package dev.local.predict;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.*;
import org.json.JSONArray;
import org.json.JSONException;
import java.util.*;

final class HistoryStore extends SQLiteOpenHelper {
    static final long DAY = 86_400_000L;
    static final long RETENTION = 365 * DAY;
    private final SharedPreferences legacy;

    HistoryStore(Context context) {
        super(context, "usage.db", null, 3);
        legacy = LiveStats.storage(context);
    }

    // SQLiteOpenHelper wraps onCreate and the schema version change in one transaction.
    @Override public void onCreate(SQLiteDatabase db) {
        initialize(db, legacy.getString("history", "[]"), legacy.getLong("cursor", 0));
    }

    static void initialize(SQLiteDatabase db, String records, long cursor) {
        db.execSQL("CREATE TABLE events (id INTEGER PRIMARY KEY, time_ms INTEGER NOT NULL, " +
                "package_name TEXT NOT NULL, UNIQUE(time_ms, package_name))");
        db.execSQL("CREATE INDEX events_recent ON events(time_ms, id)");
        db.execSQL("CREATE TABLE collection (id INTEGER PRIMARY KEY CHECK(id=1), cursor_ms INTEGER NOT NULL)");
        db.execSQL("INSERT INTO collection VALUES(1, ?)", new Object[]{cursor});
        Feedback.create(db);
        try (SQLiteStatement insert = writer(db)) {
            JSONArray history = new JSONArray(records);
            long inserted = 0;
            for (int i = 0; i < history.length(); i++) {
                JSONArray event = history.getJSONArray(i);
                if (event.length() != 2 || !(event.get(0) instanceof String))
                    throw new JSONException("Invalid legacy event");
                String name = event.getString(0);
                long time = event.getLong(1);
                if (name.isEmpty() || time <= 0) throw new JSONException("Invalid legacy event");
                if (add(insert, name, time)) inserted++;
            }
            if (count(db) != inserted) throw new IllegalStateException("History row count mismatch");
        } catch (JSONException error) {
            throw new IllegalStateException("Could not migrate usage history", error);
        }
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (newVersion == 3 && (oldVersion == 1 || oldVersion == 2)) {
            if (oldVersion == 1) Feedback.create(db);
            else Comparison.create(db);
            return;
        }
        throw new IllegalStateException("Unsupported usage database version " + oldVersion);
    }

    SQLiteDatabase open() {
        SQLiteDatabase db = getWritableDatabase();
        // A failed migration never reaches this point. A retry after a crash is safe.
        if (legacy.contains("history") || legacy.contains("cursor")) {
            legacy.edit().remove("history").remove("cursor").apply();
        }
        return db;
    }

    static SQLiteStatement writer(SQLiteDatabase db) {
        return db.compileStatement("INSERT OR IGNORE INTO events(time_ms, package_name) VALUES(?, ?)");
    }

    static boolean add(SQLiteStatement insert, String name, long time) {
        insert.bindLong(1, time);
        insert.bindString(2, name);
        return insert.executeInsert() != -1;
    }

    static long start(SQLiteDatabase db, long now) {
        long cursor = DatabaseUtils.longForQuery(db, "SELECT cursor_ms FROM collection WHERE id=1", null);
        if (cursor <= 0 || cursor > now) return now - 3 * DAY;
        return Math.max(cursor, now - RETENTION);
    }

    static void prune(SQLiteDatabase db, long now) {
        Feedback.prune(db, now - RETENTION);
        db.delete("events", "time_ms < ?", new String[]{Long.toString(now - RETENTION)});
    }

    static long count(SQLiteDatabase db) {
        return DatabaseUtils.queryNumEntries(db, "events");
    }

    static String previous(SQLiteDatabase db, long before) {
        try (Cursor c = db.rawQuery("SELECT package_name FROM events WHERE time_ms < ? " +
                "ORDER BY time_ms DESC, id DESC LIMIT 1", new String[]{Long.toString(before)})) {
            return c.moveToFirst() ? c.getString(0) : "";
        }
    }

    private static final class Run {
        final String name;
        long first;
        Run(String name, long first) {
            this.name = name;
            this.first = first;
        }
    }

    // Materialize only the requested training window. Collapse each run to its first timestamp.
    static List<Predictor.Event> samples(SQLiteDatabase db, long since, long now, int limit,
                                         Set<String> launchable, List<String> packages) {
        ArrayDeque<Run> runs = new ArrayDeque<>();
        try (Cursor c = db.rawQuery("SELECT package_name, time_ms FROM events " +
                "WHERE time_ms BETWEEN ? AND ? ORDER BY time_ms DESC, id DESC",
                new String[]{Long.toString(since), Long.toString(now)})) {
            while (c.moveToNext()) {
                String name = c.getString(0);
                if (!launchable.contains(name)) continue;
                if (!runs.isEmpty() && runs.peekFirst().name.equals(name)) {
                    runs.peekFirst().first = c.getLong(1);
                } else {
                    if (runs.size() >= limit) break;
                    runs.addFirst(new Run(name, c.getLong(1)));
                }
            }
        }
        // Keep chronological class IDs, including the original tie-breaking order.
        Map<String,Integer> ids = new HashMap<>();
        List<Predictor.Event> samples = new ArrayList<>(runs.size());
        for (Run run : runs) {
            if (!ids.containsKey(run.name)) {
                ids.put(run.name, packages.size());
                packages.add(run.name);
            }
            samples.add(new Predictor.Event(ids.get(run.name), run.first));
        }
        return samples;
    }
}
