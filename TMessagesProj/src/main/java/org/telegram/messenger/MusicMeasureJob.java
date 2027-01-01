package org.telegram.messenger;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.os.Process;

import java.util.concurrent.atomic.AtomicBoolean;

/** Musigram: measures the sound of files while the phone is charging, also when the app is closed. See {@link MusicMeasure}. */
public class MusicMeasureJob extends JobService {

    private static final int ID = 7051;
    /** Before it is tried again when something was in the way, milliseconds. */
    private static final long RETRY = 15 * 60 * 1000L;

    private static volatile boolean running;

    private AtomicBoolean stopped;

    /** There is something to measure. */
    static void schedule() {
        final JobScheduler scheduler = scheduler();
        if (running || scheduler == null) {
            return; // it takes what is added by itself
        }
        for (JobInfo job : scheduler.getAllPendingJobs()) {
            if (job.getId() == ID) {
                return;
            }
        }
        scheduler.schedule(new JobInfo.Builder(ID, new ComponentName(ApplicationLoader.applicationContext, MusicMeasureJob.class))
            .setRequiresCharging(true)
            .setBackoffCriteria(RETRY, JobInfo.BACKOFF_POLICY_LINEAR)
            .build());
    }

    static void cancel() {
        final JobScheduler scheduler = scheduler();
        if (scheduler != null) {
            scheduler.cancel(ID);
        }
    }

    private static JobScheduler scheduler() {
        return (JobScheduler) ApplicationLoader.applicationContext.getSystemService(Context.JOB_SCHEDULER_SERVICE);
    }

    @Override
    public boolean onStartJob(JobParameters params) {
        final AtomicBoolean stop = stopped = new AtomicBoolean();
        running = true;
        new Thread(() -> {
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
            boolean more = false;
            try {
                more = MusicMeasure.measureFiles(stop::get);
            } catch (Exception e) {
                FileLog.e(e);
            }
            if (!stop.get()) {
                running = false;
                jobFinished(params, more);
            }
        }, "musicMeasureJob").start();
        return true;
    }

    /** The phone is not charging any more, or the time of the job is over. */
    @Override
    public boolean onStopJob(JobParameters params) {
        stopped.set(true);
        running = false;
        return MusicMeasure.isOn();
    }
}
