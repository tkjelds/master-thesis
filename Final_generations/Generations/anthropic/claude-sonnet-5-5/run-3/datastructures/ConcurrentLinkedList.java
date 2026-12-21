@ConcurrentLinkedList.ThreadSafe
public class ConcurrentLinkedList<T> {
    @interface ThreadSafe {}


    // Each node is its own monitor. The "next" and "marked" fields are volatile so
    // traversals can run without locks (optimistic traversal, lazy removal).
    private static final class Node<T> {
        final T value;
        volatile Node<T> next;
        volatile boolean marked; // logically removed

        Node(T value) {
            this.value = value;
        }
    }

    // Sentinel head: never removed, never marked, holds no value.
    private final Node<T> head = new Node<T>(null);

    public ConcurrentLinkedList() {
    }

    // Inserts the value at the front of the list.
    public void addFirst(T value) {
        if (value == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        Node<T> n = new Node<T>(value);
        synchronized (head) {
            n.next = head.next;
            head.next = n;
        }
    }

    // Appends the value at the end of the list.
    public void addLast(T value) {
        if (value == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        Node<T> n = new Node<T>(value);
        while (true) {
            Node<T> pred = head;
            Node<T> curr = pred.next;
            while (curr != null) {
                pred = curr;
                curr = curr.next;
            }
            synchronized (pred) {
                if (!pred.marked && pred.next == null) {
                    pred.next = n;
                    return;
                }
            }
            // validation failed, retry
        }
    }

    // Removes the first occurrence of the value. Returns true if removed.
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
                        return true;
                    }
                }
            }
            // validation failed, retry
        }
    }

    // Removes and returns the first element, or null if the list is empty (non-blocking policy).
    public T removeFirst() {
        synchronized (head) {
            Node<T> curr = head.next;
            if (curr == null) {
                return null;
            }
            synchronized (curr) {
                curr.marked = true;
                head.next = curr.next;
                return curr.value;
            }
        }
    }

    // Returns the first element without removing it, or null if empty.
    public T peekFirst() {
        Node<T> curr = head.next;
        while (curr != null && curr.marked) {
            curr = curr.next;
        }
        return curr == null ? null : curr.value;
    }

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

    // Weakly consistent size computed by traversal.
    public int size() {
        int count = 0;
        Node<T> curr = head.next;
        while (curr != null) {
            if (!curr.marked) {
                count++;
            }
            curr = curr.next;
        }
        return count;
    }

    public boolean isEmpty() {
        return peekFirst() == null;
    }

    // Weakly consistent copy of the elements in list order.
    public Object[] toArray() {
        int n = size();
        Object[] arr = new Object[n + 16];
        int i = 0;
        Node<T> curr = head.next;
        while (curr != null) {
            if (!curr.marked) {
                if (i == arr.length) {
                    Object[] bigger = new Object[arr.length * 2];
                    for (int k = 0; k < arr.length; k++) {
                        bigger[k] = arr[k];
                    }
                    arr = bigger;
                }
                arr[i++] = curr.value;
            }
            curr = curr.next;
        }
        Object[] result = new Object[i];
        for (int k = 0; k < i; k++) {
            result[k] = arr[k];
        }
        return result;
    }
}
