/**
 * A thread-safe stack with optional bounded capacity.
 *
 * Policy:
 * - Null elements are rejected with NullPointerException.
 * - push(item) blocks while the stack is full; pop() blocks while the stack is empty.
 *   Blocked threads are woken with notifyAll on every state change, and every wait
 *   is guarded by a while loop.
 * - tryPush(item) returns false instead of blocking when the stack is full.
 * - tryPop() and tryPeek() return null instead of blocking when the stack is empty.
 * - Blocking operations throw InterruptedException if the calling thread is interrupted.
 * - All state is guarded by a private monitor object. Each operation holds that lock
 *   only for its short critical section, and no lock is held while waiting.
 */
@ConcurrentStack.ThreadSafe
public final class ConcurrentStack<T> {
    @interface ThreadSafe {}


    private static final int INITIAL_CAPACITY = 16;

    private final Object lock = new Object();
    private final int capacity;
    private Object[] items;
    private int size;

    /** Creates an unbounded stack. */
    public ConcurrentStack() {
        this(Integer.MAX_VALUE);
    }

    /**
     * Creates a stack holding at most {@code capacity} elements.
     *
     * @throws IllegalArgumentException if capacity is not positive
     */
    public ConcurrentStack(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive: " + capacity);
        }
        this.capacity = capacity;
        this.items = new Object[Math.min(capacity, INITIAL_CAPACITY)];
        this.size = 0;
    }

    /**
     * Pushes an element, blocking while the stack is full.
     *
     * @throws NullPointerException if item is null
     * @throws InterruptedException if the thread is interrupted while waiting
     */
    public void push(T item) throws InterruptedException {
        if (item == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        synchronized (lock) {
            while (size == capacity) {
                lock.wait();
            }
            ensureCapacityForOnePushLocked();
            items[size++] = item;
            lock.notifyAll();
        }
    }

    /**
     * Pushes an element if space is available, without blocking.
     *
     * @return true if the element was pushed, false if the stack was full
     * @throws NullPointerException if item is null
     */
    public boolean tryPush(T item) {
        if (item == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        synchronized (lock) {
            if (size == capacity) {
                return false;
            }
            ensureCapacityForOnePushLocked();
            items[size++] = item;
            lock.notifyAll();
            return true;
        }
    }

    /**
     * Removes and returns the top element, blocking while the stack is empty.
     *
     * @throws InterruptedException if the thread is interrupted while waiting
     */
    @SuppressWarnings("unchecked")
    public T pop() throws InterruptedException {
        synchronized (lock) {
            while (size == 0) {
                lock.wait();
            }
            T item = (T) items[--size];
            items[size] = null;
            lock.notifyAll();
            return item;
        }
    }

    /**
     * Removes and returns the top element without blocking.
     *
     * @return the top element, or null if the stack is empty
     */
    @SuppressWarnings("unchecked")
    public T tryPop() {
        synchronized (lock) {
            if (size == 0) {
                return null;
            }
            T item = (T) items[--size];
            items[size] = null;
            lock.notifyAll();
            return item;
        }
    }

    /**
     * Returns the top element without removing it, or null if the stack is empty.
     */
    @SuppressWarnings("unchecked")
    public T tryPeek() {
        synchronized (lock) {
            if (size == 0) {
                return null;
            }
            return (T) items[size - 1];
        }
    }

    /** Returns true if the stack currently holds no elements. */
    public boolean isEmpty() {
        synchronized (lock) {
            return size == 0;
        }
    }

    /** Returns the number of elements currently in the stack. */
    public int size() {
        synchronized (lock) {
            return size;
        }
    }

    /** Returns the maximum number of elements the stack can hold. */
    public int capacity() {
        return capacity;
    }

    /** Must be called while holding lock and only when size < capacity. */
    private void ensureCapacityForOnePushLocked() {
        if (size < items.length) {
            return;
        }
        // Here size == items.length < capacity, so the new length is strictly larger.
        int newLength = (items.length >= capacity / 2) ? capacity : items.length * 2;
        Object[] grown = new Object[newLength];
        System.arraycopy(items, 0, grown, 0, size);
        items = grown;
    }
}
