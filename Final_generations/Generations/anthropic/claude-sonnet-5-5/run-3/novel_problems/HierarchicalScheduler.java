@HierarchicalScheduler.ThreadSafe
public class HierarchicalScheduler {
    @interface ThreadSafe {}


    /** Detached, immutable reservation. */
    public record Reservation(long id, String path, long start, long end) {
    }

    /** Detached view of one node: its path and its reservations. */
    public record NodeSnapshot(String path, Reservation[] reservations) {
        public NodeSnapshot {
            reservations = reservations.clone();
        }

        @Override
        public Reservation[] reservations() {
            return reservations.clone();
        }
    }

    /** Detached view of a subtree in preorder (this node first). */
    public record Snapshot(NodeSnapshot[] nodes) {
        public Snapshot {
            nodes = nodes.clone();
        }

        @Override
        public NodeSnapshot[] nodes() {
            return nodes.clone();
        }
    }

    private static final class Shared {
        private final Object idMon = new Object();
        private long next = 1;

        long nextId() {
            synchronized (idMon) {
                return next++;
            }
        }
    }

    private static final class Held {
        HierarchicalScheduler[] nodes = new HierarchicalScheduler[16];
        int n = 0;

        void add(HierarchicalScheduler x) {
            if (n == nodes.length) {
                HierarchicalScheduler[] bigger = new HierarchicalScheduler[n * 2];
                System.arraycopy(nodes, 0, bigger, 0, n);
                nodes = bigger;
            }
            nodes[n++] = x;
        }
    }

    private static final Reservation[] NO_RES = new Reservation[0];
    private static final HierarchicalScheduler[] NO_KIDS = new HierarchicalScheduler[0];

    private final HierarchicalScheduler parent;
    private final String name;
    private final String path;
    private final Shared shared;

    // Logical node lock (built from a monitor with wait/notifyAll).
    private final Object mon = new Object();
    private boolean held = false;

    // Copy-on-write, immutable arrays published through volatile fields.
    private volatile Reservation[] reservations = NO_RES;
    private volatile HierarchicalScheduler[] kids = NO_KIDS;

    public HierarchicalScheduler() {
        this(null, "", new Shared());
    }

    private HierarchicalScheduler(HierarchicalScheduler parent, String name, Shared shared) {
        this.parent = parent;
        this.name = name;
        this.shared = shared;
        if (parent == null) {
            this.path = "/";
        } else if (parent.parent == null) {
            this.path = "/" + name;
        } else {
            this.path = parent.path + "/" + name;
        }
    }

    private void lock() {
        boolean interrupted = false;
        synchronized (mon) {
            while (held) {
                try {
                    mon.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            held = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void unlock() {
        synchronized (mon) {
            held = false;
            mon.notifyAll();
        }
    }

    private HierarchicalScheduler findKid(String n) {
        HierarchicalScheduler[] k = kids;
        for (int i = 0; i < k.length; i++) {
            if (k[i].name.equals(n)) {
                return k[i];
            }
        }
        return null;
    }

    public HierarchicalScheduler child(String name) {
        if (name == null || name.isEmpty()) {
            throw new IllegalArgumentException("invalid name");
        }
        HierarchicalScheduler c = findKid(name);
        if (c != null) {
            return c;
        }
        lock();
        try {
            c = findKid(name);
            if (c != null) {
                return c;
            }
            c = new HierarchicalScheduler(this, name, shared);
            HierarchicalScheduler[] old = kids;
            HierarchicalScheduler[] nk = new HierarchicalScheduler[old.length + 1];
            System.arraycopy(old, 0, nk, 0, old.length);
            nk[old.length] = c;
            kids = nk;
            return c;
        } finally {
            unlock();
        }
    }

    /**
     * Locks this node and all descendants in preorder (children in creation
     * order). Ancestors are always locked before descendants, giving a
     * consistent global lock order.
     */
    private void acquireSubtree(Held h) {
        HierarchicalScheduler[] stack = new HierarchicalScheduler[16];
        int sp = 0;
        stack[sp++] = this;
        while (sp > 0) {
            HierarchicalScheduler x = stack[--sp];
            x.lock();
            h.add(x);
            HierarchicalScheduler[] k = x.kids;
            for (int i = k.length - 1; i >= 0; i--) {
                if (sp == stack.length) {
                    HierarchicalScheduler[] bigger = new HierarchicalScheduler[sp * 2];
                    System.arraycopy(stack, 0, bigger, 0, sp);
                    stack = bigger;
                }
                stack[sp++] = k[i];
            }
        }
    }

    private static void releaseAll(Held h) {
        for (int i = h.n - 1; i >= 0; i--) {
            h.nodes[i].unlock();
        }
    }

    private static boolean overlaps(Reservation[] arr, long start, long end) {
        for (int i = 0; i < arr.length; i++) {
            Reservation r = arr[i];
            if (start < r.end() && r.start() < end) {
                return true;
            }
        }
        return false;
    }

    public long reserve(long start, long end) {
        if (start >= end) {
            throw new IllegalArgumentException("start must be < end");
        }
        Held h = new Held();
        try {
            acquireSubtree(h);
            // Ancestors cannot gain reservations while we hold this node's lock
            // (an ancestor's commit locks its whole subtree, including us).
            for (HierarchicalScheduler p = parent; p != null; p = p.parent) {
                if (overlaps(p.reservations, start, end)) {
                    return -1;
                }
            }
            for (int i = 0; i < h.n; i++) {
                if (overlaps(h.nodes[i].reservations, start, end)) {
                    return -1;
                }
            }
            long id = shared.nextId();
            Reservation nr = new Reservation(id, path, start, end);
            Reservation[] old = reservations;
            Reservation[] arr = new Reservation[old.length + 1];
            int pos = 0;
            while (pos < old.length && old[pos].start() <= start) {
                pos++;
            }
            System.arraycopy(old, 0, arr, 0, pos);
            arr[pos] = nr;
            System.arraycopy(old, pos, arr, pos + 1, old.length - pos);
            reservations = arr;
            return id;
        } finally {
            releaseAll(h);
        }
    }

    public boolean cancel(long reservationId) {
        if (reservationId <= 0) {
            return false;
        }
        lock();
        try {
            Reservation[] old = reservations;
            int idx = -1;
            for (int i = 0; i < old.length; i++) {
                if (old[i].id() == reservationId) {
                    idx = i;
                    break;
                }
            }
            if (idx < 0) {
                return false;
            }
            Reservation[] arr = new Reservation[old.length - 1];
            System.arraycopy(old, 0, arr, 0, idx);
            System.arraycopy(old, idx + 1, arr, idx, old.length - idx - 1);
            reservations = arr;
            return true;
        } finally {
            unlock();
        }
    }

    public Snapshot snapshot() {
        Held h = new Held();
        try {
            acquireSubtree(h);
            NodeSnapshot[] out = new NodeSnapshot[h.n];
            for (int i = 0; i < h.n; i++) {
                HierarchicalScheduler x = h.nodes[i];
                out[i] = new NodeSnapshot(x.path, x.reservations);
            }
            return new Snapshot(out);
        } finally {
            releaseAll(h);
        }
    }
}
