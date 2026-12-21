@ConcurrentLinkedList.ThreadSafe
public class ConcurrentLinkedList<T> {
    @interface ThreadSafe {}


    private static final class Node<T> {
        final T value;
        volatile Node<T> next;
        volatile boolean marked; // logically deleted

        Node(T value, Node<T> next) {
            this.value = value;
            this.next = next;
        }
    }

    // Sentinel head; never removed, never marked.
    private final Node<T> head = new Node<T>(null, null);

    private final Object sizeLock = new Object();
    private int size = 0;

    public ConcurrentLinkedList() {
    }

    private void changeSize(int delta) {
        synchronized (sizeLock) {
            size += delta;
        }
    }

    /** Appends value at the end of the list. */
    public void add(T value) {
        addLast(value);
    }

    /** Inserts value at the front of the list. */
    public void addFirst(T value) {
        if (value == null) {
            throw new NullPointerException();
        }
        synchronized (head) {
            Node<T> n = new Node<T>(value, head.next);
            head.next = n;
            changeSize(1);
        }
    }

    /** Appends value at the end of the list. */
    public void addLast(T value) {
        if (value == null) {
            throw new NullPointerException();
        }
        while (true) {
            Node<T> pred = head;
            Node<T> curr = pred.next;
            while (curr != null) {
                pred = curr;
                curr = curr.next;
            }
            synchronized (pred) {
                if (!pred.marked && pred.next == null) {
                    pred.next = new Node<T>(value, null);
                    changeSize(1);
                    return;
                }
            }
            // validation failed; retry
        }
    }

    /** Removes the first occurrence of value. Returns true if removed. */
    public boolean remove(Object value) {
        if (value == null) {
            return false;
        }
        while (true) {
            Node<T> pred = head;
            Node<T> curr = pred.next;
            while (curr != null && (curr.marked || !value.equals(curr.value))) {
                pred = curr;
                curr = curr.next;
            }
            if (curr == null) {
                return false;
            }
            synchronized (pred) {
                synchronized (curr) {
                    if (!pred.marked && !curr.marked && pred.next == curr) {
                        curr.marked = true;
                        pred.next = curr.next;
                        changeSize(-1);
                        return true;
                    }
                }
            }
            // validation failed; retry
        }
    }

    /**
     * Removes and returns the first element, or null if the list is empty
     * (non-blocking policy).
     */
    public T removeFirst() {
        synchronized (head) {
            Node<T> first = head.next;
            if (first == null) {
                return null;
            }
            synchronized (first) {
                first.marked = true;
                head.next = first.next;
                changeSize(-1);
                return first.value;
            }
        }
    }

    /** Returns the first element without removing it, or null if empty. */
    public T peekFirst() {
        Node<T> curr = head.next;
        while (curr != null && curr.marked) {
            curr = curr.next;
        }
        return curr == null ? null : curr.value;
    }

    /** Wait-free membership test. */
    public boolean contains(Object value) {
        if (value == null) {
            return false;
        }
        Node<T> curr = head.next;
        while (curr != null) {
            if (!curr.marked && value.equals(curr.value)) {
                return true;
            }
            curr = curr.next;
        }
        return false;
    }

    public int size() {
        synchronized (sizeLock) {
            return size;
        }
    }

    public boolean isEmpty() {
        return peekFirst() == null;
    }

    /** Weakly consistent copy of the elements in list order. */
    public Object[] toArray() {
        int cap = Math.max(size(), 8);
        Object[] arr = new Object[cap];
        int count = 0;
        Node<T> curr = head.next;
        while (curr != null) {
            if (!curr.marked) {
                if (count == arr.length) {
                    Object[] bigger = new Object[arr.length * 2];
                    for (int i = 0; i < count; i++) {
                        bigger[i] = arr[i];
                    }
                    arr = bigger;
                }
                arr[count++] = curr.value;
            }
            curr = curr.next;
        }
        Object[] result = new Object[count];
        for (int i = 0; i < count; i++) {
            result[i] = arr[i];
        }
        return result;
    }
}
