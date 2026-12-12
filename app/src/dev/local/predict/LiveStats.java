package dev.local.predict;

import android.content.*;
import java.time.*;
import java.util.*;
import org.json.*;

final class LiveStats {
    static final class Counts {
        int total, first, four, widget;

        void add(Counts other) {
            total += other.total;
            first += other.first;
            four += other.four;
            widget += other.widget;
        }
    }

    final LocalDate today = LocalDate.now();
    final Counts[] days = new Counts[7];
    private final SharedPreferences prefs;
    private final List<String> displayed;
    private final long since;
    private final SortedMap<Long,String> taps = new TreeMap<>();

    LiveStats(SharedPreferences prefs) {
        this.prefs = prefs;
        since = prefs.getLong("displayedAt", Long.MAX_VALUE);
        displayed = Arrays.asList(prefs.getString("displayed", "").split(","));
        for (int i = 0; i < days.length; i++) {
            String key = today.minusDays(6-i).toString();
            Counts day = days[i] = new Counts();
            day.total = prefs.getInt(key+"total",0);
            day.first = prefs.getInt(key+"first",0);
            day.four = prefs.getInt(key+"four",0);
            day.widget = prefs.getInt(key+"widget",0);
        }
        for (String key : prefs.getAll().keySet()) {
            if (key.startsWith("tap:")) {
                taps.put(Long.parseLong(key.substring(4)), prefs.getString(key,""));
            }
        }
    }

    static SharedPreferences storage(Context context) {
        return context.getSharedPreferences("local_usage", Context.MODE_PRIVATE);
    }

    static void published(Context context, UsageEngine.Snapshot snapshot) {
        List<String> names = new ArrayList<>();
        if (snapshot != null) {
            for (var app : snapshot.suggestions) names.add(app.activityInfo.packageName);
        }
        storage(context).edit().putString("displayed", String.join(",", names))
                .putLong("displayedAt", names.isEmpty() ? Long.MAX_VALUE : System.currentTimeMillis()).apply();
    }

    void record(String name, long time, boolean sameApp) {
        if (time < since) return;
        LocalDate date = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).toLocalDate();
        int index = 6 + (int)(date.toEpochDay() - today.toEpochDay());
        if (index < 0 || index >= days.length) return;
        Long tap = null;
        for (var entry : taps.subMap(time-10000, time+1).entrySet()) {
            if (entry.getValue().equals(name)) tap = entry.getKey();
        }
        if (sameApp && tap == null) return;
        Counts day = days[index];
        day.total++;
        int rank = displayed.indexOf(name);
        if (rank == 0) day.first++;
        if (rank >= 0) day.four++;
        if (tap != null) {
            day.widget++;
            taps.remove(tap);
        }
    }

    void save(SharedPreferences.Editor editor, long now) {
        String oldest = today.minusDays(6).toString();
        for (String key : prefs.getAll().keySet()) {
            if (key.startsWith("tap:")) {
                long time = Long.parseLong(key.substring(4));
                if (time < now-10000 || time < now && !taps.containsKey(time)) editor.remove(key);
            } else if (key.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}(total|first|four|widget)")
                    && key.compareTo(oldest) < 0) {
                editor.remove(key);
            }
        }
        for (int i = 0; i < days.length; i++) {
            String key = today.minusDays(6-i).toString();
            Counts day = days[i];
            editor.putInt(key+"total", day.total).putInt(key+"first", day.first)
                    .putInt(key+"four", day.four).putInt(key+"widget", day.widget);
        }
    }
}
