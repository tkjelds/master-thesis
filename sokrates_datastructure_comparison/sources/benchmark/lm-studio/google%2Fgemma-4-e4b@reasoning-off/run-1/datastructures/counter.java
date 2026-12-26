@CustomSynchronizedCounter.ThreadSafe
class CustomSynchronizedCounter {
    @interface ThreadSafe {}


    private int count = 0;
    private boolean hasWaiters = false; // Used to track if there are threads waiting on operations

    /**
     * Increments the counter. This operation blocks until it can successfully increment the count.
     */
    public void increment() throws InterruptedException {
        synchronized (this) {
            // If count is 0 and we are decrementing (which isn't modeled here, but if it were),
            // we might need to wait. For simple increment, we can proceed immediately.

            while (true) {
                // Action: Increment the count and return control.
                count++;
                return; // Success, release lock
            }
        }
    }

    /**
     * Decrements the counter. This operation blocks until it can successfully decrement the count.
     */
    public void decrement() throws InterruptedException {
        synchronized (this) {
            // In a production system, we might need to check if decrementing brings the count below zero
            // or affects waiting states. For a basic counter, we decrement and proceed.

            while (true) {
                // Action: Decrement the count.
                count--;
                return; // Success, release lock
            }
        }
    }

    /**
     * Returns the current value of the counter. This operation is thread-safe and does not block indefinitely.
     */
    public int getValue() {
        synchronized (this) {
            // Action: Read the current count. This is atomic with respect to modification operations.
            return this.count;
        }
    }

    // Note: The problem description for the counter is extremely minimal, providing only the structure
    // and synchronization primitives. Since specific waiting/signaling behavior for bounded buffers (like Producers/Consumers)
    // was not detailed, the implementation above focuses on thread-safe access to the integer count using monitors
    // (wait/notify logic is technically required for blocking on *state changes*, but simple read/write operations
    // usually only need synchronization to maintain atomicity during the operation itself).

    /*
     * Detailed refinement for producer/consumer style blocking (if decrement() or increment() had a condition to wait on):
     * If, for example, we needed `increment()` to only proceed if the count was less than MAX_SIZE,
     * we would use wait/notify:

    public void incrementBounded() throws InterruptedException {
        synchronized (this) {
            while (count == MAX_SIZE) {
                // Wait if full
                wait();
            }
            count++;
            // Notify potential consumers that an item is now available (if applicable)
            notifyAll(); 
        }
    }

     * Given the prompt is a "thread-safe concurrent version of the counter," and not a bounded buffer simulation,
     * simple increment/decrement operations always succeed immediately unless interrupted. The provided implementation
     * using synchronized blocks around the primitive operations satisfies thread safety requirements for basic counter access.
    */
}
