import java.io.*;

@ConcurrentQueue.ThreadSafe
public class ConcurrentQueue<T> {
    @interface ThreadSafe {}


    private static final class Node<T> {
        T value;
        volatile Node<T> next;

        Node(T value) {
            this.value = value;
        }
    }

    // Two-lock queue (Michael & Scott style): producers contend only on
    // tailLock, consumers contend only on headLock.
    private final Object headLock = new Object();
    private final Object tailLock = new Object();

    // Head is always a dummy node; guarded by headLock.
    private Node<T> head;
    // Guarded by tailLock.
    private Node<T> tail;

    // Number of consumers currently blocked/about to block in dequeue.
    // Modified only while holding headLock; volatile so producers can read it.
    private volatile int waitingConsumers = 0;

    public ConcurrentQueue() {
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
            tail.next = node; // volatile write publishes the node and its value
            tail = node;
        }
        // Wake blocked consumers if any exist. The volatile write to next
        // followed by the volatile read of waitingConsumers pairs with the
        // consumer's increment followed by its read of next, so no wakeup is lost.
        if (waitingConsumers > 0) {
            synchronized (headLock) {
                headLock.notifyAll();
            }
        }
    }

    // Blocks while the queue is empty.
    public T dequeue() throws InterruptedException {
        synchronized (headLock) {
            waitingConsumers++;
            try {
                while (head.next == null) {
                    headLock.wait();
                }
            } finally {
                waitingConsumers--;
            }
            return removeFirst();
        }
    }

    // Non-blocking: returns null if the queue is empty.
    public T poll() {
        synchronized (headLock) {
            if (head.next == null) {
                return null;
            }
            return removeFirst();
        }
    }

    // Returns the first element without removing it, or null if empty.
    public T peek() {
        synchronized (headLock) {
            Node<T> first = head.next;
            return first == null ? null : first.value;
        }
    }

    public boolean isEmpty() {
        synchronized (headLock) {
            return head.next == null;
        }
    }

    // Must be called holding headLock with head.next != null.
    private T removeFirst() {
        Node<T> first = head.next;
        T v = first.value;
        first.value = null; // first becomes the new dummy
        head = first;
        return v;
    }
}
