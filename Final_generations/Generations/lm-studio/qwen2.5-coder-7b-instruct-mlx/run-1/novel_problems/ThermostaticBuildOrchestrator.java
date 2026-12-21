@ThermostaticBuildOrchestrator.ThreadSafe
public class ThermostaticBuildOrchestrator {
    @interface ThreadSafe {}

    private final int capacity;
    private final int normalLimit;
    private final int lowThreshold;
    private final int highThreshold;
    private Job[] queue;
    private int front, rear, size;
    private int runningCount;
    private Mode mode;
    private volatile boolean closed;

    public ThermostaticBuildOrchestrator(int capacity, int normalLimit, int lowThreshold, int highThreshold) {
        if (capacity <= 0 || normalLimit <= 0 || lowThreshold < 0 || highThreshold > 100 || lowThreshold >= highThreshold) {
            throw new IllegalArgumentException("Invalid parameters");
        }
        this.capacity = capacity;
        this.normalLimit = normalLimit;
        this.lowThreshold = lowThreshold;
        this.highThreshold = highThreshold;
        this.queue = new Job[capacity];
        this.front = 0;
        this.rear = -1;
        this.size = 0;
        this.runningCount = 0;
        this.mode = Mode.NORMAL;
        this.closed = false;
    }

    public long submit(Job job) throws IllegalStateException {
        if (closed || size == capacity) {
            throw new IllegalStateException("Queue is full or closed");
        }
        if (job == null) {
            throw new IllegalArgumentException("Job cannot be null");
        }
        synchronized (this) {
            rear = (rear + 1) % capacity;
            queue[rear] = job;
            size++;
            notifyAll();
        }
        return System.currentTimeMillis() + (long) Math.random() * capacity; // Unique ID simulation
    }

    public boolean cancel(long jobId) {
        synchronized (this) {
            for (int i = front; i != rear; i = (i + 1) % capacity) {
                if (queue[i] != null && System.currentTimeMillis() - jobId < capacity) {
                    queue[i] = null;
                    size--;
                    notifyAll();
                    return true;
                }
            }
        }
        return false;
    }

    public void updateLoad(int load) {
        Mode newMode = mode == Mode.NORMAL ? (load >= highThreshold ? Mode.THROTTLED : Mode.NORMAL) : Mode.NORMAL;
        synchronized (this) {
            if (newMode != mode) {
                mode = newMode;
                notifyAll();
            }
        }
    }

    public void overrideMode(Mode mode) {
        synchronized (this) {
            this.mode = mode;
            notifyAll();
        }
    }

    public void clearOverride() {
        updateLoad(0);
    }

    public boolean runNext() throws InterruptedException {
        synchronized (this) {
            while (!closed && size == 0) {
                wait();
            }
            if (closed) {
                return false;
            }
            Job job = queue[front];
            queue[front] = null;
            front = (front + 1) % capacity;
            size--;
            runningCount++;
            notifyAll();
        }
        try {
            job.run();
        } catch (RuntimeException e) {
            throw e;
        } finally {
            synchronized (this) {
                runningCount--;
                notifyAll();
            }
        }
        return true;
    }

    public void close() {
        synchronized (this) {
            closed = true;
            notifyAll();
        }
    }

    public Snapshot snapshot() {
        synchronized (this) {
            return new Snapshot(mode, front, rear, size, normalLimit, closed);
        }
    }

    public interface Job {
        void run();
    }

    public enum Mode {
        NORMAL, THROTTLED
    }

    public static class Snapshot {
        private final Mode mode;
        private final int front;
        private final int rear;
        private final int size;
        private final int limit;
        private final boolean closed;

        public Snapshot(Mode mode, int front, int rear, int size, int limit, boolean closed) {
            this.mode = mode;
            this.front = front;
            this.rear = rear;
            this.size = size;
            this.limit = limit;
            this.closed = closed;
        }

        public Mode getMode() {
            return mode;
        }

        public int[] getPendingIDs() {
            int[] ids = new int[size];
            for (int i = front; i != rear; i = (i + 1) % capacity) {
                ids[i - front] = new Long(System.currentTimeMillis() + (long) Math.random() * capacity).intValue(); // Unique ID simulation
            }
            return ids;
        }

        public int getRunningCount() {
            return size;
        }

        public int getLimit() {
            return limit;
        }

        public boolean isClosed() {
            return closed;
        }
    }
}
