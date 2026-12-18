package dev.local.predict;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;
import java.util.*;

final class Feedback {
    static void create(SQLiteDatabase db) {
        Comparison.create(db);
        db.execSQL("CREATE TABLE predictions(id INTEGER PRIMARY KEY, shown INTEGER NOT NULL, " +
                "model TEXT NOT NULL, version INTEGER NOT NULL, apps TEXT NOT NULL)");
        db.execSQL("CREATE INDEX by_shown ON predictions(shown,id)");
        db.execSQL("CREATE TABLE context(prediction INTEGER PRIMARY KEY, source TEXT, samples INTEGER, previous_app TEXT)");
        db.execSQL("CREATE TABLE feedback(time_ms INTEGER, package_name TEXT, prediction INTEGER NOT NULL," +
                "rank INTEGER NOT NULL, widget INTEGER NOT NULL, PRIMARY KEY(time_ms,package_name))");
    }

    // An empty publication closes the previous recommendation interval.
    static void publish(SQLiteDatabase db, long shown, String apps, String model, String source, int samples) {
        publish(db, shown, apps, model, source, samples, null, 0);
    }

    static void publish(SQLiteDatabase db, long shown, String apps, String model, String source,
                        int samples, String[] alternatives, long ms) {
        db.beginTransaction();
        try (SQLiteStatement insert = db.compileStatement(
                "INSERT INTO predictions(shown,model,version,apps) VALUES(?,?,8,?)")) {
            insert.bindLong(1, shown);
            insert.bindString(2, model);
            insert.bindString(3, apps);
            long id = insert.executeInsert();
            db.execSQL("INSERT INTO context VALUES(?,?,?,?)",
                    new Object[]{id, source, samples, HistoryStore.previous(db, shown)});
            if (alternatives != null) db.execSQL("INSERT INTO comparisons VALUES(?,?,?,?,?)",
                    new Object[]{id, alternatives[0], alternatives[1], alternatives[2], ms});
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    static void prune(SQLiteDatabase db, long cutoff) {
        db.delete("feedback", "time_ms < ?", new String[]{Long.toString(cutoff)});
        db.delete("comparisons", "prediction IN (SELECT id FROM predictions WHERE shown < ?)", new String[]{Long.toString(cutoff)});
        db.delete("context", "prediction IN (SELECT id FROM predictions WHERE shown < ?)", new String[]{Long.toString(cutoff)});
        db.delete("predictions", "shown < ?", new String[]{Long.toString(cutoff)});
    }

    // Resolve by event time, even when a batch spans several widget updates.
    static int record(SQLiteDatabase db, String name, long time, boolean widget) {
        try (Cursor row = db.rawQuery("SELECT id,apps FROM predictions WHERE shown<=? " +
                "ORDER BY shown DESC,id DESC LIMIT 1", new String[]{Long.toString(time)})) {
            if (!row.moveToFirst() || row.getString(1).isEmpty()) return -1;
            int rank = Arrays.asList(row.getString(1).split(",")).indexOf(name) + 1;
            db.execSQL("INSERT OR IGNORE INTO feedback VALUES(?,?,?,?,?)",
                    new Object[]{time,name,row.getLong(0),rank,widget ? 1 : 0});
            return rank;
        }
    }

    static final class Summary {
        // First three rows are age buckets, last two are the deployed models.
        final int[] total = new int[5], hits = new int[5];
        void count(int index, boolean hit) {
            total[index]++;
            if (hit) hits[index]++;
        }
    }

    static Summary summary(SQLiteDatabase db, long now) {
        Summary result = new Summary();
        try (Cursor rows = db.rawQuery("SELECT f.time_ms-p.shown,f.rank,p.model FROM feedback f " +
                "JOIN predictions p ON p.id=f.prediction WHERE f.time_ms BETWEEN ? AND ?",
                new String[]{Long.toString(now-7*HistoryStore.DAY), Long.toString(now)})) {
            while (rows.moveToNext()) {
                long age = rows.getLong(0);
                boolean hit = rows.getLong(1) > 0;
                result.count(age < 300000 ? 0 : age < 900000 ? 1 : 2, hit);
                if ("neural".equals(rows.getString(2))) result.count(4, hit);
                if ("baseline".equals(rows.getString(2))) result.count(3, hit);
            }
        }
        return result;
    }
}
