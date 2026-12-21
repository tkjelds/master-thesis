@LinkedQueue.ThreadSafe
public final class LinkedQueue<E> {
    @interface ThreadSafe {}

    private static final class Node<E> {
        final E value;
        volatile Node<E> next;

        Node(E value) {
            this.value = value;
        }
    }

    private final Object headLock = new Object();
    private final Object tailLock = new Object();
    private Node<E> head;
    private Node<E> tail;

    public LinkedQueue() {
        Node<E> sentinel = new Node<>(null);
        head = sentinel;
        tail = sentinel;
    }

    public void enqueue(E value) {
        if (value == null) {
            throw new NullPointerException("null values are not supported");
        }

        Node<E> node = new Node<>(value);
        synchronized (tailLock) {
            tail.next = node;
            tail = node;
        }
    }

    /**
     * Removes and returns the front element, or returns null if the queue is empty.
     */
    public E dequeue() {
        synchronized (headLock) {
            Node<E> next = head.next;
            if (next == null) {
                return null;
            }
            head = next;
            return next.value;
        }
    }

    /**
     * Returns the front element without removing it, or null if the queue is empty.
     */
    public E peek() {
        synchronized (headLock) {
            Node<E> next = head.next;
            return next == null ? null : next.value;
        }
    }

    public boolean isEmpty() {
        synchronized (headLock) {
            return head.next == null;
        }
    }

    /**
     * Returns an exact snapshot of the queue size.
     */
    public int size() {
        synchronized (headLock) {
            synchronized (tailLock) {
                int count = 0;
                for (Node<E> node = head.next; node != null; node = node.next) {
                    count++;
                }
                return count;
            }
        }
    }
}
