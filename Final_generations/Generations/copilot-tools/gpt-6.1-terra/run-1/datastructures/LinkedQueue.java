/**
 * Unbounded FIFO queue. Null elements are not permitted.
 * poll and dequeue return null when empty; take waits for an element.
 * size and toArray take O(n) time and observe a consistent snapshot.
 */
@LinkedQueue.ThreadSafe
public class LinkedQueue<E> {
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
    private Node<E> head = new Node<E>(null);
    private Node<E> tail = head;

    public boolean offer(E item) {
        if (item == null) {
            throw new NullPointerException("item");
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

    public void enqueue(E item) {
        offer(item);
    }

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

    public int size() {
        synchronized (headLock) {
            synchronized (tailLock) {
                int count = 0;
                for (Node<E> node = head.next; node != null; node = node.next) {
                    if (count == Integer.MAX_VALUE) {
                        return count;
                    }
                    count++;
                }
                return count;
            }
        }
    }

    public Object[] toArray() {
        synchronized (headLock) {
            synchronized (tailLock) {
                int count = 0;
                for (Node<E> node = head.next; node != null; node = node.next) {
                    if (count == Integer.MAX_VALUE) {
                        throw new IllegalStateException("Queue too large for an array");
                    }
                    count++;
                }
                Object[] result = new Object[count];
                int index = 0;
                for (Node<E> node = head.next; node != null; node = node.next) {
                    result[index++] = node.item;
                }
                return result;
            }
        }
    }
}
