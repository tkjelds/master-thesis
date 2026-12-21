@ConcurrentQueue.ThreadSafe
public final class ConcurrentQueue<E> {
    @interface ThreadSafe {}

    private static final class Node<T> {
        volatile Node<T> next;
        T item;

        Node(T item) {
            this.item = item;
        }
    }

    private final Object putLock = new Object();
    private final Object takeLock = new Object();
    private final Object countLock = new Object();

    private volatile Node<E> head;
    private volatile Node<E> tail;
    private long count;

    public ConcurrentQueue() {
        Node<E> dummy = new Node<>(null);
        head = dummy;
        tail = dummy;
    }

    /**
     * Appends an element. This queue is unbounded, so the operation does not wait
     * for capacity. Null elements are not permitted.
     */
    public void enqueue(E element) {
        if (element == null) {
            throw new IllegalArgumentException("null elements are not permitted");
        }

        synchronized (putLock) {
            Node<E> node = new Node<>(element);
            tail.next = node;
            tail = node;

            synchronized (countLock) {
                count++;
            }
        }
    }

    /**
     * Appends an element and returns true. Null elements are not permitted.
     */
    public boolean offer(E element) {
        enqueue(element);
        return true;
    }

    /**
     * Removes and returns the front element, or returns null if the queue is empty.
     * This operation does not wait for an element.
     */
    public E dequeue() {
        return poll();
    }

    /**
     * Removes and returns the front element, or returns null if the queue is empty.
     */
    public E poll() {
        synchronized (takeLock) {
            synchronized (countLock) {
                if (count == 0) {
                    return null;
                }
                count--;
            }

            Node<E> oldHead = head;
            Node<E> first = oldHead.next;
            E element = first.item;
            oldHead.item = null;
            head = first;
            return element;
        }
    }

    /**
     * Returns the front element without removing it, or null if the queue is empty.
     */
    public E peek() {
        synchronized (takeLock) {
            synchronized (countLock) {
                if (count == 0) {
                    return null;
                }
            }

            Node<E> first = head.next;
            return first.item;
        }
    }

    /**
     * Returns the number of queued elements, saturated at Integer.MAX_VALUE.
     */
    public int size() {
        synchronized (countLock) {
            return count > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) count;
        }
    }

    /**
     * Returns the exact number of queued elements.
     */
    public long exactSize() {
        synchronized (countLock) {
            return count;
        }
    }

    public boolean isEmpty() {
        synchronized (countLock) {
            return count == 0;
        }
    }
}
