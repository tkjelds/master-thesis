@ThermostaticBuildOrchestrator.ThreadSafe
public final class ThermostaticBuildOrchestrator {
    @interface ThreadSafe {}

    public interface Job {
        void run();
    }

    public enum Mode {
        NORMAL, THROTTLED
    }

    public static final class Snapshot {
        public final Mode automaticMode;
        public final Mode overrideMode;
        public final Mode effectiveMode;
        public final long[] pendingIds;
        public final int runningCount;
        public final int limit;
        public final boolean closed;

        private Snapshot(Mode automaticMode, Mode overrideMode, Mode effectiveMode,
                         long[] pendingIds, int runningCount, int limit, boolean closed) {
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
        Node next;

        Node(long id, Job job) {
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
    private Node head;
    private Node tail;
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

            long id = nextId;
            Node node = new Node(id, job);
            nextId = id == 9223372036854775807L ? 0 : id + 1;
            if (tail == null) {
                head = node;
            } else {
                tail.next = node;
            }
            tail = node;
            pendingCount++;
            queueLock.notifyAll();
            return id;
        }
    }

    public boolean cancel(long jobId) {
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
                    queueLock.notifyAll();
                    return true;
                }
                previous = current;
                current = current.next;
            }
            return false;
        }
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
        }
        signalWaiters();
    }

    public void overrideMode(Mode mode) {
        if (mode == null) {
            throw new NullPointerException("mode");
        }
        synchronized (admissionLock) {
            overrideMode = mode;
        }
        signalWaiters();
    }

    public void clearOverride() {
        synchronized (admissionLock) {
            overrideMode = null;
        }
        signalWaiters();
    }

    public boolean runNext() throws InterruptedException {
        Job job;
        synchronized (queueLock) {
            while (true) {
                synchronized (admissionLock) {
                    if (head != null && runningCount < effectiveLimit()) {
                        Node node = head;
                        head = node.next;
                        if (head == null) {
                            tail = null;
                        }
                        pendingCount--;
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
            synchronized (admissionLock) {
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
            synchronized (admissionLock) {
                long[] ids = new long[pendingCount];
                Node current = head;
                for (int i = 0; i < ids.length; i++) {
                    ids[i] = current.id;
                    current = current.next;
                }
                Mode effective = effectiveMode();
                return new Snapshot(automaticMode, overrideMode, effective, ids,
                                    runningCount, effectiveLimit(), closed);
            }
        }
    }

    private Mode effectiveMode() {
        return overrideMode == null ? automaticMode : overrideMode;
    }

    private int effectiveLimit() {
        return effectiveMode() == Mode.THROTTLED ? 1 : normalLimit;
    }

    private void signalWaiters() {
        synchronized (queueLock) {
            queueLock.notifyAll();
        }
    }
}
