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

        private final long[] pendingIds;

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
            long[] copy = new long[pendingIds.length];
            for (int i = 0; i < pendingIds.length; i++) {
                copy[i] = pendingIds[i];
            }
            return copy;
        }
    }

    /*
     * Admission state and queue state have separate monitors. When both are
     * needed, admissionLock is always acquired before queueLock. Queue-only
     * operations release queueLock before notifying admission waiters.
     */
    private final Object admissionLock = new Object();
    private final Object queueLock = new Object();

    private final int normalLimit;
    private final int lowThreshold;
    private final int highThreshold;

    // Guarded by admissionLock.
    private Mode automaticMode = Mode.NORMAL;
    private Mode manualOverride;
    private int runningCount;

    // Guarded by queueLock.
    private final Job[] jobs;
    private final long[] ids;
    private int head;
    private int tail;
    private int pendingCount;
    private long nextId = 1;
    private boolean closed;

    public ThermostaticBuildOrchestrator(
            int queueCapacity,
            int normalConcurrencyLimit,
            int low,
            int high) {
        if (queueCapacity <= 0 || normalConcurrencyLimit <= 0) {
            throw new IllegalArgumentException("Capacity and limit must be positive");
        }
        if (low < 0 || low >= high || high > 100) {
            throw new IllegalArgumentException("Invalid thresholds");
        }

        this.jobs = new Job[queueCapacity];
        this.ids = new long[queueCapacity];
        this.normalLimit = normalConcurrencyLimit;
        this.lowThreshold = low;
        this.highThreshold = high;
    }

    public long submit(Job job) {
        if (job == null) {
            throw new NullPointerException("job");
        }

        long id;
        synchronized (queueLock) {
            if (closed) {
                throw new IllegalStateException("Orchestrator is closed");
            }
            if (pendingCount == jobs.length) {
                throw new IllegalStateException("Pending queue is full");
            }
            if (nextId == 0) {
                throw new IllegalStateException("Job IDs exhausted");
            }

            id = nextId;
            if (nextId == 0x7fffffffffffffffL) {
                nextId = 0;
            } else {
                nextId++;
            }

            jobs[tail] = job;
            ids[tail] = id;
            tail = increment(tail);
            pendingCount++;
        }

        signalAdmissionWaiters();
        return id;
    }

    public boolean cancel(long jobId) {
        boolean removed = false;

        synchronized (queueLock) {
            int index = head;
            for (int i = 0; i < pendingCount; i++) {
                if (ids[index] == jobId) {
                    int destination = index;
                    for (int j = i; j < pendingCount - 1; j++) {
                        int source = increment(destination);
                        jobs[destination] = jobs[source];
                        ids[destination] = ids[source];
                        destination = source;
                    }

                    tail = decrement(tail);
                    jobs[tail] = null;
                    ids[tail] = 0;
                    pendingCount--;
                    removed = true;
                    break;
                }
                index = increment(index);
            }
        }

        if (removed) {
            signalAdmissionWaiters();
        }
        return removed;
    }

    public void updateLoad(int load) {
        if (load < 0 || load > 100) {
            throw new IllegalArgumentException("Load must be between 0 and 100");
        }

        synchronized (admissionLock) {
            if (load >= highThreshold) {
                automaticMode = Mode.THROTTLED;
            } else if (load <= lowThreshold) {
                automaticMode = Mode.NORMAL;
            }
            admissionLock.notifyAll();
        }
    }

    public void overrideMode(Mode mode) {
        if (mode == null) {
            throw new NullPointerException("mode");
        }

        synchronized (admissionLock) {
            manualOverride = mode;
            admissionLock.notifyAll();
        }
    }

    public void clearOverride() {
        synchronized (admissionLock) {
            manualOverride = null;
            admissionLock.notifyAll();
        }
    }

    public boolean runNext() throws InterruptedException {
        Job job;

        synchronized (admissionLock) {
            for (;;) {
                synchronized (queueLock) {
                    if (pendingCount == 0) {
                        // No future job can arrive after close.
                        if (closed) {
                            return false;
                        }
                    } else if (runningCount < currentLimit()) {
                        job = jobs[head];
                        jobs[head] = null;
                        ids[head] = 0;
                        head = increment(head);
                        pendingCount--;
                        runningCount++;
                        break;
                    }
                }

                admissionLock.wait();
            }
        }

        try {
            job.run();
            return true;
        } finally {
            synchronized (admissionLock) {
                runningCount--;
                admissionLock.notifyAll();
            }
        }
    }

    public void close() {
        synchronized (queueLock) {
            closed = true;
        }
        signalAdmissionWaiters();
    }

    public Snapshot snapshot() {
        synchronized (admissionLock) {
            synchronized (queueLock) {
                long[] pendingIds = new long[pendingCount];
                int index = head;
                for (int i = 0; i < pendingCount; i++) {
                    pendingIds[i] = ids[index];
                    index = increment(index);
                }

                Mode effective = effectiveMode();
                int limit = effective == Mode.THROTTLED ? 1 : normalLimit;
                return new Snapshot(
                        automaticMode,
                        manualOverride,
                        effective,
                        pendingIds,
                        runningCount,
                        limit,
                        closed);
            }
        }
    }

    // Called with admissionLock held.
    private Mode effectiveMode() {
        return manualOverride == null ? automaticMode : manualOverride;
    }

    // Called with admissionLock held.
    private int currentLimit() {
        return effectiveMode() == Mode.THROTTLED ? 1 : normalLimit;
    }

    private int increment(int index) {
        return index == jobs.length - 1 ? 0 : index + 1;
    }

    private int decrement(int index) {
        return index == 0 ? jobs.length - 1 : index - 1;
    }

    private void signalAdmissionWaiters() {
        synchronized (admissionLock) {
            admissionLock.notifyAll();
        }
    }
}
