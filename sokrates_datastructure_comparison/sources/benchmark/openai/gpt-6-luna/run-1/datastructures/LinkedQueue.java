@LinkedQueue.ThreadSafe
public class LinkedQueue<E> {
    @interface ThreadSafe {}

    private static final class Node<T> {
        final T item;
        volatile Node<T> next;

        Node(T item) {
            this.item = item;
        }
    }

    private final Object headLock = new Object();
    private final Object tailLock = new Object();

    private volatile Node<E> head;
    private volatile Node<E> tail;

    public LinkedQueue() {
        Node<E> dummy = new Node<E>(null);
        head = dummy;
        tail = dummy;
    }

    public void enqueue(E item) {
        if (item == null) {
            throw new NullPointerException("Queue elements must not be null");
        }

        Node<E> node = new Node<E>(item);
        synchronized (tailLock) {
            Node<E> last = tail;
            last.next = node;
            tail = node;
        }
    }

    public boolean offer(E item) {
        enqueue(item);
        return true;
    }

    /**
     * Removes and returns the first element, or returns null if the queue is empty.
     */
    public E dequeue() {
        synchronized (headLock) {
            Node<E> first = head.next;
            if (first == null) {
                return null;
            }

            head = first;
            return first.item;
        }
    }

    /**
     * Removes and returns the first element, or returns null if the queue is empty.
     */
    public E poll() {
        return dequeue();
    }

    /**
     * Returns the first element without removing it, or null if the queue is empty.
     */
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

    /**
     * Returns the number of elements present at a consistent instant.
     */
    public int size() {
        synchronized (headLock) {
            synchronized (tailLock) {
                int count = 0;
                Node<E> node = head.next;
                while (node != null) {
                    count++;
                    node = node.next;
                }
                return count;
            }
        }
    }

    /**
     * Removes all elements. Enqueues and dequeues may proceed independently
     * except while this operation establishes its empty state.
     */
    public void clear() {
        synchronized (headLock) {
            synchronized (tailLock) {
                Node<E> dummy = new Node<E>(null);
                head = dummy;
                tail = dummy;
            }
        }
    }
}
