import java.lang.reflect.Array;

@ConcurrentBag.ThreadSafe
public class ConcurrentBag<E> {
    @interface ThreadSafe {}


    private static final int SEG_BITS = 4;
    private static final int SEGMENTS = 1 << SEG_BITS;
    private static final int SEG_MASK = SEGMENTS - 1;

    private static final class Node {
        final Object item;
        final int hash;
        long count;
        Node next;

        Node(Object item, int hash, long count, Node next) {
            this.item = item;
            this.hash = hash;
            this.count = count;
            this.next = next;
        }
    }

    private static final class Segment {
        final Object lock = new Object();
        Node[] table = new Node[8];
        int distinct = 0;
        long total = 0;
    }

    private final Segment[] segments = new Segment[SEGMENTS];

    // Used only for blocking take() coordination.
    private final Object waitLock = new Object();
    private volatile int waiters = 0; // modified only while holding waitLock

    public ConcurrentBag() {
        for (int i = 0; i < SEGMENTS; i++) {
            segments[i] = new Segment();
        }
    }

    private static int spread(Object o) {
        int h = o.hashCode();
        return h ^ (h >>> 16);
    }

    // ---------------------------------------------------------------- add

    public void add(E item) {
        add(item, 1);
    }

    public void add(E item, int copies) {
        if (item == null) {
            throw new NullPointerException("null items are not permitted");
        }
        if (copies < 0) {
            throw new IllegalArgumentException("copies must be non-negative");
        }
        if (copies == 0) {
            return;
        }
        int h = spread(item);
        Segment s = segments[h & SEG_MASK];
        synchronized (s.lock) {
            Node[] tab = s.table;
            int idx = (h >>> SEG_BITS) & (tab.length - 1);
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
        // Wake blocked takers (if any). Segment lock is not held here.
        if (waiters > 0) {
            synchronized (waitLock) {
                waitLock.notifyAll();
            }
        }
    }

    private static void resize(Segment s) {
        Node[] old = s.table;
        Node[] nt = new Node[old.length * 2];
        int mask = nt.length - 1;
        for (int i = 0; i < old.length; i++) {
            Node n = old[i];
            while (n != null) {
                Node next = n.next;
                int idx = (n.hash >>> SEG_BITS) & mask;
                n.next = nt[idx];
                nt[idx] = n;
                n = next;
            }
        }
        s.table = nt;
    }

    // ------------------------------------------------------------- remove

    /** Removes one occurrence of the item; returns true if one was removed. */
    public boolean remove(E item) {
        if (item == null) {
            return false;
        }
        int h = spread(item);
        Segment s = segments[h & SEG_MASK];
        synchronized (s.lock) {
            Node[] tab = s.table;
            int idx = (h >>> SEG_BITS) & (tab.length - 1);
            Node prev = null;
            Node n = tab[idx];
            while (n != null) {
                if (n.hash == h && (n.item == item || n.item.equals(item))) {
                    n.count--;
                    s.total--;
                    if (n.count == 0) {
                        if (prev == null) {
                            tab[idx] = n.next;
                        } else {
                            prev.next = n.next;
                        }
                        s.distinct--;
                    }
                    return true;
                }
                prev = n;
                n = n.next;
            }
            return false;
        }
    }

    /** Removes every occurrence of the item; returns how many were removed. */
    public long removeAll(E item) {
        if (item == null) {
            return 0;
        }
        int h = spread(item);
        Segment s = segments[h & SEG_MASK];
        synchronized (s.lock) {
            Node[] tab = s.table;
            int idx = (h >>> SEG_BITS) & (tab.length - 1);
            Node prev = null;
            Node n = tab[idx];
            while (n != null) {
                if (n.hash == h && (n.item == item || n.item.equals(item))) {
                    long c = n.count;
                    s.total -= c;
                    if (prev == null) {
                        tab[idx] = n.next;
                    } else {
                        prev.next = n.next;
                    }
                    s.distinct--;
                    return c;
                }
                prev = n;
                n = n.next;
            }
            return 0;
        }
    }

    // -------------------------------------------------------------- query

    public long count(Object item) {
        if (item == null) {
            return 0;
        }
        int h = spread(item);
        Segment s = segments[h & SEG_MASK];
        synchronized (s.lock) {
            Node[] tab = s.table;
            Node n = tab[(h >>> SEG_BITS) & (tab.length - 1)];
            while (n != null) {
                if (n.hash == h && (n.item == item || n.item.equals(item))) {
                    return n.count;
                }
                n = n.next;
            }
            return 0;
        }
    }

    public boolean contains(Object item) {
        return count(item) > 0;
    }

    // ------------------------------------------------------ take / poll

    /** Removes and returns an arbitrary element, or null if the bag is empty. */
    public E poll() {
        int start = (int) (Thread.currentThread().getId()) & SEG_MASK;
        for (int i = 0; i < SEGMENTS; i++) {
            Segment s = segments[(start + i) & SEG_MASK];
            synchronized (s.lock) {
                if (s.total == 0) {
                    continue;
                }
                Node[] tab = s.table;
                for (int b = 0; b < tab.length; b++) {
                    Node prev = null;
                    Node n = tab[b];
                    if (n != null) {
                        n.count--;
                        s.total--;
                        if (n.count == 0) {
                            tab[b] = n.next;
                            s.distinct--;
                        }
                        @SuppressWarnings("unchecked")
                        E result = (E) n.item;
                        return result;
                    }
                }
            }
        }
        return null;
    }

    /** Removes and returns an arbitrary element, blocking while the bag is empty. */
    public E take() throws InterruptedException {
        E r = poll();
        if (r != null) {
            return r;
        }
        synchronized (waitLock) {
            waiters++;
            try {
                while (true) {
                    r = poll();
                    if (r != null) {
                        return r;
                    }
                    waitLock.wait();
                }
            } finally {
                waiters--;
            }
        }
    }

    // ------------------------------------------- consistent whole-bag ops

    private Object[] lockedOp(int i, int op) {
        if (i == SEGMENTS) {
            if (op == 0) {
                for (int k = 0; k < SEGMENTS; k++) {
                    Segment s = segments[k];
                    s.table = new Node[8];
                    s.distinct = 0;
                    s.total = 0;
                }
                return null;
            }
            long total = 0;
            for (int k = 0; k < SEGMENTS; k++) {
                total += segments[k].total;
            }
            if (op == 2) {
                return new Object[] { Long.valueOf(total) };
            }
            if (total > Integer.MAX_VALUE - 8) {
                throw new IllegalStateException("bag too large for array");
            }
            Object[] out = new Object[(int) total];
            int pos = 0;
            for (int k = 0; k < SEGMENTS; k++) {
                Node[] tab = segments[k].table;
                for (int b = 0; b < tab.length; b++) {
                    for (Node n = tab[b]; n != null; n = n.next) {
                        for (long c = 0; c < n.count; c++) {
                            out[pos++] = n.item;
                        }
                    }
                }
            }
            return out;
        }
        synchronized (segments[i].lock) {
            return lockedOp(i + 1, op);
        }
    }

    /** Linearizable total number of elements (counting duplicates). */
    public long size() {
        Object[] r = lockedOp(0, 2);
        return ((Long) r[0]).longValue();
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    /** Atomic snapshot of all elements (duplicates repeated). */
    public Object[] toArray() {
        return lockedOp(0, 1);
    }

    /** Atomically removes all elements. */
    public void clear() {
        lockedOp(0, 0);
    }
}
