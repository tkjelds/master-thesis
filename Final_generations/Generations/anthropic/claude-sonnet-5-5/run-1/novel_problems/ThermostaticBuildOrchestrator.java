import java.lang.*;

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

    /** Detached, immutable view of the orchestrator state. */
    public static final class Snapshot {
        private final Mode automaticMode;
        private final Mode overrideMode;
        private final Mode effectiveMode;
        private final long[] pendingIds;
        private final int runningCount;
        private final int limit;
        private final boolean closed;
        private final int load;

        Snapshot(Mode automaticMode, Mode overrideMode, Mode effectiveMode,
                 long[] pendingIds, int runningCount, int limit, boolean closed, int load) {
            this.automaticMode = automaticMode;
            this.overrideMode = overrideMode;
            this.effectiveMode = effectiveMode;
            this.pendingIds = pendingIds;
            this.runningCount = runningCount;
            this.limit = limit;
            this.closed = closed;
            this.load = load;
        }

        public Mode automaticMode() { return automaticMode; }
        /** May be null if there is no manual override. */
        public Mode overrideMode() { return overrideMode; }
        public Mode effectiveMode() { return effectiveMode; }
        public long[] pendingIds() { return pendingIds.clone(); }
        public int runningCount() { return runningCount; }
        public int limit() { return limit; }
        public boolean closed() { return closed; }
        public int load() { return load; }
    }

    private final Object lock = new Object();

    private final int normalLimit;
    private final int lowThreshold;
    private final int highThreshold;

    private final long[] ids;
    private final Job[] jobs;
    private int head = 0;
    private int size = 0;
    private long nextId = 1;

    private Mode automaticMode = Mode.NORMAL;
    private Mode manualOverride = null;
    private int load = 0;
    private int running = 0;
    private boolean closed = false;

    public ThermostaticBuildOrchestrator(int queueCapacity, int normalLimit, int low, int high) {
        if (queueCapacity <= 0) throw new IllegalArgumentException("capacity must be positive");
        if (normalLimit <= 0) throw new IllegalArgumentException("limit must be positive");
        if (low < 0 || low >= high || high > 100) {
            throw new IllegalArgumentException("thresholds must satisfy 0 <= low < high <= 100");
        }
        this.normalLimit = normalLimit;
        this.lowThreshold = low;
        this.highThreshold = high;
        this.ids = new long[queueCapacity];
        this.jobs = new Job[queueCapacity];
    }

    private Mode effectiveModeLocked() {
        return manualOverride != null ? manualOverride : automaticMode;
    }

    private int limitLocked() {
        return effectiveModeLocked() == Mode.THROTTLED ? 1 : normalLimit;
    }

    public long submit(Job job) {
        if (job == null) throw new NullPointerException("job");
        synchronized (lock) {
            if (closed) throw new IllegalStateException("closed");
            if (size == ids.length) throw new IllegalStateException("queue full");
            long id = nextId++;
            int idx = (head + size) % ids.length;
            ids[idx] = id;
            jobs[idx] = job;
            size++;
            lock.notifyAll();
            return id;
        }
    }

    public boolean cancel(long jobId) {
        synchronized (lock) {
            int cap = ids.length;
            for (int i = 0; i < size; i++) {
                if (ids[(head + i) % cap] == jobId) {
                    for (int j = i; j < size - 1; j++) {
                        int a = (head + j) % cap;
                        int b = (head + j + 1) % cap;
                        ids[a] = ids[b];
                        jobs[a] = jobs[b];
                    }
                    int last = (head + size - 1) % cap;
                    ids[last] = 0;
                    jobs[last] = null;
                    size--;
                    lock.notifyAll();
                    return true;
                }
            }
            return false;
        }
    }

    public void updateLoad(int newLoad) {
        if (newLoad < 0 || newLoad > 100) throw new IllegalArgumentException("load out of range");
        synchronized (lock) {
            load = newLoad;
            if (newLoad >= highThreshold) {
                automaticMode = Mode.THROTTLED;
            } else if (newLoad <= lowThreshold) {
                automaticMode = Mode.NORMAL;
            }
            lock.notifyAll();
        }
    }

    public void overrideMode(Mode mode) {
        if (mode == null) throw new NullPointerException("mode");
        synchronized (lock) {
            manualOverride = mode;
            lock.notifyAll();
        }
    }

    public void clearOverride() {
        synchronized (lock) {
            manualOverride = null;
            lock.notifyAll();
        }
    }

    public boolean runNext() throws InterruptedException {
        Job job;
        synchronized (lock) {
            while (true) {
                if (size > 0 && running < limitLocked()) break;
                if (closed && size == 0) return false;
                lock.wait();
            }
            job = jobs[head];
            jobs[head] = null;
            ids[head] = 0;
            head = (head + 1) % ids.length;
            size--;
            running++;
            lock.notifyAll();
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
                pending[i] = ids[(head + i) % ids.length];
            }
            return new Snapshot(automaticMode, manualOverride, effectiveModeLocked(),
                    pending, running, limitLocked(), closed, load);
        }
    }
}
