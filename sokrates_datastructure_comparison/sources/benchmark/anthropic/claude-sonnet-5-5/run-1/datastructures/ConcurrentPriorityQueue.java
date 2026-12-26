import java.lang.Thread;

/**
 * A bounded, thread-safe, max-oriented priority queue (like C++ std::priority_queue,
 * the greatest element is at the top), based on the fine-grained locking heap of
 * Hunt, Michael, Parthasarathy and Scott.
 *
 * Synchronization design:
 *  - A short-lived "heapLock" monitor protects only the size counter (reservation of
 *    slots) and is also used for blocking when the queue is full / empty.
 *  - Each heap node has its own lock (built from an intrinsic monitor with a flag, so
 *    it can be held across blocks). Insertions sift up (parent then child locking),
 *    removals sift down (parent then children locking), so operations on different
 *    parts of the heap proceed in parallel.
 *
 * Policies:
 *  - put(e): blocks while the queue is full.
 *  - offer(e): returns false if the queue is full.
 *  - take(): blocks while the queue is empty.
 *  - poll(): returns null if the queue is empty.
 *  - peek(): returns the current top element or null if none is available.
 *  - null elements are rejected with NullPointerException.
 */
@ConcurrentPriorityQueue.ThreadSafe
public class ConcurrentPriorityQueue<E extends Comparable<? super E>> {
    @interface ThreadSafe {}


    private static final long EMPTY = -1L;
    private static final long AVAILABLE = -2L;

    private static final class Node {
        private boolean locked;          // guarded by this node's monitor
        Object item;                     // guarded by the logical node lock
        volatile long tag = EMPTY;       // EMPTY, AVAILABLE or id of inserting thread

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

        // Atomically releases the lock and waits until the tag differs from 'observed'.
        void unlockAndAwaitTagChange(long observed) {
            boolean interrupted = false;
            synchronized (this) {
                locked = false;
                notifyAll();
                while (tag == observed) {
                    try {
                        wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private final Node[] nodes;          // 1-based
    private final int capacity;
    private final Object heapLock = new Object();
    private int size;                    // guarded by heapLock

    public ConcurrentPriorityQueue() {
        this(1024);
    }

    public ConcurrentPriorityQueue(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        this.nodes = new Node[capacity + 1];
        for (int i = 1; i <= capacity; i++) {
            nodes[i] = new Node();
        }
    }

    @SuppressWarnings("unchecked")
    private int cmp(Object a, Object b) {
        return ((E) a).compareTo((E) b);
    }

    public void put(E item) throws InterruptedException {
        if (item == null) {
            throw new NullPointerException();
        }
        insert(item, true);
    }

    public boolean offer(E item) {
        if (item == null) {
            throw new NullPointerException();
        }
        try {
            return insert(item, false);
        } catch (InterruptedException e) {
            // cannot happen in non-blocking mode
            Thread.currentThread().interrupt();
            return false;
        }
    }

    public E take() throws InterruptedException {
        return extract(true);
    }

    public E poll() {
        try {
            return extract(false);
        } catch (InterruptedException e) {
            // cannot happen in non-blocking mode
            Thread.currentThread().interrupt();
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    public E peek() {
        Node root = nodes[1];
        root.lock();
        try {
            if (root.tag == EMPTY) {
                return null;
            }
            return (E) root.item;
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

    private boolean insert(E item, boolean block) throws InterruptedException {
        long pid = Thread.currentThread().getId();
        int i;
        synchronized (heapLock) {
            while (size == capacity) {
                if (!block) {
                    return false;
                }
                heapLock.wait();
            }
            size++;
            i = size;
            nodes[i].lock();
            heapLock.notifyAll();
        }
        Node n = nodes[i];
        n.item = item;
        n.tag = pid;
        n.unlock();

        while (i > 1) {
            int parent = i / 2;
            Node p = nodes[parent];
            Node c = nodes[i];
            p.lock();
            c.lock();
            if (p.tag == AVAILABLE && c.tag == pid) {
                if (cmp(c.item, p.item) > 0) {
                    Object tmp = c.item;
                    c.item = p.item;
                    p.item = tmp;
                    p.tag = pid;
                    c.tag = AVAILABLE;
                    c.unlock();
                    p.unlock();
                    i = parent;
                } else {
                    c.tag = AVAILABLE;
                    c.unlock();
                    p.unlock();
                    i = 0;
                }
            } else if (p.tag == EMPTY) {
                if (c.tag == pid) {
                    c.tag = AVAILABLE;
                }
                c.unlock();
                p.unlock();
                i = 0;
            } else if (c.tag != pid) {
                // our item was moved up by a concurrent removal; chase it
                c.unlock();
                p.unlock();
                i = parent;
            } else {
                // parent is being fixed by another inserter; wait for it to progress
                long observed = p.tag;
                c.unlock();
                p.unlockAndAwaitTagChange(observed);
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

    @SuppressWarnings("unchecked")
    private E extract(boolean block) throws InterruptedException {
        int bottom;
        synchronized (heapLock) {
            while (size == 0) {
                if (!block) {
                    return null;
                }
                heapLock.wait();
            }
            bottom = size;
            size--;
            nodes[bottom].lock();
            heapLock.notifyAll();
        }
        Node b = nodes[bottom];
        Object bottomItem = b.item;
        b.item = null;
        b.tag = EMPTY;
        b.unlock();

        if (bottom == 1) {
            return (E) bottomItem;
        }

        Node root = nodes[1];
        root.lock();
        if (root.tag == EMPTY) {
            // heap was emptied concurrently; our bottom item is the result
            root.unlock();
            return (E) bottomItem;
        }
        Object result = root.item;
        root.item = bottomItem;
        root.tag = AVAILABLE;

        int i = 1;
        while (true) {
            int left = 2 * i;
            if (left > capacity) {
                break;
            }
            int right = left + 1;
            Node l = nodes[left];
            Node r = null;
            l.lock();
            if (right <= capacity) {
                r = nodes[right];
                r.lock();
            }
            Node child;
            int childIdx;
            if (l.tag == EMPTY) {
                l.unlock();
                if (r != null) {
                    r.unlock();
                }
                break;
            } else if (r == null || r.tag == EMPTY || cmp(l.item, r.item) > 0) {
                if (r != null) {
                    r.unlock();
                }
                child = l;
                childIdx = left;
            } else {
                l.unlock();
                child = r;
                childIdx = right;
            }
            Node cur = nodes[i];
            if (cmp(child.item, cur.item) > 0) {
                Object tmpItem = child.item;
                child.item = cur.item;
                cur.item = tmpItem;
                long tmpTag = child.tag;
                child.tag = cur.tag;
                cur.tag = tmpTag;
                cur.unlock();
                i = childIdx;
            } else {
                child.unlock();
                break;
            }
        }
        nodes[i].unlock();
        return (E) result;
    }
}
