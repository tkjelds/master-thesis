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
        public final long[] pendingJobIds;
        public final int runningCount;
        public final int admissionLimit;
        public final boolean closed;

        private Snapshot(Mode automaticMode, Mode overrideMode,
                         Mode effectiveMode, long[] pendingJobIds,
                         int runningCount, int admissionLimit, boolean closed) {
            this.automaticMode = automaticMode;
            this.overrideMode = overrideMode;
            this.effectiveMode = effectiveMode;
            this.pendingJobIds = pendingJobIds;
            this.runningCount = runningCount;
            this.admissionLimit = admissionLimit;
            this.closed = closed;
        }

        public long[] getPendingJobIds() {
            return pendingJobIds.clone();
        }
    }

    private static final class Entry {
        final long id;
        final Job job;

        Entry(long id, Job job) {
            this.id = id;
            this.job = job;
        }
    }

    private final Object stateLock = new Object();
    private final Entry[] queue;
    private final int normalConcurrencyLimit;
    private final int lowThreshold;
    private final int highThreshold;

    private int head;
    private int pendingCount;
    private int runningCount;
    private long nextJobId = 1;
    private boolean idSpaceExhausted;
    private boolean closed;

    private Mode automaticMode = Mode.NORMAL;
    private Mode overrideMode;

    public ThermostaticBuildOrchestrator(int queueCapacity,
                                         int normalConcurrencyLimit,
                                         int lowThreshold,
                                         int highThreshold) {
        if (queueCapacity <= 0) {
            throw new IllegalArgumentException("queueCapacity must be positive");
        }
        if (normalConcurrencyLimit <= 0) {
            throw new IllegalArgumentException(
                    "normalConcurrencyLimit must be positive");
        }
        if (lowThreshold < 0 || highThreshold > 100
                || lowThreshold >= highThreshold) {
            throw new IllegalArgumentException(
                    "thresholds must satisfy 0 <= low < high <= 100");
        }

        this.queue = new Entry[queueCapacity];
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
            if (idSpaceExhausted) {
                throw new IllegalStateException("job ID space is exhausted");
            }

            long id = nextJobId;
            if (id == Long.MAX_VALUE) {
                idSpaceExhausted = true;
            } else {
                nextJobId++;
            }

            queue[index(pendingCount)] = new Entry(id, job);
            pendingCount++;
            stateLock.notifyAll();
            return id;
        }
    }

    public boolean cancel(long jobId) {
        synchronized (stateLock) {
            for (int i = 0; i < pendingCount; i++) {
                if (queue[index(i)].id == jobId) {
                    for (int j = i; j < pendingCount - 1; j++) {
                        queue[index(j)] = queue[index(j + 1)];
                    }
                    queue[index(pendingCount - 1)] = null;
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
        Entry claimed;

        synchronized (stateLock) {
            for (;;) {
                if (pendingCount == 0 && closed) {
                    return false;
                }

                int limit = admissionLimitLocked();
                if (pendingCount > 0 && runningCount < limit) {
                    claimed = queue[head];
                    queue[head] = null;
                    head = (head + 1) % queue.length;
                    pendingCount--;
                    runningCount++;
                    break;
                }

                stateLock.wait();
            }
        }

        try {
            claimed.job.run();
            return true;
        } finally {
            synchronized (stateLock) {
                runningCount--;
                stateLock.notifyAll();
            }
        }
    }

    public void close() {
        synchronized (stateLock) {
            closed = true;
            stateLock.notifyAll();
        }
    }

    public Snapshot snapshot() {
        synchronized (stateLock) {
            long[] ids = new long[pendingCount];
            for (int i = 0; i < pendingCount; i++) {
                ids[i] = queue[index(i)].id;
            }

            Mode effectiveMode = effectiveModeLocked();
            return new Snapshot(
                    automaticMode,
                    overrideMode,
                    effectiveMode,
                    ids,
                    runningCount,
                    effectiveMode == Mode.THROTTLED
                            ? 1 : normalConcurrencyLimit,
                    closed);
        }
    }

    private int admissionLimitLocked() {
        return effectiveModeLocked() == Mode.THROTTLED
                ? 1 : normalConcurrencyLimit;
    }

    private Mode effectiveModeLocked() {
        return overrideMode != null ? overrideMode : automaticMode;
    }

    private int index(int offset) {
        return (int) (((long) head + offset) % queue.length);
    }
}
