import java.lang.*;

@HierarchicalScheduler.ThreadSafe
public class HierarchicalScheduler {
    @interface ThreadSafe {}


    /** Detached reservation record. Path is relative to the snapshot's root node ("" is that node). */
    public static final class Reservation {
        private final String path;
        private final long id;
        private final long start;
        private final long end;

        Reservation(String path, long id, long start, long end) {
            this.path = path;
            this.id = id;
            this.start = start;
            this.end = end;
        }

        public String path() { return path; }
        public long id() { return id; }
        public long start() { return start; }
        public long end() { return end; }

        @Override
        public String toString() {
            return "Reservation[path=" + path + ", id=" + id + ", start=" + start + ", end=" + end + "]";
        }
    }

    /** Detached snapshot of a subtree. */
    public static final class Snapshot {
        private final String[] nodePaths;
        private final Reservation[] reservations;

        Snapshot(String[] nodePaths, Reservation[] reservations) {
            this.nodePaths = nodePaths;
            this.reservations = reservations;
        }

        public String[] nodePaths() { return nodePaths.clone(); }
        public Reservation[] reservations() { return reservations.clone(); }
    }

    private static final class Tree {
        private long nextId = 1;

        long allocate() {
            synchronized (this) {
                return nextId++;
            }
        }
    }

    private static final class Entry {
        final String name;
        final HierarchicalScheduler node;
        final Entry next;

        Entry(String name, HierarchicalScheduler node, Entry next) {
            this.name = name;
            this.node = node;
            this.next = next;
        }
    }

    // ---- structure ----
    private final Tree tree;
    private final HierarchicalScheduler parent;
    private final String name;
    private final int depth;

    // ---- children (protected by childLock) ----
    private final Object childLock = new Object();
    private Entry[] buckets = new Entry[8];
    private HierarchicalScheduler[] order = new HierarchicalScheduler[4];
    private int childCount = 0;

    // ---- custom shared/exclusive lock (protected by mon) ----
    private final Object mon = new Object();
    private int readers = 0;
    private boolean writer = false;
    private int waitingWriters = 0;

    // ---- own reservations (guarded by the shared/exclusive protocol) ----
    private long[] starts = new long[4];
    private long[] ends = new long[4];
    private long[] ids = new long[4];
    private int count = 0;

    public HierarchicalScheduler() {
        this(null, "", new Tree());
    }

    private HierarchicalScheduler(HierarchicalScheduler parent, String name, Tree tree) {
        this.parent = parent;
        this.name = name;
        this.tree = tree;
        this.depth = parent == null ? 0 : parent.depth + 1;
    }

    // ------------------------------------------------------------------
    // Lock primitives
    // ------------------------------------------------------------------

    private void acquireShared() {
        boolean interrupted = false;
        synchronized (mon) {
            while (writer || waitingWriters > 0) {
                try {
                    mon.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            readers++;
        }
        if (interrupted) Thread.currentThread().interrupt();
    }

    private void releaseShared() {
        synchronized (mon) {
            readers--;
            if (readers == 0) mon.notifyAll();
        }
    }

    private void acquireExclusive() {
        boolean interrupted = false;
        synchronized (mon) {
            waitingWriters++;
            while (writer || readers > 0) {
                try {
                    mon.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            waitingWriters--;
            writer = true;
        }
        if (interrupted) Thread.currentThread().interrupt();
    }

    private void releaseExclusive() {
        synchronized (mon) {
            writer = false;
            mon.notifyAll();
        }
    }

    // ------------------------------------------------------------------
    // Children
    // ------------------------------------------------------------------

    public HierarchicalScheduler child(String childName) {
        if (childName == null || childName.isEmpty()) {
            throw new IllegalArgumentException("invalid name");
        }
        int h = childName.hashCode();
        synchronized (childLock) {
            int idx = (h & 0x7fffffff) % buckets.length;
            for (Entry e = buckets[idx]; e != null; e = e.next) {
                if (e.name.equals(childName)) return e.node;
            }
            HierarchicalScheduler c = new HierarchicalScheduler(this, childName, tree);
            if (childCount >= buckets.length * 2) {
                Entry[] nb = new Entry[buckets.length * 2];
                for (int i = 0; i < buckets.length; i++) {
                    Entry e = buckets[i];
                    while (e != null) {
                        Entry nx = e.next;
                        int j = (e.name.hashCode() & 0x7fffffff) % nb.length;
                        nb[j] = new Entry(e.name, e.node, nb[j]);
                        e = nx;
                    }
                }
                buckets = nb;
                idx = (h & 0x7fffffff) % buckets.length;
            }
            buckets[idx] = new Entry(childName, c, buckets[idx]);
            if (childCount == order.length) {
                HierarchicalScheduler[] no = new HierarchicalScheduler[order.length * 2];
                System.arraycopy(order, 0, no, 0, childCount);
                order = no;
            }
            order[childCount++] = c;
            return c;
        }
    }

    private HierarchicalScheduler[] childrenCopy() {
        synchronized (childLock) {
            HierarchicalScheduler[] r = new HierarchicalScheduler[childCount];
            System.arraycopy(order, 0, r, 0, childCount);
            return r;
        }
    }

    // ------------------------------------------------------------------
    // Reservation helpers
    // ------------------------------------------------------------------

    private boolean ownOverlaps(long s, long e) {
        for (int i = 0; i < count; i++) {
            if (s < ends[i] && starts[i] < e) return true;
        }
        return false;
    }

    private boolean subtreeStrictOverlaps(long s, long e) {
        HierarchicalScheduler[] stack = childrenCopy();
        int sp = stack.length;
        while (sp > 0) {
            HierarchicalScheduler n = stack[--sp];
            if (n.ownOverlaps(s, e)) return true;
            HierarchicalScheduler[] cs = n.childrenCopy();
            if (cs.length > 0) {
                if (sp + cs.length > stack.length) {
                    HierarchicalScheduler[] ns = new HierarchicalScheduler[Math.max(stack.length * 2, sp + cs.length)];
                    System.arraycopy(stack, 0, ns, 0, sp);
                    stack = ns;
                }
                for (int i = 0; i < cs.length; i++) stack[sp++] = cs[i];
            }
        }
        return false;
    }

    private HierarchicalScheduler[] ancestors() {
        HierarchicalScheduler[] a = new HierarchicalScheduler[depth];
        HierarchicalScheduler p = parent;
        for (int i = depth - 1; i >= 0; i--) {
            a[i] = p;
            p = p.parent;
        }
        return a; // root first
    }

    // ------------------------------------------------------------------
    // Public operations
    // ------------------------------------------------------------------

    public long reserve(long start, long end) {
        if (start >= end) {
            throw new IllegalArgumentException("start must be < end");
        }
        HierarchicalScheduler[] anc = ancestors();
        int acquired = 0;
        boolean exclusive = false;
        try {
            for (; acquired < anc.length; acquired++) {
                anc[acquired].acquireShared();
            }
            acquireExclusive();
            exclusive = true;

            for (int i = 0; i < anc.length; i++) {
                if (anc[i].ownOverlaps(start, end)) return -1;
            }
            if (ownOverlaps(start, end)) return -1;
            if (subtreeStrictOverlaps(start, end)) return -1;

            long id = tree.allocate();
            if (count == starts.length) {
                int n = count * 2;
                long[] ns = new long[n];
                long[] ne = new long[n];
                long[] ni = new long[n];
                System.arraycopy(starts, 0, ns, 0, count);
                System.arraycopy(ends, 0, ne, 0, count);
                System.arraycopy(ids, 0, ni, 0, count);
                starts = ns;
                ends = ne;
                ids = ni;
            }
            starts[count] = start;
            ends[count] = end;
            ids[count] = id;
            count++;
            return id;
        } finally {
            if (exclusive) releaseExclusive();
            for (int i = acquired - 1; i >= 0; i--) anc[i].releaseShared();
        }
    }

    public boolean cancel(long reservationId) {
        if (reservationId <= 0) return false;
        HierarchicalScheduler[] anc = ancestors();
        int acquired = 0;
        boolean exclusive = false;
        try {
            for (; acquired < anc.length; acquired++) {
                anc[acquired].acquireShared();
            }
            acquireExclusive();
            exclusive = true;
            for (int i = 0; i < count; i++) {
                if (ids[i] == reservationId) {
                    int tail = count - i - 1;
                    if (tail > 0) {
                        System.arraycopy(starts, i + 1, starts, i, tail);
                        System.arraycopy(ends, i + 1, ends, i, tail);
                        System.arraycopy(ids, i + 1, ids, i, tail);
                    }
                    count--;
                    return true;
                }
            }
            return false;
        } finally {
            if (exclusive) releaseExclusive();
            for (int i = acquired - 1; i >= 0; i--) anc[i].releaseShared();
        }
    }

    public Snapshot snapshot() {
        acquireExclusive();
        try {
            String[] paths = new String[8];
            int pc = 0;
            Reservation[] res = new Reservation[8];
            int rc = 0;

            HierarchicalScheduler[] nodeStack = new HierarchicalScheduler[8];
            String[] pathStack = new String[8];
            int sp = 0;
            nodeStack[sp] = this;
            pathStack[sp] = "";
            sp++;
            while (sp > 0) {
                sp--;
                HierarchicalScheduler n = nodeStack[sp];
                String p = pathStack[sp];
                nodeStack[sp] = null;
                pathStack[sp] = null;

                if (pc == paths.length) {
                    String[] np = new String[pc * 2];
                    System.arraycopy(paths, 0, np, 0, pc);
                    paths = np;
                }
                paths[pc++] = p;

                for (int i = 0; i < n.count; i++) {
                    if (rc == res.length) {
                        Reservation[] nr = new Reservation[rc * 2];
                        System.arraycopy(res, 0, nr, 0, rc);
                        res = nr;
                    }
                    res[rc++] = new Reservation(p, n.ids[i], n.starts[i], n.ends[i]);
                }

                HierarchicalScheduler[] cs = n.childrenCopy();
                if (sp + cs.length > nodeStack.length) {
                    int sz = Math.max(nodeStack.length * 2, sp + cs.length);
                    HierarchicalScheduler[] nn = new HierarchicalScheduler[sz];
                    String[] nps = new String[sz];
                    System.arraycopy(nodeStack, 0, nn, 0, sp);
                    System.arraycopy(pathStack, 0, nps, 0, sp);
                    nodeStack = nn;
                    pathStack = nps;
                }
                for (int i = cs.length - 1; i >= 0; i--) {
                    nodeStack[sp] = cs[i];
                    pathStack[sp] = p.isEmpty() ? cs[i].name : p + "/" + cs[i].name;
                    sp++;
                }
            }

            String[] outPaths = new String[pc];
            System.arraycopy(paths, 0, outPaths, 0, pc);
            Reservation[] outRes = new Reservation[rc];
            System.arraycopy(res, 0, outRes, 0, rc);
            return new Snapshot(outPaths, outRes);
        } finally {
            releaseExclusive();
        }
    }
}
