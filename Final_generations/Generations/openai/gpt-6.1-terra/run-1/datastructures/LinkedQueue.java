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
    private final Object available = new Object();

    // Head is a dummy node; its successor is the first queue element.
    private Node<E> head;
    private Node<E> tail;

    public LinkedQueue() {
        Node<E> dummy = new Node<E>(null);
        head = dummy;
        tail = dummy;
    }

    // Null elements are not permitted. This queue is unbounded.
    public boolean offer(E item) {
        if (item == null) {
            throw new NullPointerException();
        }

        Node<E> node = new Node<E>(item);
        synchronized (tailLock) {
            tail.next = node;
            tail = node;
        }

        synchronized (available) {
            available.notifyAll();
        }
        return true;
    }

    public boolean add(E item) {
        return offer(item);
    }

    public void enqueue(E item) {
        offer(item);
    }

    public void put(E item) {
        offer(item);
    }

    // Returns null when the queue is empty.
    public E poll() {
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

    public E dequeue() {
        return poll();
    }

    // Waits until an element is available or the thread is interrupted.
    public E take() throws InterruptedException {
        synchronized (available) {
            E item;
            while ((item = poll()) == null) {
                available.wait();
            }
            return item;
        }
    }

    // Returns null when the queue is empty.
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

    // Returns a consistent count, saturated at the maximum int value.
    public int size() {
        synchronized (headLock) {
            synchronized (tailLock) {
                int count = 0;
                Node<E> node = head.next;
                while (node != null) {
                    if (count == 2147483647) {
                        return count;
                    }
                    count++;
                    node = node.next;
                }
                return count;
            }
        }
    }

    public void clear() {
        synchronized (headLock) {
            synchronized (tailLock) {
                head = tail;
                head.item = null;
            }
        }
    }
}
