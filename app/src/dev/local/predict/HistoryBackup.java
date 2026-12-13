package dev.local.predict;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;
import android.util.JsonReader;
import android.util.JsonToken;
import android.util.JsonWriter;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

final class HistoryBackup {
    private static final String FORMAT = "next-tap-history-v1";
    private static final Pattern PACKAGE = Pattern.compile("[A-Za-z0-9_]+(?:[.][A-Za-z0-9_]+)*");

    // Stream the archive instead of building a year-sized JSON array in memory.
    static long write(SQLiteDatabase db, OutputStream output, long now) throws IOException {
        long count = 0;
        try (JsonWriter json = new JsonWriter(new BufferedWriter(new OutputStreamWriter(output, StandardCharsets.UTF_8)));
             Cursor rows = db.rawQuery("SELECT package_name, time_ms FROM events " +
                     "WHERE time_ms BETWEEN ? AND ? ORDER BY time_ms, id",
                     new String[]{Long.toString(now - HistoryStore.RETENTION), Long.toString(now)})) {
            json.beginObject().name("format").value(FORMAT).name("events").beginArray();
            while (rows.moveToNext()) {
                json.beginArray().value(rows.getString(0)).value(rows.getLong(1)).endArray();
                count++;
            }
            json.endArray().name("count").value(count).endObject();
        }
        return count;
    }

    // Import does not advance this device's collection cursor or change widget statistics.
    static long merge(SQLiteDatabase db, InputStream input, long now) throws IOException {
        long added = 0, count = 0;
        db.beginTransaction();
        try {
            try (JsonReader json = new JsonReader(new InputStreamReader(input, StandardCharsets.UTF_8));
                 SQLiteStatement insert = HistoryStore.writer(db)) {
                json.beginObject();
                if (!"format".equals(json.nextName()) || !FORMAT.equals(json.nextString()) ||
                        !"events".equals(json.nextName())) throw new IOException("Unknown backup");
                json.beginArray();
                while (json.hasNext()) {
                    json.beginArray();
                    if (json.peek() != JsonToken.STRING) throw new IOException("Invalid package");
                    String name = json.nextString();
                    if (json.peek() != JsonToken.NUMBER) throw new IOException("Invalid timestamp");
                    long time = json.nextLong();
                    json.endArray();
                    if (name.length() > 255 || !PACKAGE.matcher(name).matches() || time <= 0 || time > now)
                        throw new IOException("Invalid event");
                    if (time >= now - HistoryStore.RETENTION && HistoryStore.add(insert, name, time)) added++;
                    count++;
                }
                json.endArray();
                if (!"count".equals(json.nextName()) || json.nextLong() != count)
                    throw new IOException("Incomplete backup");
                json.endObject();
                if (json.peek() != JsonToken.END_DOCUMENT) throw new IOException("Unexpected data");
            }
            HistoryStore.prune(db, now);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        return added;
    }
}
