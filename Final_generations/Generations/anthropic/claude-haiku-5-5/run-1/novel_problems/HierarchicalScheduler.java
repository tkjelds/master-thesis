@HierarchicalScheduler.ThreadSafe
public final class HierarchicalScheduler {
    @interface ThreadSafe {}


    /* ----------------------------- detached public types ----------------------------- */

    public static final class ReservationInfo {
        private final long id;
        private final String nodePath;
        private final long start;
        private final long end;

        ReservationInfo(long id, String nodePath, long start, long end) {
            this.id = id;
            this.nodePath = nodePath;
            this.start = start;
            this.end = end;
        }

        public long id() { return id; }
        /** Path of the owning node relative to the snapshot root ("" means the root itself). */
        public String nodePath() { return nodePath; }
        public long start() { return start; }
        public long end() { return end; }
    }

    public static final class Snapshot {
        private final String[] nodePaths;
        private final ReservationInfo[] reservations;

        Snapshot(String[] nodePaths, ReservationInfo[] reservations) {
            this.nodePaths = nodePaths;
            this.reservations = reservations;
        }

        /** Paths of all nodes in the observed subtree, relative to the snapshot root ("" is the root). */
        public String[] nodePaths() {
            return nodePaths.clone();
        }

        /** All reservations committed in the observed subtree. */
        public ReservationInfo[] reservations() {
            return reservations.clone();
        }
    }

    /* ----------------------------- internal helper types ----------------------------- */

    private static final class IdSource {
        private final Object monitor = new Object();
        private long next = 1L;

        long allocate() {
            synchronized (monitor) {
                return next++;
            }
        }
    }

    private static final class Entry {
        final long id;
        final long start;
        final long end;
        Entry next;

        Entry(long id, long start, long end) {
            this.id = id;
            this.start = start;
            this.end = end;
        }
    }

    private static final class Collector {
        String[] paths = new String[8];
        int pathCount = 0;
        ReservationInfo[] infos = new ReservationInfo[8];
        int infoCount = 0;

        void addPath(String p) {
            if (pathCount == paths.length) {
                String[] n = new String[paths.length * 2];
                System.arraycopy(paths, 0, n, 0, pathCount);
                paths = n;
            }
            paths[pathCount++] = p;
        }

        void addInfo(ReservationInfo r) {
            if (infoCount == infos.length) {
                ReservationInfo[] n = new ReservationInfo[infos.length * 2];
                System.arraycopy(infos, 0, n, 0, infoCount);
                infos = n;
            }
            infos[infoCount++] = r;
        }

        Snapshot toSnapshot() {
            String[] p = new String[pathCount];
            System.arraycopy(paths, 0, p, 0, pathCount);
            ReservationInfo[] r = new ReservationInfo[infoCount];
            System.arraycopy(infos, 0, r, 0, infoCount);
            return new Snapshot(p, r);
        }
    }

    /* ----------------------------- node state ----------------------------- */

    // Guards: firstChild, firstReservation, and nextSibling of each child (via parent's monitor).
    private final String name;
    private final HierarchicalScheduler parent;
    private final IdSource ids;
    private final Object monitor = new Object();
    private HierarchicalScheduler firstChild;
    private HierarchicalScheduler nextSibling;
    private Entry firstReservation;

    /** Creates a root scheduler. */
    public HierarchicalScheduler() {
        this.name = "";
        this.parent = null;
        this.ids = new IdSource();
    }

    private HierarchicalScheduler(String name, HierarchicalScheduler parent, IdSource ids) {
        this.name = name;
        this.parent = parent;
        this.ids = ids;
    }

    /* ----------------------------- public API ----------------------------- */

    /**
     * Returns the unique child with the given name, creating it if necessary.
     * Throws IllegalArgumentException for null, empty, or '/'-containing names.
     */
    public HierarchicalScheduler child(String name) {
        validateName(name);
        synchronized (monitor) {
            for (HierarchicalScheduler c = firstChild; c != null; c = c.nextSibling) {
                if (c.name.equals(name)) {
                    return c;
                }
            }
            HierarchicalScheduler created = new HierarchicalScheduler(name, this, ids);
            created.nextSibling = firstChild;
            firstChild = created;
            return created;
        }
    }

    /**
     * Attempts to reserve [start, end) on this node. Returns a positive unique id on
     * success, or -1 if the interval conflicts with any reservation on this node,
     * an ancestor, or a descendant. Never waits for availability.
     */
    public long reserve(long start, long end) {
        if (start >= end) {
            throw new IllegalArgumentException("interval must satisfy start < end");
        }
        int depth = 0;
        for (HierarchicalScheduler p = this; p != null; p = p.parent) {
            depth++;
        }
        HierarchicalScheduler[] chain = new HierarchicalScheduler[depth];
        HierarchicalScheduler p = this;
        for (int i = depth - 1; i >= 0; i--) {
            chain[i] = p;
            p = p.parent;
        }
        return lockChainAndReserve(chain, 0, start, end);
    }

    /**
     * Cancels a reservation owned by this node. Returns true if it existed.
     */
    public boolean cancel(long reservationId) {
        synchronized (monitor) {
            Entry prev = null;
            for (Entry e = firstReservation; e != null; prev = e, e = e.next) {
                if (e.id == reservationId) {
                    if (prev == null) {
                        firstReservation = e.next;
                    } else {
                        prev.next = e.next;
                    }
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * Returns a coherent snapshot of this subtree. Node paths are relative to this node,
     * with this node represented by the empty string.
     */
    public Snapshot snapshot() {
        Collector c = new Collector();
        collect(c, "");
        return c.toSnapshot();
    }

    /* ----------------------------- internals ----------------------------- */

    private static void validateName(String name) {
        if (name == null || name.isEmpty() || name.indexOf('/') >= 0) {
            throw new IllegalArgumentException("invalid child name");
        }
    }

    /**
     * Locks the chain root..target top-down (always ancestors before descendants),
     * then performs the conflict check and commit while all chain locks are held.
     */
    private long lockChainAndReserve(HierarchicalScheduler[] chain, int index, long start, long end) {
        if (index == chain.length) {
            for (int i = 0; i < chain.length - 1; i++) {
                if (chain[i].hasOverlapLocked(start, end)) {
                    return -1L;
                }
            }
            HierarchicalScheduler target = chain[chain.length - 1];
            if (target.subtreeHasOverlap(start, end)) {
                return -1L;
            }
            long id = target.ids.allocate();
            target.addReservationLocked(id, start, end);
            return id;
        }
        synchronized (chain[index].monitor) {
            return lockChainAndReserve(chain, index + 1, start, end);
        }
    }

    /** Must be called while holding this node's monitor. */
    private boolean hasOverlapLocked(long start, long end) {
        synchronized (monitor) {
            for (Entry e = firstReservation; e != null; e = e.next) {
                if (start < e.end && e.start < end) {
                    return true;
                }
            }
            return false;
        }
    }

    /** Checks this node and all descendants, holding locks top-down. */
    private boolean subtreeHasOverlap(long start, long end) {
        synchronized (monitor) {
            if (hasOverlapLocked(start, end)) {
                return true;
            }
            for (HierarchicalScheduler c = firstChild; c != null; c = c.nextSibling) {
                if (c.subtreeHasOverlap(start, end)) {
                    return true;
                }
            }
            return false;
        }
    }

    private void addReservationLocked(long id, long start, long end) {
        synchronized (monitor) {
            Entry e = new Entry(id, start, end);
            e.next = firstReservation;
            firstReservation = e;
        }
    }

    private void collect(Collector c, String path) {
        synchronized (monitor) {
            c.addPath(path);
            for (Entry e = firstReservation; e != null; e = e.next) {
                c.addInfo(new ReservationInfo(e.id, path, e.start, e.end));
            }
            for (HierarchicalScheduler child = firstChild; child != null; child = child.nextSibling) {
                String childPath = path.isEmpty() ? child.name : path + "/" + child.name;
                child.collect(c, childPath);
            }
        }
    }
}
