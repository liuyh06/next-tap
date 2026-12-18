package dev.local.predict;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.util.*;

final class Comparison {
    int total, requests;
    long latency;
    final int[] first = new int[3], four = new int[3], gain = new int[3], loss = new int[3];

    static void create(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE comparisons(prediction INTEGER PRIMARY KEY, local TEXT, cloud TEXT, mixed TEXT, ms INTEGER)");
    }

    static Comparison read(SQLiteDatabase db, long now) {
        Comparison stats = new Comparison();
        try (Cursor rows = db.rawQuery("SELECT c.prediction,c.local,c.cloud,c.mixed,c.ms,f.package_name " +
                "FROM comparisons c JOIN predictions p ON p.id=c.prediction LEFT JOIN feedback f " +
                "ON f.prediction=p.id AND f.widget=0 AND f.time_ms<=? WHERE p.shown BETWEEN ? AND ? " +
                "ORDER BY c.prediction", new String[]{""+now,""+(now-7*HistoryStore.DAY),""+now})) {
            long last = -1;
            while (rows.moveToNext()) {
                if (last != rows.getLong(0)) {
                    last = rows.getLong(0);
                    stats.requests++;
                    stats.latency += rows.getLong(4);
                }
                if (rows.isNull(5)) continue;
                stats.total++;
                boolean local = false;
                for (int i=0; i<3; i++) {
                    int rank = Arrays.asList(rows.getString(i+1).split(",")).indexOf(rows.getString(5));
                    if (rank == 0) stats.first[i]++;
                    if (rank >= 0) stats.four[i]++;
                    if (i == 0) local = rank >= 0;
                    if (local && rank < 0) stats.loss[i]++;
                    if (!local && rank >= 0) stats.gain[i]++;
                }
            }
        }
        return stats;
    }
}
