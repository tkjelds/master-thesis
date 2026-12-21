@ThermostaticBuildOrchestrator.ThreadSafe
public class ThermostaticBuildOrchestrator {
    @interface ThreadSafe {}

    private final int queueCapacity;
    private final int normalConcurrencyLimit;
    private final int lowThreshold;
    private final int highThreshold;

    private volatile Mode currentMode = Mode.NORMAL;
    private final Object modeLock = new Object();

    private int runningCount = 0;
    private final Object countLock = new Object();

    private final Job[] pendingJobs;
    private int head = 0;
    private int tail = 0;
    private final Object queueLock = new Object();

    private boolean closed = false;

    public enum Mode {
        NORMAL,
        THROTTLED
    }

    public interface Job {
        void run();
    }

    public ThermostaticBuildOrchestrator(int queueCapacity, int normalConcurrencyLimit, int lowThreshold, int highThreshold) {
        if (queueCapacity <= 0 || normalConcurrencyLimit <= 0 || lowThreshold < 0 || highThreshold > 100 || lowThreshold >= highThreshold) {
            throw new IllegalArgumentException("Invalid parameters");
        }

        this.queueCapacity = queueCapacity;
        this.normalConcurrencyLimit = normalConcurrencyLimit;
        this.lowThreshold = lowThreshold;
        this.highThreshold = highThreshold;

        pendingJobs = new Job[queueCapacity];
    }

    public synchronized long submit(Job job) {
        if (closed || pendingJobs.length == tail - head) {
            throw new IllegalStateException("Cannot submit job");
        }
        if (job == null) {
            throw new NullPointerException("Job cannot be null");
        }

        pendingJobs[tail++ % queueCapacity] = job;
        tail %= queueCapacity;

        updateMode();
        notifyAll();

        return head++;
    }

    public synchronized boolean cancel(long jobId) {
        if (closed) {
            return false;
        }

        for (int i = head; i < tail; i++) {
            if (pendingJobs[i % queueCapacity] instanceof CancellableJob && ((CancellableJob) pendingJobs[i % queueCapacity]).jobId == jobId) {
                pendingJobs[i % queueCapacity] = null;
                head++;
                notifyAll();
                return true;
            }
        }

        return false;
    }

    public synchronized void updateLoad(int load) {
        if (load < 0 || load > 100) {
            throw new IllegalArgumentException("Invalid load value");
        }

        synchronized (modeLock) {
            if (load >= highThreshold) {
                currentMode = Mode.THROTTLED;
            } else if (load <= lowThreshold) {
                currentMode = Mode.NORMAL;
            }
        }

        notifyAll();
    }

    public synchronized void overrideMode(Mode mode) {
        currentMode = mode;
        notifyAll();
    }

    public synchronized void clearOverride() {
        updateLoad(0);
    }

    public boolean runNext() throws InterruptedException {
        while (true) {
            synchronized (queueLock) {
                if (head == tail) {
                    if (closed && runningCount == 0) {
                        return false;
                    }
                    queueLock.wait();
                } else {
                    Job job = pendingJobs[head % queueCapacity];
                    if (job == null) {
                        head++;
                        continue;
                    }

                    int currentLimit;
                    synchronized (modeLock) {
                        currentLimit = currentMode == Mode.THROTTLED ? 1 : normalConcurrencyLimit;
                    }

                    if (runningCount < currentLimit) {
                        runningCount++;
                        pendingJobs[head++ % queueCapacity] = null;
                        break;
                    } else {
                        queueLock.wait();
                    }
                }
            }

            try {
                job.run();
            } catch (RuntimeException e) {
                notifyAll();
                throw e;
            } finally {
                synchronized (countLock) {
                    runningCount--;
                }
                notifyAll();
            }

            return true;
        }
    }

    public synchronized void close() {
        closed = true;
        notifyAll();
    }

    public Snapshot snapshot() {
        return new Snapshot(
                currentMode,
                head < tail ? (head + queueCapacity - tail) % queueCapacity : 0,
                runningCount,
                normalConcurrencyLimit,
                closed
        );
    }

    private void updateMode() {
        int load = (tail - head) * 100 / queueCapacity;
        updateLoad(load);
    }
}

@CancellableJob.ThreadSafe
class CancellableJob implements ThermostaticBuildOrchestrator.Job {
    @interface ThreadSafe {}

    final long jobId;
    final Runnable runnable;

    CancellableJob(long jobId, Runnable runnable) {
        this.jobId = jobId;
        this.runnable = runnable;
    }

    @Override
    public void run() {
        runnable.run();
    }
}

@Snapshot.ThreadSafe
class Snapshot {
    @interface ThreadSafe {}

    final ThermostaticBuildOrchestrator.Mode mode;
    final int pendingJobs;
    final int runningCount;
    final int limit;
    final boolean closed;

    Snapshot(ThermostaticBuildOrchestrator.Mode mode, int pendingJobs, int runningCount, int limit, boolean closed) {
        this.mode = mode;
        this.pendingJobs = pendingJobs;
        this.runningCount = runningCount;
        this.limit = limit;
        this.closed = closed;
    }
}
