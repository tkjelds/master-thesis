@ConcurrentQueue.ThreadSafe
public class ConcurrentQueue<E> {
    @interface ThreadSafe {}

    private static final class Node<T> {
        T value;
        volatile Node<T> next;

        Node(T value) {
            this.value = value;
        }
    }

    private final Object headLock = new Object();
    private final Object tailLock = new Object();

    // Accessed under headLock and tailLock, respectively.
    private Node<E> head;
    private Node<E> tail;

    public ConcurrentQueue() {
        Node<E> dummy = new Node<E>(null);
        head = dummy;
        tail = dummy;
    }

    // Null elements are not permitted. The queue is otherwise unbounded.
    public void enqueue(E element) {
        if (element == null) {
            throw new NullPointerException("element");
        }

        Node<E> node = new Node<E>(element);
        synchronized (tailLock) {
            tail.next = node;
            tail = node;
        }
    }

    public boolean offer(E element) {
        enqueue(element);
        return true;
    }

    // Returns null immediately if the queue is empty.
    public E dequeue() {
        synchronized (headLock) {
            Node<E> first = head.next;
            if (first == null) {
                return null;
            }

            E result = first.value;
            first.value = null;
            head = first;
            return result;
        }
    }

    public E poll() {
        return dequeue();
    }

    // Returns null immediately if the queue is empty.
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
}
