@ConcurrentCounter.ThreadSafe
public final class ConcurrentCounter {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 32;

    private static final class Stripe {
        long value;
    }

    private static final class Selector {
    }

    private final Stripe[] stripes = new Stripe[STRIPE_COUNT];

    public ConcurrentCounter() {
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new Stripe();
        }
    }

    public void increment() {
        add(1);
    }

    public void decrement() {
        add(-1);
    }

    public void add(long delta) {
        int hash = new Selector().hashCode();
        hash ^= hash >>> 16;
        Stripe stripe = stripes[hash & (STRIPE_COUNT - 1)];
        synchronized (stripe) {
            stripe.value += delta;
        }
    }

    public long get() {
        return snapshot(0);
    }

    private long snapshot(int index) {
        if (index == stripes.length) {
            long total = 0;
            for (int i = 0; i < stripes.length; i++) {
                total += stripes[i].value;
            }
            return total;
        }
        synchronized (stripes[index]) {
            return snapshot(index + 1);
        }
    }
}
