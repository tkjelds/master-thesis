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

    public static final class Snapshot {
        private final Mode automaticMode;
        private final Mode overrideMode;
        private final Mode effectiveMode;
        private final long[] pendingIds;
        private final int runningCount;
        private final int limit;
        private final boolean closed;

        Snapshot(Mode automaticMode, Mode overrideMode, Mode effectiveMode,
                 long[] pendingIds, int runningCount, int limit, boolean closed) {
            this.automaticMode = automaticMode;
            this.overrideMode = overrideMode;
            this.effectiveMode = effectiveMode;
            this.pendingIds = pendingIds;
            this.runningCount = runningCount;
            this.limit = limit;
            this.closed = closed;
        }

        public Mode automaticMode() { return automaticMode; }
        /** Manual override, or null if none. */
        public Mode overrideMode() { return overrideMode; }
        public Mode effectiveMode() { return effectiveMode; }
        public long[] pendingIds() { return pendingIds.clone(); }
        public int runningCount() { return runningCount; }
        public int limit() { return limit; }
        public boolean closed() { return closed; }
    }

    private final Object lock = new Object();

    private final int capacity;
    private final int normalLimit;
    private final int low;
    private final int high;

    // guarded by lock
    private final long[] ids;
    private final Job[] jobs;
    private int head = 0;
    private int size = 0;
    private long nextId = 1;
    private int running = 0;
    private boolean closed = false;
    private Mode automatic = Mode.NORMAL;
    private Mode override = null;

    public ThermostaticBuildOrchestrator(int queueCapacity, int normalConcurrencyLimit,
                                         int lowThreshold, int highThreshold) {
        if (queueCapacity <= 0) {
            throw new IllegalArgumentException("queueCapacity must be positive");
        }
        if (normalConcurrencyLimit <= 0) {
            throw new IllegalArgumentException("concurrency limit must be positive");
        }
        if (lowThreshold < 0 || lowThreshold >= highThreshold || highThreshold > 100) {
            throw new IllegalArgumentException("require 0 <= low < high <= 100");
        }
        this.capacity = queueCapacity;
        this.normalLimit = normalConcurrencyLimit;
        this.low = lowThreshold;
        this.high = highThreshold;
        this.ids = new long[queueCapacity];
        this.jobs = new Job[queueCapacity];
    }

    private Mode effectiveLocked() {
        return override != null ? override : automatic;
    }

    private int limitLocked() {
        return effectiveLocked() == Mode.THROTTLED ? 1 : normalLimit;
    }

    public long submit(Job job) {
        if (job == null) {
            throw new NullPointerException("job");
        }
        synchronized (lock) {
            if (closed) {
                throw new IllegalStateException("closed");
            }
            if (size >= capacity) {
                throw new IllegalStateException("queue full");
            }
            long id = nextId++;
            int pos = (head + size) % capacity;
            ids[pos] = id;
            jobs[pos] = job;
            size++;
            lock.notifyAll();
            return id;
        }
    }

    public boolean cancel(long jobId) {
        synchronized (lock) {
            for (int i = 0; i < size; i++) {
                if (ids[(head + i) % capacity] == jobId) {
                    for (int j = i; j < size - 1; j++) {
                        int a = (head + j) % capacity;
                        int b = (head + j + 1) % capacity;
                        ids[a] = ids[b];
                        jobs[a] = jobs[b];
                    }
                    int last = (head + size - 1) % capacity;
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

    public void updateLoad(int load) {
        if (load < 0 || load > 100) {
            throw new IllegalArgumentException("load must be in 0..100");
        }
        synchronized (lock) {
            if (load >= high) {
                automatic = Mode.THROTTLED;
            } else if (load <= low) {
                automatic = Mode.NORMAL;
            }
            lock.notifyAll();
        }
    }

    public void overrideMode(Mode mode) {
        if (mode == null) {
            throw new NullPointerException("mode");
        }
        synchronized (lock) {
            override = mode;
            lock.notifyAll();
        }
    }

    public void clearOverride() {
        synchronized (lock) {
            override = null;
            lock.notifyAll();
        }
    }

    public boolean runNext() throws InterruptedException {
        Job job;
        synchronized (lock) {
            while (true) {
                if (size > 0 && running < limitLocked()) {
                    break;
                }
                if (closed && size == 0) {
                    return false;
                }
                lock.wait();
            }
            job = jobs[head];
            ids[head] = 0;
            jobs[head] = null;
            head = (head + 1) % capacity;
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
                pending[i] = ids[(head + i) % capacity];
            }
            return new Snapshot(automatic, override, effectiveLocked(),
                    pending, running, limitLocked(), closed);
        }
    }
}
