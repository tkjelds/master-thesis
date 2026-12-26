@Counter.ThreadSafe
public final class Counter {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 64;

    private static final class Stripe {
        long value;
    }

    private static final class Selector {
    }

    private final Stripe[] stripes = new Stripe[STRIPE_COUNT];

    public Counter() {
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

    // Arithmetic wraps on long overflow.
    public void add(long delta) {
        int index = new Selector().hashCode() & (STRIPE_COUNT - 1);
        Stripe stripe = stripes[index];
        synchronized (stripe) {
            stripe.value += delta;
        }
    }

    public long get() {
        return getWithLocks(0);
    }

    private long getWithLocks(int index) {
        if (index == stripes.length) {
            long sum = 0;
            for (int i = 0; i < stripes.length; i++) {
                sum += stripes[i].value;
            }
            return sum;
        }

        synchronized (stripes[index]) {
            return getWithLocks(index + 1);
        }
    }
}
