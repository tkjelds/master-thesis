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
        public final int limit;
        public final boolean closed;

        private Snapshot(
                Mode automaticMode,
                Mode overrideMode,
                Mode effectiveMode,
                long[] pendingJobIds,
                int runningCount,
                int limit,
                boolean closed) {
            this.automaticMode = automaticMode;
            this.overrideMode = overrideMode;
            this.effectiveMode = effectiveMode;
            this.pendingJobIds = pendingJobIds;
            this.runningCount = runningCount;
            this.limit = limit;
            this.closed = closed;
        }

        public long[] getPendingJobIds() {
            return pendingJobIds.clone();
        }
    }

    private final Object monitor = new Object();
    private final int normalConcurrencyLimit;
    private final int lowThreshold;
    private final int highThreshold;
    private final long[] jobIds;
    private final Job[] jobs;

    private int head;
    private int size;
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
            throw new IllegalArgumentException("queue capacity must be positive");
        }
        if (normalConcurrencyLimit <= 0) {
            throw new IllegalArgumentException("normal concurrency limit must be positive");
        }
        if (lowThreshold < 0 || highThreshold > 100 || lowThreshold >= highThreshold) {
            throw new IllegalArgumentException("thresholds must satisfy 0 <= low < high <= 100");
        }

        this.normalConcurrencyLimit = normalConcurrencyLimit;
        this.lowThreshold = lowThreshold;
        this.highThreshold = highThreshold;
        this.jobIds = new long[queueCapacity];
        this.jobs = new Job[queueCapacity];
    }

    public long submit(Job job) {
        if (job == null) {
            throw new NullPointerException("job");
        }

        synchronized (monitor) {
            if (closed) {
                throw new IllegalStateException("orchestrator is closed");
            }
            if (size == jobs.length) {
                throw new IllegalStateException("pending queue is full");
            }
            if (jobIdsExhausted) {
                throw new IllegalStateException("job ID space exhausted");
            }

            long id = nextJobId;
            if (id == Long.MAX_VALUE) {
                jobIdsExhausted = true;
            } else {
                nextJobId = id + 1L;
            }

            int tail = (head + size) % jobs.length;
            jobIds[tail] = id;
            jobs[tail] = job;
            size++;
            monitor.notifyAll();
            return id;
        }
    }

    public boolean cancel(long jobId) {
        synchronized (monitor) {
            for (int i = 0; i < size; i++) {
                int index = (head + i) % jobs.length;
                if (jobIds[index] == jobId) {
                    for (int j = i; j < size - 1; j++) {
                        int destination = (head + j) % jobs.length;
                        int source = (head + j + 1) % jobs.length;
                        jobIds[destination] = jobIds[source];
                        jobs[destination] = jobs[source];
                    }

                    int tail = (head + size - 1) % jobs.length;
                    jobIds[tail] = 0L;
                    jobs[tail] = null;
                    size--;
                    monitor.notifyAll();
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

        synchronized (monitor) {
            if (load >= highThreshold) {
                automaticMode = Mode.THROTTLED;
            } else if (load <= lowThreshold) {
                automaticMode = Mode.NORMAL;
            }
            monitor.notifyAll();
        }
    }

    public void overrideMode(Mode mode) {
        if (mode == null) {
            throw new NullPointerException("mode");
        }

        synchronized (monitor) {
            overrideMode = mode;
            monitor.notifyAll();
        }
    }

    public void clearOverride() {
        synchronized (monitor) {
            overrideMode = null;
            monitor.notifyAll();
        }
    }

    public boolean runNext() throws InterruptedException {
        Job job;

        synchronized (monitor) {
            while (true) {
                if (size > 0 && runningCount < currentLimit()) {
                    job = jobs[head];
                    jobs[head] = null;
                    jobIds[head] = 0L;
                    head = (head + 1) % jobs.length;
                    size--;
                    runningCount++;
                    monitor.notifyAll();
                    break;
                }

                if (closed && size == 0) {
                    return false;
                }

                monitor.wait();
            }
        }

        try {
            job.run();
            return true;
        } finally {
            synchronized (monitor) {
                runningCount--;
                monitor.notifyAll();
            }
        }
    }

    public void close() {
        synchronized (monitor) {
            closed = true;
            monitor.notifyAll();
        }
    }

    public Snapshot snapshot() {
        synchronized (monitor) {
            long[] pendingIds = new long[size];
            for (int i = 0; i < size; i++) {
                pendingIds[i] = jobIds[(head + i) % jobs.length];
            }

            Mode effectiveMode = overrideMode == null ? automaticMode : overrideMode;
            return new Snapshot(
                    automaticMode,
                    overrideMode,
                    effectiveMode,
                    pendingIds,
                    runningCount,
                    limitFor(effectiveMode),
                    closed);
        }
    }

    private int currentLimit() {
        return limitFor(overrideMode == null ? automaticMode : overrideMode);
    }

    private int limitFor(Mode mode) {
        return mode == Mode.THROTTLED ? 1 : normalConcurrencyLimit;
    }
}
