@ConcurrentBoundedQueue.ThreadSafe
public final class ConcurrentBoundedQueue<E> {
    @interface ThreadSafe {}


    private static final class Node<E> {
        E item;
        Node<E> next;

        Node(E item) {
            this.item = item;
        }
    }

    private final int capacity;

    // Lock guarding the head side (dequeue). Guards the head field.
    private final Object takeLock = new Object();

    // Lock guarding the tail side (enqueue). Guards the tail field.
    private final Object putLock = new Object();

    // Lock guarding the element count and used for wait/notify signalling
    // between producers and consumers. Critical sections on it are very short.
    private final Object stateLock = new Object();

    // Sentinel head node; head.next is the first real element.
    private Node<E> head;
    private Node<E> tail;

    // Number of elements currently in the queue. Guarded by stateLock.
    private int count;

    /**
     * Creates a bounded blocking queue with the given capacity.
     *
     * @param capacity maximum number of elements; must be positive
     * @throws IllegalArgumentException if capacity is not positive
     */
    public ConcurrentBoundedQueue(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive: " + capacity);
        }
        this.capacity = capacity;
        Node<E> sentinel = new Node<>(null);
        this.head = sentinel;
        this.tail = sentinel;
        this.count = 0;
    }

    /**
     * Inserts the element, blocking while the queue is full.
     *
     * @param e element to insert; must not be null
     * @throws NullPointerException if e is null
     * @throws InterruptedException if the calling thread is interrupted while waiting
     */
    public void put(E e) throws InterruptedException {
        if (e == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        synchronized (putLock) {
            synchronized (stateLock) {
                while (count == capacity) {
                    stateLock.wait();
                }
            }
            linkLast(e);
        }
        synchronized (stateLock) {
            count++;
            stateLock.notifyAll();
        }
    }

    /**
     * Inserts the element if there is space, without blocking.
     *
     * @param e element to insert; must not be null
     * @return true if inserted, false if the queue was full
     * @throws NullPointerException if e is null
     */
    public boolean offer(E e) {
        if (e == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        synchronized (putLock) {
            synchronized (stateLock) {
                if (count == capacity) {
                    return false;
                }
            }
            linkLast(e);
        }
        synchronized (stateLock) {
            count++;
            stateLock.notifyAll();
        }
        return true;
    }

    /**
     * Removes and returns the head element, blocking while the queue is empty.
     *
     * @return the head element
     * @throws InterruptedException if the calling thread is interrupted while waiting
     */
    public E take() throws InterruptedException {
        E item;
        synchronized (takeLock) {
            synchronized (stateLock) {
                while (count == 0) {
                    stateLock.wait();
                }
            }
            item = unlinkFirst();
        }
        synchronized (stateLock) {
            count--;
            stateLock.notifyAll();
        }
        return item;
    }

    /**
     * Removes and returns the head element without blocking.
     *
     * @return the head element, or null if the queue was empty
     */
    public E poll() {
        E item;
        synchronized (takeLock) {
            synchronized (stateLock) {
                if (count == 0) {
                    return null;
                }
            }
            item = unlinkFirst();
        }
        synchronized (stateLock) {
            count--;
            stateLock.notifyAll();
        }
        return item;
    }

    /**
     * Returns the number of elements currently in the queue.
     *
     * @return current size
     */
    public int size() {
        synchronized (stateLock) {
            return count;
        }
    }

    /**
     * Returns the maximum number of elements the queue can hold.
     *
     * @return capacity
     */
    public int capacity() {
        return capacity;
    }

    /**
     * Returns true if the queue currently holds no elements.
     *
     * @return whether the queue is empty
     */
    public boolean isEmpty() {
        synchronized (stateLock) {
            return count == 0;
        }
    }

    /**
     * Returns true if the queue currently holds {@code capacity} elements.
     *
     * @return whether the queue is full
     */
    public boolean isFull() {
        synchronized (stateLock) {
            return count == capacity;
        }
    }

    // Must be called while holding putLock and after verifying space is available.
    private void linkLast(E e) {
        Node<E> node = new Node<>(e);
        tail.next = node;
        tail = node;
    }

    // Must be called while holding takeLock and after verifying the queue is non-empty.
    private E unlinkFirst() {
        Node<E> first = head.next;
        E item = first.item;
        first.item = null;
        head = first;
        return item;
    }
}
