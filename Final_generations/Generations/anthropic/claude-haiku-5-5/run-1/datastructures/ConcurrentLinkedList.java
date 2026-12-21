@ConcurrentLinkedList.ThreadSafe
public class ConcurrentLinkedList<T> {
    @interface ThreadSafe {}


    /*
     * Design overview
     * ----------------
     * A singly linked list with a sentinel head node. Every node (including the
     * sentinel) owns a per-node lock implemented with its intrinsic monitor and a
     * guarded boolean flag. Traversals use hand-over-hand (lock-coupling) locking:
     * a thread acquires the successor's lock before releasing the predecessor's
     * lock. Locks are always acquired in list order (head -> tail), so no cycles
     * and therefore no deadlocks are possible. Operations on different parts of
     * the list proceed in parallel; there is no list-wide lock.
     *
     * The element count is guarded by a small separate monitor (countLock). It is
     * updated while the relevant node locks are held, so the count always agrees
     * with the list at each commit point. Lock order is always node locks ->
     * countLock, and countLock is never held while acquiring a node lock.
     *
     * Blocking policy:
     *   - takeFirst() / takeLast() block (wait/notifyAll, guarded by while loops)
     *     until the list is non-empty, and throw InterruptedException if interrupted.
     *   - pollFirst() / pollLast() never block; they return null when the list is empty.
     *   - Null elements are rejected with NullPointerException.
     *   - get(index) throws IndexOutOfBoundsException for an invalid index.
     *
     * Snapshot policy:
     *   - toArray() holds every node lock from head to tail while copying, so the
     *     returned array is an atomic snapshot of the list.
     */

    private static final class Node<E> {
        final E item;
        Node<E> next;
        boolean locked; // guarded by this node's monitor

        Node(E item) {
            this.item = item;
        }
    }

    private final Node<T> head = new Node<T>(null); // sentinel, never holds an element
    private final Object countLock = new Object();
    private int count; // guarded by countLock

    public ConcurrentLinkedList() {
    }

    // ---------------------------------------------------------------- node locks

    private static <E> void lockNode(Node<E> n) {
        boolean interrupted = false;
        synchronized (n) {
            while (n.locked) {
                try {
                    n.wait();
                } catch (InterruptedException e) {
                    interrupted = true; // keep waiting for the lock; restore flag later
                }
            }
            n.locked = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static <E> void unlockNode(Node<E> n) {
        synchronized (n) {
            n.locked = false;
            n.notifyAll();
        }
    }

    // ---------------------------------------------------------------- count helpers

    private void adjustCount(int delta) {
        synchronized (countLock) {
            count += delta;
            if (delta > 0) {
                countLock.notifyAll();
            }
        }
    }

    private void waitUntilNonEmpty() throws InterruptedException {
        synchronized (countLock) {
            while (count == 0) {
                countLock.wait();
            }
        }
    }

    // ---------------------------------------------------------------- public API

    public int size() {
        synchronized (countLock) {
            return count;
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public void addFirst(T e) {
        if (e == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        lockNode(head);
        Node<T> n = new Node<T>(e);
        n.next = head.next;
        head.next = n;
        adjustCount(1);
        unlockNode(head);
    }

    public void addLast(T e) {
        if (e == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        Node<T> prev = head;
        lockNode(prev);
        Node<T> cur = prev.next;
        while (cur != null) {
            lockNode(cur);
            unlockNode(prev);
            prev = cur;
            cur = cur.next;
        }
        // prev is the last node and is locked
        prev.next = new Node<T>(e);
        adjustCount(1);
        unlockNode(prev);
    }

    public void add(T e) {
        addLast(e);
    }

    public T pollFirst() {
        return removeFirstIfPresent();
    }

    public T pollLast() {
        return removeLastIfPresent();
    }

    public T takeFirst() throws InterruptedException {
        while (true) {
            T item = removeFirstIfPresent();
            if (item != null) {
                return item;
            }
            waitUntilNonEmpty();
        }
    }

    public T takeLast() throws InterruptedException {
        while (true) {
            T item = removeLastIfPresent();
            if (item != null) {
                return item;
            }
            waitUntilNonEmpty();
        }
    }

    public T get(int index) {
        if (index < 0) {
            throw new IndexOutOfBoundsException("index: " + index);
        }
        Node<T> prev = head;
        lockNode(prev);
        Node<T> cur = prev.next;
        int i = 0;
        while (cur != null) {
            lockNode(cur);
            unlockNode(prev);
            if (i == index) {
                T value = cur.item;
                unlockNode(cur);
                return value;
            }
            prev = cur;
            cur = cur.next;
            i++;
        }
        unlockNode(prev);
        throw new IndexOutOfBoundsException("index: " + index + ", size: " + i);
    }

    public boolean contains(Object o) {
        if (o == null) {
            return false;
        }
        Node<T> prev = head;
        lockNode(prev);
        Node<T> cur = prev.next;
        while (cur != null) {
            lockNode(cur);
            unlockNode(prev);
            if (cur.item.equals(o)) {
                unlockNode(cur);
                return true;
            }
            prev = cur;
            cur = cur.next;
        }
        unlockNode(prev);
        return false;
    }

    public boolean remove(Object o) {
        if (o == null) {
            return false;
        }
        Node<T> prev = head;
        lockNode(prev);
        Node<T> cur = prev.next;
        while (cur != null) {
            lockNode(cur);
            if (cur.item.equals(o)) {
                prev.next = cur.next;
                adjustCount(-1);
                unlockNode(cur);
                unlockNode(prev);
                return true;
            }
            unlockNode(prev);
            prev = cur;
            cur = cur.next;
        }
        unlockNode(prev);
        return false;
    }

    /**
     * Returns an atomic snapshot of the elements in list order. All node locks
     * from head to tail are held while the snapshot is taken.
     */
    public Object[] toArray() {
        lockNode(head);
        int n = 0;
        Node<T> cur = head.next;
        while (cur != null) {
            lockNode(cur);
            n++;
            cur = cur.next;
        }
        Object[] result = new Object[n];
        int i = 0;
        // Every node from head onward is still locked by this thread here.
        cur = head.next;
        unlockNode(head);
        while (cur != null) {
            result[i++] = cur.item;
            Node<T> next = cur.next;
            unlockNode(cur);
            cur = next;
        }
        return result;
    }

    // ---------------------------------------------------------------- internals

    private T removeFirstIfPresent() {
        lockNode(head);
        Node<T> n = head.next;
        if (n == null) {
            unlockNode(head);
            return null;
        }
        lockNode(n);
        head.next = n.next;
        adjustCount(-1);
        T item = n.item;
        unlockNode(n);
        unlockNode(head);
        return item;
    }

    private T removeLastIfPresent() {
        Node<T> prev = head;
        lockNode(prev);
        Node<T> cur = prev.next;
        if (cur == null) {
            unlockNode(prev);
            return null;
        }
        lockNode(cur);
        // Invariant: prev and cur are both locked, and prev.next == cur.
        while (cur.next != null) {
            Node<T> nxt = cur.next;
            lockNode(nxt);
            unlockNode(prev);
            prev = cur;
            cur = nxt;
        }
        prev.next = null;
        adjustCount(-1);
        T item = cur.item;
        unlockNode(cur);
        unlockNode(prev);
        return item;
    }
}
