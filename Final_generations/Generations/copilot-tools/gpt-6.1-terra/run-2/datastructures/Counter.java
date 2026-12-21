@Counter.ThreadSafe
public final class Counter {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 16;

    private static final class Stripe {
        long value;
    }

    private final Stripe selector = new Stripe();
    private final Stripe[] stripes = new Stripe[STRIPE_COUNT];
    private int nextStripe;

    public Counter() {
        this(0L);
    }

    public Counter(long initialValue) {
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new Stripe();
        }
        stripes[0].value = initialValue;
    }

    // Arithmetic wraps on long overflow.
    public void add(long delta) {
        Stripe stripe;
        synchronized (selector) {
            stripe = stripes[nextStripe];
            nextStripe = (nextStripe + 1) % stripes.length;
        }
        synchronized (stripe) {
            stripe.value += delta;
        }
    }

    public void increment() {
        add(1L);
    }

    public void decrement() {
        add(-1L);
    }

    public long get() {
        return snapshot(0, false, 0L);
    }

    public void set(long value) {
        getAndSet(value);
    }

    public long getAndSet(long value) {
        return snapshot(0, true, value);
    }

    public void reset() {
        set(0L);
    }

    private long snapshot(int index, boolean replace, long value) {
        if (index < stripes.length) {
            synchronized (stripes[index]) {
                return snapshot(index + 1, replace, value);
            }
        }

        long total = 0L;
        for (int i = 0; i < stripes.length; i++) {
            total += stripes[i].value;
            if (replace) {
                stripes[i].value = 0L;
            }
        }
        if (replace) {
            stripes[0].value = value;
        }
        return total;
    }
}
