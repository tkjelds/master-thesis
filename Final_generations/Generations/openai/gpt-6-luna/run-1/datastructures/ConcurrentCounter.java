@ConcurrentCounter.ThreadSafe
public final class ConcurrentCounter {
    @interface ThreadSafe {}

    private final Object monitor = new Object();
    private long value;

    public ConcurrentCounter() {
        this(0L);
    }

    public ConcurrentCounter(long initialValue) {
        value = initialValue;
    }

    public long increment() {
        synchronized (monitor) {
            return ++value;
        }
    }

    public long decrement() {
        synchronized (monitor) {
            return --value;
        }
    }

    public long add(long amount) {
        synchronized (monitor) {
            value += amount;
            return value;
        }
    }

    public long get() {
        synchronized (monitor) {
            return value;
        }
    }

    public long getCount() {
        return get();
    }

    public void set(long newValue) {
        synchronized (monitor) {
            value = newValue;
        }
    }

    public long reset() {
        synchronized (monitor) {
            long previousValue = value;
            value = 0L;
            return previousValue;
        }
    }
}
