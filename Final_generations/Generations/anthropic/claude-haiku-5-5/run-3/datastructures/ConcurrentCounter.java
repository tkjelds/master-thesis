@ConcurrentCounter.ThreadSafe
public final class ConcurrentCounter {
    @interface ThreadSafe {}


    private final Object lock = new Object();
    private final long minValue;
    private final long maxValue;
    private long value;

    /**
     * Creates a bounded counter whose value always lies within [minValue, maxValue].
     *
     * @throws IllegalArgumentException if minValue > maxValue or initialValue is outside the bounds
     */
    public ConcurrentCounter(long initialValue, long minValue, long maxValue) {
        if (minValue > maxValue) {
            throw new IllegalArgumentException("minValue must be <= maxValue");
        }
        if (initialValue < minValue || initialValue > maxValue) {
            throw new IllegalArgumentException("initialValue must lie within [minValue, maxValue]");
        }
        this.minValue = minValue;
        this.maxValue = maxValue;
        this.value = initialValue;
    }

    /**
     * Creates an unbounded-in-practice counter starting at zero with the full long range.
     */
    public ConcurrentCounter() {
        this(0L, Long.MIN_VALUE, Long.MAX_VALUE);
    }

    /** Returns the current value (linearizable read). */
    public long get() {
        synchronized (lock) {
            return value;
        }
    }

    /** Returns the lower bound of the counter. */
    public long getMinValue() {
        return minValue;
    }

    /** Returns the upper bound of the counter. */
    public long getMaxValue() {
        return maxValue;
    }

    /**
     * Increments the counter by one, blocking while the counter is at its maximum
     * until another thread decrements it.
     *
     * @throws InterruptedException if the calling thread is interrupted while waiting;
     *                              the counter is left unchanged in that case
     */
    public void increment() throws InterruptedException {
        synchronized (lock) {
            while (value >= maxValue) {
                lock.wait();
            }
            value++;
            lock.notifyAll();
        }
    }

    /**
     * Decrements the counter by one, blocking while the counter is at its minimum
     * until another thread increments it.
     *
     * @throws InterruptedException if the calling thread is interrupted while waiting;
     *                              the counter is left unchanged in that case
     */
    public void decrement() throws InterruptedException {
        synchronized (lock) {
            while (value <= minValue) {
                lock.wait();
            }
            value--;
            lock.notifyAll();
        }
    }

    /**
     * Non-blocking increment. Returns true if the counter was incremented,
     * or false if it was already at its maximum (no change made).
     */
    public boolean tryIncrement() {
        synchronized (lock) {
            if (value >= maxValue) {
                return false;
            }
            value++;
            lock.notifyAll();
            return true;
        }
    }

    /**
     * Non-blocking decrement. Returns true if the counter was decremented,
     * or false if it was already at its minimum (no change made).
     */
    public boolean tryDecrement() {
        synchronized (lock) {
            if (value <= minValue) {
                return false;
            }
            value--;
            lock.notifyAll();
            return true;
        }
    }

    /**
     * Atomically adds delta to the counter, blocking until the resulting value
     * lies within [minValue, maxValue]. Requests whose result would be out of
     * bounds are never applied partially.
     *
     * @throws IllegalArgumentException if the delta can never be satisfied
     *                                  (its magnitude exceeds the bound range)
     * @throws InterruptedException if interrupted while waiting; the counter is unchanged
     */
    public void add(long delta) throws InterruptedException {
        if (delta > 0 && maxValue - minValue < delta) {
            throw new IllegalArgumentException("delta exceeds counter range");
        }
        if (delta < 0 && maxValue - minValue < -delta) {
            throw new IllegalArgumentException("delta exceeds counter range");
        }
        synchronized (lock) {
            while (!fits(delta)) {
                lock.wait();
            }
            value += delta;
            lock.notifyAll();
        }
    }

    /**
     * Non-blocking add. Returns true if the delta was applied atomically,
     * false if the resulting value would be out of bounds (no change made).
     */
    public boolean tryAdd(long delta) {
        synchronized (lock) {
            if (!fits(delta)) {
                return false;
            }
            value += delta;
            lock.notifyAll();
            return true;
        }
    }

    /**
     * Atomically resets the counter to the given value.
     *
     * @throws IllegalArgumentException if newValue is outside the bounds
     */
    public void reset(long newValue) {
        if (newValue < minValue || newValue > maxValue) {
            throw new IllegalArgumentException("newValue must lie within [minValue, maxValue]");
        }
        synchronized (lock) {
            value = newValue;
            lock.notifyAll();
        }
    }

    /** Must be called while holding lock. Overflow-safe check that value+delta is in bounds. */
    private boolean fits(long delta) {
        if (delta >= 0) {
            return delta <= maxValue - value;
        } else {
            return -delta <= value - minValue;
        }
    }
}
