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
        private final Mode overrideMode;
        private final Mode effectiveMode;
        private final int admissionLimit;
        private final int runningCount;
        private final long[] pendingIds;
        private final boolean closed;

        Snapshot(Mode automaticMode, Mode overrideMode, Mode effectiveMode,
                 int admissionLimit, int runningCount, long[] pendingIds, boolean closed) {
            this.automaticMode = automaticMode;
            this.overrideMode = overrideMode;
            this.effectiveMode = effectiveMode;
            this.admissionLimit = admissionLimit;
            this.runningCount = runningCount;
            this.pendingIds = pendingIds;
            this.closed = closed;
        }

        public Mode getAutomaticMode() { return automaticMode; }
        public Mode getOverrideMode() { return overrideMode; }
        public Mode getEffectiveMode() { return effectiveMode; }
        public int getAdmissionLimit() { return admissionLimit; }
        public int getRunningCount() { return runningCount; }
        public boolean isClosed() { return closed; }

        public long[] getPendingIds() {
            return pendingIds.clone();
        }
    }

    private final Object lock = new Object();
    private final int queueCapacity;
    private final int normalLimit;
    private final int lowThreshold;
    private final int highThreshold;

    // Circular FIFO buffer of pending jobs (guarded by lock)
    private final long[] ids;
    private final Job[] jobs;
    private int head;
    private int size;

    private int running;
    private Mode automaticMode = Mode.NORMAL;
    private Mode overrideMode = null;
    private boolean closed;
    private long nextId = 1L;

    public ThermostaticBuildOrchestrator(int queueCapacity, int normalConcurrencyLimit,
                                         int low, int high) {
        if (queueCapacity <= 0) {
            throw new IllegalArgumentException("queueCapacity must be positive");
        }
        if (normalConcurrencyLimit <= 0) {
            throw new IllegalArgumentException("normalConcurrencyLimit must be positive");
        }
        if (low < 0 || high > 100 || low >= high) {
            throw new IllegalArgumentException("thresholds must satisfy 0 <= low < high <= 100");
        }
        this.queueCapacity = queueCapacity;
        this.normalLimit = normalConcurrencyLimit;
        this.lowThreshold = low;
        this.highThreshold = high;
        this.ids = new long[queueCapacity];
        this.jobs = new Job[queueCapacity];
    }

    // Must be called while holding lock.
    private Mode effectiveModeLocked() {
        return overrideMode != null ? overrideMode : automaticMode;
    }

    // Must be called while holding lock.
    private int effectiveLimitLocked() {
        return effectiveModeLocked() == Mode.THROTTLED ? 1 : normalLimit;
    }

    public long submit(Job job) {
        if (job == null) {
            throw new NullPointerException("job must not be null");
        }
        synchronized (lock) {
            if (closed) {
                throw new IllegalStateException("orchestrator is closed");
            }
            if (size == queueCapacity) {
                throw new IllegalStateException("pending queue is full");
            }
            long id = nextId++;
            int idx = (head + size) % queueCapacity;
            ids[idx] = id;
            jobs[idx] = job;
            size++;
            lock.notifyAll();
            return id;
        }
    }

    public boolean cancel(long jobId) {
        synchronized (lock) {
            for (int i = 0; i < size; i++) {
                int idx = (head + i) % queueCapacity;
                if (ids[idx] == jobId) {
                    // shift subsequent entries left to preserve FIFO order
                    for (int j = i; j < size - 1; j++) {
                        int dst = (head + j) % queueCapacity;
                        int src = (head + j + 1) % queueCapacity;
                        ids[dst] = ids[src];
                        jobs[dst] = jobs[src];
                    }
                    int last = (head + size - 1) % queueCapacity;
                    jobs[last] = null;
                    ids[last] = 0L;
                    size--;
                    lock.notifyAll();
                    return true;
                }
            }
            return false;
        }
    }

    public void updateLoad(int load) {
        if (load < 0 || load > 100) {
            throw new IllegalArgumentException("load must be in 0..100");
        }
        synchronized (lock) {
            if (load >= highThreshold) {
                automaticMode = Mode.THROTTLED;
            } else if (load <= lowThreshold) {
                automaticMode = Mode.NORMAL;
            }
            lock.notifyAll();
        }
    }

    public void overrideMode(Mode mode) {
        if (mode == null) {
            throw new NullPointerException("mode must not be null");
        }
        synchronized (lock) {
            overrideMode = mode;
            lock.notifyAll();
        }
    }

    public void clearOverride() {
        synchronized (lock) {
            overrideMode = null;
            lock.notifyAll();
        }
    }

    public boolean runNext() throws InterruptedException {
        Job job;
        synchronized (lock) {
            while (true) {
                if (size == 0) {
                    if (closed) {
                        return false;
                    }
                    lock.wait();
                    continue;
                }
                if (running < effectiveLimitLocked()) {
                    break;
                }
                lock.wait();
            }
            // Claim exactly the oldest pending job and reserve capacity atomically.
            job = jobs[head];
            jobs[head] = null;
            ids[head] = 0L;
            head = (head + 1) % queueCapacity;
            size--;
            running++;
        }

        try {
            job.run();
        } finally {
            synchronized (lock) {
                running--;
                lock.notifyAll();
            }
        }
        return true;
    }

    public void close() {
        synchronized (lock) {
            closed = true;
            lock.notifyAll();
        }
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            long[] pending = new long[size];
            for (int i = 0; i < size; i++) {
                pending[i] = ids[(head + i) % queueCapacity];
            }
            return new Snapshot(
                    automaticMode,
                    overrideMode,
                    effectiveModeLocked(),
                    effectiveLimitLocked(),
                    running,
                    pending,
                    closed);
        }
    }
}
