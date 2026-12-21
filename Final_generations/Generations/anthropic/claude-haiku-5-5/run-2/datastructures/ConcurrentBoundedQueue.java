@ConcurrentBoundedQueue.ThreadSafe
public final class ConcurrentBoundedQueue<T> {
    @interface ThreadSafe {}


    private static final class Node<T> {
        T item;
        Node<T> next;

        Node(T item) {
            this.item = item;
        }
    }

    private final int capacity;

    // Guarded by takeLock. head is a sentinel; the first real element is head.next.
    private Node<T> head;

    // Guarded by putLock.
    private Node<T> tail;

    // Guarded by countLock. Read and written only inside countLock.
    private int count;

    private final Object putLock = new Object();
    private final Object takeLock = new Object();
    private final Object countLock = new Object();

    public ConcurrentBoundedQueue(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        this.head = new Node<T>(null);
        this.tail = head;
        this.count = 0;
    }

    /**
     * Inserts the element, blocking while the queue is full.
     * Policy: blocks (via wait/notifyAll) until space is available or the thread is interrupted.
     */
    public void put(T item) throws InterruptedException {
        if (item == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        boolean wasEmpty;
        synchronized (putLock) {
            while (readCount() >= capacity) {
                putLock.wait();
            }
            Node<T> node = new Node<T>(item);
            tail.next = node;
            tail = node;
            wasEmpty = (incrementCount() == 1);
        }
        if (wasEmpty) {
            notifyTakers();
        }
    }

    /**
     * Removes and returns the head element, blocking while the queue is empty.
     * Policy: blocks (via wait/notifyAll) until an element is available or the thread is interrupted.
     */
    public T take() throws InterruptedException {
        T result;
        boolean wasFull;
        synchronized (takeLock) {
            while (readCount() == 0) {
                takeLock.wait();
            }
            Node<T> first = head.next;
            head = first;
            result = first.item;
            first.item = null;
            wasFull = (decrementCount() == capacity - 1);
        }
        if (wasFull) {
            notifyProducers();
        }
        return result;
    }

    /**
     * Non-blocking insert. Returns false immediately if the queue is full.
     */
    public boolean offer(T item) {
        if (item == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        boolean wasEmpty;
        synchronized (putLock) {
            if (readCount() >= capacity) {
                return false;
            }
            Node<T> node = new Node<T>(item);
            tail.next = node;
            tail = node;
            wasEmpty = (incrementCount() == 1);
        }
        if (wasEmpty) {
            notifyTakers();
        }
        return true;
    }

    /**
     * Non-blocking removal. Returns null immediately if the queue is empty.
     */
    public T poll() {
        T result;
        boolean wasFull;
        synchronized (takeLock) {
            if (readCount() == 0) {
                return null;
            }
            Node<T> first = head.next;
            head = first;
            result = first.item;
            first.item = null;
            wasFull = (decrementCount() == capacity - 1);
        }
        if (wasFull) {
            notifyProducers();
        }
        return result;
    }

    /**
     * Returns the number of elements at the linearization point of this read.
     */
    public int size() {
        return readCount();
    }

    public boolean isEmpty() {
        return readCount() == 0;
    }

    public boolean isFull() {
        return readCount() >= capacity;
    }

    public int capacity() {
        return capacity;
    }

    private int readCount() {
        synchronized (countLock) {
            return count;
        }
    }

    private int incrementCount() {
        synchronized (countLock) {
            count++;
            return count;
        }
    }

    private int decrementCount() {
        synchronized (countLock) {
            count--;
            return count + 1;
        }
    }

    private void notifyTakers() {
        synchronized (takeLock) {
            takeLock.notifyAll();
        }
    }

    private void notifyProducers() {
        synchronized (putLock) {
            putLock.notifyAll();
        }
    }
}
