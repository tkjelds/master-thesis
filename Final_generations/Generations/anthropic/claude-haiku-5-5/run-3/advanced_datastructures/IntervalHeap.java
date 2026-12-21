/*
 * IntervalHeap<T>: array-backed concurrent interval heap (double-ended priority
 * queue) with update handles.
 *
 * Layout: the array is a sequence of entries. Node i occupies slots 2i (low
 * endpoint) and 2i+1 (high endpoint). The last node may be a singleton that
 * occupies only slot 2i and acts as both endpoints. Low endpoints form a
 * min-heap over node indices, high endpoints form a max-heap over node indices,
 * and every node satisfies low <= high.
 *
 * Concurrency policy: a readers-writer discipline built from intrinsic monitors
 * (synchronized blocks with wait/notifyAll, guarded by while loops). findMin,
 * findMax and size run concurrently with each other. add, deleteMin, deleteMax,
 * delete and replace are exclusive and mutually linearizable. Writers are
 * preferred so that a stream of readers cannot starve them. Operations that
 * cannot proceed because another operation holds the structure block; extremum
 * operations on an empty heap throw IllegalStateException immediately.
 */
@IntervalHeap.ThreadSafe
public final class IntervalHeap<T> {
    @interface ThreadSafe {}


    /** Total order over elements. Must be deterministic and must not mutate or reenter the heap. */
    public interface Order<T> {
        int compare(T left, T right);
    }

    /**
     * Opaque handle identifying one insertion. Its state is private and only
     * the owning heap reads or writes it, while holding the heap's lock.
     */
    public static final class Handle<T> {
        private final IntervalHeap<T> owner;
        private T item;
        private int position = -1; // array slot while attached, -1 once removed

        private Handle(IntervalHeap<T> owner, T item) {
            this.owner = owner;
            this.item = item;
        }
    }

    private static final int INITIAL_CAPACITY = 16;

    private final Order<T> order;
    private final Object lock = new Object();

    // Guarded by the readers-writer discipline described above.
    private Handle<T>[] heap;
    private int size;
    private int readers;
    private int writersWaiting;
    private boolean writing;

    @SuppressWarnings("unchecked")
    public IntervalHeap(Order<T> order) {
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.order = order;
        this.heap = (Handle<T>[]) new Handle[INITIAL_CAPACITY];
    }

    // ------------------------------------------------------------------
    // Public operations
    // ------------------------------------------------------------------

    public Handle<T> add(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        lockExclusive();
        try {
            ensureCapacity(size + 1);
            Handle<T> h = new Handle<T>(this, item);
            put(size, h);
            size++;
            repairNode(h.position / 2);
            return h;
        } finally {
            unlockExclusive();
        }
    }

    public T findMin() {
        lockShared();
        try {
            if (size == 0) {
                throw new IllegalStateException("interval heap is empty");
            }
            return heap[0].item;
        } finally {
            unlockShared();
        }
    }

    public T findMax() {
        lockShared();
        try {
            if (size == 0) {
                throw new IllegalStateException("interval heap is empty");
            }
            return size == 1 ? heap[0].item : heap[1].item;
        } finally {
            unlockShared();
        }
    }

    public T deleteMin() {
        lockExclusive();
        try {
            if (size == 0) {
                throw new IllegalStateException("interval heap is empty");
            }
            return removeAt(0);
        } finally {
            unlockExclusive();
        }
    }

    public T deleteMax() {
        lockExclusive();
        try {
            if (size == 0) {
                throw new IllegalStateException("interval heap is empty");
            }
            return removeAt(size == 1 ? 0 : 1);
        } finally {
            unlockExclusive();
        }
    }

    public T delete(Handle<T> handle) {
        if (handle == null) {
            throw new NullPointerException("handle");
        }
        lockExclusive();
        try {
            validate(handle);
            return removeAt(handle.position);
        } finally {
            unlockExclusive();
        }
    }

    public T replace(Handle<T> handle, T item) {
        if (handle == null) {
            throw new NullPointerException("handle");
        }
        if (item == null) {
            throw new NullPointerException("item");
        }
        lockExclusive();
        try {
            validate(handle);
            T old = handle.item;
            handle.item = item;
            repairNode(handle.position / 2);
            return old;
        } finally {
            unlockExclusive();
        }
    }

    public int size() {
        lockShared();
        try {
            return size;
        } finally {
            unlockShared();
        }
    }

    // ------------------------------------------------------------------
    // Readers-writer discipline using only monitors
    // ------------------------------------------------------------------

    private void lockShared() {
        boolean interrupted = false;
        synchronized (lock) {
            while (writing || writersWaiting > 0) {
                try {
                    lock.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            readers++;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void unlockShared() {
        synchronized (lock) {
            readers--;
            if (readers == 0) {
                lock.notifyAll();
            }
        }
    }

    private void lockExclusive() {
        boolean interrupted = false;
        synchronized (lock) {
            writersWaiting++;
            while (writing || readers > 0) {
                try {
                    lock.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            writersWaiting--;
            writing = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void unlockExclusive() {
        synchronized (lock) {
            writing = false;
            lock.notifyAll();
        }
    }

    // ------------------------------------------------------------------
    // Internal helpers (caller must hold exclusive access for mutation)
    // ------------------------------------------------------------------

    private void validate(Handle<T> h) {
        if (h.owner != this) {
            throw new IllegalArgumentException("handle belongs to a different heap");
        }
        int p = h.position;
        if (p < 0 || p >= size || heap[p] != h) {
            throw new IllegalArgumentException("handle is no longer valid");
        }
    }

    @SuppressWarnings("unchecked")
    private void ensureCapacity(int needed) {
        if (needed <= heap.length) {
            return;
        }
        int newCap = Math.max(needed, heap.length * 2);
        Handle<T>[] bigger = (Handle<T>[]) new Handle[newCap];
        for (int i = 0; i < size; i++) {
            bigger[i] = heap[i];
        }
        heap = bigger;
    }

    private void put(int index, Handle<T> h) {
        heap[index] = h;
        h.position = index;
    }

    private void swap(int a, int b) {
        Handle<T> t = heap[a];
        put(a, heap[b]);
        put(b, t);
    }

    private int nodeCount() {
        return (size + 1) / 2;
    }

    /** Slot holding the high endpoint of node c (the low slot for a singleton). */
    private int hiSlot(int c) {
        return (2 * c + 1 < size) ? 2 * c + 1 : 2 * c;
    }

    /** Removes the entry at slot j, repairs the structure, returns the removed item. */
    private T removeAt(int j) {
        Handle<T> h = heap[j];
        T item = h.item;
        int last = size - 1;
        Handle<T> z = heap[last];
        heap[last] = null;
        size = last;
        if (j != last) {
            put(j, z);
            repairNode(j / 2);
        }
        h.position = -1;
        return item;
    }

    /** Restores the interval-heap invariants after the endpoints of node i changed. */
    private void repairNode(int i) {
        if (2 * i + 1 < size && order.compare(heap[2 * i].item, heap[2 * i + 1].item) > 0) {
            swap(2 * i, 2 * i + 1);
        }
        siftUpLow(i);
        siftUpHigh(i);
        siftDownLow(i);
        siftDownHigh(i);
    }

    private void siftUpLow(int i) {
        while (i > 0) {
            int p = (i - 1) / 2;
            if (order.compare(heap[2 * i].item, heap[2 * p].item) < 0) {
                swap(2 * i, 2 * p);
                i = p;
            } else {
                break;
            }
        }
    }

    private void siftUpHigh(int i) {
        while (i > 0) {
            int p = (i - 1) / 2;
            int hs = hiSlot(i);
            int ps = 2 * p + 1;
            if (order.compare(heap[hs].item, heap[ps].item) > 0) {
                swap(hs, ps);
                i = p;
            } else {
                break;
            }
        }
    }

    /** Child node with the smaller low endpoint, or -1 if none. */
    private int minChildLow(int i) {
        int nc = nodeCount();
        int c1 = 2 * i + 1;
        int c2 = 2 * i + 2;
        if (c1 >= nc) {
            return -1;
        }
        if (c2 >= nc) {
            return c1;
        }
        return order.compare(heap[2 * c1].item, heap[2 * c2].item) <= 0 ? c1 : c2;
    }

    /** Child node with the larger high endpoint, or -1 if none. */
    private int maxChildHigh(int i) {
        int nc = nodeCount();
        int c1 = 2 * i + 1;
        int c2 = 2 * i + 2;
        if (c1 >= nc) {
            return -1;
        }
        if (c2 >= nc) {
            return c1;
        }
        return order.compare(heap[hiSlot(c1)].item, heap[hiSlot(c2)].item) >= 0 ? c1 : c2;
    }

    private void siftDownLow(int i) {
        if (2 * i + 1 >= size) {
            return; // singleton node: no children
        }
        Handle<T> x = heap[2 * i];
        while (true) {
            int c = minChildLow(i);
            if (c < 0 || order.compare(heap[2 * c].item, x.item) >= 0) {
                put(2 * i, x);
                return;
            }
            put(2 * i, heap[2 * c]); // child's low moves up; hole now at 2c
            if (2 * c + 1 >= size) {
                put(2 * c, x); // singleton child takes the carried value
                return;
            }
            if (order.compare(x.item, heap[2 * c + 1].item) <= 0) {
                i = c; // carried value fits as low of c
            } else {
                Handle<T> t = heap[2 * c + 1];
                put(2 * c + 1, x); // x becomes high of c
                x = t;             // old high of c is carried down as low
                i = c;
            }
        }
    }

    private void siftDownHigh(int i) {
        if (2 * i + 1 >= size) {
            return; // singleton node: no children
        }
        Handle<T> x = heap[2 * i + 1];
        while (true) {
            int c = maxChildHigh(i);
            if (c < 0 || order.compare(heap[hiSlot(c)].item, x.item) <= 0) {
                put(2 * i + 1, x);
                return;
            }
            put(2 * i + 1, heap[hiSlot(c)]); // child's high moves up
            if (2 * c + 1 >= size) {
                put(2 * c, x); // singleton child takes the carried value
                return;
            }
            // hole is at 2c+1
            if (order.compare(x.item, heap[2 * c].item) >= 0) {
                i = c; // carried value fits as high of c
            } else {
                Handle<T> t = heap[2 * c];
                put(2 * c, x); // x becomes low of c
                x = t;         // old low of c is carried down as high
                i = c;
            }
        }
    }
}
