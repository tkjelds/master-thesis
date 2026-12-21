@ConcurrentBag.ThreadSafe
public class ConcurrentBag<T> {
    @interface ThreadSafe {}


    private static final int STRIPES = 16; // power of two
    private static final int STRIPE_SHIFT = 4;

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

    private static final class Stripe {
        Node[] table = new Node[8];
        int distinct = 0;
        long total = 0;
    }

    private final Stripe[] stripes = new Stripe[STRIPES];

    // Used only for threads blocked in take() and for waking them.
    private final Object waitLock = new Object();
    private volatile int waiters = 0;

    public ConcurrentBag() {
        for (int i = 0; i < STRIPES; i++) {
            stripes[i] = new Stripe();
        }
    }

    private static int spread(Object o) {
        int h = o.hashCode();
        return h ^ (h >>> 16);
    }

    private static int tableIndex(int hash, int length) {
        return (hash >>> STRIPE_SHIFT) & (length - 1);
    }

    // ---------------------------------------------------------------- add

    public void add(T item) {
        add(item, 1);
    }

    public void add(T item, int copies) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        if (copies < 0) {
            throw new IllegalArgumentException("copies < 0");
        }
        if (copies == 0) {
            return;
        }
        int h = spread(item);
        Stripe s = stripes[h & (STRIPES - 1)];
        synchronized (s) {
            Node[] tab = s.table;
            int idx = tableIndex(h, tab.length);
            Node n = tab[idx];
            while (n != null) {
                if (n.hash == h && (n.item == item || n.item.equals(item))) {
                    break;
                }
                n = n.next;
            }
            if (n != null) {
                n.count += copies;
            } else {
                tab[idx] = new Node(item, h, copies, tab[idx]);
                s.distinct++;
                if (s.distinct > tab.length * 3 / 4) {
                    resize(s);
                }
            }
            s.total += copies;
        }
        // Wake blocked takers (after releasing the stripe lock).
        if (waiters > 0) {
            synchronized (waitLock) {
                waitLock.notifyAll();
            }
        }
    }

    private static void resize(Stripe s) {
        Node[] old = s.table;
        Node[] nt = new Node[old.length * 2];
        for (int i = 0; i < old.length; i++) {
            Node n = old[i];
            while (n != null) {
                Node next = n.next;
                int idx = tableIndex(n.hash, nt.length);
                n.next = nt[idx];
                nt[idx] = n;
                n = next;
            }
        }
        s.table = nt;
    }

    // ------------------------------------------------------------- remove

    /** Removes one occurrence of item. Returns true if one was removed. */
    public boolean remove(T item) {
        return remove(item, 1) == 1;
    }

    /** Removes up to maxCopies occurrences; returns the number actually removed. */
    public int remove(T item, int maxCopies) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        if (maxCopies < 0) {
            throw new IllegalArgumentException("maxCopies < 0");
        }
        if (maxCopies == 0) {
            return 0;
        }
        int h = spread(item);
        Stripe s = stripes[h & (STRIPES - 1)];
        synchronized (s) {
            Node[] tab = s.table;
            int idx = tableIndex(h, tab.length);
            Node prev = null;
            Node n = tab[idx];
            while (n != null) {
                if (n.hash == h && (n.item == item || n.item.equals(item))) {
                    int removed = Math.min(maxCopies, n.count);
                    n.count -= removed;
                    s.total -= removed;
                    if (n.count == 0) {
                        if (prev == null) {
                            tab[idx] = n.next;
                        } else {
                            prev.next = n.next;
                        }
                        s.distinct--;
                    }
                    return removed;
                }
                prev = n;
                n = n.next;
            }
            return 0;
        }
    }

    // ------------------------------------------------------------ queries

    public boolean contains(T item) {
        return count(item) > 0;
    }

    /** Number of occurrences of item. */
    public int count(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        int h = spread(item);
        Stripe s = stripes[h & (STRIPES - 1)];
        synchronized (s) {
            Node[] tab = s.table;
            Node n = tab[tableIndex(h, tab.length)];
            while (n != null) {
                if (n.hash == h && (n.item == item || n.item.equals(item))) {
                    return n.count;
                }
                n = n.next;
            }
            return 0;
        }
    }

    /** Atomic (linearizable) total number of elements. */
    public int size() {
        long t = sizeFrom(0);
        return t > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) t;
    }

    private long sizeFrom(int i) {
        if (i == STRIPES) {
            long sum = 0;
            for (int k = 0; k < STRIPES; k++) {
                sum += stripes[k].total;
            }
            return sum;
        }
        synchronized (stripes[i]) {
            return sizeFrom(i + 1);
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    /** Atomic snapshot of all elements (with repetition). */
    public Object[] toArray() {
        return snapshotFrom(0);
    }

    private Object[] snapshotFrom(int i) {
        if (i == STRIPES) {
            long sum = 0;
            for (int k = 0; k < STRIPES; k++) {
                sum += stripes[k].total;
            }
            Object[] result = new Object[(int) sum];
            int pos = 0;
            for (int k = 0; k < STRIPES; k++) {
                Node[] tab = stripes[k].table;
                for (int b = 0; b < tab.length; b++) {
                    for (Node n = tab[b]; n != null; n = n.next) {
                        for (int c = 0; c < n.count; c++) {
                            result[pos++] = n.item;
                        }
                    }
                }
            }
            return result;
        }
        synchronized (stripes[i]) {
            return snapshotFrom(i + 1);
        }
    }

    /** Atomically removes all elements. */
    public void clear() {
        clearFrom(0);
    }

    private void clearFrom(int i) {
        if (i == STRIPES) {
            for (int k = 0; k < STRIPES; k++) {
                Stripe s = stripes[k];
                s.table = new Node[8];
                s.distinct = 0;
                s.total = 0;
            }
            return;
        }
        synchronized (stripes[i]) {
            clearFrom(i + 1);
        }
    }

    // --------------------------------------------------------------- take

    /**
     * Removes and returns an arbitrary element, or returns null if the bag
     * is empty at the time of examination.
     */
    @SuppressWarnings("unchecked")
    public T tryTake() {
        int start = (int) (Thread.currentThread().getId() * 31) & (STRIPES - 1);
        for (int k = 0; k < STRIPES; k++) {
            Stripe s = stripes[(start + k) & (STRIPES - 1)];
            synchronized (s) {
                if (s.total == 0) {
                    continue;
                }
                Node[] tab = s.table;
                for (int b = 0; b < tab.length; b++) {
                    Node prev = null;
                    Node n = tab[b];
                    if (n != null) {
                        Object item = n.item;
                        n.count--;
                        s.total--;
                        if (n.count == 0) {
                            if (prev == null) {
                                tab[b] = n.next;
                            } else {
                                prev.next = n.next;
                            }
                            s.distinct--;
                        }
                        return (T) item;
                    }
                }
            }
        }
        return null;
    }

    /**
     * Removes and returns an arbitrary element, blocking while the bag is empty.
     */
    public T take() throws InterruptedException {
        T r = tryTake();
        if (r != null) {
            return r;
        }
        synchronized (waitLock) {
            waiters++;
            try {
                while ((r = tryTake()) == null) {
                    waitLock.wait();
                }
                return r;
            } finally {
                waiters--;
            }
        }
    }
}
