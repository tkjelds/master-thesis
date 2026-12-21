@HierarchicalScheduler.ThreadSafe
public final class HierarchicalScheduler {
    @interface ThreadSafe {}


    private static final class IdSource {
        private long next = 1L;

        long nextId() {
            synchronized (this) {
                long id = next;
                next++;
                return id;
            }
        }
    }

    private static final class Entry {
        final long id;
        final long start;
        final long end;

        Entry(long id, long start, long end) {
            this.id = id;
            this.start = start;
            this.end = end;
        }
    }

    private static final class Collector {
        private String[] paths = new String[8];
        private int pathCount;
        private ReservationInfo[] infos = new ReservationInfo[8];
        private int infoCount;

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

        String[] pathArray() {
            String[] r = new String[pathCount];
            System.arraycopy(paths, 0, r, 0, pathCount);
            return r;
        }

        ReservationInfo[] infoArray() {
            ReservationInfo[] r = new ReservationInfo[infoCount];
            System.arraycopy(infos, 0, r, 0, infoCount);
            return r;
        }
    }

    /** Detached, immutable reservation record. */
    public static final class ReservationInfo {
        private final String ownerPath;
        private final long id;
        private final long start;
        private final long end;

        ReservationInfo(String ownerPath, long id, long start, long end) {
            this.ownerPath = ownerPath;
            this.id = id;
            this.start = start;
            this.end = end;
        }

        public String getOwnerPath() { return ownerPath; }
        public long getId() { return id; }
        public long getStart() { return start; }
        public long getEnd() { return end; }
    }

    /** Detached, immutable snapshot of a subtree. */
    public static final class Snapshot {
        private final String[] nodePaths;
        private final ReservationInfo[] reservations;

        Snapshot(String[] nodePaths, ReservationInfo[] reservations) {
            this.nodePaths = nodePaths;
            this.reservations = reservations;
        }

        public String[] getNodePaths() { return nodePaths.clone(); }
        public ReservationInfo[] getReservations() { return reservations.clone(); }
    }

    // ---------------------------------------------------------------------
    // Node state. All mutable fields are guarded by this node's monitor.
    // Reservation protocol:
    //   - A "shared" hold on a node is taken by operations on its strict
    //     descendants (reserve/cancel) for every ancestor, top-down.
    //   - An "exclusive" hold on a node is taken by reserve/cancel on that node
    //     itself and by snapshot on the subtree root.
    //   - Modifying a node's reservation list requires exclusive on that node.
    //     Exclusive on N excludes every write inside sub(N) (writers need shared
    //     on N), so the subtree can be scanned coherently while exclusive is held.
    //   - Exclusive holders never wait for other locks, and waits only go to
    //     strictly deeper nodes, so the protocol is deadlock-free.
    // Monitors are never nested across different nodes.
    // ---------------------------------------------------------------------

    private final HierarchicalScheduler parent;
    private final String name;
    private final String path;
    private final IdSource ids;

    private HierarchicalScheduler[] children = new HierarchicalScheduler[0];
    private int childCount;

    private Entry[] entries = new Entry[4];
    private int entryCount;

    private int sharedHolders;
    private boolean exclusiveHeld;

    public HierarchicalScheduler() {
        this(null, "", new IdSource(), "/");
    }

    private HierarchicalScheduler(HierarchicalScheduler parent, String name, IdSource ids, String path) {
        this.parent = parent;
        this.name = name;
        this.ids = ids;
        this.path = path;
    }

    private static void checkName(String name) {
        if (name == null || name.length() == 0 || name.indexOf('/') >= 0) {
            throw new IllegalArgumentException("invalid node name");
        }
    }

    /** Returns the unique child with the given name, creating it if needed. */
    public HierarchicalScheduler child(String childName) {
        checkName(childName);
        synchronized (this) {
            for (int i = 0; i < childCount; i++) {
                if (children[i].name.equals(childName)) {
                    return children[i];
                }
            }
            String childPath = path.equals("/") ? "/" + childName : path + "/" + childName;
            HierarchicalScheduler c = new HierarchicalScheduler(this, childName, ids, childPath);
            if (childCount == children.length) {
                HierarchicalScheduler[] n = new HierarchicalScheduler[children.length * 2 + 2];
                System.arraycopy(children, 0, n, 0, childCount);
                children = n;
            }
            children[childCount++] = c;
            return c;
        }
    }

    /** Attempts to reserve [start, end). Returns a positive id, or -1 on conflict. Never waits for availability. */
    public long reserve(long start, long end) {
        if (start >= end) {
            throw new IllegalArgumentException("start must be less than end");
        }
        HierarchicalScheduler[] anc = ancestorsRootFirst();
        boolean intr = lockForWrite(anc);
        long result = -1L;
        try {
            if (!conflicts(start, end, anc)) {
                long id = ids.nextId();
                synchronized (this) {
                    if (entryCount == entries.length) {
                        Entry[] n = new Entry[entries.length * 2];
                        System.arraycopy(entries, 0, n, 0, entryCount);
                        entries = n;
                    }
                    entries[entryCount++] = new Entry(id, start, end);
                }
                result = id;
            }
        } finally {
            unlockForWrite(anc, intr);
        }
        return result;
    }

    /** Removes a reservation owned by this node. Returns true if it existed. */
    public boolean cancel(long reservationId) {
        HierarchicalScheduler[] anc = ancestorsRootFirst();
        boolean intr = lockForWrite(anc);
        boolean removed = false;
        try {
            synchronized (this) {
                for (int i = 0; i < entryCount; i++) {
                    if (entries[i].id == reservationId) {
                        entries[i] = entries[entryCount - 1];
                        entries[entryCount - 1] = null;
                        entryCount--;
                        removed = true;
                        break;
                    }
                }
            }
        } finally {
            unlockForWrite(anc, intr);
        }
        return removed;
    }

    /** Coherent snapshot of this subtree's node paths and reservations. */
    public Snapshot snapshot() {
        boolean intr = acquireExclusive();
        Collector c = new Collector();
        try {
            collect(c);
        } finally {
            releaseExclusive();
            if (intr) {
                Thread.currentThread().interrupt();
            }
        }
        return new Snapshot(c.pathArray(), c.infoArray());
    }

    // ---------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------

    private void collect(Collector c) {
        c.addPath(path);
        HierarchicalScheduler[] kids;
        synchronized (this) {
            for (int i = 0; i < entryCount; i++) {
                Entry e = entries[i];
                c.addInfo(new ReservationInfo(path, e.id, e.start, e.end));
            }
            kids = new HierarchicalScheduler[childCount];
            System.arraycopy(children, 0, kids, 0, childCount);
        }
        for (HierarchicalScheduler k : kids) {
            k.collect(c);
        }
    }

    private HierarchicalScheduler[] ancestorsRootFirst() {
        int depth = 0;
        for (HierarchicalScheduler p = parent; p != null; p = p.parent) {
            depth++;
        }
        HierarchicalScheduler[] a = new HierarchicalScheduler[depth];
        int i = depth - 1;
        for (HierarchicalScheduler p = parent; p != null; p = p.parent) {
            a[i--] = p;
        }
        return a;
    }

    /** Shared on all ancestors (top-down), then exclusive on this node. */
    private boolean lockForWrite(HierarchicalScheduler[] anc) {
        boolean intr = false;
        for (HierarchicalScheduler a : anc) {
            if (a.acquireShared()) {
                intr = true;
            }
        }
        if (acquireExclusive()) {
            intr = true;
        }
        return intr;
    }

    private void unlockForWrite(HierarchicalScheduler[] anc, boolean intr) {
        releaseExclusive();
        for (int i = anc.length - 1; i >= 0; i--) {
            anc[i].releaseShared();
        }
        if (intr) {
            Thread.currentThread().interrupt();
        }
    }

    private boolean conflicts(long start, long end, HierarchicalScheduler[] anc) {
        for (HierarchicalScheduler a : anc) {
            if (a.overlapsLocal(start, end)) {
                return true;
            }
        }
        if (overlapsLocal(start, end)) {
            return true;
        }
        return descendantConflict(start, end);
    }

    private boolean descendantConflict(long start, long end) {
        HierarchicalScheduler[] kids;
        synchronized (this) {
            kids = new HierarchicalScheduler[childCount];
            System.arraycopy(children, 0, kids, 0, childCount);
        }
        for (HierarchicalScheduler k : kids) {
            if (k.overlapsLocal(start, end) || k.descendantConflict(start, end)) {
                return true;
            }
        }
        return false;
    }

    private boolean overlapsLocal(long start, long end) {
        synchronized (this) {
            for (int i = 0; i < entryCount; i++) {
                Entry e = entries[i];
                if (e.start < end && start < e.end) {
                    return true;
                }
            }
            return false;
        }
    }

    /** Must be called while holding this node's monitor. */
    private boolean awaitQuietly() {
        try {
            wait();
            return false;
        } catch (InterruptedException ex) {
            return true;
        }
    }

    private boolean acquireShared() {
        boolean intr = false;
        synchronized (this) {
            while (exclusiveHeld) {
                if (awaitQuietly()) {
                    intr = true;
                }
            }
            sharedHolders++;
        }
        return intr;
    }

    private void releaseShared() {
        synchronized (this) {
            sharedHolders--;
            if (sharedHolders == 0) {
                notifyAll();
            }
        }
    }

    private boolean acquireExclusive() {
        boolean intr = false;
        synchronized (this) {
            while (exclusiveHeld || sharedHolders > 0) {
                if (awaitQuietly()) {
                    intr = true;
                }
            }
            exclusiveHeld = true;
        }
        return intr;
    }

    private void releaseExclusive() {
        synchronized (this) {
            exclusiveHeld = false;
            notifyAll();
        }
    }
}
