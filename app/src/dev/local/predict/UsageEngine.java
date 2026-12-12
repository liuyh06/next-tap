package dev.local.predict;

import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.*;
import android.content.pm.*;
import android.os.Process;
import org.json.*;
import java.util.*;
import java.util.concurrent.*;

final class UsageEngine {
    static final ExecutorService WORK = Executors.newSingleThreadExecutor();
    private static final long DAY = 86_400_000L;
    private static final int CAPACITY = 2200;

    static boolean allowed(Context context) {
        AppOpsManager ops = context.getSystemService(AppOpsManager.class);
        return ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(),
                context.getPackageName()) == AppOpsManager.MODE_ALLOWED;
    }

    static final class Snapshot {
        final List<ResolveInfo> suggestions;
        final Predictor.Result result;
        final int events;
        Snapshot(List<ResolveInfo> suggestions, Predictor.Result result, int events) {
            this.suggestions = suggestions;
            this.result = result;
            this.events = events;
        }
    }

    static synchronized Snapshot refresh(Context context) throws JSONException {
        if (!allowed(context)) return new Snapshot(Collections.emptyList(),
                Predictor.predict(Collections.emptyList(), 0, 0), 0);
        PackageManager pm = context.getPackageManager();
        Intent query = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        Map<String, ResolveInfo> launchable = new HashMap<>();
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        Set<String> homes = new HashSet<>();
        for (ResolveInfo item : pm.queryIntentActivities(home, 0)) homes.add(item.activityInfo.packageName);
        for (ResolveInfo item : pm.queryIntentActivities(query, 0)) {
            String name = item.activityInfo.packageName;
            if (!name.equals(context.getPackageName()) && !homes.contains(name)) launchable.putIfAbsent(name, item);
        }

        SharedPreferences storage = LiveStats.storage(context);
        LiveStats stats = new LiveStats(storage);
        long now = System.currentTimeMillis();
        long oldest = now - 14*DAY;
        JSONArray history = new JSONArray(storage.getString("history", "[]"));
        ArrayDeque<JSONArray> retained = new ArrayDeque<>();
        for (int i = 0; i < history.length(); i++) {
            JSONArray event = history.getJSONArray(i);
            if (event.getLong(1) >= oldest && event.getLong(1) <= now && launchable.containsKey(event.getString(0))) {
                retained.addLast(event);
            }
        }
        long cursor = storage.getLong("cursor", now - 3*DAY);
        if (cursor > now) cursor = now - 3*DAY;
        UsageStatsManager usage = context.getSystemService(UsageStatsManager.class);
        UsageEvents batch = usage.queryEvents(Math.max(oldest, cursor), now);
        if (batch != null) {
            String previous = retained.isEmpty() ? "" : retained.peekLast().getString(0);
            UsageEvents.Event event = new UsageEvents.Event();
            while (batch.hasNextEvent()) {
                batch.getNextEvent(event);
                String name = event.getPackageName();
                if (event.getEventType() != UsageEvents.Event.ACTIVITY_RESUMED ||
                        !launchable.containsKey(name)) continue;
                stats.record(name, event.getTimeStamp(), name.equals(previous));
                if (name.equals(previous)) continue;
                retained.addLast(new JSONArray().put(name).put(event.getTimeStamp()));
                previous = name;
                if (retained.size() > CAPACITY) retained.removeFirst();
            }
            SharedPreferences.Editor editor = storage.edit();
            stats.save(editor, now);
            editor.putString("history", new JSONArray(retained).toString()).putLong("cursor", now).apply();
        }
        List<String> packages = new ArrayList<>();
        Map<String,Integer> ids = new HashMap<>();
        List<Predictor.Event> examples = new ArrayList<>();
        for (JSONArray event : retained) {
            String name = event.getString(0);
            if (!ids.containsKey(name)) {
                ids.put(name, packages.size());
                packages.add(name);
            }
            examples.add(new Predictor.Event(ids.get(name), event.getLong(1)));
        }
        Predictor.Result model = Predictor.predict(examples, packages.size(), now);
        List<ResolveInfo> suggestions = new ArrayList<>();
        for (int index : model.apps) suggestions.add(launchable.get(packages.get(index)));
        return new Snapshot(suggestions, model, examples.size());
    }

    static Intent launch(ResolveInfo item) {
        return new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(item.activityInfo.packageName, item.activityInfo.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
    }
}
