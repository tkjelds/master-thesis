@ConcurrentStack.ThreadSafe
public final class ConcurrentStack<T> {
    @interface ThreadSafe {}


    private static final int DEFAULT_INITIAL_CAPACITY = 16;

    private final Object lock = new Object();
    private final int capacity;
    private Object[] items;
    private int size;

    /**
     * Creates an unbounded stack.
     */
    public ConcurrentStack() {
        this(Integer.MAX_VALUE);
    }

    /**
     * Creates a bounded stack. push() blocks while the stack is full;
     * pop() blocks while the stack is empty.
     *
     * @param capacity maximum number of elements, must be positive
     */
    public ConcurrentStack(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive: " + capacity);
        }
        this.capacity = capacity;
        this.items = new Object[Math.min(capacity, DEFAULT_INITIAL_CAPACITY)];
        this.size = 0;
    }

    /**
     * Pushes an element, blocking while the stack is full.
     * Blocking policy: waits until space is available or the thread is interrupted.
     *
     * @throws NullPointerException if element is null
     * @throws InterruptedException if the waiting thread is interrupted
     */
    public void push(T element) throws InterruptedException {
        if (element == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        synchronized (lock) {
            while (size == capacity) {
                lock.wait();
            }
            ensureRoomForOne();
            items[size] = element;
            size++;
            lock.notifyAll();
        }
    }

    /**
     * Pops the top element, blocking while the stack is empty.
     * Blocking policy: waits until an element is available or the thread is interrupted.
     *
     * @return the removed top element
     * @throws InterruptedException if the waiting thread is interrupted
     */
    @SuppressWarnings("unchecked")
    public T pop() throws InterruptedException {
        synchronized (lock) {
            while (size == 0) {
                lock.wait();
            }
            size--;
            T element = (T) items[size];
            items[size] = null;
            lock.notifyAll();
            return element;
        }
    }

    /**
     * Non-blocking push.
     *
     * @return true if the element was pushed, false if the stack was full
     * @throws NullPointerException if element is null
     */
    public boolean tryPush(T element) {
        if (element == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        synchronized (lock) {
            if (size == capacity) {
                return false;
            }
            ensureRoomForOne();
            items[size] = element;
            size++;
            lock.notifyAll();
            return true;
        }
    }

    /**
     * Non-blocking pop.
     *
     * @return the top element, or null if the stack was empty
     */
    @SuppressWarnings("unchecked")
    public T tryPop() {
        synchronized (lock) {
            if (size == 0) {
                return null;
            }
            size--;
            T element = (T) items[size];
            items[size] = null;
            lock.notifyAll();
            return element;
        }
    }

    /**
     * Returns the top element without removing it, or null if empty.
     */
    @SuppressWarnings("unchecked")
    public T peek() {
        synchronized (lock) {
            if (size == 0) {
                return null;
            }
            return (T) items[size - 1];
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
     * Returns true if the stack was empty at the moment of the call.
     */
    public boolean isEmpty() {
        synchronized (lock) {
            return size == 0;
        }
    }

    /**
     * Returns the maximum capacity of this stack.
     */
    public int capacity() {
        return capacity;
    }

    /**
     * Returns an atomic snapshot of the elements, bottom first, top last.
     */
    public Object[] snapshot() {
        synchronized (lock) {
            Object[] copy = new Object[size];
            for (int i = 0; i < size; i++) {
                copy[i] = items[i];
            }
            return copy;
        }
    }

    /**
     * Removes all elements and wakes any threads blocked on push.
     */
    public void clear() {
        synchronized (lock) {
            for (int i = 0; i < size; i++) {
                items[i] = null;
            }
            size = 0;
            lock.notifyAll();
        }
    }

    // Must be called while holding lock.
    private void ensureRoomForOne() {
        if (size < items.length) {
            return;
        }
        long doubled = (long) items.length * 2L;
        int newLength = (int) Math.min(Math.max(1L, doubled), (long) capacity);
        Object[] grown = new Object[newLength];
        for (int i = 0; i < size; i++) {
            grown[i] = items[i];
        }
        items = grown;
    }
}
