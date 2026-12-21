@LinkedQueue.ThreadSafe
public class LinkedQueue<E> {
    @interface ThreadSafe {}

    private static final class Node<T> {
        T item;
        volatile Node<T> next;

        Node(T item) {
            this.item = item;
        }
    }

    private final Object headLock = new Object();
    private final Object tailLock = new Object();

    // Head is a dummy node. Each field is protected by its corresponding lock.
    private Node<E> head;
    private Node<E> tail;
    private long enqueued;
    private long dequeued;

    // Modified under headLock; volatile so producers can avoid unnecessary locking.
    private volatile int waitingConsumers;

    public LinkedQueue() {
        Node<E> dummy = new Node<E>(null);
        head = dummy;
        tail = dummy;
    }

    // The queue is unbounded and does not accept null elements.
    public void enqueue(E item) {
        offer(item);
    }

    public boolean offer(E item) {
        if (item == null) {
            throw new NullPointerException("item");
        }

        Node<E> node = new Node<E>(item);
        synchronized (tailLock) {
            tail.next = node;
            tail = node;
            enqueued++;
        }

        if (waitingConsumers != 0) {
            synchronized (headLock) {
                headLock.notifyAll();
            }
        }
        return true;
    }

    // Returns null immediately when the queue is empty.
    public E dequeue() {
        return poll();
    }

    public E poll() {
        synchronized (headLock) {
            if (head.next == null) {
                return null;
            }
            return unlinkFirst();
        }
    }

    public E peek() {
        synchronized (headLock) {
            Node<E> first = head.next;
            return first == null ? null : first.item;
        }
    }

    public boolean isEmpty() {
        synchronized (headLock) {
            return head.next == null;
        }
    }

    // Waits until an element is available or the calling thread is interrupted.
    public E take() throws InterruptedException {
        synchronized (headLock) {
            while (head.next == null) {
                waitingConsumers++;
                try {
                    // Recheck after publishing the waiter to avoid a lost signal.
                    while (head.next == null) {
                        headLock.wait();
                    }
                } finally {
                    waitingConsumers--;
                }
            }
            return unlinkFirst();
        }
    }

    // Returns Integer.MAX_VALUE if the queue contains more elements than fit in an int.
    public int size() {
        synchronized (headLock) {
            synchronized (tailLock) {
                long count = enqueued - dequeued;
                return count > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) count;
            }
        }
    }

    public void clear() {
        synchronized (headLock) {
            synchronized (tailLock) {
                Node<E> dummy = new Node<E>(null);
                head = dummy;
                tail = dummy;
                enqueued = 0;
                dequeued = 0;
            }
        }
    }

    // Caller holds headLock and has verified that a first node exists.
    private E unlinkFirst() {
        Node<E> first = head.next;
        E item = first.item;
        first.item = null;
        head = first;
        dequeued++;
        return item;
    }
}
