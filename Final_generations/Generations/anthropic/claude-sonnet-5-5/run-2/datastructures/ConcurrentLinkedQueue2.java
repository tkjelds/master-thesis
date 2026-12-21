import java.util.NoSuchElementException;

@ConcurrentLinkedQueue2.ThreadSafe
public class ConcurrentLinkedQueue2<T> {
    @interface ThreadSafe {}


    private static final class Node<T> {
        T value;
        volatile Node<T> next;

        Node(T value) {
            this.value = value;
        }
    }

    // head points to a dummy node; the first real element is head.next
    private Node<T> head;
    private Node<T> tail;

    private final Object headLock = new Object();
    private final Object tailLock = new Object();
    private final Object countLock = new Object();
    private int count = 0;

    public ConcurrentLinkedQueue2() {
        Node<T> dummy = new Node<T>(null);
        head = dummy;
        tail = dummy;
    }

    // Unbounded queue: enqueue never blocks.
    public void enqueue(T value) {
        if (value == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        Node<T> node = new Node<T>(value);
        synchronized (tailLock) {
            // increment before linking so size never becomes negative
            synchronized (countLock) {
                count++;
            }
            tail.next = node; // volatile write publishes node
            tail = node;
        }
        // Wake a waiting consumer (taking headLock avoids lost wakeups).
        synchronized (headLock) {
            headLock.notify();
        }
    }

    // Blocks until an element is available.
    public T dequeue() throws InterruptedException {
        synchronized (headLock) {
            while (head.next == null) {
                headLock.wait();
            }
            T v = removeFirstLocked();
            if (head.next != null) {
                headLock.notify();
            }
            return v;
        }
    }

    // Returns null immediately if the queue is empty.
    public T poll() {
        synchronized (headLock) {
            if (head.next == null) {
                return null;
            }
            return removeFirstLocked();
        }
    }

    // Throws NoSuchElementException if empty.
    public T remove() {
        T v = poll();
        if (v == null) {
            throw new NoSuchElementException("queue is empty");
        }
        return v;
    }

    // Returns first element without removing, or null if empty.
    public T peek() {
        synchronized (headLock) {
            Node<T> first = head.next;
            return first == null ? null : first.value;
        }
    }

    public boolean isEmpty() {
        return head.next == null ? true : peekNextIsNull();
    }

    private boolean peekNextIsNull() {
        synchronized (headLock) {
            return head.next == null;
        }
    }

    public int size() {
        synchronized (countLock) {
            return count;
        }
    }

    // Must be called holding headLock with head.next != null.
    private T removeFirstLocked() {
        Node<T> first = head.next;
        T v = first.value;
        first.value = null; // first becomes the new dummy
        head = first;
        synchronized (countLock) {
            count--;
        }
        return v;
    }
}
