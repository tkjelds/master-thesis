@ConcurrentCounter.ThreadSafe
public final class ConcurrentCounter {
    @interface ThreadSafe {}

    private static final int DEFAULT_STRIPE_COUNT = 16;

    private static final class Stripe {
        long value;
    }

    private final Stripe[] stripes;

    public ConcurrentCounter() {
        this(DEFAULT_STRIPE_COUNT);
    }

    public ConcurrentCounter(int stripeCount) {
        if (stripeCount <= 0) {
            throw new IllegalArgumentException("stripeCount must be positive");
        }

        stripes = new Stripe[stripeCount];
        for (int i = 0; i < stripeCount; i++) {
            stripes[i] = new Stripe();
        }
    }

    public void increment() {
        add(1L);
    }

    public void decrement() {
        add(-1L);
    }

    public void add(long delta) {
        Stripe stripe = stripes[stripeIndex()];
        synchronized (stripe) {
            stripe.value += delta;
        }
    }

    public long getValue() {
        return snapshotLocked(0);
    }

    private int stripeIndex() {
        return (int) (Thread.currentThread().getId() % stripes.length);
    }

    private long snapshotLocked(int index) {
        if (index == stripes.length) {
            long total = 0L;
            for (Stripe stripe : stripes) {
                total += stripe.value;
            }
            return total;
        }

        synchronized (stripes[index]) {
            return snapshotLocked(index + 1);
        }
    }
}
