import java.lang.Comparable;

/**
 * A bounded, thread-safe, blocking priority queue backed by a binary heap with
 * fine-grained locking (in the style of Hunt, Michael, Parthasarathy and Scott).
 *
 * Ordering: like C++ std::priority_queue, the "top" element is the greatest one
 * according to the comparator (or the natural ordering).
 *
 * Policies:
 *  - put(e)  : blocks while the queue is full.
 *  - offer(e): never blocks; returns false if the queue is full.
 *  - take()  : blocks while the queue is empty.
 *  - poll()  : never blocks; returns null if the queue is empty.
 *  - peek()  : returns the current top or null if empty.
 *
 * Synchronization design:
 *  - A short-lived "heapLock" monitor guards only the size counter and is used
 *    for blocking/waking (wait/notifyAll with while-guarded waits).
 *  - Every heap node has its own lock (implemented with a monitor, a flag and
 *    wait/notifyAll) so that inserts (sifting up) and removals (sifting down)
 *    proceed concurrently on different parts of the heap.
 *  - Locks are always taken in tree order (ancestor before descendant, left
 *    before right), so there are no deadlocks.
 *
 * The comparator must be consistent and must not throw exceptions.
 */
@ConcurrentPriorityQueue.ThreadSafe
public class ConcurrentPriorityQueue<E> {
    @interface ThreadSafe {}


    /** Comparison strategy (self-defined, since no library classes are allowed). */
    public interface PriorityComparator<T> {
        int compare(T a, T b);
    }

    private static final long EMPTY = -1L;
    private static final long AVAILABLE = -2L;

    private static final class Node {
        boolean locked;      // guarded by this node's monitor
        long version;        // bumped on every unlock, guarded by monitor
        Object item;         // guarded by the node lock
        long tag = EMPTY;    // EMPTY, AVAILABLE or id of inserting thread

        void lock() {
            boolean interrupted = false;
            synchronized (this) {
                while (locked) {
                    try {
                        wait();
                    } catch (InterruptedException ex) {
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
                version++;
                notifyAll();
            }
        }

        /** Releases the lock and waits until some other thread unlocks this node. */
        void unlockAndAwaitChange() {
            boolean interrupted = false;
            synchronized (this) {
                locked = false;
                long v = ++version;
                notifyAll();
                while (version == v) {
                    try {
                        wait();
                    } catch (InterruptedException ex) {
                        interrupted = true;
                    }
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private final Node[] nodes;               // index 1..capacity
    private final int capacity;
    private final PriorityComparator<E> comparator;
    private final Object heapLock = new Object();
    private int size;                         // guarded by heapLock

    public ConcurrentPriorityQueue() {
        this(1024, null);
    }

    public ConcurrentPriorityQueue(int capacity) {
        this(capacity, null);
    }

    public ConcurrentPriorityQueue(int capacity, PriorityComparator<E> comparator) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        this.comparator = comparator;
        this.nodes = new Node[capacity + 1];
        for (int i = 1; i <= capacity; i++) {
            nodes[i] = new Node();
        }
    }

    @SuppressWarnings("unchecked")
    private int cmp(Object a, Object b) {
        if (comparator == null) {
            return ((Comparable<Object>) a).compareTo(b);
        }
        return comparator.compare((E) a, (E) b);
    }

    // ------------------------------------------------------------------ insert

    public void put(E e) throws InterruptedException {
        insert(e, true);
    }

    public boolean offer(E e) {
        try {
            return insert(e, false);
        } catch (InterruptedException ex) {
            // cannot happen for the non-blocking variant
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private boolean insert(E e, boolean block) throws InterruptedException {
        if (e == null) {
            throw new NullPointerException();
        }
        cmp(e, e); // fail early (before any locks) if element is not comparable
        long pid = Thread.currentThread().getId();
        int bottom;
        synchronized (heapLock) {
            while (size == capacity) {
                if (!block) {
                    return false;
                }
                heapLock.wait();
            }
            bottom = ++size;
            nodes[bottom].lock();
            heapLock.notifyAll();
        }
        Node n = nodes[bottom];
        n.item = e;
        n.tag = pid;
        n.unlock();

        int i = bottom;
        while (i > 1) {
            int parent = i >> 1;
            Node pn = nodes[parent];
            Node cn = nodes[i];
            pn.lock();
            cn.lock();
            if (pn.tag == AVAILABLE && cn.tag == pid) {
                if (cmp(cn.item, pn.item) > 0) {
                    Object ti = pn.item;
                    pn.item = cn.item;
                    cn.item = ti;
                    long tt = pn.tag;
                    pn.tag = cn.tag;
                    cn.tag = tt;
                    i = parent;
                } else {
                    cn.tag = AVAILABLE;
                    i = 0;
                }
                cn.unlock();
                pn.unlock();
            } else if (pn.tag == EMPTY) {
                i = 0;
                cn.unlock();
                pn.unlock();
            } else if (cn.tag != pid) {
                // our item was moved up by a concurrent removal; follow it
                i = parent;
                cn.unlock();
                pn.unlock();
            } else {
                // parent holds another in-flight insertion; wait for it to progress
                cn.unlock();
                pn.unlockAndAwaitChange();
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
        return true;
    }

    // ------------------------------------------------------------------ remove

    public E take() throws InterruptedException {
        return remove(true);
    }

    public E poll() {
        try {
            return remove(false);
        } catch (InterruptedException ex) {
            // cannot happen for the non-blocking variant
            Thread.currentThread().interrupt();
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private E remove(boolean block) throws InterruptedException {
        int bottom;
        synchronized (heapLock) {
            while (size == 0) {
                if (!block) {
                    return null;
                }
                heapLock.wait();
            }
            bottom = size--;
            nodes[bottom].lock();
            heapLock.notifyAll();
        }
        Node bn = nodes[bottom];
        Object bItem = bn.item;
        bn.item = null;
        bn.tag = EMPTY;
        bn.unlock();

        Node root = nodes[1];
        root.lock();
        if (root.tag == EMPTY) {
            // the heap was drained concurrently; the bottom item is our result
            root.unlock();
            return (E) bItem;
        }
        Object result = root.item;
        root.item = bItem;
        root.tag = AVAILABLE;

        int i = 1;
        Node cur = root; // locked
        while ((i << 1) <= capacity) {
            int l = i << 1;
            int r = l + 1;
            Node ln = nodes[l];
            Node rn = (r <= capacity) ? nodes[r] : null;
            ln.lock();
            if (rn != null) {
                rn.lock();
            }
            Node child;
            int childIdx;
            if (ln.tag == EMPTY) {
                ln.unlock();
                if (rn != null) {
                    rn.unlock();
                }
                break;
            } else if (rn == null || rn.tag == EMPTY || cmp(ln.item, rn.item) > 0) {
                if (rn != null) {
                    rn.unlock();
                }
                child = ln;
                childIdx = l;
            } else {
                ln.unlock();
                child = rn;
                childIdx = r;
            }
            if (cmp(child.item, cur.item) > 0) {
                Object ti = child.item;
                child.item = cur.item;
                cur.item = ti;
                long tt = child.tag;
                child.tag = cur.tag;
                cur.tag = tt;
                cur.unlock();
                cur = child;
                i = childIdx;
            } else {
                child.unlock();
                break;
            }
        }
        cur.unlock();
        return (E) result;
    }

    // ------------------------------------------------------------------ queries

    @SuppressWarnings("unchecked")
    public E peek() {
        Node root = nodes[1];
        root.lock();
        E result = null;
        if (root.tag != EMPTY) {
            result = (E) root.item;
        }
        root.unlock();
        return result;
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
