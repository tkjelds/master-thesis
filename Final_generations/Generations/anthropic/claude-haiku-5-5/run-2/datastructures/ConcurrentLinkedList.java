import java.util.Objects;

/**
 * Thread-safe singly linked list using hand-over-hand (lock coupling) locking.
 *
 * Locking design:
 * - Each node has its own monitor-based lock (a guarded boolean field, acquired with
 *   synchronized blocks plus wait/notifyAll). Traversals hold at most two node locks
 *   at a time and always acquire locks in list order (predecessor before successor),
 *   so no deadlock cycle can form.
 * - The size counter is guarded by a separate small monitor (sizeLock). It is only
 *   acquired while holding node locks (or alone) and never held while acquiring a
 *   node lock, which keeps the lock order acyclic.
 * - Operations on different parts of the list proceed in parallel; there is no
 *   list-wide lock.
 *
 * Policy:
 * - The list is unbounded, so add operations never block.
 * - null elements are rejected with NullPointerException.
 * - takeFirst() blocks (wait/notifyAll, guarded by a while loop) until an element is available.
 * - pollFirst() never blocks; it returns null if the list is empty.
 * - get(index) throws IndexOutOfBoundsException for an invalid index.
 * - Read operations (contains, get, size) are weakly consistent with respect to
 *   concurrent modifications; no global snapshot is provided.
 * - Blocking waits are uninterruptible: an interrupt during a wait is recorded and
 *   the interrupt status is restored before returning.
 */
@ConcurrentLinkedList.ThreadSafe
public class ConcurrentLinkedList<T> {
    @interface ThreadSafe {}


    private static final class Node<T> {
        final T item;
        Node<T> next;
        boolean locked;

        Node(T item) {
            this.item = item;
        }
    }

    private final Node<T> head = new Node<>(null); // sentinel
    private final Object sizeLock = new Object();
    private int size; // guarded by sizeLock

    public ConcurrentLinkedList() {
    }

    // ---------------------------------------------------------------- lock helpers

    private static void lockNode(Node<?> n) {
        boolean interrupted = false;
        synchronized (n) {
            while (n.locked) {
                try {
                    n.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            n.locked = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static void unlockNode(Node<?> n) {
        synchronized (n) {
            n.locked = false;
            n.notifyAll();
        }
    }

    private void adjustSize(int delta) {
        synchronized (sizeLock) {
            size += delta;
            if (delta > 0) {
                sizeLock.notifyAll();
            }
        }
    }

    private static void checkNotNull(Object item) {
        if (item == null) {
            throw new NullPointerException("null elements are not permitted");
        }
    }

    // ---------------------------------------------------------------- public API

    /** Inserts the element at the front of the list. Never blocks for capacity. */
    public void addFirst(T item) {
        checkNotNull(item);
        Node<T> node = new Node<>(item);
        lockNode(head);
        try {
            node.next = head.next;
            head.next = node;
            adjustSize(1);
        } finally {
            unlockNode(head);
        }
    }

    /** Appends the element at the end of the list. Never blocks for capacity. */
    public void addLast(T item) {
        checkNotNull(item);
        Node<T> node = new Node<>(item);
        Node<T> pred = head;
        lockNode(pred);
        try {
            Node<T> cur = pred.next;
            while (cur != null) {
                lockNode(cur);
                unlockNode(pred);
                pred = cur;
                cur = pred.next;
            }
            pred.next = node;
            adjustSize(1);
        } finally {
            unlockNode(pred);
        }
    }

    /**
     * Removes and returns the first element without blocking.
     * Returns null if the list is empty.
     */
    public T pollFirst() {
        lockNode(head);
        try {
            Node<T> first = head.next;
            if (first == null) {
                return null;
            }
            lockNode(first);
            try {
                head.next = first.next;
                adjustSize(-1);
                return first.item;
            } finally {
                unlockNode(first);
            }
        } finally {
            unlockNode(head);
        }
    }

    /**
     * Removes and returns the first element, blocking while the list is empty.
     * Waits are guarded by a while loop and released by adders via notifyAll.
     */
    public T takeFirst() {
        boolean interrupted = false;
        try {
            while (true) {
                T item = pollFirst();
                if (item != null) {
                    return item;
                }
                synchronized (sizeLock) {
                    while (size == 0) {
                        try {
                            sizeLock.wait();
                        } catch (InterruptedException e) {
                            interrupted = true;
                        }
                    }
                }
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /**
     * Removes the first occurrence of the specified element (by equals).
     * Returns true if an element was removed.
     */
    public boolean remove(Object o) {
        if (o == null) {
            return false;
        }
        Node<T> pred = head;
        lockNode(pred);
        try {
            Node<T> cur = pred.next;
            while (cur != null) {
                lockNode(cur);
                if (o.equals(cur.item)) {
                    pred.next = cur.next;
                    adjustSize(-1);
                    unlockNode(cur);
                    return true;
                }
                unlockNode(pred);
                pred = cur;
                cur = pred.next;
            }
            return false;
        } finally {
            unlockNode(pred);
        }
    }

    /** Returns true if the list contains an element equal to o. */
    public boolean contains(Object o) {
        if (o == null) {
            return false;
        }
        Node<T> pred = head;
        lockNode(pred);
        try {
            Node<T> cur = pred.next;
            while (cur != null) {
                lockNode(cur);
                if (o.equals(cur.item)) {
                    unlockNode(cur);
                    return true;
                }
                unlockNode(pred);
                pred = cur;
                cur = pred.next;
            }
            return false;
        } finally {
            unlockNode(pred);
        }
    }

    /**
     * Returns the element at the given zero-based index.
     * Throws IndexOutOfBoundsException if the index is invalid.
     */
    public T get(int index) {
        if (index < 0) {
            throw new IndexOutOfBoundsException("index: " + index);
        }
        Node<T> pred = head;
        lockNode(pred);
        try {
            Node<T> cur = pred.next;
            int i = 0;
            while (cur != null && i < index) {
                lockNode(cur);
                unlockNode(pred);
                pred = cur;
                cur = pred.next;
                i++;
            }
            if (cur == null) {
                throw new IndexOutOfBoundsException("index: " + index);
            }
            return cur.item; // item is final and set at construction
        } finally {
            unlockNode(pred);
        }
    }

    /** Returns the number of elements currently in the list. */
    public int size() {
        synchronized (sizeLock) {
            return size;
        }
    }

    /** Returns true if the list is currently empty. */
    public boolean isEmpty() {
        lockNode(head);
        try {
            return head.next == null;
        } finally {
            unlockNode(head);
        }
    }
}
