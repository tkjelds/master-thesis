@LinkedQueue.ThreadSafe
public final class LinkedQueue<E> {
    @interface ThreadSafe {}

    private static final class Node<E> {
        E item;
        volatile Node<E> next;

        Node(E item) {
            this.item = item;
        }
    }

    private final Object headLock = new Object();
    private final Object tailLock = new Object();
    private Node<E> head;
    private Node<E> tail;

    public LinkedQueue() {
        Node<E> dummy = new Node<E>(null);
        head = dummy;
        tail = dummy;
    }

    public void enqueue(E item) {
        if (item == null) {
            throw new NullPointerException("Null elements are not supported");
        }

        Node<E> node = new Node<E>(item);
        synchronized (tailLock) {
            tail.next = node;
            tail = node;
        }
    }

    public E dequeue() {
        synchronized (headLock) {
            Node<E> first = head.next;
            if (first == null) {
                return null;
            }

            E item = first.item;
            first.item = null;
            head = first;
            return item;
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

    public boolean offer(E item) {
        enqueue(item);
        return true;
    }

    public E poll() {
        return dequeue();
    }
}
