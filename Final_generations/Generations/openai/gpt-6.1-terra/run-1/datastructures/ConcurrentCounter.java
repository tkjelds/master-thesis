/**
 * A linearizable, striped counter. Arithmetic wraps as Java long arithmetic.
 *
 * Updates lock one stripe. Reads and resets lock all stripes in a fixed order.
 * Operations may block while acquiring monitors; fairness is not guaranteed.
 */
@ConcurrentCounter.ThreadSafe
public final class ConcurrentCounter {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 32;

    private static final class Stripe {
        long value;
    }

    private final Stripe[] stripes;

    public ConcurrentCounter() {
        this(0L);
    }

    public ConcurrentCounter(long initialValue) {
        stripes = new Stripe[STRIPE_COUNT];
        for (int i = 0; i < stripes.length; i++) {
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
        long id = Thread.currentThread().getId();
        id ^= id >>> 32;
        id ^= id >>> 16;
        Stripe stripe = stripes[(int) id & (STRIPE_COUNT - 1)];
        synchronized (stripe) {
            stripe.value += delta;
        }
    }

    public long get() {
        return getWithLocks(0);
    }

    public void reset() {
        resetWithLocks(0);
    }

    private long getWithLocks(int index) {
        if (index == stripes.length) {
            long total = 0L;
            for (int i = 0; i < stripes.length; i++) {
                total += stripes[i].value;
            }
            return total;
        }
        synchronized (stripes[index]) {
            return getWithLocks(index + 1);
        }
    }

    private void resetWithLocks(int index) {
        if (index == stripes.length) {
            for (int i = 0; i < stripes.length; i++) {
                stripes[i].value = 0L;
            }
            return;
        }
        synchronized (stripes[index]) {
            resetWithLocks(index + 1);
        }
    }
}
