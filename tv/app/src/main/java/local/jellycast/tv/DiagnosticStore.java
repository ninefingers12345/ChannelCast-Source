package local.jellycast.tv;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.database.sqlite.SQLiteOpenHelper;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;


final class DiagnosticStore extends SQLiteOpenHelper {
    interface Callback<T> { void accept(T value); }

    private static final String LEGACY = "playbackDiagnostics";
    private static final long PRUNE_INTERVAL_MS = 60_000;
    private static final int MAX_PENDING_RECORDS = 128;
    private static DiagnosticStore instance;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final java.util.concurrent.Semaphore pendingRecords = new java.util.concurrent.Semaphore(MAX_PENDING_RECORDS);
    private final java.util.concurrent.atomic.AtomicLong skippedRecords = new java.util.concurrent.atomic.AtomicLong();
    private final SharedPreferences preferences;
    private final Context context;
    private String build;
    private long nextPruneAt;

    static synchronized DiagnosticStore open(Context context, SharedPreferences legacy) {
        if (instance == null) instance = new DiagnosticStore(context.getApplicationContext(), legacy);
        return instance;
    }

    private DiagnosticStore(Context context, SharedPreferences preferences) {
        super(context, "playback-diagnostics.db", null, 1);
        this.context = context;
        this.preferences = preferences;
        worker.execute(() -> access(db -> {}));
    }

    @Override public void onConfigure(SQLiteDatabase db) {
        try (Cursor setting = db.rawQuery("PRAGMA secure_delete=ON", null)) {
            setting.moveToFirst();
        }
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE events (id INTEGER PRIMARY KEY, at_ms INTEGER NOT NULL, " +
            "detail TEXT NOT NULL, legacy_line INTEGER UNIQUE)");
        db.execSQL("CREATE INDEX events_time ON events(at_ms, id)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {}

    void record(String detail) { record(detail, false); }

    void recordWithPss(String detail) { record(detail, true); }

    private void record(String detail, boolean samplePss) {
        if (!pendingRecords.tryAcquire()) {
            skippedRecords.incrementAndGet();
            return;
        }
        long time = System.currentTimeMillis();
        long requestedAt = samplePss ? android.os.SystemClock.elapsedRealtime() : 0;
        worker.execute(() -> {
            try {
                access(db -> {
                    if (time < DiagnosticRetention.cutoff(System.currentTimeMillis())) return;
                    long skipped = skippedRecords.getAndSet(0);
                    String entry = skipped == 0 ? detail : detail + " diagnostics_skipped=" + skipped;
                    if (samplePss) {
                        entry += " pss_kib=" + android.os.Debug.getPss() + " pss_sample_lag_ms=" +
                            (android.os.SystemClock.elapsedRealtime() - requestedAt);
                    }
                    insert(db, time, entry);
                });
            } finally {
                pendingRecords.release();
            }
        });
    }

    void count(Callback<Long> callback) {
        worker.execute(() -> {
            long[] count = {-1};
            access(db -> count[0] = android.database.DatabaseUtils.queryNumEntries(db, "events", "at_ms >= ?",
                new String[]{Long.toString(DiagnosticRetention.cutoff(System.currentTimeMillis()))}));
            callback.accept(count[0]);
        });
    }

    void clear(Callback<Boolean> callback) {
        worker.execute(() -> {
            boolean[] cleared = {false};
            access(db -> {
                db.beginTransaction();
                try {
                    db.delete("events", null, null);
                    insert(db, System.currentTimeMillis(), "Diagnostics cleared; version=" +
                        BuildConfig.VERSION_NAME + " build=" + BuildConfig.VERSION_CODE);
                    db.setTransactionSuccessful();
                } finally {
                    db.endTransaction();
                }
                DirectProvider.clearPlexDiagnostics();
                cleared[0] = true;
            });
            callback.accept(cleared[0]);
        });
    }

    void read(Callback<String> callback) {
        worker.execute(() -> {
            StringBuilder events = new StringBuilder();
            java.text.SimpleDateFormat timestamp = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS z", java.util.Locale.ROOT);
            timestamp.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
            access(db -> {
                events.append("Build ID: ").append(build).append('\n');
                try (Cursor rows = db.query("events", new String[]{"at_ms", "detail"}, "at_ms >= ?",
                        new String[]{Long.toString(DiagnosticRetention.cutoff(System.currentTimeMillis()))},
                        null, null, "at_ms, id")) {
                    while (rows.moveToNext()) {
                        events.append(timestamp.format(new java.util.Date(rows.getLong(0)))).append(' ').append(rows.getString(1)).append('\n');
                    }
                }
            });
            callback.accept(events.toString());
        });
    }

    private void access(Callback<SQLiteDatabase> operation) {
        try {
            SQLiteDatabase db = getWritableDatabase();
            if (build == null) identifyInstall(db);
            long elapsed = android.os.SystemClock.elapsedRealtime();
            if (elapsed >= nextPruneAt) {
                long cutoff = DiagnosticRetention.cutoff(System.currentTimeMillis());
                db.delete("events", "at_ms < ?", new String[]{Long.toString(cutoff)});
                nextPruneAt = elapsed + PRUNE_INTERVAL_MS;
            }
            operation.accept(db);
        } catch (SQLiteException | java.io.IOException | java.security.NoSuchAlgorithmException |
                 android.content.pm.PackageManager.NameNotFoundException failure) {
            android.util.Log.w("ChannelCastDiagnostics", "Diagnostics storage unavailable: " + failure.getClass().getSimpleName());
        }
    }

    private void identifyInstall(SQLiteDatabase db) throws java.io.IOException,
            java.security.NoSuchAlgorithmException, android.content.pm.PackageManager.NameNotFoundException {
        java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
        try (java.io.InputStream apk = new java.io.FileInputStream(context.getApplicationInfo().sourceDir)) {
            byte[] chunk = new byte[32768];
            int count;
            while ((count = apk.read(chunk)) != -1) digest.update(chunk, 0, count);
        }
        StringBuilder hash = new StringBuilder();
        for (byte value : digest.digest()) {
            hash.append(Character.forDigit((value >>> 4) & 15, 16));
            hash.append(Character.forDigit(value & 15, 16));
        }
        long installedAt = context.getPackageManager().getPackageInfo(context.getPackageName(), 0).lastUpdateTime;
        String install = DiagnosticRetention.installId(hash.toString(), installedAt);
        if (!install.equals(preferences.getString("diagnosticInstall", ""))) {
            db.delete("events", null, null);
            if (!preferences.edit().remove(LEGACY).putString("diagnosticInstall", install).commit())
                throw new java.io.IOException("Could not record diagnostics install identity");
        }
        build = install;
    }

    private static void insert(SQLiteDatabase db, long timestamp, String detail) {
        ContentValues values = new ContentValues();
        values.put("at_ms", timestamp);
        values.put("detail", detail);
        db.insertWithOnConflict("events", null, values, SQLiteDatabase.CONFLICT_ABORT);
    }
}
