@ConcurrentStack.ThreadSafe
public class ConcurrentStack {
    @interface ThreadSafe {}


    private Object[] stackArray;
    private int top;
    private final int capacity;

    /**
     * Constructs a ConcurrentStack with the specified initial capacity.
     * If the capacity is less than 1, throws an IllegalArgumentException.
     */
    public ConcurrentStack(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("Capacity must be at least 1");
        }
        this.capacity = capacity;
        // Array size is capacity + 1 because we use 'top' index to point *one past* the last element,
        // allowing us to use indices [0] through [capacity-1]. If we wanted 'top' to be the count,
        // an array of size 'capacity' would suffice and top tracks the count.
        // Let's use array index 0 to capacity-1 for elements, and 'top' tracks the current size (count).
        this.stackArray = new Object[capacity];
        this.top = 0; // 'top' now represents the number of elements in the stack
    }

    /**
     * Pushes an item onto the top of this stack. If the stack is full, current thread waits until space becomes available.
     * @param item the item to push onto the stack
     */
    public void push(Object item) throws InterruptedException {
        // Wait while the stack is full (i.e., top equals capacity)
        while (top == capacity) {
            // Must enter synchronized block to check condition and wait
            synchronized (this) {
                if (top == capacity) { // Re-check after acquiring lock, handles spurious wakeups
                    this.wait();
                } else {
                    // This part should ideally not be reached if the while loop is correctly written,
                    // but conceptually we proceed once space is guaranteed.
                    break; 
                }
            }
        }

        // Critical section for modification (push operation)
        synchronized (this) {
            if (top == capacity) {
                // Should not happen if wait logic is perfect, but defensive programming dictates checking.
                // If we reach here and it's still full, something is wrong with the waiting condition.
                // However, if we passed the initial while loop correctly, space MUST exist.
            }
            
            stackArray[top] = item;
            top++;
            
            // Signal waiting threads (if any are trying to pop)
            this.notifyAll(); 
        }
    }

    /**
     * Pops an item from the top of this stack. If the stack is empty, current thread waits until an item becomes available.
     * @return angesitem popped from the stack
     * @throws InterruptedException if interrupted while waiting
     */
    public Object pop() throws InterruptedException {
        // Wait while the stack is empty (i.e., top equals 0)
        while (top == 0) {
            synchronized (this) {
                if (top == 0) { // Re-check after acquiring lock
                    this.wait();
                } else {
                    // Should not happen if waiting condition was correct, but conceptually we proceed.
                    break; 
                }
            }
        }

        // Critical section for modification (pop operation)
        synchronized (this) {
            if (top == 0) {
                // Should not happen if wait logic is perfect.
                throw new IllegalStateException("Stack became unexpectedly empty."); 
            }
            
            top--;
            Object item = stackArray[top];
            // Optional: Help GC by setting reference to null, though not strictly required for correctness.
            stackArray[top] = null; 
            
            // Signal waiting threads (if any are trying to push)
            this.notifyAll(); 
            return item;
        }
    }

    /**
     * Checks if the stack is empty. This operation is inherently non-blocking and observes a snapshot.
     * @return true if the stack contains no elements, false otherwise.
     */
    public boolean isEmpty() {
        // Reads 'top' under synchronization to ensure visibility of concurrent modifications.
        synchronized (this) {
            return top == 0;
        }
    }

    /**
     * Returns the current number of elements in the stack. This operation observes a snapshot count.
     * @return the current size of the stack.
     */
    public int size() {
        // Reads 'top' under synchronization for a consistent view.
        synchronized (this) {
            return top;
        }
    }
}
