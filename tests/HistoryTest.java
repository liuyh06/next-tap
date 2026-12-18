package dev.local.predict;

import android.database.sqlite.SQLiteDatabase;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

public final class HistoryTest {
    private static final long NOW = 1_800_000_000_000L;
    private static final long CUTOFF = NOW - HistoryStore.RETENTION;

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static long merge(SQLiteDatabase db, String json) throws IOException {
        return HistoryBackup.merge(db, new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)), NOW);
    }

    private static void expectFailure(SQLiteDatabase db, String json) {
        long before = HistoryStore.count(db);
        try {
            merge(db, json);
            throw new AssertionError("Invalid backup accepted");
        } catch (IOException | RuntimeException expected) {
            check(HistoryStore.count(db) == before, "Partial import");
        }
    }

    public static void main(String[] args) throws Exception {
        List<Predictor.Event> training = new ArrayList<>();
        for (int i=0; i<100; i++) training.add(new Predictor.Event(i%5, NOW-100+i));
        List<String> appsById = Arrays.asList("a","b","c","d","e");
        Predictor.Result full = Predictor.predict(training, appsById, NOW, false);
        check(full.apps.length == 5, "Expanded pool");
        String request = Decision.request(training, full.apps, new int[5], NOW);
        org.json.JSONObject json = new org.json.JSONObject(request);
        check("decision".equals(json.getString("model")) && json.getJSONArray("questions").length()==5
                && !request.contains(Long.toString(NOW-1)), "Relative features only");
        String response = "{'answers':[{'name':'app1','type':'predicate','probability':1},"
                + "{'name':'app0','type':'predicate','probability':0}]}";
        check(Arrays.equals(Decision.parse(response, 2), new double[]{0,1}), "Match by name");
        for (String bad : new String[]{response.replace("app0","app1"), response.replace(":1}",":2}"),
                response.replace(":0}",":'0'}"), "{}", response.replace("predicate","choice")}) {
            try {
                Decision.parse(bad,2);
                throw new AssertionError("Invalid decision accepted");
            } catch (org.json.JSONException expected) { }
        }
        double[] scores = {.6,.5,.4,.3,.9};
        check(Decision.rank(appsById,scores,false).equals(Arrays.asList("e","a","b","c")), "Cloud");
        check(Decision.rank(appsById,scores,true).equals(Arrays.asList("a","b","e","c")), "Mixed");
        try (SQLiteDatabase db = SQLiteDatabase.create(null)) {
            HistoryStore.initialize(db, "[]", 0);
            Feedback.publish(db,NOW-60,"a,b,c,d","baseline","app",10);
            db.execSQL("DROP TABLE comparisons");
            Comparison.create(db);
            Feedback.record(db,"d",NOW-55,false);
            Feedback.publish(db,NOW-50,"e,a,b,c","cloud","app",10,
                    new String[]{"a,b,c,d","e,a,b,c","a,b,e,c"},123);
            Feedback.record(db,"e",NOW-40,false);
            Feedback.record(db,"d",NOW-30,false);
            Feedback.record(db,"a",NOW-20,true);
            Comparison stats = Comparison.read(db,NOW);
            check(stats.total==2 && stats.requests==1 && stats.latency==123 && stats.first[1]==1
                    && stats.loss[1]==1 && stats.gain[2]==1, "Paired samples only");
            Feedback.prune(db,NOW);
            check(Comparison.read(db,NOW).requests==0,"Expired comparisons");
        }
        Predictor.Result quick = Predictor.predict(training, appsById, NOW, true);
        check(full.trials == 20 && quick.trials == 0 && Arrays.equals(full.apps, quick.apps), "Reuse model");
        check(Predictor.predict(training, appsById, NOW+900000, true).trials == 20, "Expired model");
        check(Predictor.predict(training, Arrays.asList("b","a","c","d","e"), NOW+900001, true).trials == 20,
                "Changed class mapping");
        try (SQLiteDatabase db = SQLiteDatabase.create(null)) {
            HistoryStore.initialize(db, "[]", 0);
            Set<String> available = new HashSet<>(Arrays.asList("a","b","c","d","e"));
            Feedback.publish(db, NOW-100, "a,b,c,d", "baseline", "app", 10);
            for (int i=0; i<4; i++) Feedback.record(db,"e",NOW-99+i,false);
            Feedback.publish(db, NOW-80, "a,b,c,d", "baseline", "app", 10);
            Feedback.record(db,"e",NOW-79,false);
            Feedback.record(db,"d",NOW-78,false);
            Feedback.record(db,"d",NOW-77,true);
            Feedback.publish(db, NOW-70, "a,b,c,e", "baseline", "app", 10);
            Feedback.record(db,"e",NOW-69,false);
            Replay replay = Replay.evaluate(db,NOW,available);
            check(replay.total==7 && replay.hits==2 && replay.changed==2 &&
                    replay.gained==1 && replay.lost==1 && replay.misses==5 &&
                    "e".equals(replay.mostMissed), "Frozen candidate, exclusion and paired hits");
            check(Replay.evaluate(db,NOW,Collections.emptySet()).changed==0, "Unavailable candidate");
            for (int i=0; i<50; i++) Feedback.record(db,"a",NOW-68+i,false);
            Feedback.publish(db,NOW-10,"a,b,c,d","baseline","app",10);
            Feedback.record(db,"e",NOW-9,false);
            check(Replay.evaluate(db,NOW,available).changed==2, "Old misses age out");
            check(Replay.evaluate(db,NOW+8*HistoryStore.DAY,available).total==0, "Replay window");
        }
        try (SQLiteDatabase upgrade = SQLiteDatabase.create(null)) {
            upgrade.execSQL("CREATE TABLE events(id INTEGER PRIMARY KEY,time_ms INTEGER,package_name TEXT)");
            upgrade.execSQL("INSERT INTO events VALUES(1,123,'old.app')");
            upgrade.execSQL("CREATE TABLE collection(id INTEGER PRIMARY KEY,cursor_ms INTEGER)");
            upgrade.execSQL("INSERT INTO collection VALUES(1,?)", new Object[]{NOW-100});
            Feedback.create(upgrade);
            check(HistoryStore.count(upgrade) == 1 && HistoryStore.start(upgrade, NOW) == NOW-100,
                    "1.4 history and cursor retained");
            long first = NOW-2_000_000;
            Feedback.publish(upgrade, first, "a,b,c,d", "baseline", "periodic", 100);
            Feedback.publish(upgrade, NOW-1000, "b,a", "neural", "tap", 110);
            check(Feedback.record(upgrade,"a",first-1,false)==-1, "No retroactive attribution");
            check(Feedback.record(upgrade,"d",first,true)==4, "Old publication");
            check(Feedback.record(upgrade,"a",first+300000,false)==1, "Five minute boundary");
            check(Feedback.record(upgrade,"e",first+900000,false)==0, "Miss");
            check(Feedback.record(upgrade,"a",NOW-999,false)==2, "New publication");
            Feedback.record(upgrade,"a",NOW-999,false);
            Feedback.publish(upgrade, NOW, "", "baseline", "disabled", 0);
            check(Feedback.record(upgrade,"a",NOW,false)==-1, "No widget");
            Feedback.Summary stats = Feedback.summary(upgrade,NOW);
            check(Arrays.equals(stats.total,new int[]{2,1,1,3,1}), "Age buckets and duplicate handling");
            check(Arrays.equals(stats.hits,new int[]{2,1,0,2,1}), "Model and age hits");
            Feedback.prune(upgrade,NOW+1);
            check(Feedback.summary(upgrade,NOW).total[0]==0, "Expired feedback");
        }
        try (SQLiteDatabase retry = SQLiteDatabase.create(null)) {
            retry.beginTransaction();
            try {
                HistoryStore.initialize(retry, "[[\"a.app\",123],[]]", NOW);
                throw new AssertionError("Corrupt legacy record accepted");
            } catch (IllegalStateException expected) {
                // Simulate SQLiteOpenHelper rolling back a failed onCreate.
            } finally {
                retry.endTransaction();
            }
            HistoryStore.initialize(retry, "[[\"a.app\",123],[\"a.app\",123]]", NOW);
            check(HistoryStore.count(retry) == 1, "Retry migration");
        }
        try (SQLiteDatabase db = SQLiteDatabase.create(null);
             SQLiteDatabase copy = SQLiteDatabase.create(null)) {
            String legacy = "[[\"a.app\"," + (NOW-10) + "],[\"b.app\"," + (NOW-9) + "]]";
            HistoryStore.initialize(db, legacy, NOW-8);
            check(HistoryStore.start(db, NOW) == NOW-8 && HistoryStore.count(db) == 2, "Legacy history and cursor");
            check(HistoryStore.previous(db, NOW-8).equals("b.app"), "Last event");
            try (var insert = HistoryStore.writer(db)) {
                check(!HistoryStore.add(insert, "b.app", NOW-9), "Duplicate");
                HistoryStore.add(insert, "b.app", NOW-7);
                HistoryStore.add(insert, "c.app", NOW-7);
                HistoryStore.add(insert, "hidden", NOW-6);
                HistoryStore.add(insert, "a.app", CUTOFF-1);
                HistoryStore.add(insert, "b.app", CUTOFF);
            }
            HistoryStore.prune(db, NOW);
            check(HistoryStore.count(db) == 6, "Retention boundary and raw events");
            List<String> apps = new ArrayList<>();
            Set<String> visible = new HashSet<>(Arrays.asList("a.app", "b.app", "c.app"));
            List<Predictor.Event> samples = HistoryStore.samples(db, NOW-100, NOW, 2, visible, apps);
            check(apps.equals(Arrays.asList("b.app", "c.app")) && samples.size() == 2 &&
                    samples.get(0).time == NOW-9 && samples.get(1).time == NOW-7, "Run collapse and limit");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            check(HistoryBackup.write(db, out, NOW) == 6, "Export");
            String backup = out.toString("UTF-8");
            HistoryStore.initialize(copy, "[]", 0);
            check(merge(copy, backup) == 6 && merge(copy, backup) == 0, "Idempotent restore");
            check(HistoryStore.start(copy, NOW) == NOW-3*HistoryStore.DAY, "Local cursor untouched");
            String modified = backup.replace("b.app", "new.app");
            expectFailure(copy, modified.substring(0, modified.length()-1));
            expectFailure(copy, modified.replace("\"count\":6", "\"count\":7"));
            expectFailure(copy, modified.replace("c.app", "bad package"));
            expectFailure(copy, modified.replace("v1", "v2"));
            expectFailure(copy, modified.replace(Long.toString(NOW-7), Long.toString(NOW+1)));
            expectFailure(copy, modified + "[]");
            check(merge(copy, backup.replace("b.app", "older.app").replace(Long.toString(CUTOFF),
                    Long.toString(CUTOFF-1))) == 2, "Skip expired import");
            db.beginTransaction();
            try (var insert = HistoryStore.writer(db)) {
                for (int i = 0; i < 3000; i++)
                    HistoryStore.add(insert, i%2 == 0 ? "a.app" : "b.app", NOW-5000+i);
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
            check(HistoryStore.count(db) == 3006, "Archive exceeds old cap");
            check(HistoryStore.samples(db, NOW-14*HistoryStore.DAY, NOW, 2200, visible,
                    new ArrayList<>()).size() == 2200, "Training cap");
        }
        System.out.println("History tests passed");
    }
}
