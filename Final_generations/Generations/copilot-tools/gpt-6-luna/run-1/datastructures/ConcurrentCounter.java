@ConcurrentCounter.ThreadSafe
public final class ConcurrentCounter {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 16;

    private final Object[] stripeLocks = new Object[STRIPE_COUNT];
    private final long[] counts = new long[STRIPE_COUNT];

    public ConcurrentCounter() {
        for (int i = 0; i < STRIPE_COUNT; i++) {
            stripeLocks[i] = new Object();
        }
    }

    public void increment() {
        add(1);
    }

    public void decrement() {
        add(-1);
    }

    public void add(long amount) {
        int stripe = stripeForCurrentThread();
        synchronized (stripeLocks[stripe]) {
            counts[stripe] += amount;
        }
    }

    public long getValue() {
        return snapshotWithLocks(0);
    }

    public void reset() {
        resetWithLocks(0);
    }

    private int stripeForCurrentThread() {
        return (int) (Thread.currentThread().getId() % STRIPE_COUNT);
    }

    private long snapshotWithLocks(int index) {
        if (index == STRIPE_COUNT) {
            long total = 0;
            for (int i = 0; i < STRIPE_COUNT; i++) {
                total += counts[i];
            }
            return total;
        }

        synchronized (stripeLocks[index]) {
            return snapshotWithLocks(index + 1);
        }
    }

    private void resetWithLocks(int index) {
        if (index == STRIPE_COUNT) {
            for (int i = 0; i < STRIPE_COUNT; i++) {
                counts[i] = 0;
            }
            return;
        }

        synchronized (stripeLocks[index]) {
            resetWithLocks(index + 1);
        }
    }
}
