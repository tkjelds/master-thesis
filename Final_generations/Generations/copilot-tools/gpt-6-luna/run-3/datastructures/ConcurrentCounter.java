@ConcurrentCounter.ThreadSafe
public class ConcurrentCounter {
    @interface ThreadSafe {}

    private static final int STRIPE_COUNT = 32;

    private static final class Stripe {
        final Object lock = new Object();
        long value;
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
        int index = (int) (Thread.currentThread().getId() % STRIPE_COUNT);
        Stripe stripe = stripes[index];
        synchronized (stripe.lock) {
            stripe.value += delta;
        }
    }

    public long getCount() {
        return snapshot(0);
    }

    private long snapshot(int index) {
        if (index == stripes.length) {
            long total = 0;
            for (Stripe stripe : stripes) {
                total += stripe.value;
            }
            return total;
        }

        synchronized (stripes[index].lock) {
            return snapshot(index + 1);
        }
    }

    public void reset() {
        resetStripes(0);
    }

    private void resetStripes(int index) {
        if (index == stripes.length) {
            for (Stripe stripe : stripes) {
                stripe.value = 0;
            }
            return;
        }

        synchronized (stripes[index].lock) {
            resetStripes(index + 1);
        }
    }
}
