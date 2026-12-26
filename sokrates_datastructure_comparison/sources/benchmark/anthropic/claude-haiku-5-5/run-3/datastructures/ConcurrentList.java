/**
 * ConcurrentList: a thread-safe, optionally bounded, indexed list.
 *
 * Concurrency design
 * - The list is a singly linked list with a sentinel head node.
 * - Each node has its own lock (a "locked" flag guarded by the node's monitor,
 *   using wait/notifyAll). Traversals use hand-over-hand (lock coupling): a thread
 *   holds at most two node locks at a time, always acquired in list order, so
 *   operations on different parts of the list can proceed in parallel and
 *   deadlock is impossible.
 * - Size bookkeeping uses a small separate monitor (sizeLock) that is only ever
 *   acquired while holding node locks or on its own, never the reverse, so it
 *   cannot participate in a lock-order cycle. It is held only for O(1) arithmetic
 *   and for waiting.
 *
 * Blocking / failure policy
 * - Capacity: the list is bounded by a capacity (default Integer.MAX_VALUE).
 *   add(E) and add(int, E) BLOCK while the list is full (counting in-flight
 *   insertions as occupied slots), resuming when a removal frees a slot.
 *   offer(E) is the non-blocking variant and returns false when full.
 * - Emptiness: removeFirst() BLOCKS while the list is empty. pollFirst() is the
 *   non-blocking variant and returns null when empty.
 * - Index errors: index-based operations throw IndexOutOfBoundsException for an
 *   invalid index and do not block.
 * - Null elements are rejected with NullPointerException.
 * - Methods that block throw InterruptedException if interrupted while waiting;
 *   in that case no state has been changed. Interrupts that arrive while a node
 *   lock is being acquired are deferred and the interrupt status is restored.
 *
 * Linearization
 * - Each single-element operation linearizes at the point where it changes or
 *   reads the target node while holding its lock(s).
 * - size() linearizes at a read of the size counter under sizeLock.
 */
@ConcurrentList.ThreadSafe
public class ConcurrentList<E> {
    @interface ThreadSafe {}


    private static final Object NONE = new Object();

    private static final class Node {
        Object value;
        Node next;
        boolean locked;
    }

    private final Node head = new Node();
    private final int capacity;

    private final Object sizeLock = new Object();
    // Guarded by sizeLock.
    private int size;      // number of linked elements
    private int reserved;  // linked elements + in-flight insertions (capacity gate)

    public ConcurrentList() {
        this(Integer.MAX_VALUE);
    }

    public ConcurrentList(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive: " + capacity);
        }
        this.capacity = capacity;
    }

    // ------------------------------------------------------------------
    // Public API
    // ------------------------------------------------------------------

    /** Appends e at the end, blocking while the list is full. */
    public void add(E e) throws InterruptedException {
        requireNonNull(e);
        reserveSlot();
        Node pred = seekLast();          // returned locked
        linkAfter(pred, e);
        onInsert();
        unlockNode(pred);
    }

    /** Inserts e at index (0..size), blocking while full. */
    public void add(int index, E e) throws InterruptedException {
        checkIndex(index);
        requireNonNull(e);
        reserveSlot();
        Node pred = seekPred(index);     // returned locked, or null if index invalid
        if (pred == null) {
            releaseSlot();
            throw ioobe(index);
        }
        linkAfter(pred, e);
        onInsert();
        unlockNode(pred);
    }

    /** Non-blocking append; returns false if the list is full. */
    public boolean offer(E e) {
        requireNonNull(e);
        synchronized (sizeLock) {
            if (reserved >= capacity) {
                return false;
            }
            reserved++;
        }
        Node pred = seekLast();
        linkAfter(pred, e);
        onInsert();
        unlockNode(pred);
        return true;
    }

    @SuppressWarnings("unchecked")
    public E get(int index) {
        checkIndex(index);
        Node pred = seekPred(index);
        if (pred == null) {
            throw ioobe(index);
        }
        Node c = pred.next;
        if (c == null) {
            unlockNode(pred);
            throw ioobe(index);
        }
        lockNode(c);
        unlockNode(pred);
        Object v = c.value;
        unlockNode(c);
        return (E) v;
    }

    @SuppressWarnings("unchecked")
    public E set(int index, E e) {
        checkIndex(index);
        requireNonNull(e);
        Node pred = seekPred(index);
        if (pred == null) {
            throw ioobe(index);
        }
        Node c = pred.next;
        if (c == null) {
            unlockNode(pred);
            throw ioobe(index);
        }
        lockNode(c);
        unlockNode(pred);
        Object old = c.value;
        c.value = e;
        unlockNode(c);
        return (E) old;
    }

    /** Removes and returns the element at index. Does not block. */
    @SuppressWarnings("unchecked")
    public E remove(int index) {
        checkIndex(index);
        Node pred = seekPred(index);
        if (pred == null) {
            throw ioobe(index);
        }
        Object v = removeAfter(pred);   // releases pred
        if (v == NONE) {
            throw ioobe(index);
        }
        return (E) v;
    }

    /** Removes and returns the first element, blocking while the list is empty. */
    @SuppressWarnings("unchecked")
    public E removeFirst() throws InterruptedException {
        while (true) {
            synchronized (sizeLock) {
                while (size == 0) {
                    sizeLock.wait();
                }
            }
            Node pred = seekPred(0);      // head, locked
            Object v = removeAfter(pred);
            if (v != NONE) {
                return (E) v;
            }
            // Another thread emptied the list between the check and the removal; retry.
        }
    }

    /** Non-blocking removal of the first element; returns null if empty. */
    @SuppressWarnings("unchecked")
    public E pollFirst() {
        Node pred = seekPred(0);
        Object v = removeAfter(pred);
        return v == NONE ? null : (E) v;
    }

    public int size() {
        synchronized (sizeLock) {
            return size;
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public int indexOf(Object o) {
        Node pred = head;
        lockNode(pred);
        int i = 0;
        while (true) {
            Node c = pred.next;
            if (c == null) {
                unlockNode(pred);
                return -1;
            }
            lockNode(c);
            unlockNode(pred);
            if (valueEquals(c.value, o)) {
                unlockNode(c);
                return i;
            }
            pred = c;
            i++;
        }
    }

    public boolean contains(Object o) {
        return indexOf(o) >= 0;
    }

    // ------------------------------------------------------------------
    // Node locking (monitor-based, hand-over-hand traversal)
    // ------------------------------------------------------------------

    private static void lockNode(Node n) {
        boolean interrupted = false;
        synchronized (n) {
            while (n.locked) {
                try {
                    n.wait();
                } catch (InterruptedException ie) {
                    interrupted = true;
                }
            }
            n.locked = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static void unlockNode(Node n) {
        synchronized (n) {
            n.locked = false;
            n.notifyAll();
        }
    }

    /**
     * Returns the predecessor of the element at position 'steps' (i.e. the node
     * reached after 'steps' hops from head), locked. Returns null if the list is
     * too short to reach that hop; in that case no locks are held.
     */
    private Node seekPred(int steps) {
        Node pred = head;
        lockNode(pred);
        for (int i = 0; i < steps; i++) {
            Node c = pred.next;
            if (c == null) {
                unlockNode(pred);
                return null;
            }
            lockNode(c);
            unlockNode(pred);
            pred = c;
        }
        return pred;
    }

    /** Returns the last node (head if empty), locked. */
    private Node seekLast() {
        Node pred = head;
        lockNode(pred);
        while (true) {
            Node c = pred.next;
            if (c == null) {
                return pred;
            }
            lockNode(c);
            unlockNode(pred);
            pred = c;
        }
    }

    /** Caller must hold pred's lock. Links a new node after pred. */
    private static void linkAfter(Node pred, Object v) {
        Node n = new Node();
        n.value = v;
        n.next = pred.next;
        pred.next = n;
    }

    /**
     * Caller must hold pred's lock. Unlinks and returns the node after pred,
     * or NONE if there is none. Releases pred's lock before returning.
     */
    private Object removeAfter(Node pred) {
        Node c = pred.next;
        if (c == null) {
            unlockNode(pred);
            return NONE;
        }
        lockNode(c);
        pred.next = c.next;
        onRemove();
        Object v = c.value;
        unlockNode(pred);
        unlockNode(c);
        return v;
    }

    // ------------------------------------------------------------------
    // Size / capacity bookkeeping (sizeLock is a leaf lock)
    // ------------------------------------------------------------------

    /** Blocks until a slot is available, then reserves it. */
    private void reserveSlot() throws InterruptedException {
        synchronized (sizeLock) {
            while (reserved >= capacity) {
                sizeLock.wait();
            }
            reserved++;
        }
    }

    private void releaseSlot() {
        synchronized (sizeLock) {
            reserved--;
            sizeLock.notifyAll();
        }
    }

    private void onInsert() {
        synchronized (sizeLock) {
            size++;
            sizeLock.notifyAll();
        }
    }

    private void onRemove() {
        synchronized (sizeLock) {
            size--;
            reserved--;
            sizeLock.notifyAll();
        }
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private static void checkIndex(int index) {
        if (index < 0) {
            throw ioobe(index);
        }
    }

    private static IndexOutOfBoundsException ioobe(int index) {
        return new IndexOutOfBoundsException("Index: " + index);
    }

    private static void requireNonNull(Object o) {
        if (o == null) {
            throw new NullPointerException("null elements are not permitted");
        }
    }

    private static boolean valueEquals(Object a, Object b) {
        return a == null ? b == null : a.equals(b);
    }
}
