@ThermostaticBuildOrchestrator.ThreadSafe
public class ThermostaticBuildOrchestrator {
    @interface ThreadSafe {}

    public interface Job {
        void run();
    }

    public enum Mode {
        NORMAL, THROTTLED
    }

    public record Snapshot(
            Mode automaticMode,
            Mode overrideMode,
            Mode effectiveMode,
            long[] pendingIds,
            int runningCount,
            int limit,
            boolean closed) {
        public Snapshot {
            pendingIds = pendingIds.clone();
        }

        @Override
        public long[] pendingIds() {
            return pendingIds.clone();
        }
    }

    private static final class Entry {
        final long id;
        final Job job;

        Entry(long id, Job job) {
            this.id = id;
            this.job = job;
        }
    }

    private final Object stateLock = new Object();
    private final Object queueLock = new Object();

    private final Entry[] queue;
    private final int normalLimit;
    private final int low;
    private final int high;

    // Guarded by queueLock.
    private int head;
    private int tail;
    private int size;
    private long nextId = 1;
    private boolean closed;

    // Guarded by stateLock.
    private Mode automaticMode = Mode.NORMAL;
    private Mode manualMode;
    private int runningCount;

    public ThermostaticBuildOrchestrator(
            int queueCapacity, int normalLimit, int low, int high) {
        if (queueCapacity <= 0 || normalLimit <= 0
                || low < 0 || low >= high || high > 100) {
            throw new IllegalArgumentException("Invalid capacity, limit, or thresholds");
        }
        this.queue = new Entry[queueCapacity];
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
            if (size == queue.length) {
                throw new IllegalStateException("Pending queue is full");
            }
            if (nextId == 0) {
                throw new IllegalStateException("Job IDs exhausted");
            }

            id = nextId;
            nextId = id == 0x7fffffffffffffffL ? 0 : id + 1;
            queue[tail] = new Entry(id, job);
            tail = increment(tail);
            size++;
        }

        synchronized (stateLock) {
            stateLock.notifyAll();
        }
        return id;
    }

    public boolean cancel(long jobId) {
        boolean removed = false;
        synchronized (queueLock) {
            int position = head;
            for (int i = 0; i < size; i++) {
                if (queue[position].id == jobId) {
                    int current = position;
                    for (int j = i; j < size - 1; j++) {
                        int next = increment(current);
                        queue[current] = queue[next];
                        current = next;
                    }
                    tail = tail == 0 ? queue.length - 1 : tail - 1;
                    queue[tail] = null;
                    size--;
                    removed = true;
                    break;
                }
                position = increment(position);
            }
        }

        if (removed) {
            synchronized (stateLock) {
                stateLock.notifyAll();
            }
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
            manualMode = mode;
            stateLock.notifyAll();
        }
    }

    public void clearOverride() {
        synchronized (stateLock) {
            manualMode = null;
            stateLock.notifyAll();
        }
    }

    public boolean runNext() throws InterruptedException {
        Entry entry;
        synchronized (stateLock) {
            while (true) {
                synchronized (queueLock) {
                    if (size > 0 && runningCount < effectiveLimit()) {
                        entry = queue[head];
                        queue[head] = null;
                        head = increment(head);
                        size--;
                        runningCount++;
                        break;
                    }
                    if (closed && size == 0 && runningCount == 0) {
                        return false;
                    }
                }
                stateLock.wait();
            }
        }

        try {
            entry.job.run();
            return true;
        } finally {
            synchronized (stateLock) {
                runningCount--;
                stateLock.notifyAll();
            }
        }
    }

    public void close() {
        synchronized (queueLock) {
            closed = true;
        }
        synchronized (stateLock) {
            stateLock.notifyAll();
        }
    }

    public Snapshot snapshot() {
        synchronized (stateLock) {
            synchronized (queueLock) {
                long[] ids = new long[size];
                int position = head;
                for (int i = 0; i < size; i++) {
                    ids[i] = queue[position].id;
                    position = increment(position);
                }
                Mode effective = effectiveMode();
                return new Snapshot(
                        automaticMode, manualMode, effective, ids,
                        runningCount, effectiveLimit(), closed);
            }
        }
    }

    private int increment(int index) {
        return index == queue.length - 1 ? 0 : index + 1;
    }

    private Mode effectiveMode() {
        return manualMode == null ? automaticMode : manualMode;
    }

    private int effectiveLimit() {
        return effectiveMode() == Mode.THROTTLED ? 1 : normalLimit;
    }
}
