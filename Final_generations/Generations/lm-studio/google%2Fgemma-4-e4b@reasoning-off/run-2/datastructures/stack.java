@ConcurrentStack.ThreadSafe
class ConcurrentStack {
    @interface ThreadSafe {}

    private Object[] items;
    private int top;
    private final int capacity;

    public ConcurrentStack(int capacity) {
        this.capacity = capacity;
        this.items = new Object[capacity];
        this.top = -1; // Stack is empty, pointing to the last occupied index + 1
    }

    /**
     * Pushes an item onto the stack. If the stack is full, it blocks until space becomes available.
     * @param item The item to push onto the stack.
     */
    public void push(Object item) throws InterruptedException {
        synchronized (this) {
            // Wait while the stack is full
            while (top == capacity - 1) {
                wait();
            }

            // Push operation (Stack invariant check: top < capacity - 1 is guaranteed)
            top++;
            items[top] = item;

            // Notify waiting threads (if any are trying to pop)
            notifyAll();
        }
    }

    /**
     * Pops an item from the stack. If the stack is empty, it blocks until an item becomes available.
     * @return The object at the top of the stack.
     * @throws InterruptedException if interrupted while waiting.
     */
    public Object pop() throws InterruptedException {
        synchronized (this) {
            // Wait while the stack is empty
            while (top == -1) {
                wait();
            }

            // Pop operation (Stack invariant check: top >= 0 is guaranteed)
            Object item = items[top];
            items[top] = null; // Help garbage collection
            top--;

            // Notify waiting threads (if any are trying to push)
            notifyAll();
            return item;
        }
    }

    /**
     * Checks if the stack is currently empty. This operation does not block.
     * @return true if the stack contains no elements, false otherwise.
     */
    public boolean isEmpty() {
        synchronized (this) {
            return top == -1;
        }
    }

    /**
     * Returns the current size of the stack. This operation does not block.
     * @return The number of elements currently in the stack.
     */
    public int size() {
        synchronized (this) {
            return top + 1;
        }
    }
}
