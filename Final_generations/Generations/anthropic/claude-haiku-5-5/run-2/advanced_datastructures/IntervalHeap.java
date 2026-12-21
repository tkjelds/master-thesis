/*
 * IntervalHeap: a concurrent double-ended priority queue with update handles.
 *
 * Concurrency policy:
 *  - Every public operation is linearized at a single point inside one
 *    synchronized(lock) block. Critical sections are short and hold no
 *    user code other than the Order comparator, which is required not to
 *    reenter the collection.
 *  - Operations never block on capacity: the structure grows as needed.
 *    findMin/findMax/deleteMin/deleteMax on an empty heap throw
 *    IllegalStateException immediately. No waiting is needed, so no
 *    wait/notifyAll is used.
 *  - Handles are only read or written while holding the owning heap's lock,
 *    so validity checks and location updates are atomic with the operation.
 */
@IntervalHeap.ThreadSafe
public final class IntervalHeap<T> {
    @interface ThreadSafe {}


    /** Deterministic, total, non-mutating, non-reentrant element ordering. */
    public interface Order<T> {
        int compare(T left, T right);
    }

    /**
     * Opaque identity of one insertion. Each add() yields a distinct object,
     * so equal items never alias each other. Internal state is private and
     * only touched while the owning heap's lock is held.
     */
    public static final class Handle<T> {
        private IntervalHeap<T> owner; // null once removed
        private T value;
        private int node;
        private boolean high;

        private Handle(IntervalHeap<T> owner, T value) {
            this.owner = owner;
            this.value = value;
        }
    }

    private final Order<T> order;
    private final Object lock = new Object();

    // Node i holds lows[i] (min-heap) and highs[i] (max-heap).
    // highs[i] is null only for a singleton node, which can only be the last node.
    private Handle<T>[] lows;
    private Handle<T>[] highs;
    private int size;

    public IntervalHeap(Order<T> order) {
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.order = order;
        this.lows = newSlots(16);
        this.highs = newSlots(16);
    }

    @SuppressWarnings("unchecked")
    private static <E> Handle<E>[] newSlots(int n) {
        return (Handle<E>[]) new Handle<?>[n];
    }

    // ------------------------------------------------------------------
    // Public operations
    // ------------------------------------------------------------------

    public Handle<T> add(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        Handle<T> h = new Handle<T>(this, item);
        synchronized (lock) {
            if (size % 2 == 0) {
                // New singleton node at index size/2.
                int node = size / 2;
                ensureNodeCapacity(node + 1);
                putLow(node, h);
                size++;
                repairSingleton(node);
            } else {
                // Second element of the last (singleton) node.
                int node = size / 2;
                Handle<T> w = lows[node];
                if (cmp(item, w.value) < 0) {
                    putLow(node, h);
                    putHigh(node, w);
                } else {
                    putHigh(node, h);
                }
                size++;
                repair(node);
            }
        }
        return h;
    }

    public T findMin() {
        synchronized (lock) {
            if (size == 0) {
                throw new IllegalStateException("heap is empty");
            }
            return lows[0].value;
        }
    }

    public T findMax() {
        synchronized (lock) {
            if (size == 0) {
                throw new IllegalStateException("heap is empty");
            }
            return size == 1 ? lows[0].value : highs[0].value;
        }
    }

    public T deleteMin() {
        synchronized (lock) {
            if (size == 0) {
                throw new IllegalStateException("heap is empty");
            }
            Handle<T> min = lows[0];
            if (size == 1) {
                lows[0] = null;
                size = 0;
            } else {
                Handle<T> x = removeLast();
                putLow(0, x);
                siftDownLow(0);
            }
            min.owner = null;
            return min.value;
        }
    }

    public T deleteMax() {
        synchronized (lock) {
            if (size == 0) {
                throw new IllegalStateException("heap is empty");
            }
            if (size == 1) {
                Handle<T> only = lows[0];
                lows[0] = null;
                size = 0;
                only.owner = null;
                return only.value;
            }
            Handle<T> max = highs[0];
            Handle<T> x = removeLast();
            if (x != max) {
                putHigh(0, x);
                siftDownHigh(0);
            }
            max.owner = null;
            return max.value;
        }
    }

    public T delete(Handle<T> handle) {
        if (handle == null) {
            throw new NullPointerException("handle");
        }
        synchronized (lock) {
            checkOwned(handle);
            T result = handle.value;
            if (isLastPosition(handle)) {
                removeLast();
            } else {
                int node = handle.node;
                boolean high = handle.high;
                Handle<T> x = removeLast();
                if (high) {
                    putHigh(node, x);
                } else {
                    putLow(node, x);
                }
                repair(node);
            }
            handle.owner = null;
            return result;
        }
    }

    public T replace(Handle<T> handle, T item) {
        if (handle == null) {
            throw new NullPointerException("handle");
        }
        if (item == null) {
            throw new NullPointerException("item");
        }
        synchronized (lock) {
            checkOwned(handle);
            T old = handle.value;
            handle.value = item;
            repair(handle.node);
            return old;
        }
    }

    public int size() {
        synchronized (lock) {
            return size;
        }
    }

    // ------------------------------------------------------------------
    // Helpers (all called with lock held)
    // ------------------------------------------------------------------

    private int cmp(T a, T b) {
        return order.compare(a, b);
    }

    private int nodeCount() {
        return (size + 1) / 2;
    }

    private void checkOwned(Handle<T> h) {
        if (h.owner != this) {
            throw new IllegalArgumentException("foreign or invalidated handle");
        }
    }

    private boolean isLastPosition(Handle<T> h) {
        // Last element is the high of a full last node (size even) or the low of a singleton (size odd).
        return h.node == nodeCount() - 1 && h.high == (size % 2 == 0);
    }

    private void ensureNodeCapacity(int needed) {
        if (needed <= lows.length) {
            return;
        }
        int cap = Math.max(lows.length * 2, needed);
        Handle<T>[] nl = newSlots(cap);
        Handle<T>[] nh = newSlots(cap);
        for (int i = 0; i < lows.length; i++) {
            nl[i] = lows[i];
            nh[i] = highs[i];
        }
        lows = nl;
        highs = nh;
    }

    private void putLow(int i, Handle<T> h) {
        lows[i] = h;
        h.node = i;
        h.high = false;
    }

    private void putHigh(int i, Handle<T> h) {
        highs[i] = h;
        h.node = i;
        h.high = true;
    }

    /** Removes the last element (size >= 1) and returns it; handle fields are left for the caller. */
    private Handle<T> removeLast() {
        int last = nodeCount() - 1;
        Handle<T> x;
        if (size % 2 == 1) {
            x = lows[last];
            lows[last] = null;
        } else {
            x = highs[last];
            highs[last] = null;
        }
        size--;
        return x;
    }

    private void swapLows(int i, int j) {
        Handle<T> a = lows[i];
        Handle<T> b = lows[j];
        putLow(i, b);
        putLow(j, a);
    }

    private void swapHighs(int i, int j) {
        Handle<T> a = highs[i];
        Handle<T> b = highs[j];
        putHigh(i, b);
        putHigh(j, a);
    }

    /** Exchanges the low and high endpoints of a full node. */
    private void swapWithin(int i) {
        Handle<T> a = lows[i];
        Handle<T> b = highs[i];
        putLow(i, b);
        putHigh(i, a);
    }

    /** Restores low <= high inside a full node. */
    private void fixWithin(int i) {
        if (highs[i] != null && cmp(lows[i].value, highs[i].value) > 0) {
            swapWithin(i);
        }
    }

    private void siftUpLow(int i) {
        while (i > 0) {
            int p = (i - 1) / 2;
            if (cmp(lows[i].value, lows[p].value) < 0) {
                swapLows(i, p);
                i = p;
            } else {
                return;
            }
        }
    }

    private void siftUpHigh(int i) {
        while (i > 0) {
            int p = (i - 1) / 2;
            if (cmp(highs[i].value, highs[p].value) > 0) {
                swapHighs(i, p);
                i = p;
            } else {
                return;
            }
        }
    }

    private void siftDownLow(int i) {
        int n = nodeCount();
        while (true) {
            int l = 2 * i + 1;
            if (l >= n) {
                return;
            }
            int r = l + 1;
            int m = l;
            if (r < n && cmp(lows[r].value, lows[l].value) < 0) {
                m = r;
            }
            if (cmp(lows[m].value, lows[i].value) >= 0) {
                return;
            }
            swapLows(i, m);
            if (highs[m] != null && cmp(lows[m].value, highs[m].value) > 0) {
                swapWithin(m);
            }
            i = m;
        }
    }

    /** Value that competes in the max-heap at node m: its high, or its only value if singleton. */
    private Handle<T> candidate(int m) {
        return highs[m] != null ? highs[m] : lows[m];
    }

    private void siftDownHigh(int i) {
        int n = nodeCount();
        while (true) {
            int l = 2 * i + 1;
            if (l >= n) {
                return;
            }
            int r = l + 1;
            int m = l;
            if (r < n && cmp(candidate(r).value, candidate(l).value) > 0) {
                m = r;
            }
            Handle<T> c = candidate(m);
            if (cmp(c.value, highs[i].value) <= 0) {
                return;
            }
            if (highs[m] != null) {
                swapHighs(i, m);
                if (cmp(lows[m].value, highs[m].value) > 0) {
                    swapWithin(m);
                }
                i = m;
            } else {
                // Singleton leaf child: its only value moves up to be i's high,
                // and i's old high becomes the child's only value.
                Handle<T> v = highs[i];
                Handle<T> cc = lows[m];
                putHigh(i, cc);
                putLow(m, v);
                return;
            }
        }
    }

    /** Repairs a singleton last node whose single value may violate the parent interval. */
    private void repairSingleton(int i) {
        if (i == 0) {
            return;
        }
        int p = (i - 1) / 2;
        if (cmp(lows[i].value, lows[p].value) < 0) {
            siftUpLow(i);
        } else if (cmp(lows[i].value, highs[p].value) > 0) {
            Handle<T> a = lows[i];
            Handle<T> b = highs[p];
            putLow(i, b);
            putHigh(p, a);
            siftUpHigh(p);
        }
    }

    private void repairLow(int i) {
        if (i > 0 && cmp(lows[i].value, lows[(i - 1) / 2].value) < 0) {
            siftUpLow(i);
        } else {
            siftDownLow(i);
        }
    }

    private void repairHigh(int i) {
        if (i > 0 && cmp(highs[i].value, highs[(i - 1) / 2].value) > 0) {
            siftUpHigh(i);
        } else {
            siftDownHigh(i);
        }
    }

    /** Restores heap and interval invariants after the value at node i changed. */
    private void repair(int i) {
        if (highs[i] == null) {
            repairSingleton(i);
            return;
        }
        fixWithin(i);
        repairLow(i);
        repairHigh(i);
    }
}
