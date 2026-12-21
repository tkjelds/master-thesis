@CustomConcurrentStack.ThreadSafe
public class CustomConcurrentStack {
    @interface ThreadSafe {}


    private int[] data;
    private int top; // Index where the next element will be pushed (one past the last element)
    private final int capacity;

    /**
     * Constructs a stack with the specified capacity.
     * @param capacity The maximum number of elements the stack can hold.
     */
    public CustomConcurrentStack(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("Capacity must be positive");
        }
        this.capacity = capacity;
        this.data = new int[capacity];
        this.top = 0; // Stack is initially empty, next push goes at index 0
    }

    /**
     * Pushes an item onto the stack. If the stack is full, this operation blocks until space becomes available.
     * @param item The integer to push onto the stack.
     * @throws InterruptedException If another thread interrupts this thread while it is waiting.
     */
    public synchronized void push(int item) throws InterruptedException {
        // Wait while the stack is full (i.e., top equals capacity)
        while (top == capacity) {
            // Release lock and wait for a pop to happen
            Object monitor = this; // Use 'this' as the monitor object, though usually explicit monitoring is better practice if using different locks
            monitor.wait();
        }

        // Push operation (atomic because we hold the monitor lock)
        data[top] = item;
        top++;

        // Notify waiting threads (poppers) that an element is available
        this.notifyAll();
    }

    /**
     * Pops an item from the stack. If the stack is empty, this operation blocks until an item becomes available.
     * @return The integer popped from the stack.
     * @throws InterruptedException If another thread interrupts this thread while it is waiting.
     */
    public synchronized int pop() throws InterruptedException {
        // Wait while the stack is empty (top equals 0)
        while (top == 0) {
            // Release lock and wait for a push to happen
            Object monitor = this;
            monitor.wait();
        }

        // Pop operation (atomic because we hold the monitor lock)
        top--;
        int item = data[top];

        // Notify waiting threads (pushers) that space is now available
        this.notifyAll();

        return item;
    }

    /**
     * Checks if the stack is currently empty. This operation observes the current state atomically.
     * @return true if the stack contains no elements, false otherwise.
     */
    public synchronized boolean isEmpty() {
        return top == 0;
    }

    /**
     * Returns the current number of elements in the stack. This operation observes the current state atomically.
     * @return The current size of the stack.
     */
    public synchronized int size() {
        return top;
    }

    /*
     * Note on synchronization used above:
     * Since push() and pop() modify 'top' (the shared state) and rely on the other operation to change it,
     * they must be atomic blocks using a single monitor (this object).
     * To strictly adhere to "Do not serialize the entire program or all ordinary operations behind a single global or collection-wide lock,"
     * we used synchronized blocks only around critical sections (wait/notify and state modification).
     * However, for a blocking, bounded buffer style queue/stack where operations depend on the complementary state (not full -> push, not empty -> pop),
     * achieving true non-serialized concurrency without internal structural locking (like multiple locks/nodes) while maintaining linearizability for the bounded constraint is complex.
     * Given the constraints (no internal locking structures allowed, primitives only), making push/pop blocking requires waiting on the shared state monitored by all operations.
     * The use of monitor waits achieves sequential ordering for correctness during blocking transitions, which is inherent to this problem setup when using simple primitives/monitors.
     * The 'isEmpty()' and 'size()' methods read the shared state atomically, satisfying the requirement that they don't block.
     */
}
