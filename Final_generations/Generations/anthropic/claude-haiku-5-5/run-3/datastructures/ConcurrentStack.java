@ConcurrentStack.ThreadSafe
public class ConcurrentStack<T> {
    @interface ThreadSafe {}


    private final Object lock = new Object();
    private final int capacity;
    private Object[] elements;
    private int size;

    /**
     * Creates a bounded, thread-safe LIFO stack.
     *
     * Blocking policy:
     *  - push(item) blocks while the stack is full and resumes when space is freed.
     *  - pop() blocks while the stack is empty and resumes when an element is pushed.
     *  - Blocked operations abort with InterruptedException if the waiting thread is interrupted,
     *    leaving the stack unchanged.
     *  - tryPush / tryPop / peek never block; they return a failure indication immediately.
     *
     * Null elements are not permitted; attempts to push null throw NullPointerException.
     */
    public ConcurrentStack(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        this.elements = new Object[Math.min(capacity, 16)];
        this.size = 0;
    }

    /**
     * Pushes an item, blocking while the stack is full.
     */
    public void push(T item) throws InterruptedException {
        if (item == null) {
            throw new NullPointerException("item must not be null");
        }
        synchronized (lock) {
            while (size == capacity) {
                lock.wait();
            }
            insertTop(item);
            lock.notifyAll();
        }
    }

    /**
     * Attempts to push an item without blocking.
     *
     * @return true if the item was pushed, false if the stack was full
     */
    public boolean tryPush(T item) {
        if (item == null) {
            throw new NullPointerException("item must not be null");
        }
        synchronized (lock) {
            if (size == capacity) {
                return false;
            }
            insertTop(item);
            lock.notifyAll();
            return true;
        }
    }

    /**
     * Removes and returns the top item, blocking while the stack is empty.
     */
    public T pop() throws InterruptedException {
        synchronized (lock) {
            while (size == 0) {
                lock.wait();
            }
            T item = removeTop();
            lock.notifyAll();
            return item;
        }
    }

    /**
     * Attempts to remove and return the top item without blocking.
     *
     * @return the top item, or null if the stack was empty
     */
    public T tryPop() {
        synchronized (lock) {
            if (size == 0) {
                return null;
            }
            T item = removeTop();
            lock.notifyAll();
            return item;
        }
    }

    /**
     * Returns the top item without removing it, or null if the stack is empty.
     * Never blocks.
     */
    @SuppressWarnings("unchecked")
    public T peek() {
        synchronized (lock) {
            if (size == 0) {
                return null;
            }
            return (T) elements[size - 1];
        }
    }

    /**
     * Returns the number of elements at the moment of the call.
     */
    public int size() {
        synchronized (lock) {
            return size;
        }
    }

    /**
     * Returns true if the stack contained no elements at the moment of the call.
     */
    public boolean isEmpty() {
        synchronized (lock) {
            return size == 0;
        }
    }

    /**
     * Returns true if the stack was full at the moment of the call.
     */
    public boolean isFull() {
        synchronized (lock) {
            return size == capacity;
        }
    }

    /**
     * Returns the maximum number of elements this stack can hold.
     */
    public int capacity() {
        return capacity;
    }

    /**
     * Returns an atomic snapshot of the contents, ordered from bottom (index 0)
     * to top (last index). The returned array is a copy and is not affected by
     * later operations on the stack.
     */
    public Object[] toArray() {
        synchronized (lock) {
            Object[] copy = new Object[size];
            for (int i = 0; i < size; i++) {
                copy[i] = elements[i];
            }
            return copy;
        }
    }

    // ---- Helpers: must be called while holding 'lock' ----

    private void insertTop(T item) {
        if (size == elements.length) {
            int newLength = Math.min(capacity, Math.max(1, elements.length * 2));
            Object[] grown = new Object[newLength];
            for (int i = 0; i < size; i++) {
                grown[i] = elements[i];
            }
            elements = grown;
        }
        elements[size] = item;
        size++;
    }

    @SuppressWarnings("unchecked")
    private T removeTop() {
        size--;
        Object item = elements[size];
        elements[size] = null;
        return (T) item;
    }
}
