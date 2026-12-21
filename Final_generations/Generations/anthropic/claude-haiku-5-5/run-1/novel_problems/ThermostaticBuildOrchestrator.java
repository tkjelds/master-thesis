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
        private final Mode automaticMode;
        private final Mode overrideMode;
        private final Mode effectiveMode;
        private final long[] pendingIds;
        private final int runningCount;
        private final int admissionLimit;
        private final boolean closed;

        Snapshot(Mode automaticMode, Mode overrideMode, Mode effectiveMode,
                 long[] pendingIds, int runningCount, int admissionLimit, boolean closed) {
            this.automaticMode = automaticMode;
            this.overrideMode = overrideMode;
            this.effectiveMode = effectiveMode;
            this.pendingIds = pendingIds;
            this.runningCount = runningCount;
            this.admissionLimit = admissionLimit;
            this.closed = closed;
        }

        public Mode getAutomaticMode() {
            return automaticMode;
        }

        public Mode getOverrideMode() {
            return overrideMode;
        }

        public Mode getEffectiveMode() {
            return effectiveMode;
        }

        public long[] getPendingIds() {
            return pendingIds.clone();
        }

        public int getRunningCount() {
            return runningCount;
        }

        public int getAdmissionLimit() {
            return admissionLimit;
        }

        public boolean isClosed() {
            return closed;
        }
    }

    private final Object lock = new Object();

    private final int queueCapacity;
    private final int concurrencyLimit;
    private final int lowThreshold;
    private final int highThreshold;

    // Pending FIFO as a circular buffer; all fields guarded by lock.
    private final long[] pendingIds;
    private final Job[] pendingJobs;
    private int head;
    private int size;

    private long nextId = 1L;
    private int running;
    private boolean closed;

    private Mode automaticMode = Mode.NORMAL;
    private Mode overrideMode = null;

    public ThermostaticBuildOrchestrator(int queueCapacity, int concurrencyLimit, int low, int high) {
        if (queueCapacity <= 0) {
            throw new IllegalArgumentException("queueCapacity must be positive");
        }
        if (concurrencyLimit <= 0) {
            throw new IllegalArgumentException("concurrencyLimit must be positive");
        }
        if (low < 0 || high > 100 || low >= high) {
            throw new IllegalArgumentException("thresholds must satisfy 0 <= low < high <= 100");
        }
        this.queueCapacity = queueCapacity;
        this.concurrencyLimit = concurrencyLimit;
        this.lowThreshold = low;
        this.highThreshold = high;
        this.pendingIds = new long[queueCapacity];
        this.pendingJobs = new Job[queueCapacity];
    }

    /** Submits a job; throws IllegalStateException if closed or the pending queue is full. */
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
            pendingIds[idx] = id;
            pendingJobs[idx] = job;
            size++;
            lock.notifyAll();
            return id;
        }
    }

    /** Removes a pending job; returns true if removal occurred. Running jobs are not affected. */
    public boolean cancel(long jobId) {
        synchronized (lock) {
            for (int i = 0; i < size; i++) {
                int idx = (head + i) % queueCapacity;
                if (pendingIds[idx] == jobId) {
                    // Shift subsequent elements left to preserve FIFO order.
                    for (int j = i; j < size - 1; j++) {
                        int cur = (head + j) % queueCapacity;
                        int nxt = (head + j + 1) % queueCapacity;
                        pendingIds[cur] = pendingIds[nxt];
                        pendingJobs[cur] = pendingJobs[nxt];
                    }
                    int last = (head + size - 1) % queueCapacity;
                    pendingJobs[last] = null;
                    pendingIds[last] = 0L;
                    size--;
                    lock.notifyAll();
                    return true;
                }
            }
            return false;
        }
    }

    /** Updates automatic mode from load in 0..100; applies even during an override. */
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

    /** Sets a manual override that wins over automatic mode until cleared. */
    public void overrideMode(Mode mode) {
        if (mode == null) {
            throw new NullPointerException("mode must not be null");
        }
        synchronized (lock) {
            overrideMode = mode;
            lock.notifyAll();
        }
    }

    /** Clears any manual override, restoring the current automatic mode. */
    public void clearOverride() {
        synchronized (lock) {
            overrideMode = null;
            lock.notifyAll();
        }
    }

    /**
     * Waits until the oldest pending job can be admitted, runs it outside all monitors,
     * and releases running capacity afterwards. Returns false if closed and drained.
     */
    public boolean runNext() throws InterruptedException {
        Job job;
        synchronized (lock) {
            while (true) {
                if (size > 0 && running < effectiveLimitLocked()) {
                    break;
                }
                if (closed && size == 0) {
                    return false;
                }
                lock.wait();
            }
            job = pendingJobs[head];
            pendingJobs[head] = null;
            pendingIds[head] = 0L;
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

    /** Rejects new submissions; queued and running jobs continue to drain. */
    public void close() {
        synchronized (lock) {
            closed = true;
            lock.notifyAll();
        }
    }

    /** Returns a coherent, detached view of the orchestrator state. */
    public Snapshot snapshot() {
        synchronized (lock) {
            long[] ids = new long[size];
            for (int i = 0; i < size; i++) {
                ids[i] = pendingIds[(head + i) % queueCapacity];
            }
            Mode effective = effectiveModeLocked();
            return new Snapshot(automaticMode, overrideMode, effective, ids,
                    running, limitFor(effective), closed);
        }
    }

    // Must be called while holding lock.
    private Mode effectiveModeLocked() {
        return overrideMode != null ? overrideMode : automaticMode;
    }

    // Must be called while holding lock.
    private int effectiveLimitLocked() {
        return limitFor(effectiveModeLocked());
    }

    private int limitFor(Mode mode) {
        return mode == Mode.THROTTLED ? 1 : concurrencyLimit;
    }
}
