import java.lang.Thread;

@ConcurrentCounter.ThreadSafe
public class ConcurrentCounter {
    @interface ThreadSafe {}


    private static final class Stripe {
        long value;
        // padding to reduce false sharing
        long p1, p2, p3, p4, p5, p6, p7;
    }

    private final Stripe[] stripes;

    public ConcurrentCounter() {
        this(16);
    }

    public ConcurrentCounter(int numStripes) {
        if (numStripes <= 0) {
            throw new IllegalArgumentException("numStripes must be positive");
        }
        stripes = new Stripe[numStripes];
        for (int i = 0; i < numStripes; i++) {
            stripes[i] = new Stripe();
        }
    }

    private int pickStripe() {
        long id = Thread.currentThread().getId();
        int h = (int) (id ^ (id >>> 32));
        h ^= (h >>> 16);
        return (h & 0x7fffffff) % stripes.length;
    }

    // Lightweight update: only locks a single stripe.
    public void add(long delta) {
        Stripe s = stripes[pickStripe()];
        synchronized (s) {
            s.value += delta;
        }
    }

    public void increment() {
        add(1L);
    }

    public void decrement() {
        add(-1L);
    }

    // Linearizable read: locks all stripes (in fixed order) for a consistent snapshot.
    public long get() {
        return sumLocked(0);
    }

    private long sumLocked(int i) {
        if (i == stripes.length) {
            return 0L;
        }
        synchronized (stripes[i]) {
            return stripes[i].value + sumLocked(i + 1);
        }
    }

    // Atomically adds delta and returns the resulting total.
    public long addAndGet(long delta) {
        return addLocked(0, pickStripe(), delta);
    }

    private long addLocked(int i, int target, long delta) {
        if (i == stripes.length) {
            return 0L;
        }
        synchronized (stripes[i]) {
            if (i == target) {
                stripes[i].value += delta;
            }
            return stripes[i].value + addLocked(i + 1, target, delta);
        }
    }

    public long incrementAndGet() {
        return addAndGet(1L);
    }

    public long decrementAndGet() {
        return addAndGet(-1L);
    }

    // Atomically resets the counter to zero and returns the previous total.
    public long getAndReset() {
        return resetLocked(0);
    }

    private long resetLocked(int i) {
        if (i == stripes.length) {
            return 0L;
        }
        synchronized (stripes[i]) {
            long old = stripes[i].value;
            stripes[i].value = 0L;
            return old + resetLocked(i + 1);
        }
    }

    public void reset() {
        getAndReset();
    }

    public static void main(String[] args) throws InterruptedException {
        final ConcurrentCounter c = new ConcurrentCounter();
        Thread[] ts = new Thread[8];
        for (int i = 0; i < ts.length; i++) {
            ts[i] = new Thread(new Runnable() {
                public void run() {
                    for (int j = 0; j < 100000; j++) {
                        c.increment();
                    }
                    for (int j = 0; j < 40000; j++) {
                        c.decrement();
                    }
                }
            });
            ts[i].start();
        }
        for (int i = 0; i < ts.length; i++) {
            ts[i].join();
        }
        System.out.println(c.get());
    }
}
