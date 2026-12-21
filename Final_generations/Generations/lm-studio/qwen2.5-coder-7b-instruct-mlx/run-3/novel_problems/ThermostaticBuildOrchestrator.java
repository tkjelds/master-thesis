@ThermostaticBuildOrchestrator.ThreadSafe
public class ThermostaticBuildOrchestrator {
    @interface ThreadSafe {}

    interface Job {
        void run();
    }

    enum Mode { NORMAL, THROTTLED }

    private final int queueCapacity;
    private final int normalConcurrencyLimit;
    private volatile int low;
    private volatile int high;
    private Mode mode;
    private final JobQueue jobQueue;
    private final Thread[] workers;
    private volatile boolean closed;

    public ThermostaticBuildOrchestrator(int queueCapacity, int normalConcurrencyLimit, int low, int high) {
        if (queueCapacity <= 0 || normalConcurrencyLimit <= 0 || low < 0 || high > 100) {
            throw new IllegalArgumentException("Invalid parameters");
        }
        this.queueCapacity = queueCapacity;
        this.normalConcurrencyLimit = normalConcurrencyLimit;
        this.low = low;
        this.high = high;
        this.mode = Mode.NORMAL;
        this.jobQueue = new JobQueue(queueCapacity);
        this.workers = new Thread[normalConcurrencyLimit];
        for (int i = 0; i < normalConcurrencyLimit; i++) {
            workers[i] = new Thread(() -> runWorker());
            workers[i].start();
        }
    }

    public long submit(Job job) {
        synchronized (jobQueue) {
            if (closed || jobQueue.size() == queueCapacity) {
                throw new IllegalStateException("Cannot submit job");
            }
            if (job == null) {
                return -1;
            }
            long jobId = jobQueue.size();
            jobQueue.add(job);
            jobQueue.notifyAll();
            return jobId;
        }
    }

    public boolean cancel(long jobId) {
        synchronized (jobQueue) {
            if (!closed) {
                jobQueue.remove(jobId);
                return true;
            }
            return false;
        }
    }

    public void updateLoad(int load) {
        synchronized (this) {
            low = Math.min(100, Math.max(0, load - 5));
            high = Math.min(100, Math.max(0, load + 5));
        }
    }

    public void overrideMode(Mode mode) {
        synchronized (this) {
            this.mode = mode;
        }
    }

    public void clearOverride() {
        synchronized (this) {
            this.mode = determineMode();
        }
    }

    public boolean runNext() throws InterruptedException {
        synchronized (jobQueue) {
            while (jobQueue.isEmpty() && !closed) {
                jobQueue.wait();
            }
            if (closed || jobQueue.isEmpty()) {
                return false;
            }
            Job job = jobQueue.remove(0);
            int runningCount = runJob(job);
            return true;
        }
    }

    public void close() {
        synchronized (jobQueue) {
            if (!closed) {
                closed = true;
                jobQueue.notifyAll();
            }
        }
    }

    public Snapshot snapshot() {
        synchronized (jobQueue) {
            return new Snapshot(mode, jobQueue.pendingIds(), jobQueue.runningCount(), normalConcurrencyLimit, closed);
        }
    }

    private void runWorker() {
        try {
            while (true) {
                boolean ran = runNext();
                if (!ran) {
                    Thread.sleep(10);
                }
            }
        } catch (InterruptedException e) {
            // Interrupted
        }
    }

    private int runJob(Job job) {
        synchronized (jobQueue) {
            try {
                job.run();
                return jobQueue.runningCount() - 1;
            } catch (RuntimeException e) {
                throw e;
            }
        }
    }

    private Mode determineMode() {
        synchronized (this) {
            if (mode == Mode.NORMAL && currentLoad() >= high) {
                return Mode.THROTTLED;
            } else if (mode == Mode.THROTTLED && currentLoad() <= low) {
                return Mode.NORMAL;
            }
            return mode;
        }
    }

    private int currentLoad() {
        // Implement load calculation
        return 0;
    }

    static class JobQueue {
        private final Job[] jobs;
        private int head;
        private int tail;
        private int count;

        public JobQueue(int capacity) {
            jobs = new Job[capacity];
            head = 0;
            tail = 0;
            count = 0;
        }

        public synchronized void add(Job job) {
            jobs[tail] = job;
            tail = (tail + 1) % jobs.length;
            count++;
        }

        public synchronized Job remove(int jobId) {
            for (int i = 0; i < count; i++) {
                int index = (head + i) % jobs.length;
                if (jobs[index] == null || jobId != index) {
                    continue;
                }
                Job job = jobs[index];
                jobs[index] = null;
                head = (head + 1) % jobs.length;
                count--;
                return job;
            }
            return null;
        }

        public synchronized boolean isEmpty() {
            return count == 0;
        }

        public synchronized int size() {
            return count;
        }

        public synchronized List<Long> pendingIds() {
            List<Long> ids = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                ids.add((long) ((head + i) % jobs.length));
            }
            return ids;
        }

        public synchronized int runningCount() {
            return count;
        }
    }

    static class Snapshot {
        private final Mode mode;
        private final List<Long> pendingIds;
        private final int runningCount;
        private final int limit;
        private final boolean closed;

        public Snapshot(Mode mode, List<Long> pendingIds, int runningCount, int limit, boolean closed) {
            this.mode = mode;
            this.pendingIds = new ArrayList<>(pendingIds);
            this.runningCount = runningCount;
            this.limit = limit;
            this.closed = closed;
        }

        public Mode getMode() {
            return mode;
        }

        public List<Long> getPendingIds() {
            return new ArrayList<>(pendingIds);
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
    }
}
