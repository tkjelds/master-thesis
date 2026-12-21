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
        private final Mode automaticMode;
        private final Mode effectiveMode;
        private final long[] pendingJobIds;
        private final int runningCount;
        private final int admissionLimit;
        private final boolean closed;

        private Snapshot(
                Mode automaticMode,
                Mode effectiveMode,
                long[] pendingJobIds,
                int runningCount,
                int admissionLimit,
                boolean closed) {
            this.automaticMode = automaticMode;
            this.effectiveMode = effectiveMode;
            this.pendingJobIds = pendingJobIds.clone();
            this.runningCount = runningCount;
            this.admissionLimit = admissionLimit;
            this.closed = closed;
        }

        public Mode automaticMode() {
            return automaticMode;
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
    private int load;
    private Mode automaticMode = Mode.NORMAL;
    private Mode overrideMode;
    private boolean closed;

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
        if (lowThreshold < 0 || lowThreshold >= highThreshold || highThreshold > 100) {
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
            if (nextJobId <= 0L) {
                throw new IllegalStateException("job ID space is exhausted");
            }

            long id = nextJobId++;
            int tail = (queueHead + queueSize) % jobs.length;
            jobs[tail] = job;
            jobIds[tail] = id;
            queueSize++;
            stateLock.notifyAll();
            return id;
        }
    }

    public boolean cancel(long jobId) {
        synchronized (stateLock) {
            for (int offset = 0; offset < queueSize; offset++) {
                int index = (queueHead + offset) % jobs.length;
                if (jobIds[index] == jobId) {
                    for (int i = offset; i < queueSize - 1; i++) {
                        int destination = (queueHead + i) % jobs.length;
                        int source = (queueHead + i + 1) % jobs.length;
                        jobs[destination] = jobs[source];
                        jobIds[destination] = jobIds[source];
                    }

                    int tail = (queueHead + queueSize - 1) % jobs.length;
                    jobs[tail] = null;
                    jobIds[tail] = 0L;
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
            this.load = load;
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
                if (queueSize == 0 && closed) {
                    return false;
                }

                int limit = effectiveAdmissionLimit();
                if (queueSize > 0 && runningCount < limit) {
                    job = jobs[queueHead];
                    jobs[queueHead] = null;
                    jobIds[queueHead] = 0L;
                    queueHead = (queueHead + 1) % jobs.length;
                    queueSize--;
                    runningCount++;
                    stateLock.notifyAll();
                    break;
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
                pendingIds[i] = jobIds[(queueHead + i) % jobs.length];
            }

            Mode effectiveMode = overrideMode == null ? automaticMode : overrideMode;
            return new Snapshot(
                    automaticMode,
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
}
