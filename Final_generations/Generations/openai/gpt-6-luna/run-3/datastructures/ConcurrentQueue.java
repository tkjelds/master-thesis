@ConcurrentQueue.ThreadSafe
public class ConcurrentQueue<E> {
    @interface ThreadSafe {}

    private static final class Node<T> {
        final T value;
        volatile Node<T> next;

        Node(T value) {
            this.value = value;
        }
    }

    private final Object headLock = new Object();
    private final Object tailLock = new Object();

    // head and tail refer to the current dummy node when the queue is empty.
    private Node<E> head;
    private Node<E> tail;

    public ConcurrentQueue() {
        Node<E> dummy = new Node<>(null);
        head = dummy;
        tail = dummy;
    }

    /**
     * Adds a non-null element to the queue.
     */
    public void enqueue(E element) {
        offer(element);
    }

    /**
     * Adds a non-null element to the queue and returns true.
     */
    public boolean offer(E element) {
        if (element == null) {
            throw new IllegalArgumentException("Queue elements cannot be null");
        }

        Node<E> node = new Node<>(element);
        synchronized (tailLock) {
            tail.next = node;
            tail = node;
        }
        return true;
    }

    /**
     * Removes and returns the front element, or null if the queue is empty.
     */
    public E dequeue() {
        synchronized (headLock) {
            Node<E> first = head.next;
            if (first == null) {
                return null;
            }

            E value = first.value;
            head = first;
            return value;
        }
    }

    /**
     * Removes and returns the front element, or null if the queue is empty.
     */
    public E poll() {
        return dequeue();
    }

    /**
     * Returns the front element without removing it, or null if the queue is empty.
     */
    public E peek() {
        synchronized (headLock) {
            Node<E> first = head.next;
            return first == null ? null : first.value;
        }
    }

    /**
     * Returns whether the queue is empty.
     */
    public boolean isEmpty() {
        synchronized (headLock) {
            return head.next == null;
        }
    }

    /**
     * Returns a consistent snapshot of the number of elements in the queue.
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
