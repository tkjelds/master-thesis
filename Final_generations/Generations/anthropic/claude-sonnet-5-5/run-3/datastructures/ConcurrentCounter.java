@ConcurrentCounter.ThreadSafe
public class ConcurrentCounter {
    @interface ThreadSafe {}

    private static final int DEFAULT_STRIPES = 16;

    private final Object[] locks;
    private final long[] cells;
    private final int stripes;

    public ConcurrentCounter() {
        this(DEFAULT_STRIPES);
    }

    public ConcurrentCounter(int stripes) {
        if (stripes <= 0) {
            throw new IllegalArgumentException("stripes must be positive");
        }
        this.stripes = stripes;
        this.locks = new Object[stripes];
        this.cells = new long[stripes];
        for (int i = 0; i < stripes; i++) {
            locks[i] = new Object();
        }
    }

    private int stripeIndex() {
        int h = System.identityHashCode(Thread.currentThread());
        h ^= (h >>> 16);
        return (h & 0x7fffffff) % stripes;
    }

    // Updates touch only one stripe, so they run in parallel on different stripes.
    public void add(long delta) {
        int i = stripeIndex();
        synchronized (locks[i]) {
            cells[i] += delta;
        }
    }

    public void increment() {
        add(1L);
    }

    public void decrement() {
        add(-1L);
    }

    // Linearizable read: holds all stripe locks (acquired in index order) so
    // the sum is an atomic snapshot.
    public long get() {
        return sumFrom(0);
    }

    private long sumFrom(int i) {
        if (i == stripes) {
            return 0L;
        }
        synchronized (locks[i]) {
            return cells[i] + sumFrom(i + 1);
        }
    }

    // Atomically returns the current value and resets the counter to zero.
    public long getAndReset() {
        return resetFrom(0);
    }

    private long resetFrom(int i) {
        if (i == stripes) {
            return 0L;
        }
        synchronized (locks[i]) {
            long v = cells[i];
            cells[i] = 0L;
            return v + resetFrom(i + 1);
        }
    }

    public void reset() {
        getAndReset();
    }

    public static void main(String[] args) throws InterruptedException {
        final ConcurrentCounter counter = new ConcurrentCounter();
        int threadCount = 8;
        final int perThread = 100000;
        Thread[] threads = new Thread[threadCount];
        for (int t = 0; t < threadCount; t++) {
            final boolean inc = (t % 4 != 3);
            threads[t] = new Thread(new Runnable() {
                public void run() {
                    for (int k = 0; k < perThread; k++) {
                        if (inc) {
                            counter.increment();
                        } else {
                            counter.decrement();
                        }
                    }
                }
            });
            threads[t].start();
        }
        for (int t = 0; t < threadCount; t++) {
            threads[t].join();
        }
        System.out.println("Final value: " + counter.get() + " (expected " + (6L * perThread - 2L * perThread) + ")");
    }
}
