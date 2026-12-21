@ConcurrentQueue.ThreadSafe
public final class ConcurrentQueue<E> {
    @interface ThreadSafe {}

    private static final class Node<T> {
        final T value;
        Node<T> next;

        Node(T value) {
            this.value = value;
        }
    }

    private final Object headLock = new Object();
    private final Object tailLock = new Object();
    private Node<E> head;
    private Node<E> tail;

    public ConcurrentQueue() {
        Node<E> sentinel = new Node<>(null);
        head = sentinel;
        tail = sentinel;
    }

    public boolean offer(E value) {
        if (value == null) {
            throw new NullPointerException("Queue elements cannot be null");
        }

        Node<E> node = new Node<>(value);
        synchronized (tailLock) {
            tail.next = node;
            tail = node;
        }
        return true;
    }

    public E poll() {
        synchronized (headLock) {
            Node<E> next = head.next;
            if (next == null) {
                return null;
            }

            E value = next.value;
            head = next;
            return value;
        }
    }

    public E peek() {
        synchronized (headLock) {
            Node<E> next = head.next;
            return next == null ? null : next.value;
        }
    }

    public boolean isEmpty() {
        synchronized (headLock) {
            synchronized (tailLock) {
                return head.next == null;
            }
        }
    }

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

    public void enqueue(E value) {
        offer(value);
    }

    public E dequeue() {
        return poll();
    }
}
