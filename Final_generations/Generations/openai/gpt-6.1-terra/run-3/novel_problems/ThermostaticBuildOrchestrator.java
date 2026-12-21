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
        public final int runningCount;
        public final int limit;
        public final boolean closed;

        private final long[] pendingIds;

        private Snapshot(
                Mode automaticMode,
                Mode overrideMode,
                Mode effectiveMode,
                int runningCount,
                int limit,
                boolean closed,
                long[] pendingIds) {
            this.automaticMode = automaticMode;
            this.overrideMode = overrideMode;
            this.effectiveMode = effectiveMode;
            this.runningCount = runningCount;
            this.limit = limit;
            this.closed = closed;
            this.pendingIds = pendingIds;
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

        public int getRunningCount() {
            return runningCount;
        }

        public int getLimit() {
            return limit;
        }

        public boolean isClosed() {
            return closed;
        }

        public long[] getPendingIds() {
            long[] copy = new long[pendingIds.length];
            for (int i = 0; i < pendingIds.length; i++) {
                copy[i] = pendingIds[i];
            }
            return copy;
        }
    }

    private static final class Node {
        final long id;
        final Job job;
        Node next;

        Node(long id, Job job) {
            this.id = id;
            this.job = job;
        }
    }

    private final int capacity;
    private final int normalLimit;
    private final int low;
    private final int high;

    /*
     * When both locks are needed, stateLock is acquired before queueLock.
     * Queue-only operations release queueLock before signalling stateLock.
     */
    private final Object stateLock = new Object();
    private final Object queueLock = new Object();

    // Guarded by queueLock.
    private Node head;
    private Node tail;
    private int pendingCount;
    private long nextId = 1;
    private boolean closed;

    // Guarded by stateLock.
    private Mode automaticMode = Mode.NORMAL;
    private Mode overrideMode;
    private int runningCount;

    /*
     * Registered under stateLock before a worker checks the queue. Volatile
     * permits queue-only operations to skip signalling when no worker waits.
     */
    private volatile int waitingWorkers;

    public ThermostaticBuildOrchestrator(
            int capacity, int normalConcurrencyLimit, int low, int high) {
        if (capacity <= 0 || normalConcurrencyLimit <= 0) {
            throw new IllegalArgumentException("Capacity and limit must be positive");
        }
        if (low < 0 || low >= high || high > 100) {
            throw new IllegalArgumentException("Invalid load thresholds");
        }
        this.capacity = capacity;
        this.normalLimit = normalConcurrencyLimit;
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
            Node node = new Node(id, job);
            if (id == Long.MAX_VALUE) {
                nextId = 0;
            } else {
                nextId = id + 1;
            }

            if (tail == null) {
                head = node;
            } else {
                tail.next = node;
            }
            tail = node;
            pendingCount++;
        }
        signalWorkers();
        return id;
    }

    public boolean cancel(long jobId) {
        boolean removed = false;
        synchronized (queueLock) {
            Node previous = null;
            Node current = head;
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
            signalWorkers();
        }
        return removed;
    }

    public void updateLoad(int load) {
        if (load < 0 || load > 100) {
            throw new IllegalArgumentException("Load must be between 0 and 100");
        }
        synchronized (stateLock) {
            if (load >= high) {
                automaticMode = Mode.THROTTLED;
            } else if (load <= low) {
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
        Node claimed;

        synchronized (stateLock) {
            waitingWorkers++;
            try {
                while (true) {
                    synchronized (queueLock) {
                        if (head != null && runningCount < effectiveLimit()) {
                            claimed = head;
                            head = claimed.next;
                            if (head == null) {
                                tail = null;
                            }
                            claimed.next = null;
                            pendingCount--;
                            runningCount++;
                            break;
                        }
                        if (closed && head == null && runningCount == 0) {
                            return false;
                        }
                    }
                    stateLock.wait();
                }
            } finally {
                waitingWorkers--;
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
        boolean changed;
        synchronized (queueLock) {
            changed = !closed;
            closed = true;
        }
        if (changed) {
            signalWorkers();
        }
    }

    public Snapshot snapshot() {
        synchronized (stateLock) {
            synchronized (queueLock) {
                long[] ids = new long[pendingCount];
                Node current = head;
                for (int i = 0; i < ids.length; i++) {
                    ids[i] = current.id;
                    current = current.next;
                }
                Mode effective = effectiveMode();
                int limit = effective == Mode.THROTTLED ? 1 : normalLimit;
                return new Snapshot(
                        automaticMode,
                        overrideMode,
                        effective,
                        runningCount,
                        limit,
                        closed,
                        ids);
            }
        }
    }

    // Called only while holding stateLock.
    private Mode effectiveMode() {
        return overrideMode == null ? automaticMode : overrideMode;
    }

    // Called only while holding stateLock.
    private int effectiveLimit() {
        return effectiveMode() == Mode.THROTTLED ? 1 : normalLimit;
    }

    private void signalWorkers() {
        if (waitingWorkers != 0) {
            synchronized (stateLock) {
                stateLock.notifyAll();
            }
        }
    }
}
