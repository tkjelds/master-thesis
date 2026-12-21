@HierarchicalScheduler.ThreadSafe
public final class HierarchicalScheduler {
    @interface ThreadSafe {}


    /** Detached, immutable copy of one committed reservation. */
    public static final class Reservation {
        private final long id;
        private final String ownerPath;
        private final long start;
        private final long end;

        public Reservation(long id, String ownerPath, long start, long end) {
            this.id = id;
            this.ownerPath = ownerPath;
            this.start = start;
            this.end = end;
        }

        public long getId() { return id; }
        public String getOwnerPath() { return ownerPath; }
        public long getStart() { return start; }
        public long getEnd() { return end; }
    }

    /** Detached snapshot of a subtree: node paths and reservations. */
    public static final class Snapshot {
        private final String[] nodePaths;
        private final Reservation[] reservations;

        public Snapshot(String[] nodePaths, Reservation[] reservations) {
            this.nodePaths = nodePaths.clone();
            this.reservations = reservations.clone();
        }

        public String[] getNodePaths() { return nodePaths.clone(); }
        public Reservation[] getReservations() { return reservations.clone(); }
    }

    // ---- internal types ----

    private static final class Shared {
        // Guarded by its own monitor; a leaf lock (nothing else acquired while held).
        long nextId = 1L;
    }

    private static final class Res {
        final long id;
        final long start;
        final long end;
        Res next;

        Res(long id, long start, long end, Res next) {
            this.id = id;
            this.start = start;
            this.end = end;
            this.next = next;
        }
    }

    /**
     * Stack of nodes still to be locked, in global lock order (preorder of the tree).
     * expand == true means the node's children are also locked after it.
     */
    private static final class Pending {
        final HierarchicalScheduler node;
        final boolean expand;
        final Pending next;

        Pending(HierarchicalScheduler node, boolean expand, Pending next) {
            this.node = node;
            this.expand = expand;
            this.next = next;
        }
    }

    private interface Action {
        long run();
    }

    private static final class Builder {
        String[] paths = new String[16];
        int pathCount = 0;
        Reservation[] res = new Reservation[16];
        int resCount = 0;

        void addPath(String p) {
            if (pathCount == paths.length) {
                String[] np = new String[paths.length * 2];
                System.arraycopy(paths, 0, np, 0, pathCount);
                paths = np;
            }
            paths[pathCount++] = p;
        }

        void addReservation(Reservation r) {
            if (resCount == res.length) {
                Reservation[] nr = new Reservation[res.length * 2];
                System.arraycopy(res, 0, nr, 0, resCount);
                res = nr;
            }
            res[resCount++] = r;
        }
    }

    // ---- node state ----

    private final HierarchicalScheduler parent;   // immutable
    private final String name;                    // immutable
    private final String path;                    // immutable
    private final Shared shared;                  // immutable

    // Guarded by this node's monitor.
    private HierarchicalScheduler firstChild;
    private HierarchicalScheduler lastChild;
    private HierarchicalScheduler nextSibling;
    private Res reservations;

    /** Creates a root scheduler. */
    public HierarchicalScheduler() {
        this.parent = null;
        this.name = "";
        this.path = "/";
        this.shared = new Shared();
    }

    private HierarchicalScheduler(HierarchicalScheduler parent, String name, Shared shared) {
        this.parent = parent;
        this.name = name;
        this.path = parent.path.equals("/") ? "/" + name : parent.path + "/" + name;
        this.shared = shared;
    }

    private static void checkName(String n) {
        if (n == null || n.isEmpty()) {
            throw new IllegalArgumentException("name must be nonempty");
        }
    }

    private static void checkInterval(long start, long end) {
        if (start >= end) {
            throw new IllegalArgumentException("interval must satisfy start < end");
        }
    }

    /** Returns the unique child with the given name, creating it if needed. */
    public HierarchicalScheduler child(String childName) {
        checkName(childName);
        synchronized (this) {
            for (HierarchicalScheduler c = firstChild; c != null; c = c.nextSibling) {
                if (c.name.equals(childName)) {
                    return c;
                }
            }
            HierarchicalScheduler c = new HierarchicalScheduler(this, childName, shared);
            if (firstChild == null) {
                firstChild = c;
            } else {
                lastChild.nextSibling = c;
            }
            lastChild = c;
            return c;
        }
    }

    /**
     * Atomically reserves [start, end) if no overlapping reservation exists on this node,
     * any ancestor, or any descendant. Returns a positive id, or -1 on conflict.
     */
    public long reserve(long start, long end) {
        checkInterval(start, end);
        int depth = 0;
        for (HierarchicalScheduler a = parent; a != null; a = a.parent) {
            depth++;
        }
        HierarchicalScheduler[] chain = new HierarchicalScheduler[depth + 1];
        HierarchicalScheduler cur = this;
        for (int i = depth; i >= 0; i--) {
            chain[i] = cur;
            cur = cur.parent;
        }
        // Ancestors are locked (not expanded); this node is locked and expanded.
        Pending p = null;
        for (int i = chain.length - 1; i >= 0; i--) {
            p = new Pending(chain[i], i == chain.length - 1, p);
        }
        return lockChain(p, () -> tryReserve(start, end));
    }

    /** Removes a reservation owned by this node. Returns true if it existed. */
    public boolean cancel(long reservationId) {
        synchronized (this) {
            Res prev = null;
            for (Res r = reservations; r != null; r = r.next) {
                if (r.id == reservationId) {
                    if (prev == null) {
                        reservations = r.next;
                    } else {
                        prev.next = r.next;
                    }
                    return true;
                }
                prev = r;
            }
            return false;
        }
    }

    /** Returns a coherent detached snapshot of this subtree. */
    public Snapshot snapshot() {
        Pending p = new Pending(this, true, null);
        return lockChain(p, () -> {
            Builder b = new Builder();
            collect(this, b);
            String[] paths = new String[b.pathCount];
            System.arraycopy(b.paths, 0, paths, 0, b.pathCount);
            Reservation[] res = new Reservation[b.resCount];
            System.arraycopy(b.res, 0, res, 0, b.resCount);
            return 0L; // placeholder replaced below
        }) == 0L ? buildSnapshot() : null;
    }

    // ---- internals ----

    private Snapshot buildSnapshot() {
        // Called only after the snapshot locks have been released; re-acquire the
        // full subtree lock set and collect in one observation.
        final Snapshot[] holder = new Snapshot[1];
        Pending p = new Pending(this, true, null);
        lockChain(p, () -> {
            Builder b = new Builder();
            collect(this, b);
            String[] paths = new String[b.pathCount];
            System.arraycopy(b.paths, 0, paths, 0, b.pathCount);
            Reservation[] res = new Reservation[b.resCount];
            System.arraycopy(b.res, 0, res, 0, b.resCount);
            holder[0] = new Snapshot(paths, res);
            return 0L;
        });
        return holder[0];
    }

    /** Locks each pending node in order (expanding children where requested), then runs action. */
    private static long lockChain(Pending p, Action action) {
        if (p == null) {
            return action.run();
        }
        HierarchicalScheduler h = p.node;
        synchronized (h) {
            Pending rest = p.next;
            if (p.expand) {
                rest = pushChildren(h, rest);
            }
            return lockChain(rest, action);
        }
    }

    /** Must be called while holding h's monitor. */
    private static Pending pushChildren(HierarchicalScheduler h, Pending rest) {
        int n = 0;
        for (HierarchicalScheduler c = h.firstChild; c != null; c = c.nextSibling) {
            n++;
        }
        if (n == 0) {
            return rest;
        }
        HierarchicalScheduler[] arr = new HierarchicalScheduler[n];
        int i = 0;
        for (HierarchicalScheduler c = h.firstChild; c != null; c = c.nextSibling) {
            arr[i++] = c;
        }
        Pending result = rest;
        for (int j = n - 1; j >= 0; j--) {
            result = new Pending(arr[j], true, result);
        }
        return result;
    }

    /** Runs with all ancestors, this node, and its whole subtree locked. */
    private long tryReserve(long start, long end) {
        for (HierarchicalScheduler a = parent; a != null; a = a.parent) {
            if (hasOverlap(a, start, end)) {
                return -1L;
            }
        }
        if (subtreeConflict(this, start, end)) {
            return -1L;
        }
        long id;
        synchronized (shared) {
            id = shared.nextId++;
        }
        reservations = new Res(id, start, end, reservations);
        return id;
    }

    private static boolean hasOverlap(HierarchicalScheduler n, long start, long end) {
        for (Res r = n.reservations; r != null; r = r.next) {
            if (r.start < end && start < r.end) {
                return true;
            }
        }
        return false;
    }

    private static boolean subtreeConflict(HierarchicalScheduler n, long start, long end) {
        if (hasOverlap(n, start, end)) {
            return true;
        }
        for (HierarchicalScheduler c = n.firstChild; c != null; c = c.nextSibling) {
            if (subtreeConflict(c, start, end)) {
                return true;
            }
        }
        return false;
    }

    /** Runs with this node's subtree fully locked. */
    private static void collect(HierarchicalScheduler n, Builder b) {
        b.addPath(n.path);
        for (Res r = n.reservations; r != null; r = r.next) {
            b.addReservation(new Reservation(r.id, n.path, r.start, r.end));
        }
        for (HierarchicalScheduler c = n.firstChild; c != null; c = c.nextSibling) {
            collect(c, b);
        }
    }
}
