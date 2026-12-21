@ConcurrentCounter.ThreadSafe
public class ConcurrentCounter {
    @interface ThreadSafe {}


    private int count = 0;

    /**
     * Increments the counter value. This operation blocks if the internal state requires waiting,
     * but for a simple unbounded counter increment, it should complete immediately.
     */
    public void increment() {
        synchronized (this) {
            count = count + 1;
        }
    }

    /**
     * Decrements the counter value. This operation blocks if the internal state requires waiting,
     * but for a simple unbounded counter decrement, it should complete immediately.
     */
    public void decrement() {
        synchronized (this) {
            count = count - 1;
        }
    }

    /**
     * Returns the current value of the counter. This operation reads the volatile state
     * and must be protected to ensure visibility of changes made by other threads.
     */
    public int getValue() {
        synchronized (this) {
            return count;
        }
    }

    // Note: Since the counter is unbounded and both increment/decrement operations are instantaneous
    // (they always make progress towards the new state), they do not inherently require wait/notify
    // mechanisms to manage blockage based on the structure itself, unlike a bounded buffer.
    // Therefore, only simple synchronization blocks are needed to protect the shared 'count' variable access.
}
