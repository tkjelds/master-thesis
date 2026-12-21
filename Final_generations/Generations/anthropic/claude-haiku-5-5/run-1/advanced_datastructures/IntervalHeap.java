@IntervalHeap.ThreadSafe
public final class IntervalHeap<T> {
    @interface ThreadSafe {}


    /** Total order over elements. Must be deterministic, total, and side-effect free. */
    public interface Order<T> {
        int compare(T left, T right);
    }

    /**
     * Opaque handle identifying one insertion. Carries no mutable state visible to callers.
     */
    public static final class Handle<T> {
        private final IntervalHeap<T> owner;
        private final Entry<T> entry;

        private Handle(IntervalHeap<T> owner, Entry<T> entry) {
            this.owner = owner;
            this.entry = entry;
        }
    }

    /** One stored element. Each insertion gets a unique Entry object, so stale handles never alias. */
    private static final class Entry<T> {
        T item;
        int index;      // position in the flat endpoint array, or -1 when removed
        boolean live;   // false once removed from the heap

        Entry(T item) {
            this.item = item;
            this.index = -1;
            this.live = true;
        }
    }

    /*
     * Layout: a flat array of endpoints. Node i owns slots 2i (low endpoint) and 2i+1 (high endpoint).
     * Only the last node may be a singleton (its only slot is 2i, acting as both endpoints).
     * Invariants:
     *   - low(i) <= high(i) for every node;
     *   - low(parent) <= low(i) and high(i) <= high(parent) for every non-root node
     *     (for a singleton, its single value plays both roles).
     * Operations hold one monitor (`lock`) for the duration of their O(log n) repair work.
     * Empty extremum operations throw IllegalStateException immediately; nothing blocks.
     */

    private final Order<T> order;
    private final Object lock = new Object();
    private Entry<T>[] heap;
    private int size;

    @SuppressWarnings("unchecked")
    public IntervalHeap(Order<T> order) {
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.order = order;
        this.heap = (Entry<T>[]) new Entry[16];
        this.size = 0;
    }

    public Handle<T> add(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        synchronized (lock) {
            ensureCapacity(size + 1);
            Entry<T> e = new Entry<>(item);
            int k = size;
            heap[k] = e;
            e.index = k;
            size++;
            repair(k);
            return new Handle<>(this, e);
        }
    }

    public T findMin() {
        synchronized (lock) {
            if (size == 0) {
                throw new IllegalStateException("empty");
            }
            return heap[0].item;
        }
    }

    public T findMax() {
        synchronized (lock) {
            if (size == 0) {
                throw new IllegalStateException("empty");
            }
            return size > 1 ? heap[1].item : heap[0].item;
        }
    }

    public T deleteMin() {
        synchronized (lock) {
            if (size == 0) {
                throw new IllegalStateException("empty");
            }
            Entry<T> e = heap[0];
            removeAt(0);
            return e.item;
        }
    }

    public T deleteMax() {
        synchronized (lock) {
            if (size == 0) {
                throw new IllegalStateException("empty");
            }
            int k = size > 1 ? 1 : 0;
            Entry<T> e = heap[k];
            removeAt(k);
            return e.item;
        }
    }

    public T delete(Handle<T> handle) {
        synchronized (lock) {
            Entry<T> e = check(handle);
            T item = e.item;
            removeAt(e.index);
            return item;
        }
    }

    public T replace(Handle<T> handle, T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        synchronized (lock) {
            Entry<T> e = check(handle);
            T old = e.item;
            e.item = item;
            repair(e.index);
            return old;
        }
    }

    public int size() {
        synchronized (lock) {
            return size;
        }
    }

    // ---------------------------------------------------------------------
    // Internal helpers. All are called with `lock` held.
    // ---------------------------------------------------------------------

    private Entry<T> check(Handle<T> h) {
        if (h == null) {
            throw new NullPointerException("handle");
        }
        if (h.owner != this) {
            throw new IllegalArgumentException("foreign handle");
        }
        Entry<T> e = h.entry;
        if (!e.live || e.index < 0 || e.index >= size || heap[e.index] != e) {
            throw new IllegalArgumentException("invalidated handle");
        }
        return e;
    }

    private void ensureCapacity(int needed) {
        if (needed <= heap.length) {
            return;
        }
        int newCap = heap.length * 2;
        if (newCap < needed) {
            newCap = needed;
        }
        @SuppressWarnings("unchecked")
        Entry<T>[] grown = (Entry<T>[]) new Entry[newCap];
        System.arraycopy(heap, 0, grown, 0, size);
        heap = grown;
    }

    private int nodeCount() {
        return (size + 1) >> 1;
    }

    /** Slot of the high endpoint of node i; for a singleton node this is its only slot. */
    private int hiIdx(int node) {
        int k = 2 * node + 1;
        return k < size ? k : 2 * node;
    }

    private int cmp(Entry<T> a, Entry<T> b) {
        return order.compare(a.item, b.item);
    }

    private void place(int k, Entry<T> e) {
        heap[k] = e;
        e.index = k;
    }

    private void swap(int i, int j) {
        Entry<T> t = heap[i];
        place(i, heap[j]);
        place(j, t);
    }

    private void removeAt(int k) {
        Entry<T> e = heap[k];
        int last = size - 1;
        Entry<T> moved = heap[last];
        heap[last] = null;
        size = last;
        if (k != last) {
            place(k, moved);
            repair(k);
        }
        e.live = false;
        e.index = -1;
    }

    /**
     * Restores the invariants after the endpoint at slot k changed arbitrarily,
     * while every other slot already satisfies the invariants.
     */
    private void repair(int k) {
        int node = k >> 1;
        int lo = 2 * node;
        int hi = hiIdx(node);
        if (hi != lo && cmp(heap[lo], heap[hi]) > 0) {
            swap(lo, hi);
        }
        if (node > 0) {
            int p = (node - 1) >> 1;
            if (cmp(heap[2 * node], heap[2 * p]) < 0) {
                minBubbleUp(node);
            } else {
                minSiftDown(node);
            }
            hi = hiIdx(node);
            if (cmp(heap[hi], heap[2 * p + 1]) > 0) {
                maxBubbleUp(node);
            } else {
                maxSiftDown(node);
            }
        } else {
            minSiftDown(0);
            maxSiftDown(0);
        }
    }

    private void minBubbleUp(int node) {
        while (node > 0) {
            int p = (node - 1) >> 1;
            if (cmp(heap[2 * node], heap[2 * p]) < 0) {
                swap(2 * node, 2 * p);
                node = p;
            } else {
                return;
            }
        }
    }

    private void maxBubbleUp(int node) {
        while (node > 0) {
            int p = (node - 1) >> 1;
            int hk = hiIdx(node);
            if (cmp(heap[hk], heap[2 * p + 1]) > 0) {
                swap(hk, 2 * p + 1);
                node = p;
            } else {
                return;
            }
        }
    }

    private void minSiftDown(int node) {
        while (true) {
            int c = 2 * node + 1;
            if (c >= nodeCount()) {
                return;
            }
            int c2 = c + 1;
            if (c2 < nodeCount() && cmp(heap[2 * c2], heap[2 * c]) < 0) {
                c = c2;
            }
            if (cmp(heap[2 * c], heap[2 * node]) >= 0) {
                return;
            }
            // Move the smaller child low up; the displaced value goes down into child c.
            swap(2 * node, 2 * c);
            int hk = hiIdx(c);
            if (hk != 2 * c && cmp(heap[2 * c], heap[hk]) > 0) {
                swap(2 * c, hk);
            }
            node = c;
        }
    }

    private void maxSiftDown(int node) {
        while (true) {
            int c = 2 * node + 1;
            if (c >= nodeCount()) {
                return;
            }
            int c2 = c + 1;
            if (c2 < nodeCount() && cmp(heap[hiIdx(c2)], heap[hiIdx(c)]) > 0) {
                c = c2;
            }
            int ck = hiIdx(c);
            if (cmp(heap[ck], heap[2 * node + 1]) <= 0) {
                return;
            }
            // Move the largest child high up; the displaced value goes down into child c.
            swap(2 * node + 1, ck);
            if (ck != 2 * c && cmp(heap[ck], heap[2 * c]) < 0) {
                swap(2 * c, ck);
            }
            node = c;
        }
    }
}
