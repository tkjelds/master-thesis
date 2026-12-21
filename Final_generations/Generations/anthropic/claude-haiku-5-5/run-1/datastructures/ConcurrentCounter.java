@ConcurrentCounter.ThreadSafe
public class ConcurrentCounter {
    @interface ThreadSafe {}


    private final Object lock = new Object();
    private final long maxValue;
    private long value;

    /**
     * Creates a bounded thread-safe counter whose value always lies in [0, maxValue].
     *
     * @param maxValue the upper bound (inclusive); must be positive
     * @throws IllegalArgumentException if maxValue is not positive
     */
    public ConcurrentCounter(long maxValue) {
        if (maxValue <= 0) {
            throw new IllegalArgumentException("maxValue must be positive: " + maxValue);
        }
        this.maxValue = maxValue;
        this.value = 0L;
    }

    /**
     * Increments the counter by one. Blocks while the counter is at its maximum
     * value until another thread decrements it.
     *
     * @throws InterruptedException if the waiting thread is interrupted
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
     * Decrements the counter by one. Blocks while the counter is zero until
     * another thread increments it.
     *
     * @throws InterruptedException if the waiting thread is interrupted
     */
    public void decrement() throws InterruptedException {
        synchronized (lock) {
            while (value <= 0L) {
                lock.wait();
            }
            value--;
            lock.notifyAll();
        }
    }

    /**
     * Attempts to increment the counter without blocking.
     *
     * @return true if the increment succeeded, false if the counter was at its maximum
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
     * Attempts to decrement the counter without blocking.
     *
     * @return true if the decrement succeeded, false if the counter was zero
     */
    public boolean tryDecrement() {
        synchronized (lock) {
            if (value <= 0L) {
                return false;
            }
            value--;
            lock.notifyAll();
            return true;
        }
    }

    /**
     * Returns a linearizable snapshot of the current counter value.
     *
     * @return the current value, in [0, maxValue]
     */
    public long get() {
        synchronized (lock) {
            return value;
        }
    }

    /**
     * Returns the configured upper bound of the counter.
     *
     * @return the maximum value (inclusive)
     */
    public long getMaxValue() {
        return maxValue;
    }
}
