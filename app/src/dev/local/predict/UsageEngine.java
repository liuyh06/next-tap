package dev.local.predict;

import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.*;
import android.content.pm.*;
import android.os.Process;
import android.database.sqlite.*;
import java.util.*;
import java.util.concurrent.*;

final class UsageEngine {
    static final ExecutorService WORK = Executors.newSingleThreadExecutor();
    private static final long TRAINING_WINDOW = 14 * HistoryStore.DAY;
    private static final int TRAINING_LIMIT = 2200;

    static boolean allowed(Context context) {
        AppOpsManager ops = context.getSystemService(AppOpsManager.class);
        return ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(),
                context.getPackageName()) == AppOpsManager.MODE_ALLOWED;
    }

    static final class Snapshot {
        final List<ResolveInfo> suggestions;
        final Predictor.Result result;
        final int events;
        Feedback.Summary feedback = new Feedback.Summary();
        Replay replay = new Replay();
        Comparison comparison = new Comparison();
        List<ResolveInfo> candidates;
        String payload;
        String[] alternatives;
        long latency;
        int mode;
        long revision;
        final long archived;
        Snapshot(List<ResolveInfo> suggestions, Predictor.Result result, int events, long archived) {
            this.suggestions = suggestions;
            this.result = result;
            this.events = events;
            this.archived = archived;
        }
    }

    static Snapshot refresh(Context context) {
        return refresh(context, false, false);
    }

    static synchronized Snapshot refresh(Context context, boolean quick, boolean dashboard) {
        if (!allowed(context)) return new Snapshot(Collections.emptyList(),
                Predictor.predict(Collections.emptyList(), Collections.emptyList(), 0, false), 0, 0);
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

        long now = System.currentTimeMillis();
        List<String> packages = new ArrayList<>();
        List<Predictor.Event> examples;
        long archived;
        Feedback.Summary feedback;
        Replay replay;
        Comparison comparison;
        try (HistoryStore store = new HistoryStore(context)) {
            SQLiteDatabase db = store.open();
            collect(context, db, launchable.keySet(), now);
            archived = HistoryStore.count(db);
            feedback = Feedback.summary(db, now);
            comparison = dashboard ? Comparison.read(db, now) : new Comparison();
            replay = dashboard ? Replay.evaluate(db, now, launchable.keySet()) : new Replay();
            examples = HistoryStore.samples(db, now - TRAINING_WINDOW, now, TRAINING_LIMIT,
                    launchable.keySet(), packages);
        }
        Predictor.Result model = Predictor.predict(examples, packages, now, quick);
        List<ResolveInfo> suggestions = new ArrayList<>();
        List<ResolveInfo> candidates = new ArrayList<>();
        for (int index : model.apps) candidates.add(launchable.get(packages.get(index)));
        suggestions.addAll(candidates.subList(0, Math.min(4, candidates.size())));
        Snapshot snapshot = new Snapshot(suggestions, model, examples.size(), archived);
        snapshot.comparison = comparison;
        snapshot.candidates = candidates;
        SharedPreferences prefs = DecisionSettings.prefs(context);
        snapshot.revision = prefs.getLong("revision", 0);
        if (prefs.getInt("mode", 0) != 0 && candidates.size() >= 2) {
            int[] categories = new int[candidates.size()];
            for (int i=0; i<categories.length; i++)
                categories[i] = candidates.get(i).activityInfo.applicationInfo.category;
            try {
                snapshot.payload = Decision.request(examples, model.apps, categories, now);
            } catch (org.json.JSONException ignored) { }
        }
        snapshot.feedback = feedback;
        snapshot.replay = replay;
        return snapshot;
    }

    private static void collect(Context context, SQLiteDatabase db, Set<String> launchable, long now) {
        long start = HistoryStore.start(db, now);
        UsageEvents batch = context.getSystemService(UsageStatsManager.class).queryEvents(start, now);
        SharedPreferences storage = LiveStats.storage(context);
        LiveStats stats = new LiveStats(storage);
        db.beginTransaction();
        try {
            HistoryStore.prune(db, now);
            if (batch != null) {
                String previous = HistoryStore.previous(db, start);
                UsageEvents.Event event = new UsageEvents.Event();
                try (SQLiteStatement insert = HistoryStore.writer(db)) {
                    while (batch.hasNextEvent()) {
                        batch.getNextEvent(event);
                        String name = event.getPackageName();
                        if (event.getEventType() != UsageEvents.Event.ACTIVITY_RESUMED ||
                                !launchable.contains(name)) continue;
                        HistoryStore.add(insert, name, event.getTimeStamp());
                        stats.record(db, name, event.getTimeStamp(), name.equals(previous));
                        previous = name;
                    }
                }
                db.execSQL("UPDATE collection SET cursor_ms=? WHERE id=1", new Object[]{now});
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        if (batch != null) {
            SharedPreferences.Editor editor = storage.edit();
            stats.save(editor, now);
            editor.apply();
        }
    }

    static Intent launch(ResolveInfo item) {
        return new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(item.activityInfo.packageName, item.activityInfo.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
    }
}
