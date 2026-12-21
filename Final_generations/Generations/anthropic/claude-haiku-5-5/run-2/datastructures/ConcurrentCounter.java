/**
 * A thread-safe bounded counter whose value always stays within [min, max].
 *
 * Blocking policy:
 *  - increment() blocks while the value equals max, and resumes once a decrement makes room.
 *  - decrement() blocks while the value equals min, and resumes once an increment makes room.
 *  - tryIncrement() and tryDecrement() never block. They return false when the operation cannot proceed.
 *  - Blocked threads that are interrupted throw InterruptedException, and the counter is left unchanged.
 *
 * Every operation is linearizable on the monitor of this instance. Each waiting loop re-checks its
 * condition, and every state change calls notifyAll so waiters on either side are woken.
 */
@ConcurrentCounter.ThreadSafe
public final class ConcurrentCounter {
    @interface ThreadSafe {}


    private final long minValue;
    private final long maxValue;
    private long value;
    private final Object monitor = new Object();

    public ConcurrentCounter() {
        this(0L, Long.MIN_VALUE, Long.MAX_VALUE);
    }

    public ConcurrentCounter(long initial) {
        this(initial, Long.MIN_VALUE, Long.MAX_VALUE);
    }

    public ConcurrentCounter(long initial, long min, long max) {
        if (min >= max) {
            throw new IllegalArgumentException("min must be strictly less than max");
        }
        if (initial < min || initial > max) {
            throw new IllegalArgumentException("initial value must lie within [min, max]");
        }
        this.minValue = min;
        this.maxValue = max;
        this.value = initial;
    }

    public long getMin() {
        return minValue;
    }

    public long getMax() {
        return maxValue;
    }

    public long get() {
        synchronized (monitor) {
            return value;
        }
    }

    /** Increments the counter, blocking while the value is at max. */
    public void increment() throws InterruptedException {
        synchronized (monitor) {
            while (value >= maxValue) {
                monitor.wait();
            }
            value++;
            monitor.notifyAll();
        }
    }

    /** Decrements the counter, blocking while the value is at min. */
    public void decrement() throws InterruptedException {
        synchronized (monitor) {
            while (value <= minValue) {
                monitor.wait();
            }
            value--;
            monitor.notifyAll();
        }
    }

    /** Non-blocking increment. Returns false if the value is already at max. */
    public boolean tryIncrement() {
        synchronized (monitor) {
            if (value >= maxValue) {
                return false;
            }
            value++;
            monitor.notifyAll();
            return true;
        }
    }

    /** Non-blocking decrement. Returns false if the value is already at min. */
    public boolean tryDecrement() {
        synchronized (monitor) {
            if (value <= minValue) {
                return false;
            }
            value--;
            monitor.notifyAll();
            return true;
        }
    }
}
