@ConcurrentLinkedList.ThreadSafe
public class ConcurrentLinkedList<T> {
    @interface ThreadSafe {}


    private static final class Node<T> {
        final T item;
        volatile Node<T> next;
        volatile boolean marked; // logically removed

        Node(T item, Node<T> next) {
            this.item = item;
            this.next = next;
        }
    }

    private final Node<T> head;
    private final Node<T> tail;

    // Guards the element count and serves as the monitor for blocking takeFirst.
    // It is always acquired after any node locks and never held while acquiring node locks.
    private final Object countLock = new Object();
    private int count = 0;

    public ConcurrentLinkedList() {
        tail = new Node<T>(null, null);
        head = new Node<T>(null, tail);
    }

    private void incrementCount() {
        synchronized (countLock) {
            count++;
            countLock.notifyAll();
        }
    }

    private void decrementCount() {
        synchronized (countLock) {
            count--;
        }
    }

    /** Inserts element at the front of the list. */
    public void addFirst(T value) {
        if (value == null) throw new NullPointerException();
        synchronized (head) {
            Node<T> n = new Node<T>(value, head.next);
            head.next = n;
            incrementCount();
        }
    }

    /** Appends element at the end of the list. */
    public void addLast(T value) {
        if (value == null) throw new NullPointerException();
        while (true) {
            Node<T> pred = head;
            Node<T> curr = pred.next;
            while (curr != tail) {
                pred = curr;
                curr = curr.next;
            }
            synchronized (pred) {
                if (!pred.marked && pred.next == tail) {
                    pred.next = new Node<T>(value, tail);
                    incrementCount();
                    return;
                }
            }
            // validation failed, retry
        }
    }

    /** Same as addLast. */
    public void add(T value) {
        addLast(value);
    }

    /** Returns true if the list contains the value (wait-free traversal). */
    public boolean contains(T value) {
        if (value == null) return false;
        Node<T> curr = head.next;
        while (curr != tail) {
            if (!curr.marked && curr.item.equals(value)) {
                return true;
            }
            curr = curr.next;
        }
        return false;
    }

    /** Removes the first occurrence of value; returns true if removed. */
    public boolean remove(T value) {
        if (value == null) return false;
        while (true) {
            Node<T> pred = head;
            Node<T> curr = pred.next;
            while (curr != tail && (curr.marked || !curr.item.equals(value))) {
                pred = curr;
                curr = curr.next;
            }
            if (curr == tail) {
                return false;
            }
            synchronized (pred) {
                synchronized (curr) {
                    if (!pred.marked && !curr.marked && pred.next == curr) {
                        curr.marked = true;
                        pred.next = curr.next;
                        decrementCount();
                        return true;
                    }
                }
            }
            // validation failed, retry
        }
    }

    /** Removes and returns the first element, or null if the list is empty. */
    public T pollFirst() {
        synchronized (head) {
            Node<T> first = head.next;
            if (first == tail) {
                return null;
            }
            synchronized (first) {
                first.marked = true;
                head.next = first.next;
                decrementCount();
                return first.item;
            }
        }
    }

    /** Removes and returns the first element, blocking while the list is empty. */
    public T takeFirst() throws InterruptedException {
        while (true) {
            T v = pollFirst();
            if (v != null) {
                return v;
            }
            synchronized (countLock) {
                while (count == 0) {
                    countLock.wait();
                }
            }
        }
    }

    /** Returns the first element without removing it, or null if empty. */
    public T peekFirst() {
        while (true) {
            Node<T> first = head.next;
            if (first == tail) return null;
            if (!first.marked) return first.item;
        }
    }

    public int size() {
        synchronized (countLock) {
            return count;
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }
}
