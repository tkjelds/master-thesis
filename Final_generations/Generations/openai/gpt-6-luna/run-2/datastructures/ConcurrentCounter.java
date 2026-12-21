@ConcurrentCounter.ThreadSafe
public final class ConcurrentCounter {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 32;

    private static final class Stripe {
        final Object lock = new Object();
        long value;
    }

    private final Stripe[] stripes = new Stripe[STRIPE_COUNT];

    public ConcurrentCounter() {
        this(0L);
    }

    public ConcurrentCounter(long initialValue) {
        for (int i = 0; i < STRIPE_COUNT; i++) {
            stripes[i] = new Stripe();
        }
        stripes[0].value = initialValue;
    }

    public void increment() {
        add(1L);
    }

    public void decrement() {
        add(-1L);
    }

    public void add(long delta) {
        Stripe stripe = stripeForCurrentThread();
        synchronized (stripe.lock) {
            stripe.value += delta;
        }
    }

    public long get() {
        lockAllStripes();
        try {
            long total = 0L;
            for (int i = 0; i < STRIPE_COUNT; i++) {
                total += stripes[i].value;
            }
            return total;
        } finally {
            unlockAllStripes();
        }
    }

    public long getCount() {
        return get();
    }

    public long getValue() {
        return get();
    }

    public void reset() {
        reset(0L);
    }

    public void reset(long newValue) {
        lockAllStripes();
        try {
            for (int i = 0; i < STRIPE_COUNT; i++) {
                stripes[i].value = 0L;
            }
            stripes[0].value = newValue;
        } finally {
            unlockAllStripes();
        }
    }

    private Stripe stripeForCurrentThread() {
        long threadId = Thread.currentThread().getId();
        return stripes[(int) (threadId % STRIPE_COUNT)];
    }

    private void lockAllStripes() {
        for (int i = 0; i < STRIPE_COUNT; i++) {
            synchronized (stripes[i].lock) {
                // Acquire each monitor in a fixed order.
                lockRemainingStripes(i + 1);
                return;
            }
        }
    }

    private void lockRemainingStripes(int start) {
        if (start >= STRIPE_COUNT) {
            return;
        }
        synchronized (stripes[start].lock) {
            lockRemainingStripes(start + 1);
        }
    }

    private void unlockAllStripes() {
        // This method is intentionally unused; monitors are released when their
        // synchronized blocks exit.
    }
}
