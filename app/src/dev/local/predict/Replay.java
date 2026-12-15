package dev.local.predict;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.util.*;

final class Replay {
    int total, hits, changed, gained, lost;
    String mostMissed;
    int misses;

    // Use only the last 50 non-widget opens before each publication. Empty entries are hits.
    private static String challenger(Deque<String> recent, List<String> shown, Set<String> available) {
        if (shown.size() != 4) return null;
        Map<String,Integer> counts = new HashMap<>();
        for (String name : recent) {
            if (!name.isEmpty() && !shown.contains(name) && available.contains(name))
                counts.merge(name, 1, Integer::sum);
        }
        String best = null;
        int threshold = 3;
        for (String name : recent) {
            int n = counts.getOrDefault(name, 0);
            if (n >= threshold) {
                best = name; // Most recent miss breaks ties.
                threshold = n;
            }
        }
        return best;
    }

    static Replay evaluate(SQLiteDatabase db, long now, Set<String> available) {
        Replay result = new Replay();
        Deque<String> recent = new ArrayDeque<>();
        Map<String,Integer> missed = new HashMap<>();
        long publication = -1;
        String candidate = null;
        try (Cursor rows = db.rawQuery("SELECT p.id,p.apps,f.package_name,f.rank FROM feedback f " +
                "JOIN predictions p ON p.id=f.prediction WHERE f.widget=0 AND f.time_ms BETWEEN ? AND ? " +
                "ORDER BY f.time_ms,f.rowid", new String[]{Long.toString(now-7*HistoryStore.DAY), Long.toString(now)})) {
            while (rows.moveToNext()) {
                if (publication != rows.getLong(0)) {
                    publication = rows.getLong(0);
                    candidate = challenger(recent, Arrays.asList(rows.getString(1).split(",")), available);
                }
                String name = rows.getString(2);
                int rank = rows.getInt(3);
                result.total++;
                if (rank > 0) result.hits++;
                else if (available.contains(name)) {
                    int count = missed.merge(name, 1, Integer::sum);
                    if (count >= result.misses) {
                        result.mostMissed = name;
                        result.misses = count;
                    }
                }
                if (candidate != null) {
                    result.changed++;
                    if (rank == 4) result.lost++;
                    if (rank == 0 && name.equals(candidate)) result.gained++;
                }
                recent.addLast(rank == 0 ? name : "");
                if (recent.size() > 50) recent.removeFirst();
            }
        }
        return result;
    }
}
