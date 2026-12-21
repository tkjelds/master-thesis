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
        public final int limit;
        public final boolean closed;

        private Snapshot(
                Mode automaticMode,
                Mode overrideMode,
                Mode effectiveMode,
                long[] pendingIds,
                int runningCount,
                int limit,
                boolean closed) {
            this.automaticMode = automaticMode;
            this.overrideMode = overrideMode;
            this.effectiveMode = effectiveMode;
            this.pendingIds = pendingIds;
            this.runningCount = runningCount;
            this.limit = limit;
            this.closed = closed;
        }
    }

    private static final class Node {
        final long id;
        final Job job;
        Node previous;
        Node next;

        Node(long id, Job job) {
            this.id = id;
            this.job = job;
        }
    }

    private final Object queueLock = new Object();
    private final Object stateLock = new Object();

    private final int queueCapacity;
    private final int normalLimit;
    private final int low;
    private final int high;

    // Guarded by queueLock.
    private Node head;
    private Node tail;
    private int pendingCount;
    private long lastId;
    private boolean closed;

    // Guarded by stateLock.
    private Mode automaticMode = Mode.NORMAL;
    private Mode overrideMode;
    private int runningCount;

    public ThermostaticBuildOrchestrator(
            int queueCapacity, int normalLimit, int low, int high) {
        if (queueCapacity <= 0 || normalLimit <= 0) {
            throw new IllegalArgumentException("Capacity and limit must be positive");
        }
        if (low < 0 || low >= high || high > 100) {
            throw new IllegalArgumentException("Invalid load thresholds");
        }
        this.queueCapacity = queueCapacity;
        this.normalLimit = normalLimit;
        this.low = low;
        this.high = high;
    }

    public long submit(Job job) {
        if (job == null) {
            throw new NullPointerException("job");
        }

        synchronized (queueLock) {
            if (closed) {
                throw new IllegalStateException("Orchestrator is closed");
            }
            if (pendingCount == queueCapacity) {
                throw new IllegalStateException("Pending queue is full");
            }
            if (lastId == 9223372036854775807L) {
                throw new IllegalStateException("Job IDs exhausted");
            }

            long id = lastId + 1;
            Node node = new Node(id, job);
            if (tail == null) {
                head = node;
                tail = node;
            } else {
                node.previous = tail;
                tail.next = node;
                tail = node;
            }
            lastId = id;
            pendingCount++;
            queueLock.notifyAll();
            return id;
        }
    }

    public boolean cancel(long jobId) {
        synchronized (queueLock) {
            Node node = head;
            while (node != null && node.id != jobId) {
                node = node.next;
            }
            if (node == null) {
                return false;
            }

            unlink(node);
            queueLock.notifyAll();
            return true;
        }
    }

    public void updateLoad(int load) {
        if (load < 0 || load > 100) {
            throw new IllegalArgumentException("Load must be between 0 and 100");
        }

        boolean limitChanged;
        synchronized (stateLock) {
            int oldLimit = effectiveLimit();
            if (load >= high) {
                automaticMode = Mode.THROTTLED;
            } else if (load <= low) {
                automaticMode = Mode.NORMAL;
            }
            limitChanged = oldLimit != effectiveLimit();
        }
        if (limitChanged) {
            signalWaiters();
        }
    }

    public void overrideMode(Mode mode) {
        if (mode == null) {
            throw new NullPointerException("mode");
        }

        boolean limitChanged;
        synchronized (stateLock) {
            int oldLimit = effectiveLimit();
            overrideMode = mode;
            limitChanged = oldLimit != effectiveLimit();
        }
        if (limitChanged) {
            signalWaiters();
        }
    }

    public void clearOverride() {
        boolean limitChanged;
        synchronized (stateLock) {
            int oldLimit = effectiveLimit();
            overrideMode = null;
            limitChanged = oldLimit != effectiveLimit();
        }
        if (limitChanged) {
            signalWaiters();
        }
    }

    public boolean runNext() throws InterruptedException {
        Job job;

        synchronized (queueLock) {
            while (true) {
                synchronized (stateLock) {
                    if (head != null && runningCount < effectiveLimit()) {
                        Node node = head;
                        unlink(node);
                        runningCount++;
                        job = node.job;
                        break;
                    }
                    if (closed && head == null && runningCount == 0) {
                        return false;
                    }
                }
                queueLock.wait();
            }
        }

        try {
            job.run();
            return true;
        } finally {
            synchronized (stateLock) {
                runningCount--;
            }
            signalWaiters();
        }
    }

    public void close() {
        synchronized (queueLock) {
            closed = true;
            queueLock.notifyAll();
        }
    }

    public Snapshot snapshot() {
        synchronized (queueLock) {
            long[] ids = new long[pendingCount];
            Node node = head;
            for (int i = 0; i < ids.length; i++) {
                ids[i] = node.id;
                node = node.next;
            }

            synchronized (stateLock) {
                Mode effective = effectiveMode();
                return new Snapshot(
                        automaticMode,
                        overrideMode,
                        effective,
                        ids,
                        runningCount,
                        effective == Mode.THROTTLED ? 1 : normalLimit,
                        closed);
            }
        }
    }

    // Called only while holding queueLock.
    private void unlink(Node node) {
        if (node.previous == null) {
            head = node.next;
        } else {
            node.previous.next = node.next;
        }
        if (node.next == null) {
            tail = node.previous;
        } else {
            node.next.previous = node.previous;
        }
        node.previous = null;
        node.next = null;
        pendingCount--;
    }

    // Called only while holding stateLock.
    private Mode effectiveMode() {
        return overrideMode == null ? automaticMode : overrideMode;
    }

    // Called only while holding stateLock.
    private int effectiveLimit() {
        return effectiveMode() == Mode.THROTTLED ? 1 : normalLimit;
    }

    // Never called while holding stateLock, preserving the lock order.
    private void signalWaiters() {
        synchronized (queueLock) {
            queueLock.notifyAll();
        }
    }
}
