package dev.local.predict;

import android.app.job.*;
import android.content.*;
import java.util.concurrent.*;

public final class RefreshJob extends JobService {
    private static final int PERIODIC = 510, AFTER_TAP = 511;
    private static final long INTERVAL = 15 * 60_000L;
    private final ConcurrentMap<Integer, FutureTask<Void>> running = new ConcurrentHashMap<>();

    static void schedule(Context context) {
        JobScheduler jobs = context.getSystemService(JobScheduler.class);
        JobInfo existing = jobs.getPendingJob(PERIODIC);
        if (existing == null || existing.getIntervalMillis() != INTERVAL) {
            jobs.schedule(new JobInfo.Builder(PERIODIC, new ComponentName(context, RefreshJob.class))
                    .setPeriodic(INTERVAL).build());
        }
    }

    static void afterTap(Context context) {
        // Coalesce rapid taps and allow the launched activity to reach RESUMED.
        try {
            context.getSystemService(JobScheduler.class).schedule(
                    new JobInfo.Builder(AFTER_TAP, new ComponentName(context, RefreshJob.class))
                            .setMinimumLatency(2000).setOverrideDeadline(8000).build());
        } catch (RuntimeException unavailable) {
            android.util.Log.w("NextTap", "Tap update deferred to periodic job", unavailable);
        }
    }

    @Override public boolean onStartJob(JobParameters parameters) {
        int id = parameters.getJobId();
        FutureTask<Void> task = new FutureTask<Void>(() -> {
            try {
                UsageEngine.Snapshot snapshot = UsageEngine.refresh(this, id == AFTER_TAP, false);
                if (!Thread.currentThread().isInterrupted())
                    PredictWidget.render(this, snapshot, id == AFTER_TAP ? "tap" : "periodic");
            } catch (RuntimeException error) {
                android.util.Log.w("NextTap", "Keeping previous widget", error);
            }
            return null;
        }) {
            @Override protected void done() {
                if (running.remove(id, this) && !isCancelled()) jobFinished(parameters, false);
            }
        };
        running.put(id, task);
        UsageEngine.WORK.execute(task);
        return true;
    }

    @Override public boolean onStopJob(JobParameters parameters) {
        FutureTask<Void> task = running.remove(parameters.getJobId());
        if (task != null) task.cancel(true);
        return false;
    }
}
