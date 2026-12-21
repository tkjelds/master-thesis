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
        public final int runningCount;
        public final int admissionLimit;
        public final boolean closed;
        public final long[] pendingJobIds;

        private Snapshot(
                Mode automaticMode,
                Mode overrideMode,
                Mode effectiveMode,
                int runningCount,
                int admissionLimit,
                boolean closed,
                long[] pendingJobIds) {
            this.automaticMode = automaticMode;
            this.overrideMode = overrideMode;
            this.effectiveMode = effectiveMode;
            this.runningCount = runningCount;
            this.admissionLimit = admissionLimit;
            this.closed = closed;
            this.pendingJobIds = pendingJobIds;
        }

        public long[] getPendingJobIds() {
            long[] copy = new long[pendingJobIds.length];
            for (int i = 0; i < pendingJobIds.length; i++) {
                copy[i] = pendingJobIds[i];
            }
            return copy;
        }
    }

    private final Object state = new Object();
    private final Job[] jobs;
    private final long[] jobIds;
    private final int normalConcurrencyLimit;
    private final int lowThreshold;
    private final int highThreshold;

    private int head;
    private int size;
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
            throw new IllegalArgumentException("queue capacity must be positive");
        }
        if (normalConcurrencyLimit <= 0) {
            throw new IllegalArgumentException("normal concurrency limit must be positive");
        }
        if (lowThreshold < 0 || highThreshold > 100 || lowThreshold >= highThreshold) {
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
            throw new IllegalArgumentException("job must not be null");
        }

        synchronized (state) {
            if (closed) {
                throw new IllegalStateException("orchestrator is closed");
            }
            if (size == jobs.length) {
                throw new IllegalStateException("pending queue is full");
            }
            if (jobIdsExhausted) {
                throw new IllegalStateException("no positive job IDs remain");
            }

            long id = nextJobId;
            if (nextJobId == Long.MAX_VALUE) {
                jobIdsExhausted = true;
            } else {
                nextJobId++;
            }

            int tail = (head + size) % jobs.length;
            jobs[tail] = job;
            jobIds[tail] = id;
            size++;
            state.notifyAll();
            return id;
        }
    }

    public boolean cancel(long jobId) {
        synchronized (state) {
            for (int offset = 0; offset < size; offset++) {
                int index = (head + offset) % jobs.length;
                if (jobIds[index] == jobId) {
                    for (int shift = offset; shift < size - 1; shift++) {
                        int from = (head + shift + 1) % jobs.length;
                        int to = (head + shift) % jobs.length;
                        jobs[to] = jobs[from];
                        jobIds[to] = jobIds[from];
                    }

                    int last = (head + size - 1) % jobs.length;
                    jobs[last] = null;
                    jobIds[last] = 0;
                    size--;
                    state.notifyAll();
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

        synchronized (state) {
            if (load >= highThreshold) {
                automaticMode = Mode.THROTTLED;
            } else if (load <= lowThreshold) {
                automaticMode = Mode.NORMAL;
            }
            state.notifyAll();
        }
    }

    public void overrideMode(Mode mode) {
        if (mode == null) {
            throw new IllegalArgumentException("mode must not be null");
        }

        synchronized (state) {
            overrideMode = mode;
            state.notifyAll();
        }
    }

    public void clearOverride() {
        synchronized (state) {
            overrideMode = null;
            state.notifyAll();
        }
    }

    public boolean runNext() throws InterruptedException {
        Job job;

        synchronized (state) {
            while (true) {
                int limit = admissionLimitLocked();
                if (size > 0 && runningCount < limit) {
                    job = jobs[head];
                    jobs[head] = null;
                    jobIds[head] = 0;
                    head = (head + 1) % jobs.length;
                    size--;
                    runningCount++;
                    break;
                }

                if (closed && size == 0 && runningCount == 0) {
                    return false;
                }

                state.wait();
            }
        }

        try {
            job.run();
        } finally {
            synchronized (state) {
                runningCount--;
                state.notifyAll();
            }
        }
        return true;
    }

    public void close() {
        synchronized (state) {
            closed = true;
            state.notifyAll();
        }
    }

    public Snapshot snapshot() {
        synchronized (state) {
            long[] pendingIds = new long[size];
            for (int offset = 0; offset < size; offset++) {
                pendingIds[offset] = jobIds[(head + offset) % jobs.length];
            }

            Mode effectiveMode = overrideMode != null ? overrideMode : automaticMode;
            return new Snapshot(
                    automaticMode,
                    overrideMode,
                    effectiveMode,
                    runningCount,
                    admissionLimitLocked(),
                    closed,
                    pendingIds);
        }
    }

    private int admissionLimitLocked() {
        Mode effectiveMode = overrideMode != null ? overrideMode : automaticMode;
        return effectiveMode == Mode.THROTTLED ? 1 : normalConcurrencyLimit;
    }
}
