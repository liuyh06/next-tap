package dev.local.predict;

import android.app.job.*;
import android.content.*;
import java.util.concurrent.Future;

public final class RefreshJob extends JobService {
    private Future<?> work;
    static void schedule(Context context) {
        JobScheduler jobs = context.getSystemService(JobScheduler.class);
        if (jobs.getPendingJob(510) == null) {
            jobs.schedule(new JobInfo.Builder(510, new ComponentName(context, RefreshJob.class))
                    .setPeriodic(30*60*1000L).build());
        }
    }

    @Override public boolean onStartJob(JobParameters parameters) {
        work = UsageEngine.WORK.submit(() -> {
            try {
                PredictWidget.render(this, UsageEngine.refresh(this));
            } catch (Exception error) {
                PredictWidget.render(this, null);
            } finally {
                jobFinished(parameters, false);
            }
        });
        return true;
    }

    @Override public boolean onStopJob(JobParameters parameters) {
        if (work != null) work.cancel(true);
        return true;
    }
}
