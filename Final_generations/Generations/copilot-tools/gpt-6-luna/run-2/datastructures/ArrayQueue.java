@ArrayQueue.ThreadSafe
public final class ArrayQueue<T> {
    @interface ThreadSafe {}

    private final int capacity;
    private final Object[] elements;
    private final boolean[] occupied;
    private final Object[] slotLocks;
    private final Object enqueueLock = new Object();
    private final Object dequeueLock = new Object();

    private int head;
    private int tail;

    public ArrayQueue(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }

        this.capacity = capacity;
        this.elements = new Object[capacity];
        this.occupied = new boolean[capacity];
        this.slotLocks = new Object[capacity];

        for (int i = 0; i < capacity; i++) {
            slotLocks[i] = new Object();
        }
    }

    public int capacity() {
        return capacity;
    }

    public void enqueue(T element) throws InterruptedException {
        if (element == null) {
            throw new NullPointerException("element");
        }

        synchronized (enqueueLock) {
            int index = tail;
            synchronized (slotLocks[index]) {
                while (occupied[index]) {
                    slotLocks[index].wait();
                }

                elements[index] = element;
                occupied[index] = true;
                tail = (tail + 1) % capacity;
                slotLocks[index].notifyAll();
            }
        }
    }

    public T dequeue() throws InterruptedException {
        synchronized (dequeueLock) {
            int index = head;
            synchronized (slotLocks[index]) {
                while (!occupied[index]) {
                    slotLocks[index].wait();
                }

                T element = (T) elements[index];
                elements[index] = null;
                occupied[index] = false;
                head = (head + 1) % capacity;
                slotLocks[index].notifyAll();
                return element;
            }
        }
    }

    public boolean offer(T element) {
        if (element == null) {
            throw new NullPointerException("element");
        }

        synchronized (enqueueLock) {
            int index = tail;
            synchronized (slotLocks[index]) {
                if (occupied[index]) {
                    return false;
                }

                elements[index] = element;
                occupied[index] = true;
                tail = (tail + 1) % capacity;
                slotLocks[index].notifyAll();
                return true;
            }
        }
    }

    public T poll() {
        synchronized (dequeueLock) {
            int index = head;
            synchronized (slotLocks[index]) {
                if (!occupied[index]) {
                    return null;
                }

                T element = (T) elements[index];
                elements[index] = null;
                occupied[index] = false;
                head = (head + 1) % capacity;
                slotLocks[index].notifyAll();
                return element;
            }
        }
    }
}
