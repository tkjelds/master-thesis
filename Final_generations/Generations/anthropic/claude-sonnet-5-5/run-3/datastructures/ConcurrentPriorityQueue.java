import java.lang.Comparable;

/**
 * A bounded, thread-safe, blocking max-priority queue: the largest element
 * according to compareTo is removed first, like C++ std::priority_queue.
 *
 * Design: a binary heap with per-node locks, after Hunt, Michael, Parthasarathy
 * and Scott, "An efficient algorithm for concurrent priority queue heaps".
 * - A short-lived heapLock protects only the size counter and the reservation of
 *   the bottom slot. It also serves as the monitor for blocking.
 * - Each node has its own lock, built from an intrinsic monitor with wait/notifyAll.
 *   This allows hand-over-hand locking, which plain synchronized blocks cannot express.
 * - Insertions sift up and deletions sift down concurrently, each locking only
 *   a few nodes at a time.
 *
 * Policy:
 * - put() blocks while the queue is full.
 * - take() blocks while the queue is empty.
 * - offer() and poll() are non-blocking and return false or null instead.
 * - Null elements are rejected with NullPointerException.
 */
@ConcurrentPriorityQueue.ThreadSafe
public class ConcurrentPriorityQueue<T extends Comparable<? super T>> {
    @interface ThreadSafe {}


    private static final long EMPTY = -1L;
    private static final long AVAILABLE = -2L;

    private static final class Node {
        private boolean locked = false;
        Object value;
        long tag = EMPTY;

        void lock() {
            boolean interrupted = false;
            synchronized (this) {
                while (locked) {
                    try {
                        wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                locked = true;
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        void unlock() {
            synchronized (this) {
                locked = false;
                notifyAll();
            }
        }
    }

    private final Node[] nodes; // 1-based
    private final int capacity;
    private final Object heapLock = new Object();
    private int size = 0; // guarded by heapLock

    public ConcurrentPriorityQueue() {
        this(1 << 12);
    }

    public ConcurrentPriorityQueue(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        this.nodes = new Node[capacity + 2];
        for (int i = 0; i < nodes.length; i++) {
            nodes[i] = new Node();
        }
    }

    @SuppressWarnings("unchecked")
    private int cmp(Object a, Object b) {
        return ((Comparable<Object>) a).compareTo(b);
    }

    /** Inserts the element, blocking while the queue is full. */
    public void put(T item) throws InterruptedException {
        if (item == null) throw new NullPointerException();
        int slot;
        synchronized (heapLock) {
            while (size == capacity) {
                heapLock.wait();
            }
            slot = ++size;
            nodes[slot].lock(); // hand-off: node locked before heapLock is released
            heapLock.notifyAll();
        }
        insertAt(slot, item);
    }

    /** Inserts the element if there is space; returns false when full. */
    public boolean offer(T item) {
        if (item == null) throw new NullPointerException();
        int slot;
        synchronized (heapLock) {
            if (size == capacity) return false;
            slot = ++size;
            nodes[slot].lock();
            heapLock.notifyAll();
        }
        insertAt(slot, item);
        return true;
    }

    private void insertAt(int slot, T item) {
        long pid = Thread.currentThread().getId();
        Node n = nodes[slot];
        n.value = item;
        n.tag = pid;
        n.unlock();

        int i = slot;
        while (i > 1) {
            int p = i >> 1;
            Node parent = nodes[p];
            Node child = nodes[i];
            parent.lock();
            child.lock();
            int old = i;
            boolean retry = false;
            if (parent.tag == AVAILABLE && child.tag == pid) {
                if (cmp(child.value, parent.value) > 0) {
                    Object tv = child.value;
                    child.value = parent.value;
                    parent.value = tv;
                    child.tag = AVAILABLE;
                    parent.tag = pid;
                    i = p;
                } else {
                    child.tag = AVAILABLE;
                    i = 0;
                }
            } else if (parent.tag == EMPTY) {
                i = 0;
            } else if (child.tag != pid) {
                i = p; // our element was moved up by another thread; follow it
            } else {
                retry = true; // parent is being moved by another inserter
            }
            nodes[old].unlock();
            parent.unlock();
            if (retry) {
                Thread.yield();
            }
        }
        if (i == 1) {
            Node root = nodes[1];
            root.lock();
            if (root.tag == pid) {
                root.tag = AVAILABLE;
            }
            root.unlock();
        }
    }

    /** Removes and returns the largest element, blocking while empty. */
    public T take() throws InterruptedException {
        return removeMax(true);
    }

    /** Removes and returns the largest element, or null if empty. */
    public T poll() {
        try {
            return removeMax(false);
        } catch (InterruptedException e) {
            // cannot happen for the non-blocking path
            Thread.currentThread().interrupt();
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private T removeMax(boolean block) throws InterruptedException {
        int bottom;
        synchronized (heapLock) {
            while (size == 0) {
                if (!block) return null;
                heapLock.wait();
            }
            bottom = size--;
            nodes[bottom].lock();
            heapLock.notifyAll();
        }
        Node b = nodes[bottom];
        Object val = b.value;
        b.value = null;
        b.tag = EMPTY;
        b.unlock();

        Node root = nodes[1];
        root.lock();
        if (root.tag == EMPTY) {
            root.unlock();
            return (T) val; // it was the last element
        }
        Object result = root.value;
        root.value = val;
        root.tag = AVAILABLE;

        int i = 1;
        Node cur = root; // locked
        while (2 * i <= capacity) {
            int l = 2 * i;
            int r = l + 1;
            Node left = nodes[l];
            Node right = (r <= capacity) ? nodes[r] : null;
            left.lock();
            if (right != null) right.lock();
            if (left.tag == EMPTY) {
                left.unlock();
                if (right != null) right.unlock();
                break;
            }
            Node chosen;
            int ci;
            if (right == null || right.tag == EMPTY || cmp(left.value, right.value) >= 0) {
                if (right != null) right.unlock();
                chosen = left;
                ci = l;
            } else {
                left.unlock();
                chosen = right;
                ci = r;
            }
            if (cmp(chosen.value, cur.value) > 0) {
                Object tv = chosen.value;
                long tt = chosen.tag;
                chosen.value = cur.value;
                chosen.tag = cur.tag;
                cur.value = tv;
                cur.tag = tt;
                cur.unlock();
                cur = chosen;
                i = ci;
            } else {
                chosen.unlock();
                break;
            }
        }
        cur.unlock();
        return (T) result;
    }

    /** Returns the current largest element without removing it, or null if empty. */
    @SuppressWarnings("unchecked")
    public T peek() {
        Node root = nodes[1];
        root.lock();
        try {
            if (root.tag == EMPTY) return null;
            return (T) root.value;
        } finally {
            root.unlock();
        }
    }

    public int size() {
        synchronized (heapLock) {
            return size;
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public int capacity() {
        return capacity;
    }
}
