@LinkedDeque.ThreadSafe
public class LinkedDeque<E> {
    @interface ThreadSafe {}

    private static final class Node<E> {
        E item;
        Node<E> prev, next;

        Node(E item) { this.item = item; }
    }

    private Node<E> head, tail;
    private int size;

    public synchronized void addFirst(E item) {
        Node<E> newNode = new Node<>(item);
        if (head == null) {
            head = tail = newNode;
        } else {
            newNode.next = head;
            head.prev = newNode;
            head = newNode;
        }
        size++;
    }

    public synchronized E removeFirst() {
        if (head == null) throw new IllegalStateException("Deque is empty");
        E item = head.item;
        Node<E> next = head.next;
        if (next == null) {
            head = tail = null;
        } else {
            next.prev = null;
            head = next;
        }
        size--;
        return item;
    }

    public synchronized E peekFirst() {
        if (head == null) throw new IllegalStateException("Deque is empty");
        return head.item;
    }

    public synchronized void addLast(E item) {
        Node<E> newNode = new Node<>(item);
        if (tail == null) {
            head = tail = newNode;
        } else {
            newNode.prev = tail;
            tail.next = newNode;
            tail = newNode;
        }
        size++;
    }

    public synchronized E removeLast() {
        if (tail == null) throw new IllegalStateException("Deque is empty");
        E item = tail.item;
        Node<E> prev = tail.prev;
        if (prev == null) {
            head = tail = null;
        } else {
            prev.next = null;
            tail = prev;
        }
        size--;
        return item;
    }

    public synchronized E peekLast() {
        if (tail == null) throw new IllegalStateException("Deque is empty");
        return tail.item;
    }

    public synchronized int size() {
        return size;
    }
}
