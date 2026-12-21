import java.lang.reflect.Array;

@ConcurrentBag.ThreadSafe
public class ConcurrentBag<T> {
    @interface ThreadSafe {}


    private static final int STRIPE_BITS = 4;
    private static final int STRIPES = 1 << STRIPE_BITS;
    private static final int MASK = STRIPES - 1;

    private static final class Node {
        final Object item;
        final int hash;
        int count;
        Node next;

        Node(Object item, int hash, int count, Node next) {
            this.item = item;
            this.hash = hash;
            this.count = count;
            this.next = next;
        }
    }

    // Each stripe is guarded by its own intrinsic monitor.
    private static final class Stripe {
        Node[] table = new Node[8];
        int distinct = 0;
        int total = 0;

        private int index(int spread, int len) {
            return (spread >>> STRIPE_BITS) & (len - 1);
        }

        // caller holds lock
        void add(Object item, int spread, int n) {
            int idx = index(spread, table.length);
            for (Node e = table[idx]; e != null; e = e.next) {
                if (e.hash == spread && e.item.equals(item)) {
                    e.count += n;
                    total += n;
                    return;
                }
            }
            table[idx] = new Node(item, spread, n, table[idx]);
            distinct++;
            total += n;
            if (distinct > table.length * 3 / 4) {
                resize();
            }
        }

        private void resize() {
            Node[] old = table;
            Node[] nt = new Node[old.length * 2];
            for (int i = 0; i < old.length; i++) {
                Node e = old[i];
                while (e != null) {
                    Node nx = e.next;
                    int idx = index(e.hash, nt.length);
                    e.next = nt[idx];
                    nt[idx] = e;
                    e = nx;
                }
            }
            table = nt;
        }

        // caller holds lock; removes up to n occurrences, returns number removed
        int remove(Object item, int spread, int n) {
            int idx = index(spread, table.length);
            Node prev = null;
            for (Node e = table[idx]; e != null; prev = e, e = e.next) {
                if (e.hash == spread && e.item.equals(item)) {
                    int r = Math.min(n, e.count);
                    e.count -= r;
                    total -= r;
                    if (e.count == 0) {
                        unlink(idx, prev, e);
                    }
                    return r;
                }
            }
            return 0;
        }

        private void unlink(int idx, Node prev, Node e) {
            if (prev == null) {
                table[idx] = e.next;
            } else {
                prev.next = e.next;
            }
            distinct--;
        }

        // caller holds lock
        int count(Object item, int spread) {
            int idx = index(spread, table.length);
            for (Node e = table[idx]; e != null; e = e.next) {
                if (e.hash == spread && e.item.equals(item)) {
                    return e.count;
                }
            }
            return 0;
        }

        // caller holds lock; removes one arbitrary occurrence or returns null
        Object removeAny() {
            if (total == 0) {
                return null;
            }
            for (int i = 0; i < table.length; i++) {
                Node prev = null;
                for (Node e = table[i]; e != null; prev = e, e = e.next) {
                    if (e.count > 0) {
                        Object it = e.item;
                        e.count--;
                        total--;
                        if (e.count == 0) {
                            unlink(i, prev, e);
                        }
                        return it;
                    }
                }
            }
            return null;
        }

        // caller holds lock
        int fill(Object[] out, int pos) {
            for (int i = 0; i < table.length; i++) {
                for (Node e = table[i]; e != null; e = e.next) {
                    for (int k = 0; k < e.count; k++) {
                        out[pos++] = e.item;
                    }
                }
            }
            return pos;
        }

        // caller holds lock
        void clear() {
            table = new Node[8];
            distinct = 0;
            total = 0;
        }
    }

    private final Stripe[] stripes = new Stripe[STRIPES];

    // Wait/notify support for blocking take().
    private final Object waitLock = new Object();
    private volatile int waiters = 0; // modified only while holding waitLock
    private long version = 0;         // guarded by waitLock

    public ConcurrentBag() {
        for (int i = 0; i < STRIPES; i++) {
            stripes[i] = new Stripe();
        }
    }

    private static int spread(Object o) {
        int h = o.hashCode();
        return h ^ (h >>> 16) ^ (h >>> 7);
    }

    private static void checkNotNull(Object o) {
        if (o == null) {
            throw new NullPointerException("null items are not permitted");
        }
    }

    private void signalAdded() {
        if (waiters > 0) {
            synchronized (waitLock) {
                version++;
                waitLock.notifyAll();
            }
        }
    }

    /** Adds one occurrence of item. */
    public void add(T item) {
        add(item, 1);
    }

    /** Adds n occurrences of item atomically. */
    public void add(T item, int n) {
        checkNotNull(item);
        if (n < 0) {
            throw new IllegalArgumentException("n must be non-negative");
        }
        if (n == 0) {
            return;
        }
        int h = spread(item);
        Stripe s = stripes[h & MASK];
        synchronized (s) {
            s.add(item, h, n);
        }
        signalAdded();
    }

    /** Removes one occurrence of item; returns true if one was present. */
    public boolean remove(Object item) {
        checkNotNull(item);
        int h = spread(item);
        Stripe s = stripes[h & MASK];
        synchronized (s) {
            return s.remove(item, h, 1) == 1;
        }
    }

    /** Removes all occurrences of item; returns number removed. */
    public int removeAll(Object item) {
        checkNotNull(item);
        int h = spread(item);
        Stripe s = stripes[h & MASK];
        synchronized (s) {
            return s.remove(item, h, Integer.MAX_VALUE);
        }
    }

    /** Number of occurrences of item. */
    public int count(Object item) {
        checkNotNull(item);
        int h = spread(item);
        Stripe s = stripes[h & MASK];
        synchronized (s) {
            return s.count(item, h);
        }
    }

    public boolean contains(Object item) {
        return count(item) > 0;
    }

    @SuppressWarnings("unchecked")
    private T tryRemoveAny() {
        int start = (int) Thread.currentThread().getId() & MASK;
        for (int i = 0; i < STRIPES; i++) {
            Stripe s = stripes[(start + i) & MASK];
            Object o;
            synchronized (s) {
                o = s.removeAny();
            }
            if (o != null) {
                return (T) o;
            }
        }
        return null;
    }

    /** Removes and returns an arbitrary item, or null if the bag is empty (non-blocking). */
    public T poll() {
        return tryRemoveAny();
    }

    /** Removes and returns an arbitrary item, blocking while the bag is empty. */
    public T take() throws InterruptedException {
        T r = tryRemoveAny();
        if (r != null) {
            return r;
        }
        synchronized (waitLock) {
            waiters++;
        }
        try {
            while (true) {
                long seen;
                synchronized (waitLock) {
                    seen = version;
                }
                r = tryRemoveAny();
                if (r != null) {
                    return r;
                }
                synchronized (waitLock) {
                    while (version == seen) {
                        waitLock.wait();
                    }
                }
            }
        } finally {
            synchronized (waitLock) {
                waiters--;
            }
        }
    }

    private int sizeFrom(int i) {
        if (i == STRIPES) {
            int sum = 0;
            for (int k = 0; k < STRIPES; k++) {
                sum += stripes[k].total;
            }
            return sum;
        }
        synchronized (stripes[i]) {
            return sizeFrom(i + 1);
        }
    }

    private Object[] snapshotFrom(int i) {
        if (i == STRIPES) {
            int sum = 0;
            for (int k = 0; k < STRIPES; k++) {
                sum += stripes[k].total;
            }
            Object[] out = new Object[sum];
            int pos = 0;
            for (int k = 0; k < STRIPES; k++) {
                pos = stripes[k].fill(out, pos);
            }
            return out;
        }
        synchronized (stripes[i]) {
            return snapshotFrom(i + 1);
        }
    }

    /** Atomic snapshot of the total number of items (with multiplicity). */
    public int size() {
        return sizeFrom(0);
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    /** Atomic snapshot of contents, each item repeated by its multiplicity. */
    public Object[] toArray() {
        return snapshotFrom(0);
    }

    /** Removes all items. */
    public void clear() {
        clearFrom(0);
    }

    private void clearFrom(int i) {
        if (i == STRIPES) {
            for (int k = 0; k < STRIPES; k++) {
                stripes[k].clear();
            }
            return;
        }
        synchronized (stripes[i]) {
            clearFrom(i + 1);
        }
    }
}
