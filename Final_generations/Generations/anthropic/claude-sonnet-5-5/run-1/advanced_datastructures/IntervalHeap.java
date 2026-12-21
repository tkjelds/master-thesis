import java.lang.SuppressWarnings;

interface Order<T> {
    int compare(T left, T right);
}

/**
 * Opaque handle identifying one insertion. It carries no accessible state.
 * Only IntervalHeap can create instances (via a private subclass).
 */
@Handle.ThreadSafe
abstract class Handle<T> {
    @interface ThreadSafe {}

    Handle() {
    }
}

/**
 * Array-backed interval heap. Position 2i is the low endpoint of node i and
 * position 2i+1 is its high endpoint. A final node with a single element
 * stores it at 2i and acts as both endpoints.
 *
 * Concurrency design: structural mutations (add, delete, replace, deleteMin,
 * deleteMax) are linearized under one private monitor. findMin, findMax and
 * size never take that lock. They read a single volatile immutable snapshot,
 * published once at the end of every mutation, so they are O(1) and each one
 * observes a consistent state. Handle validity (owner, current position) is
 * checked under the lock, and a removed node's position is set to -1 forever,
 * so a stale handle can never target a later occupant of the same slot.
 */
@IntervalHeap.ThreadSafe
public class IntervalHeap<T> {
    @interface ThreadSafe {}


    private static final class Node<T> extends Handle<T> {
        final IntervalHeap<T> owner;
        T item;
        int pos; // guarded by owner.lock; -1 once removed

        Node(IntervalHeap<T> owner, T item) {
            this.owner = owner;
            this.item = item;
            this.pos = -1;
        }
    }

    private static final class Snap<T> {
        final T min;
        final T max;
        final int size;

        Snap(T min, T max, int size) {
            this.min = min;
            this.max = max;
            this.size = size;
        }
    }

    private final Order<T> order;
    private final Object lock = new Object();
    private Node<T>[] heap;
    private int n;
    private volatile Snap<T> snap;

    @SuppressWarnings("unchecked")
    public IntervalHeap(Order<T> order) {
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.order = order;
        this.heap = (Node<T>[]) new Node[16];
        this.n = 0;
        this.snap = new Snap<T>(null, null, 0);
    }

    // ---------------------------------------------------------------- API

    public Handle<T> add(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        Node<T> node = new Node<T>(this, item);
        synchronized (lock) {
            if (n == heap.length) {
                grow();
            }
            heap[n] = node;
            node.pos = n;
            n++;
            repair(n - 1);
            publish();
        }
        return node;
    }

    public T findMin() {
        Snap<T> s = snap;
        if (s.size == 0) {
            throw new IllegalStateException("empty");
        }
        return s.min;
    }

    public T findMax() {
        Snap<T> s = snap;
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
            T r = removeAt(0);
            publish();
            return r;
        }
    }

    public T deleteMax() {
        synchronized (lock) {
            if (n == 0) {
                throw new IllegalStateException("empty");
            }
            T r = removeAt(n == 1 ? 0 : 1);
            publish();
            return r;
        }
    }

    public T delete(Handle<T> handle) {
        if (handle == null) {
            throw new NullPointerException("handle");
        }
        Node<T> node = castHandle(handle);
        synchronized (lock) {
            checkLive(node);
            T r = removeAt(node.pos);
            publish();
            return r;
        }
    }

    public T replace(Handle<T> handle, T item) {
        if (handle == null || item == null) {
            throw new NullPointerException();
        }
        Node<T> node = castHandle(handle);
        synchronized (lock) {
            checkLive(node);
            T old = node.item;
            node.item = item;
            repair(node.pos);
            publish();
            return old;
        }
    }

    public int size() {
        return snap.size;
    }

    // ---------------------------------------------------------- internals

    @SuppressWarnings("unchecked")
    private Node<T> castHandle(Handle<T> handle) {
        if (!(handle instanceof Node)) {
            throw new IllegalArgumentException("foreign handle");
        }
        Node<?> raw = (Node<?>) handle;
        if (raw.owner != this) {
            throw new IllegalArgumentException("foreign handle");
        }
        return (Node<T>) raw;
    }

    private void checkLive(Node<T> node) {
        int p = node.pos;
        if (p < 0 || p >= n || heap[p] != node) {
            throw new IllegalArgumentException("invalid handle");
        }
    }

    private void publish() {
        if (n == 0) {
            snap = new Snap<T>(null, null, 0);
        } else {
            T mn = heap[0].item;
            T mx = (n == 1) ? mn : heap[1].item;
            snap = new Snap<T>(mn, mx, n);
        }
    }

    @SuppressWarnings("unchecked")
    private void grow() {
        Node<T>[] bigger = (Node<T>[]) new Node[heap.length * 2];
        for (int i = 0; i < n; i++) {
            bigger[i] = heap[i];
        }
        heap = bigger;
    }

    private int cmp(int p, int q) {
        return order.compare(heap[p].item, heap[q].item);
    }

    private void swap(int p, int q) {
        Node<T> a = heap[p];
        Node<T> b = heap[q];
        heap[p] = b;
        b.pos = p;
        heap[q] = a;
        a.pos = q;
    }

    private T removeAt(int p) {
        Node<T> removed = heap[p];
        Node<T> last = heap[n - 1];
        heap[n - 1] = null;
        n--;
        if (p < n) {
            heap[p] = last;
            last.pos = p;
            repair(p);
        }
        removed.pos = -1;
        return removed.item;
    }

    /** The value at position p changed (or was newly placed); restore invariants. */
    private void repair(int p) {
        int i = p >> 1;
        int lo = 2 * i;
        int hi = lo + 1;
        if (hi < n) {
            if (p == lo) {
                if (cmp(lo, hi) > 0) {
                    swap(lo, hi);
                    siftUpMax(hi);
                    siftDownMin(i);
                } else {
                    siftUpMin(lo);
                    siftDownMin(i);
                }
            } else {
                if (cmp(hi, lo) < 0) {
                    swap(lo, hi);
                    siftUpMin(lo);
                    siftDownMax(i);
                } else {
                    siftUpMax(hi);
                    siftDownMax(i);
                }
            }
        } else {
            // lone final node: element acts as both endpoints
            if (i > 0) {
                int j = (i - 1) >> 1;
                if (cmp(p, 2 * j) < 0) {
                    siftUpMin(p);
                } else if (cmp(p, 2 * j + 1) > 0) {
                    siftUpMax(p);
                }
            }
        }
    }

    private void siftUpMin(int p) {
        int i = p >> 1;
        while (i > 0) {
            int j = (i - 1) >> 1;
            if (cmp(2 * i, 2 * j) < 0) {
                swap(2 * i, 2 * j);
                i = j;
            } else {
                break;
            }
        }
    }

    private void siftUpMax(int p) {
        int q = p;
        while ((q >> 1) > 0) {
            int i = q >> 1;
            int j = (i - 1) >> 1;
            int hp = 2 * j + 1;
            if (cmp(q, hp) > 0) {
                swap(q, hp);
                q = hp;
            } else {
                break;
            }
        }
    }

    private int highPos(int node) {
        int h = 2 * node + 1;
        return h < n ? h : 2 * node;
    }

    private void siftDownMin(int i) {
        while (true) {
            int c1 = 2 * i + 1;
            int c2 = 2 * i + 2;
            if (2 * c1 >= n) {
                return;
            }
            int best = c1;
            if (2 * c2 < n && cmp(2 * c2, 2 * c1) < 0) {
                best = c2;
            }
            if (cmp(2 * best, 2 * i) < 0) {
                swap(2 * best, 2 * i);
                if (2 * best + 1 < n && cmp(2 * best, 2 * best + 1) > 0) {
                    swap(2 * best, 2 * best + 1);
                }
                i = best;
            } else {
                return;
            }
        }
    }

    private void siftDownMax(int i) {
        while (true) {
            int c1 = 2 * i + 1;
            int c2 = 2 * i + 2;
            if (2 * c1 >= n) {
                return;
            }
            int best = c1;
            if (2 * c2 < n && cmp(highPos(c2), highPos(c1)) > 0) {
                best = c2;
            }
            int bh = highPos(best);
            if (cmp(bh, 2 * i + 1) > 0) {
                swap(bh, 2 * i + 1);
                if (2 * best + 1 < n && cmp(2 * best, 2 * best + 1) > 0) {
                    swap(2 * best, 2 * best + 1);
                }
                i = best;
            } else {
                return;
            }
        }
    }
}
