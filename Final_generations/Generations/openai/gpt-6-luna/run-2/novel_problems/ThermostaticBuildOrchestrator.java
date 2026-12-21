@ThermostaticBuildOrchestrator.ThreadSafe
public final class ThermostaticBuildOrchestrator {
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
        public final long[] pendingIds;
        public final int runningCount;
        public final int admissionLimit;
        public final boolean closed;

        private Snapshot(
                Mode automaticMode,
                Mode overrideMode,
                Mode effectiveMode,
                long[] pendingIds,
                int runningCount,
                int admissionLimit,
                boolean closed) {
            this.automaticMode = automaticMode;
            this.overrideMode = overrideMode;
            this.effectiveMode = effectiveMode;
            this.pendingIds = pendingIds;
            this.runningCount = runningCount;
            this.admissionLimit = admissionLimit;
            this.closed = closed;
        }

        public long[] getPendingIds() {
            return pendingIds.clone();
        }
    }

    private final Object stateLock = new Object();
    private final Job[] jobs;
    private final long[] jobIds;
    private final int normalConcurrencyLimit;
    private final int lowThreshold;
    private final int highThreshold;

    private int queueHead;
    private int queueSize;
    private int runningCount;
    private long nextJobId = 1L;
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
            throw new IllegalArgumentException("thresholds must satisfy 0 <= low < high <= 100");
        }

        this.jobs = new Job[queueCapacity];
        this.jobIds = new long[queueCapacity];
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
            if (queueSize == jobs.length) {
                throw new IllegalStateException("pending queue is full");
            }
            if (jobIdsExhausted) {
                throw new IllegalStateException("no positive job IDs remain");
            }

            long id = nextJobId;
            if (id == Long.MAX_VALUE) {
                jobIdsExhausted = true;
            } else {
                nextJobId = id + 1L;
            }

            int tail = indexAt(queueSize);
            jobs[tail] = job;
            jobIds[tail] = id;
            queueSize++;
            stateLock.notifyAll();
            return id;
        }
    }

    public boolean cancel(long jobId) {
        synchronized (stateLock) {
            for (int i = 0; i < queueSize; i++) {
                int index = indexAt(i);
                if (jobIds[index] == jobId) {
                    for (int j = i; j < queueSize - 1; j++) {
                        int destination = indexAt(j);
                        int source = indexAt(j + 1);
                        jobs[destination] = jobs[source];
                        jobIds[destination] = jobIds[source];
                    }

                    int last = indexAt(queueSize - 1);
                    jobs[last] = null;
                    jobIds[last] = 0L;
                    queueSize--;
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
            if (load >= highThreshold) {
                automaticMode = Mode.THROTTLED;
            } else if (load <= lowThreshold) {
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
        Job job;

        synchronized (stateLock) {
            while (true) {
                if (queueSize > 0 && runningCount < effectiveAdmissionLimit()) {
                    int index = queueHead;
                    job = jobs[index];
                    jobs[index] = null;
                    jobIds[index] = 0L;
                    queueHead++;
                    if (queueHead == jobs.length) {
                        queueHead = 0;
                    }
                    queueSize--;
                    runningCount++;
                    stateLock.notifyAll();
                    break;
                }

                if (closed && queueSize == 0 && runningCount == 0) {
                    return false;
                }

                stateLock.wait();
            }
        }

        try {
            job.run();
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
            long[] pendingIds = new long[queueSize];
            for (int i = 0; i < queueSize; i++) {
                pendingIds[i] = jobIds[indexAt(i)];
            }

            Mode effectiveMode = overrideMode == null ? automaticMode : overrideMode;
            return new Snapshot(
                    automaticMode,
                    overrideMode,
                    effectiveMode,
                    pendingIds,
                    runningCount,
                    effectiveAdmissionLimit(),
                    closed);
        }
    }

    private int effectiveAdmissionLimit() {
        Mode mode = overrideMode == null ? automaticMode : overrideMode;
        return mode == Mode.THROTTLED ? 1 : normalConcurrencyLimit;
    }

    private int indexAt(int logicalOffset) {
        int untilEnd = jobs.length - queueHead;
        if (logicalOffset >= untilEnd) {
            return logicalOffset - untilEnd;
        }
        return queueHead + logicalOffset;
    }
}
