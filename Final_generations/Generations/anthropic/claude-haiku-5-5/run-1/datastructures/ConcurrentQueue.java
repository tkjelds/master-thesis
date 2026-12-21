/**
 * A thread-safe, bounded, linked FIFO queue.
 *
 * Concurrency design (two-lock queue):
 *  - headLock guards the head side (dequeue) of the linked list.
 *  - tailLock guards the tail side (enqueue) of the linked list.
 *  - countLock guards the element count used for capacity checks.
 *  - Enqueuers and dequeuers therefore proceed in parallel whenever the
 *    queue is neither empty nor full.
 *
 * Lock ordering (deadlock freedom):
 *  - put/offer acquire tailLock, then countLock, then (briefly) headLock to signal.
 *  - take/poll acquire headLock alone, and countLock alone (never nested with headLock).
 *  - countLock is always the innermost lock and is never held while acquiring another lock.
 *
 * Blocking policy:
 *  - put(item) blocks while the queue is full and resumes when space is freed.
 *  - take() blocks while the queue is empty and resumes when an element arrives.
 *  - offer(item) and poll() never block; they return false / null immediately.
 *  - Null elements are rejected with NullPointerException.
 *  - Blocking operations respond to thread interruption by throwing InterruptedException.
 *
 * Every wait is guarded by a while loop, and every state change that may
 * enable a waiting thread is followed by notifyAll on the corresponding monitor.
 */
@ConcurrentQueue.ThreadSafe
public class ConcurrentQueue<T> {
    @interface ThreadSafe {}


    private static final class Node<T> {
        T item;
        volatile Node<T> next; // volatile: link is published across the two locks

        Node(T item) {
            this.item = item;
        }
    }

    private final int capacity;

    private final Object headLock = new Object();
    private final Object tailLock = new Object();
    private final Object countLock = new Object();

    private Node<T> head; // guarded by headLock; always points to a dummy node
    private Node<T> tail; // guarded by tailLock
    private int count;    // guarded by countLock; number of elements (including reserved slots)

    public ConcurrentQueue(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive: " + capacity);
        }
        this.capacity = capacity;
        Node<T> dummy = new Node<>(null);
        this.head = dummy;
        this.tail = dummy;
        this.count = 0;
    }

    /**
     * Appends an element, blocking while the queue is full.
     */
    public void put(T item) throws InterruptedException {
        if (item == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        synchronized (tailLock) {
            synchronized (countLock) {
                while (count == capacity) {
                    countLock.wait();
                }
                count++;
            }
            linkLast(item);
        }
    }

    /**
     * Appends an element if space is available.
     *
     * @return true if the element was added, false if the queue was full
     */
    public boolean offer(T item) {
        if (item == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        synchronized (tailLock) {
            synchronized (countLock) {
                if (count == capacity) {
                    return false;
                }
                count++;
            }
            linkLast(item);
            return true;
        }
    }

    /**
     * Removes and returns the head element, blocking while the queue is empty.
     */
    public T take() throws InterruptedException {
        T item;
        synchronized (headLock) {
            while (head.next == null) {
                headLock.wait();
            }
            item = unlinkFirst();
        }
        releaseSlot();
        return item;
    }

    /**
     * Removes and returns the head element if present.
     *
     * @return the head element, or null if the queue was empty
     */
    public T poll() {
        T item;
        synchronized (headLock) {
            if (head.next == null) {
                return null;
            }
            item = unlinkFirst();
        }
        releaseSlot();
        return item;
    }

    /**
     * Returns the number of elements currently in the queue. Elements being
     * inserted by an in-progress put/offer are counted once their slot is reserved.
     */
    public int size() {
        synchronized (countLock) {
            return count;
        }
    }

    public int capacity() {
        return capacity;
    }

    // Must be called while holding tailLock. Caller has already reserved a slot.
    private void linkLast(T item) {
        Node<T> node = new Node<>(item);
        tail.next = node; // publication point (volatile write)
        tail = node;
        synchronized (headLock) {
            headLock.notifyAll(); // wake dequeuers waiting for an element
        }
    }

    // Must be called while holding headLock, and only when head.next != null.
    private T unlinkFirst() {
        Node<T> first = head.next;
        T item = first.item;
        first.item = null; // allow GC; first becomes the new dummy head
        head = first;
        return item;
    }

    // Frees one slot and wakes blocked enqueuers. Called without holding headLock.
    private void releaseSlot() {
        synchronized (countLock) {
            count--;
            countLock.notifyAll();
        }
    }
}
