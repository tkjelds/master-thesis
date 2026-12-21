import java.util.NoSuchElementException;

@LinkedQueue.ThreadSafe
public class LinkedQueue<E> {
    @interface ThreadSafe {}


    private static final class Node<T> {
        T value;                 // accessed under headLock after being enqueued (set before publish)
        volatile Node<T> next;
        Node(T value) { this.value = value; }
    }

    private final Object headLock = new Object();
    private final Object tailLock = new Object();

    private Node<E> head;        // dummy node; guarded by headLock
    private Node<E> tail;        // last node; guarded by tailLock

    private volatile long enqueued = 0; // written under tailLock
    private volatile long dequeued = 0; // written under headLock

    public LinkedQueue() {
        Node<E> dummy = new Node<E>(null);
        head = dummy;
        tail = dummy;
    }

    // Adds an element at the tail. Never blocks (unbounded queue).
    public void enqueue(E item) {
        if (item == null) {
            throw new NullPointerException("null elements not permitted");
        }
        Node<E> node = new Node<E>(item);
        synchronized (tailLock) {
            tail.next = node; // volatile write publishes node
            tail = node;
            enqueued = enqueued + 1;
        }
        // Wake any consumers waiting for data.
        synchronized (headLock) {
            headLock.notifyAll();
        }
    }

    // Removes and returns the head element, waiting while the queue is empty.
    public E dequeue() throws InterruptedException {
        synchronized (headLock) {
            while (head.next == null) {
                headLock.wait();
            }
            return removeFirst();
        }
    }

    // Removes and returns the head element, or null if the queue is empty.
    public E poll() {
        synchronized (headLock) {
            if (head.next == null) {
                return null;
            }
            return removeFirst();
        }
    }

    // Removes and returns the head element; throws if empty.
    public E remove() {
        E v = poll();
        if (v == null) {
            throw new NoSuchElementException();
        }
        return v;
    }

    // Returns the head element without removing it, or null if empty.
    public E peek() {
        synchronized (headLock) {
            Node<E> first = head.next;
            return first == null ? null : first.value;
        }
    }

    public boolean isEmpty() {
        synchronized (headLock) {
            return head.next == null;
        }
    }

    // Approximate under concurrent modification, exact when quiescent.
    public int size() {
        long d = dequeued;
        long e = enqueued;
        long s = e - d;
        if (s < 0) s = 0;
        if (s > Integer.MAX_VALUE) s = Integer.MAX_VALUE;
        return (int) s;
    }

    // Must be called while holding headLock and with head.next != null.
    private E removeFirst() {
        Node<E> first = head.next;
        E v = first.value;
        first.value = null; // first becomes the new dummy
        head = first;
        dequeued = dequeued + 1;
        return v;
    }
}
