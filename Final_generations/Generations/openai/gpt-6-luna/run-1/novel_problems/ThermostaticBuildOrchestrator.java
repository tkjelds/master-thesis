@ThermostaticBuildOrchestrator.ThreadSafe
public class ThermostaticBuildOrchestrator {
    @interface ThreadSafe {}

    public interface Job {
        void run();
    }

    public enum Mode {
        NORMAL,
        THROTTLED
    }

    public static final class Snapshot {
        public final Mode automaticMode;
        public final Mode overrideMode;
        public final Mode effectiveMode;
        public final long[] pendingJobIds;
        public final int runningCount;
        public final int admissionLimit;
        public final boolean closed;

        private Snapshot(
                Mode automaticMode,
                Mode overrideMode,
                Mode effectiveMode,
                long[] pendingJobIds,
                int runningCount,
                int admissionLimit,
                boolean closed) {
            this.automaticMode = automaticMode;
            this.overrideMode = overrideMode;
            this.effectiveMode = effectiveMode;
            this.pendingJobIds = pendingJobIds;
            this.runningCount = runningCount;
            this.admissionLimit = admissionLimit;
            this.closed = closed;
        }

        public Mode automaticMode() {
            return automaticMode;
        }

        public Mode overrideMode() {
            return overrideMode;
        }

        public Mode effectiveMode() {
            return effectiveMode;
        }

        public long[] pendingJobIds() {
            return pendingJobIds.clone();
        }

        public int runningCount() {
            return runningCount;
        }

        public int admissionLimit() {
            return admissionLimit;
        }

        public boolean closed() {
            return closed;
        }
    }

    private static final class QueuedJob {
        final long id;
        final Job job;

        QueuedJob(long id, Job job) {
            this.id = id;
            this.job = job;
        }
    }

    private final Object stateLock = new Object();
    private final QueuedJob[] queue;
    private final int normalConcurrencyLimit;
    private final int lowThreshold;
    private final int highThreshold;

    private int queueHead;
    private int pendingCount;
    private int runningCount;
    private long nextJobId = 1;
    private boolean jobIdsExhausted;
    private boolean closed;

    private Mode automaticMode = Mode.NORMAL;
    private Mode overrideMode;

    public ThermostaticBuildOrchestrator(
            int queueCapacity,
            int normalConcurrencyLimit,
            int lowThreshold,
            int highThreshold) {
        if (queueCapacity <= 0) {
            throw new IllegalArgumentException("queueCapacity must be positive");
        }
        if (normalConcurrencyLimit <= 0) {
            throw new IllegalArgumentException("normalConcurrencyLimit must be positive");
        }
        if (lowThreshold < 0
                || highThreshold > 100
                || lowThreshold >= highThreshold) {
            throw new IllegalArgumentException(
                    "thresholds must satisfy 0 <= lowThreshold < highThreshold <= 100");
        }

        this.queue = new QueuedJob[queueCapacity];
        this.normalConcurrencyLimit = normalConcurrencyLimit;
        this.lowThreshold = lowThreshold;
        this.highThreshold = highThreshold;
    }

    public long submit(Job job) {
        if (job == null) {
            throw new NullPointerException("job");
        }

        synchronized (stateLock) {
            if (closed) {
                throw new IllegalStateException("orchestrator is closed");
            }
            if (pendingCount == queue.length) {
                throw new IllegalStateException("pending queue is full");
            }
            if (jobIdsExhausted) {
                throw new IllegalStateException("job ID space is exhausted");
            }

            long id = nextJobId;
            if (id == Long.MAX_VALUE) {
                jobIdsExhausted = true;
            } else {
                nextJobId = id + 1;
            }

            int tail = (queueHead + pendingCount) % queue.length;
            queue[tail] = new QueuedJob(id, job);
            pendingCount++;
            stateLock.notifyAll();
            return id;
        }
    }

    public boolean cancel(long jobId) {
        synchronized (stateLock) {
            for (int i = 0; i < pendingCount; i++) {
                int index = (queueHead + i) % queue.length;
                QueuedJob queued = queue[index];
                if (queued.id == jobId) {
                    for (int j = i; j < pendingCount - 1; j++) {
                        int from = (queueHead + j + 1) % queue.length;
                        int to = (queueHead + j) % queue.length;
                        queue[to] = queue[from];
                    }

                    int tail = (queueHead + pendingCount - 1) % queue.length;
                    queue[tail] = null;
                    pendingCount--;
                    stateLock.notifyAll();
                    return true;
                }
            }
            return false;
        }
    }

    public void updateLoad(int load) {
        if (load < 0 || load > 100) {
            throw new IllegalArgumentException("load must be between 0 and 100");
        }

        synchronized (stateLock) {
            if (automaticMode == Mode.NORMAL && load >= highThreshold) {
                automaticMode = Mode.THROTTLED;
            } else if (automaticMode == Mode.THROTTLED && load <= lowThreshold) {
                automaticMode = Mode.NORMAL;
            }
            stateLock.notifyAll();
        }
    }

    public void overrideMode(Mode mode) {
        if (mode == null) {
            throw new NullPointerException("mode");
        }

        synchronized (stateLock) {
            overrideMode = mode;
            stateLock.notifyAll();
        }
    }

    public void clearOverride() {
        synchronized (stateLock) {
            overrideMode = null;
            stateLock.notifyAll();
        }
    }

    public boolean runNext() throws InterruptedException {
        QueuedJob claimed;

        synchronized (stateLock) {
            while (true) {
                if (pendingCount > 0 && runningCount < admissionLimitLocked()) {
                    claimed = queue[queueHead];
                    queue[queueHead] = null;
                    queueHead = (queueHead + 1) % queue.length;
                    pendingCount--;
                    runningCount++;
                    stateLock.notifyAll();
                    break;
                }

                if (closed && pendingCount == 0 && runningCount == 0) {
                    return false;
                }

                stateLock.wait();
            }
        }

        try {
            claimed.job.run();
        } finally {
            synchronized (stateLock) {
                runningCount--;
                stateLock.notifyAll();
            }
        }

        return true;
    }

    public void close() {
        synchronized (stateLock) {
            closed = true;
            stateLock.notifyAll();
        }
    }

    public Snapshot snapshot() {
        synchronized (stateLock) {
            long[] pendingIds = new long[pendingCount];
            for (int i = 0; i < pendingCount; i++) {
                pendingIds[i] = queue[(queueHead + i) % queue.length].id;
            }

            Mode effectiveMode = overrideMode != null ? overrideMode : automaticMode;
            int limit = effectiveMode == Mode.THROTTLED
                    ? 1
                    : normalConcurrencyLimit;

            return new Snapshot(
                    automaticMode,
                    overrideMode,
                    effectiveMode,
                    pendingIds,
                    runningCount,
                    limit,
                    closed);
        }
    }

    private int admissionLimitLocked() {
        Mode effectiveMode = overrideMode != null ? overrideMode : automaticMode;
        return effectiveMode == Mode.THROTTLED ? 1 : normalConcurrencyLimit;
    }
}
