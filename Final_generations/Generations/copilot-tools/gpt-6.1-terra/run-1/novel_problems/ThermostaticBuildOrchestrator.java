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
        public final int limit;
        public final boolean closed;
        private final long[] pendingIds;

        private Snapshot(Mode automaticMode, Mode overrideMode, Mode effectiveMode,
                         int runningCount, int limit, boolean closed, long[] pendingIds) {
            this.automaticMode = automaticMode;
            this.overrideMode = overrideMode;
            this.effectiveMode = effectiveMode;
            this.runningCount = runningCount;
            this.limit = limit;
            this.closed = closed;
            this.pendingIds = pendingIds;
        }

        public long[] pendingIds() {
            long[] copy = new long[pendingIds.length];
            for (int i = 0; i < pendingIds.length; i++) {
                copy[i] = pendingIds[i];
            }
            return copy;
        }
    }

    private static final class Entry {
        final long id;
        final Job job;
        Entry next;

        Entry(long id, Job job) {
            this.id = id;
            this.job = job;
        }
    }

    private final Object queueLock = new Object();
    private final Object admissionLock = new Object();
    private final int capacity;
    private final int normalLimit;
    private final int low;
    private final int high;

    // Guarded by queueLock.
    private Entry head;
    private Entry tail;
    private int pendingCount;
    private long nextId = 1;
    private boolean closed;

    // Guarded by admissionLock.
    private Mode automaticMode = Mode.NORMAL;
    private Mode overrideMode;
    private int runningCount;

    public ThermostaticBuildOrchestrator(int capacity, int normalLimit, int low, int high) {
        if (capacity <= 0 || normalLimit <= 0 || low < 0 || low >= high || high > 100) {
            throw new IllegalArgumentException("Invalid capacity, limit, or thresholds");
        }
        this.capacity = capacity;
        this.normalLimit = normalLimit;
        this.low = low;
        this.high = high;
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
            if (pendingCount == capacity) {
                throw new IllegalStateException("Pending queue is full");
            }
            if (nextId == 0) {
                throw new IllegalStateException("Job IDs exhausted");
            }

            id = nextId;
            Entry entry = new Entry(id, job);
            nextId = id == Long.MAX_VALUE ? 0 : id + 1;
            if (tail == null) {
                head = entry;
            } else {
                tail.next = entry;
            }
            tail = entry;
            pendingCount++;
        }
        signalWaiters();
        return id;
    }

    public boolean cancel(long jobId) {
        boolean removed = false;
        synchronized (queueLock) {
            Entry previous = null;
            Entry current = head;
            while (current != null) {
                if (current.id == jobId) {
                    if (previous == null) {
                        head = current.next;
                    } else {
                        previous.next = current.next;
                    }
                    if (tail == current) {
                        tail = previous;
                    }
                    pendingCount--;
                    removed = true;
                    break;
                }
                previous = current;
                current = current.next;
            }
        }
        if (removed) {
            signalWaiters();
        }
        return removed;
    }

    public void updateLoad(int load) {
        if (load < 0 || load > 100) {
            throw new IllegalArgumentException("Load must be between 0 and 100");
        }
        synchronized (admissionLock) {
            if (load >= high) {
                automaticMode = Mode.THROTTLED;
            } else if (load <= low) {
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
            overrideMode = mode;
            admissionLock.notifyAll();
        }
    }

    public void clearOverride() {
        synchronized (admissionLock) {
            overrideMode = null;
            admissionLock.notifyAll();
        }
    }

    public boolean runNext() throws InterruptedException {
        Job job;
        synchronized (admissionLock) {
            while (true) {
                synchronized (queueLock) {
                    if (head != null && runningCount < currentLimit()) {
                        Entry entry = head;
                        head = entry.next;
                        if (head == null) {
                            tail = null;
                        }
                        pendingCount--;
                        runningCount++;
                        job = entry.job;
                        break;
                    }
                    if (closed && head == null && runningCount == 0) {
                        return false;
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
        signalWaiters();
    }

    public Snapshot snapshot() {
        synchronized (admissionLock) {
            synchronized (queueLock) {
                long[] ids = new long[pendingCount];
                Entry current = head;
                for (int i = 0; i < ids.length; i++) {
                    ids[i] = current.id;
                    current = current.next;
                }
                Mode effective = effectiveMode();
                return new Snapshot(automaticMode, overrideMode, effective,
                                    runningCount, currentLimit(), closed, ids);
            }
        }
    }

    private Mode effectiveMode() {
        return overrideMode == null ? automaticMode : overrideMode;
    }

    private int currentLimit() {
        return effectiveMode() == Mode.THROTTLED ? 1 : normalLimit;
    }

    private void signalWaiters() {
        synchronized (admissionLock) {
            admissionLock.notifyAll();
        }
    }
}
