import java.lang.reflect.Array;

@HierarchicalScheduler.ThreadSafe
public class HierarchicalScheduler {
    @interface ThreadSafe {}


    /** Detached reservation record. */
    public record Reservation(long id, long start, long end) {
    }

    /** Detached view of one node: its full path from the root and its reservations. */
    public record NodeSnapshot(String[] path, Reservation[] reservations) {
        public NodeSnapshot {
            path = path.clone();
            reservations = reservations.clone();
        }

        @Override
        public String[] path() {
            return path.clone();
        }

        @Override
        public Reservation[] reservations() {
            return reservations.clone();
        }
    }

    /** Detached snapshot of a subtree, nodes in pre-order (this node first). */
    public record Snapshot(NodeSnapshot[] nodes) {
        public Snapshot {
            nodes = nodes.clone();
        }

        @Override
        public NodeSnapshot[] nodes() {
            return nodes.clone();
        }
    }

    /** Tree-wide ID source; its monitor is held only for the increment. */
    private static final class Shared {
        private long next = 1;

        long nextId() {
            synchronized (this) {
                return next++;
            }
        }
    }

    private static final class Acc {
        NodeSnapshot[] items = new NodeSnapshot[8];
        int n = 0;

        void add(NodeSnapshot s) {
            if (n == items.length) {
                NodeSnapshot[] t = new NodeSnapshot[n * 2];
                System.arraycopy(items, 0, t, 0, n);
                items = t;
            }
            items[n++] = s;
        }
    }

    private final HierarchicalScheduler parent;
    private final String name;
    private final int depth;
    private final Shared shared;

    // Guarded by this node's monitor: children
    private HierarchicalScheduler[] kids = new HierarchicalScheduler[4];
    private int kidCount = 0;
    private HierarchicalScheduler[] table = new HierarchicalScheduler[8];
    private HierarchicalScheduler hashNext;

    // Guarded by this node's monitor: reservations, sorted by start, pairwise disjoint
    private long[] starts = new long[4];
    private long[] ends = new long[4];
    private long[] ids = new long[4];
    private int count = 0;

    public HierarchicalScheduler() {
        this(null, null, new Shared());
    }

    private HierarchicalScheduler(HierarchicalScheduler parent, String name, Shared shared) {
        this.parent = parent;
        this.name = name;
        this.shared = shared;
        this.depth = parent == null ? 0 : parent.depth + 1;
    }

    public HierarchicalScheduler child(String name) {
        if (name == null || name.isEmpty()) {
            throw new IllegalArgumentException("invalid name");
        }
        synchronized (this) {
            int idx = (name.hashCode() & 0x7fffffff) % table.length;
            for (HierarchicalScheduler n = table[idx]; n != null; n = n.hashNext) {
                if (n.name.equals(name)) {
                    return n;
                }
            }
            HierarchicalScheduler c = new HierarchicalScheduler(this, name, shared);
            if ((kidCount + 1) * 4 > table.length * 3) {
                rehash();
            }
            idx = (name.hashCode() & 0x7fffffff) % table.length;
            c.hashNext = table[idx];
            table[idx] = c;
            if (kidCount == kids.length) {
                HierarchicalScheduler[] t = new HierarchicalScheduler[kidCount * 2];
                System.arraycopy(kids, 0, t, 0, kidCount);
                kids = t;
            }
            kids[kidCount++] = c;
            return c;
        }
    }

    // called with this monitor held
    private void rehash() {
        HierarchicalScheduler[] nt = new HierarchicalScheduler[table.length * 2];
        for (int i = 0; i < kidCount; i++) {
            HierarchicalScheduler k = kids[i];
            int idx = (k.name.hashCode() & 0x7fffffff) % nt.length;
            k.hashNext = nt[idx];
            nt[idx] = k;
        }
        table = nt;
    }

    public long reserve(long start, long end) {
        if (start >= end) {
            throw new IllegalArgumentException("start must be < end");
        }
        HierarchicalScheduler[] path = new HierarchicalScheduler[depth + 1];
        HierarchicalScheduler cur = this;
        for (int i = depth; i >= 0; i--) {
            path[i] = cur;
            cur = cur.parent;
        }
        return lockPath(path, 0, start, end);
    }

    // Locks root -> ... -> this, then descendants in pre-order: always ascending tree order.
    private static long lockPath(HierarchicalScheduler[] path, int i, long s, long e) {
        HierarchicalScheduler node = path[i];
        synchronized (node) {
            if (i < path.length - 1) {
                if (node.overlapsLocked(s, e)) {
                    return -1;
                }
                return lockPath(path, i + 1, s, e);
            }
            if (node.overlapsLocked(s, e) || node.conflictInKids(s, e)) {
                return -1;
            }
            long id = node.shared.nextId();
            node.insertLocked(id, s, e);
            return id;
        }
    }

    // this monitor held
    private boolean conflictInKids(long s, long e) {
        for (int i = 0; i < kidCount; i++) {
            HierarchicalScheduler k = kids[i];
            synchronized (k) {
                if (k.overlapsLocked(s, e) || k.conflictInKids(s, e)) {
                    return true;
                }
            }
        }
        return false;
    }

    // first index whose end > s; monitor held
    private int firstEndingAfter(long s) {
        int lo = 0, hi = count;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (ends[mid] > s) {
                hi = mid;
            } else {
                lo = mid + 1;
            }
        }
        return lo;
    }

    private boolean overlapsLocked(long s, long e) {
        int i = firstEndingAfter(s);
        return i < count && starts[i] < e;
    }

    private void insertLocked(long id, long s, long e) {
        int pos = firstEndingAfter(s);
        if (count == starts.length) {
            int cap = count * 2;
            starts = grow(starts, cap);
            ends = grow(ends, cap);
            ids = grow(ids, cap);
        }
        System.arraycopy(starts, pos, starts, pos + 1, count - pos);
        System.arraycopy(ends, pos, ends, pos + 1, count - pos);
        System.arraycopy(ids, pos, ids, pos + 1, count - pos);
        starts[pos] = s;
        ends[pos] = e;
        ids[pos] = id;
        count++;
    }

    private static long[] grow(long[] a, int cap) {
        long[] t = new long[cap];
        System.arraycopy(a, 0, t, 0, a.length);
        return t;
    }

    public boolean cancel(long reservationId) {
        if (reservationId <= 0) {
            return false;
        }
        synchronized (this) {
            for (int i = 0; i < count; i++) {
                if (ids[i] == reservationId) {
                    int tail = count - i - 1;
                    System.arraycopy(starts, i + 1, starts, i, tail);
                    System.arraycopy(ends, i + 1, ends, i, tail);
                    System.arraycopy(ids, i + 1, ids, i, tail);
                    count--;
                    return true;
                }
            }
            return false;
        }
    }

    public Snapshot snapshot() {
        Acc acc = new Acc();
        collect(this, acc);
        NodeSnapshot[] out = new NodeSnapshot[acc.n];
        System.arraycopy(acc.items, 0, out, 0, acc.n);
        return new Snapshot(out);
    }

    // Holds this node and the whole subtree locked (pre-order) during collection.
    private static void collect(HierarchicalScheduler node, Acc acc) {
        synchronized (node) {
            String[] p = new String[node.depth];
            HierarchicalScheduler cur = node;
            for (int i = node.depth - 1; i >= 0; i--) {
                p[i] = cur.name;
                cur = cur.parent;
            }
            Reservation[] rs = new Reservation[node.count];
            for (int i = 0; i < node.count; i++) {
                rs[i] = new Reservation(node.ids[i], node.starts[i], node.ends[i]);
            }
            acc.add(new NodeSnapshot(p, rs));
            for (int i = 0; i < node.kidCount; i++) {
                collect(node.kids[i], acc);
            }
        }
    }
}
