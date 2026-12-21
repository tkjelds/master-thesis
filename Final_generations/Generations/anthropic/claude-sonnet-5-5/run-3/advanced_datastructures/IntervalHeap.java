import java.io.Serializable;

interface Order<T> {
    int compare(T left, T right);
}

/** Opaque handle identifying one insertion. It exposes no state or operations. */
interface Handle<T> {
}

/**
 * Concurrent double-ended priority queue backed by an array interval heap.
 *
 * Concurrency design:
 * - findMin, findMax and size are lock-free and O(1). They read an immutable
 *   snapshot published through a volatile field. The volatile write inside the
 *   mutation's critical section is the linearization point of each mutation.
 * - Mutations (add, delete, replace, deleteMin, deleteMax) take a private
 *   monitor that guards only the heap array and the handle positions. Handle
 *   validity is checked under that monitor, so a handle that was removed
 *   (position -1) can never target a later occupant of the same array slot.
 * - Operations never block waiting for a condition. Empty extremum operations
 *   throw IllegalStateException immediately.
 */
@IntervalHeap.ThreadSafe
public class IntervalHeap<T> {
    @interface ThreadSafe {}


    private static final class Entry<T> implements Handle<T> {
        final IntervalHeap<T> owner;
        T item;      // guarded by owner.lock
        int pos;     // guarded by owner.lock; -1 once removed

        Entry(IntervalHeap<T> owner, T item) {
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

    // Guarded by lock. Flat layout: node i has low at 2i and high at 2i+1.
    // If 2i+1 >= n, the node is a final singleton acting as both endpoints.
    private Entry<T>[] a;
    private int n;

    private volatile Snapshot<T> snap = new Snapshot<T>(null, null, 0);

    @SuppressWarnings("unchecked")
    public IntervalHeap(Order<T> order) {
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.order = order;
        this.a = (Entry<T>[]) new Entry[16];
        this.n = 0;
    }

    // ---------------------------------------------------------------- API

    public Handle<T> add(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        Entry<T> e = new Entry<T>(this, item);
        synchronized (lock) {
            if (n == a.length) {
                @SuppressWarnings("unchecked")
                Entry<T>[] bigger = (Entry<T>[]) new Entry[a.length * 2];
                System.arraycopy(a, 0, bigger, 0, n);
                a = bigger;
            }
            int pos = n;
            a[pos] = e;
            e.pos = pos;
            n++;
            if ((pos & 1) == 0) {
                int i = pos >> 1;
                if (i > 0) {
                    int p = (i - 1) >> 1;
                    if (cmp(pos, 2 * p) < 0) {
                        swap(pos, 2 * p);
                        bubbleUpMin(p);
                    } else if (cmp(pos, 2 * p + 1) > 0) {
                        swap(pos, 2 * p + 1);
                        bubbleUpMax(p);
                    }
                }
            } else {
                int i = pos >> 1;
                if (cmp(pos, pos - 1) < 0) {
                    swap(pos, pos - 1);
                }
                bubbleUpMin(i);
                bubbleUpMax(i);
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
            return removeAt(0);
        }
    }

    public T deleteMax() {
        synchronized (lock) {
            if (n == 0) {
                throw new IllegalStateException("empty");
            }
            return removeAt(n >= 2 ? 1 : 0);
        }
    }

    public T delete(Handle<T> handle) {
        Entry<T> e = check(handle);
        synchronized (lock) {
            if (e.pos < 0) {
                throw new IllegalArgumentException("handle is no longer valid");
            }
            return removeAt(e.pos);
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
            if (e.pos < 0) {
                throw new IllegalArgumentException("handle is no longer valid");
            }
            T old = e.item;
            e.item = item;
            fix(e.pos >> 1);
            publish();
            return old;
        }
    }

    public int size() {
        return snap.size;
    }

    // ------------------------------------------------------------ internals

    @SuppressWarnings("unchecked")
    private Entry<T> check(Handle<T> handle) {
        if (handle == null) {
            throw new NullPointerException("handle");
        }
        if (!(handle instanceof Entry)) {
            throw new IllegalArgumentException("foreign handle");
        }
        Entry<T> e = (Entry<T>) handle;
        if (e.owner != this) {
            throw new IllegalArgumentException("foreign handle");
        }
        return e;
    }

    // Caller holds lock.
    private void publish() {
        if (n == 0) {
            snap = new Snapshot<T>(null, null, 0);
        } else {
            T min = a[0].item;
            T max = n >= 2 ? a[1].item : a[0].item;
            snap = new Snapshot<T>(min, max, n);
        }
    }

    // Caller holds lock.
    private T removeAt(int pos) {
        Entry<T> removed = a[pos];
        Entry<T> last = a[n - 1];
        a[n - 1] = null;
        n--;
        if (pos != n) {
            a[pos] = last;
            last.pos = pos;
            fix(pos >> 1);
        }
        removed.pos = -1;
        publish();
        return removed.item;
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

    private int hi(int node) {
        int p = 2 * node + 1;
        return p < n ? p : 2 * node;
    }

    // Restore all invariants after one endpoint of node i changed arbitrarily.
    private void fix(int i) {
        if (2 * i + 1 < n && cmp(2 * i, 2 * i + 1) > 0) {
            swap(2 * i, 2 * i + 1);
        }
        bubbleUpMin(i);
        bubbleUpMax(i);
        siftDownMin(i);
        siftDownMax(i);
    }

    private void bubbleUpMin(int i) {
        while (i > 0) {
            int p = (i - 1) >> 1;
            if (cmp(2 * i, 2 * p) < 0) {
                swap(2 * i, 2 * p);
                i = p;
            } else {
                break;
            }
        }
    }

    private void bubbleUpMax(int i) {
        while (i > 0) {
            int p = (i - 1) >> 1;
            int h = hi(i);
            if (cmp(h, 2 * p + 1) > 0) {
                swap(h, 2 * p + 1);
                i = p;
            } else {
                break;
            }
        }
    }

    private void siftDownMin(int i) {
        int nodes = (n + 1) >> 1;
        while (true) {
            int c = 2 * i + 1;
            if (c >= nodes) {
                break;
            }
            if (c + 1 < nodes && cmp(2 * (c + 1), 2 * c) < 0) {
                c = c + 1;
            }
            if (cmp(2 * c, 2 * i) < 0) {
                swap(2 * c, 2 * i);
                if (2 * c + 1 < n && cmp(2 * c, 2 * c + 1) > 0) {
                    swap(2 * c, 2 * c + 1);
                }
                i = c;
            } else {
                break;
            }
        }
    }

    private void siftDownMax(int i) {
        int nodes = (n + 1) >> 1;
        while (true) {
            int c = 2 * i + 1;
            if (c >= nodes) {
                break;
            }
            if (c + 1 < nodes && cmp(hi(c + 1), hi(c)) > 0) {
                c = c + 1;
            }
            int hc = hi(c);
            int hp = hi(i);
            if (cmp(hc, hp) > 0) {
                swap(hc, hp);
                if (2 * c + 1 < n && cmp(2 * c, 2 * c + 1) > 0) {
                    swap(2 * c, 2 * c + 1);
                }
                i = c;
            } else {
                break;
            }
        }
    }
}
