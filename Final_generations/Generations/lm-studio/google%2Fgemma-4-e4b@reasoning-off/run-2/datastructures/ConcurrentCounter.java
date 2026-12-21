@ConcurrentCounter.ThreadSafe
public class ConcurrentCounter {
    @interface ThreadSafe {}


    private int count = 0;
    // A lock object to guard access for operations requiring monitors (wait/notify)
    private final Object monitor = new Object();

    /**
     * Increments the counter value. This operation is thread-safe.
     */
    public void increment() {
        // For a simple counter where we only need to atomically change the value,
        // without complex blocking/waiting semantics on this specific operation,
        // a simple synchronized block around the read-modify-write cycle is sufficient.
        synchronized (monitor) {
            count++;
        }
    }

    /**
     * Decrements the counter value. This operation is thread-safe.
     */
    public void decrement() {
        synchronized (monitor) {
            count--;
        }
    }

    /**
     * Returns the current value of the counter. This operation is thread-safe.
     * Note: For primitive reads like int, synchronization is only strictly needed if
     * the value could be part of a larger compound read/write cycle, but including it
     * maintains strict visibility and consistency across all operations accessing 'count'.
     */
    public int getValue() {
        synchronized (monitor) {
            return count;
        }
    }

    // --- Example of a potential blocking scenario (if the requirements implied waiting) ---
    /*
    // If we were implementing a blocking increment that waits until the count is positive, for example:
    public void waitForPositiveAndIncrement() throws InterruptedException {
        synchronized (monitor) {
            while (count <= 0) {
                monitor.wait(); // Releases monitor lock and waits for a signal
            }
            count++;
        }
    }

    public void decrementAndSignal() {
        synchronized (monitor) {
            count--;
            if (count > 0) {
                monitor.notifyAll(); // Signals waiting threads that the state has changed
            }
        }
    }
    */
}
