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
            this.pendingIds = pendingIds.clone();
            this.runningCount = runningCount;
            this.limit = limit;
            this.closed = closed;
        }

        public Mode automaticMode() { return automaticMode; }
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
    private final long[] queueIds;
    private final Job[] queueJobs;
    private int count = 0;
    private long nextId = 1;
    private Mode automaticMode = Mode.NORMAL;
    private Mode override = null;
    private int running = 0;
    private boolean closed = false;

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
        this.queueIds = new long[queueCapacity];
        this.queueJobs = new Job[queueCapacity];
    }

    // must hold lock
    private Mode effectiveModeLocked() {
        return override != null ? override : automaticMode;
    }

    // must hold lock
    private int limitLocked() {
        return effectiveModeLocked() == Mode.THROTTLED ? 1 : normalLimit;
    }

    public long submit(Job job) {
        if (job == null) {
            throw new NullPointerException("job");
        }
        synchronized (lock) {
            if (closed) {
                throw new IllegalStateException("closed");
            }
            if (count >= capacity) {
                throw new IllegalStateException("queue full");
            }
            long id = nextId++;
            queueIds[count] = id;
            queueJobs[count] = job;
            count++;
            lock.notifyAll();
            return id;
        }
    }

    public boolean cancel(long jobId) {
        synchronized (lock) {
            for (int i = 0; i < count; i++) {
                if (queueIds[i] == jobId) {
                    for (int j = i; j < count - 1; j++) {
                        queueIds[j] = queueIds[j + 1];
                        queueJobs[j] = queueJobs[j + 1];
                    }
                    count--;
                    queueIds[count] = 0;
                    queueJobs[count] = null;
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
                automaticMode = Mode.THROTTLED;
            } else if (load <= low) {
                automaticMode = Mode.NORMAL;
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
                if (count > 0 && running < limitLocked()) {
                    break;
                }
                if (closed && count == 0) {
                    return false;
                }
                lock.wait();
            }
            job = queueJobs[0];
            for (int j = 0; j < count - 1; j++) {
                queueIds[j] = queueIds[j + 1];
                queueJobs[j] = queueJobs[j + 1];
            }
            count--;
            queueIds[count] = 0;
            queueJobs[count] = null;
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
            long[] ids = new long[count];
            for (int i = 0; i < count; i++) {
                ids[i] = queueIds[i];
            }
            return new Snapshot(automaticMode, override, effectiveModeLocked(),
                    ids, running, limitLocked(), closed);
        }
    }
}
