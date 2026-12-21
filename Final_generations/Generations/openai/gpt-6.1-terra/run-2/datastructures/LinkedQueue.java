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

    // Head is a sentinel; the first element, if any, is head.next.
    private Node<E> head;
    private Node<E> tail;

    public LinkedQueue() {
        Node<E> sentinel = new Node<E>(null);
        head = sentinel;
        tail = sentinel;
    }

    // The queue is unbounded. Null elements are not permitted.
    public boolean offer(E item) {
        if (item == null) {
            throw new NullPointerException();
        }

        Node<E> node = new Node<E>(item);
        synchronized (tailLock) {
            tail.next = node;
            tail = node;
        }

        synchronized (headLock) {
            headLock.notifyAll();
        }
        return true;
    }

    public boolean add(E item) {
        return offer(item);
    }

    public void enqueue(E item) {
        offer(item);
    }

    public void put(E item) throws InterruptedException {
        offer(item);
    }

    // Returns null immediately if the queue is empty.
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
        synchronized (headLock) {
            while (head.next == null) {
                headLock.wait();
            }

            Node<E> first = head.next;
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

    // Returns an exact snapshot size, saturated at Integer.MAX_VALUE.
    // This operation takes O(n) time and temporarily excludes mutations.
    public int size() {
        synchronized (tailLock) {
            synchronized (headLock) {
                int count = 0;
                Node<E> node = head.next;
                while (node != null) {
                    if (count == Integer.MAX_VALUE) {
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
        synchronized (tailLock) {
            synchronized (headLock) {
                tail.item = null;
                head = tail;
            }
        }
    }
}
