import java.lang.System;

interface Order<T> {
    int compare(T left, T right);
}

/** Opaque handle identifying one insertion into an IntervalHeap. */
interface Handle<T> {
}

/**
 * Concurrent array-backed interval heap with update handles.
 *
 * Concurrency design:
 * - findMin, findMax and size are lock-free. They read one immutable volatile
 *   snapshot that is published at the linearization point of each mutation.
 * - Mutations (add, deleteMin, deleteMax, delete, replace) take a short
 *   structural critical section on an internal monitor.
 * - Null arguments, foreign handles and already-invalidated handles are
 *   rejected without taking the structure lock where possible. Validity is
 *   rechecked under the lock.
 * - Empty-extremum operations never block; they throw IllegalStateException.
 *
 * Layout: node k occupies slots 2k (low) and 2k+1 (high). A final singleton
 * node (only slot 2k present) acts as both endpoints.
 */
@IntervalHeap.ThreadSafe
public class IntervalHeap<T> {
    @interface ThreadSafe {}


    private static final class Entry<T> implements Handle<T> {
        final Object owner;
        T item;          // guarded by lock
        int pos;         // guarded by lock
        volatile boolean live;

        Entry(Object owner, T item) {
            this.owner = owner;
            this.item = item;
            this.pos = -1;
        }
    }

    private static final class Snapshot<T> {
        final T min;
        final T max;
        final int size;

        Snapshot(T min, T max, int size) {
            this.min = min;
            this.max = max;
            this.size = size;
        }
    }

    private final Order<T> order;
    private final Object lock = new Object();
    private Entry<T>[] a;
    private int n;
    private volatile Snapshot<T> snap;

    @SuppressWarnings("unchecked")
    public IntervalHeap(Order<T> order) {
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.order = order;
        this.a = (Entry<T>[]) new Entry[16];
        this.n = 0;
        this.snap = new Snapshot<T>(null, null, 0);
    }

    // ---------- public API ----------

    public Handle<T> add(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        Entry<T> e = new Entry<T>(this, item);
        synchronized (lock) {
            if (n == a.length) {
                grow();
            }
            int i = n++;
            a[i] = e;
            e.pos = i;
            e.live = true;
            if ((i & 1) == 0) {
                if (i >= 2) {
                    int j = siftUpMin(i);
                    if (j == i) {
                        siftUpMax(i);
                    }
                }
            } else {
                if (cmp(i - 1, i) > 0) {
                    swap(i - 1, i);
                    siftUpMin(i - 1);
                } else {
                    siftUpMax(i);
                }
            }
            publish();
        }
        return e;
    }

    public T findMin() {
        Snapshot<T> s = snap;
        if (s.size == 0) {
            throw new IllegalStateException("empty");
        }
        return s.min;
    }

    public T findMax() {
        Snapshot<T> s = snap;
        if (s.size == 0) {
            throw new IllegalStateException("empty");
        }
        return s.max;
    }

    public T deleteMin() {
        synchronized (lock) {
            if (n == 0) {
                throw new IllegalStateException("empty");
            }
            Entry<T> e = removeAt(0);
            publish();
            return e.item;
        }
    }

    public T deleteMax() {
        synchronized (lock) {
            if (n == 0) {
                throw new IllegalStateException("empty");
            }
            Entry<T> e = removeAt(n == 1 ? 0 : 1);
            publish();
            return e.item;
        }
    }

    public T delete(Handle<T> handle) {
        Entry<T> e = check(handle);
        synchronized (lock) {
            if (!e.live) {
                throw new IllegalArgumentException("invalid handle");
            }
            removeAt(e.pos);
            publish();
            return e.item;
        }
    }

    public T replace(Handle<T> handle, T item) {
        if (handle == null) {
            throw new NullPointerException("handle");
        }
        if (item == null) {
            throw new NullPointerException("item");
        }
        Entry<T> e = check(handle);
        synchronized (lock) {
            if (!e.live) {
                throw new IllegalArgumentException("invalid handle");
            }
            T old = e.item;
            e.item = item;
            repair(e.pos);
            publish();
            return old;
        }
    }

    public int size() {
        return snap.size;
    }

    // ---------- internals ----------

    @SuppressWarnings("unchecked")
    private Entry<T> check(Handle<T> handle) {
        if (handle == null) {
            throw new NullPointerException("handle");
        }
        if (!(handle instanceof Entry)) {
            throw new IllegalArgumentException("foreign handle");
        }
        Entry<?> raw = (Entry<?>) handle;
        if (raw.owner != this) {
            throw new IllegalArgumentException("foreign handle");
        }
        Entry<T> e = (Entry<T>) raw;
        if (!e.live) {
            throw new IllegalArgumentException("invalid handle");
        }
        return e;
    }

    private void publish() {
        if (n == 0) {
            snap = new Snapshot<T>(null, null, 0);
        } else {
            T min = a[0].item;
            T max = (n == 1) ? a[0].item : a[1].item;
            snap = new Snapshot<T>(min, max, n);
        }
    }

    @SuppressWarnings("unchecked")
    private void grow() {
        Entry<T>[] b = (Entry<T>[]) new Entry[a.length * 2];
        System.arraycopy(a, 0, b, 0, n);
        a = b;
    }

    private int cmp(int i, int j) {
        return order.compare(a[i].item, a[j].item);
    }

    private void swap(int i, int j) {
        Entry<T> t = a[i];
        a[i] = a[j];
        a[j] = t;
        a[i].pos = i;
        a[j].pos = j;
    }

    // Removes the entry at slot i; invalidates it. Caller holds lock.
    private Entry<T> removeAt(int i) {
        Entry<T> removed = a[i];
        int last = n - 1;
        Entry<T> y = a[last];
        a[last] = null;
        n--;
        if (i != last) {
            a[i] = y;
            y.pos = i;
            repair(i);
        }
        removed.live = false;
        removed.pos = -1;
        return removed;
    }

    // Slot i holds a possibly misplaced entry; everything else is valid.
    private void repair(int i) {
        if ((i & 1) == 0) {
            if (i + 1 < n) {
                if (cmp(i, i + 1) > 0) {
                    swap(i, i + 1);
                    siftUpMax(i + 1);
                    siftDownMin(i);
                } else {
                    int j = siftUpMin(i);
                    if (j == i) {
                        siftDownMin(i);
                    }
                }
            } else {
                int j = siftUpMin(i);
                if (j == i) {
                    siftUpMax(i);
                }
            }
        } else {
            if (cmp(i - 1, i) > 0) {
                swap(i - 1, i);
                siftUpMin(i - 1);
                siftDownMax(i);
            } else {
                int j = siftUpMax(i);
                if (j == i) {
                    siftDownMax(i);
                }
            }
        }
    }

    private int siftUpMin(int i) {
        while (i >= 2) {
            int p = ((i / 2) - 1) / 2;
            int pl = 2 * p;
            if (cmp(i, pl) < 0) {
                swap(i, pl);
                i = pl;
            } else {
                break;
            }
        }
        return i;
    }

    private int siftUpMax(int i) {
        while (i >= 2) {
            int p = ((i / 2) - 1) / 2;
            int ph = 2 * p + 1;
            if (cmp(i, ph) > 0) {
                swap(i, ph);
                i = ph;
            } else {
                break;
            }
        }
        return i;
    }

    // i is a low slot whose value is <= its node's high endpoint.
    private void siftDownMin(int i) {
        while (true) {
            int k = i / 2;
            int c1 = 4 * k + 2;
            int c2 = 4 * k + 4;
            if (c1 >= n) {
                break;
            }
            int m = c1;
            if (c2 < n && cmp(c2, c1) < 0) {
                m = c2;
            }
            if (cmp(m, i) >= 0) {
                break;
            }
            swap(m, i);
            if (m + 1 < n && cmp(m, m + 1) > 0) {
                swap(m, m + 1);
            }
            i = m;
        }
    }

    private int maxSlot(int node) {
        return (2 * node + 1 < n) ? 2 * node + 1 : 2 * node;
    }

    // i is a high slot whose value is >= its node's low endpoint.
    private void siftDownMax(int i) {
        while (true) {
            int k = i / 2;
            int j1 = 2 * k + 1;
            int j2 = 2 * k + 2;
            if (2 * j1 >= n) {
                break;
            }
            int m = maxSlot(j1);
            if (2 * j2 < n) {
                int s = maxSlot(j2);
                if (cmp(s, m) > 0) {
                    m = s;
                }
            }
            if (cmp(m, i) <= 0) {
                break;
            }
            swap(m, i);
            if ((m & 1) == 1 && cmp(m - 1, m) > 0) {
                swap(m - 1, m);
            }
            i = m;
        }
    }
}
