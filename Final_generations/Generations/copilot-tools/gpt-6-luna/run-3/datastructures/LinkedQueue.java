@LinkedQueue.ThreadSafe
public final class LinkedQueue<E> {
    @interface ThreadSafe {}

    private static final class Node<E> {
        final E item;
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
        Node<E> sentinel = new Node<E>(null);
        head = sentinel;
        tail = sentinel;
    }

    public void enqueue(E item) {
        if (item == null) {
            throw new NullPointerException("item");
        }

        Node<E> node = new Node<E>(item);
        synchronized (tailLock) {
            tail.next = node;
            tail = node;
        }
    }

    public E dequeue() {
        synchronized (headLock) {
            Node<E> next = head.next;
            if (next == null) {
                return null;
            }

            E item = next.item;
            head = next;
            return item;
        }
    }

    public boolean offer(E item) {
        enqueue(item);
        return true;
    }

    public E poll() {
        return dequeue();
    }

    public E peek() {
        synchronized (headLock) {
            Node<E> next = head.next;
            return next == null ? null : next.item;
        }
    }

    public boolean isEmpty() {
        synchronized (headLock) {
            return head.next == null;
        }
    }
}
