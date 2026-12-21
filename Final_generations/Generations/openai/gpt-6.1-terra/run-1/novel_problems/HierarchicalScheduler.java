@HierarchicalScheduler.ThreadSafe
public final class HierarchicalScheduler {
    @interface ThreadSafe {}

    private final HierarchicalScheduler parent;
    private final String name;
    private final int depth;
    private final int indexInParent;
    private final IdSource ids;
    private final Gate gate = new Gate();

    private HierarchicalScheduler[] children = new HierarchicalScheduler[4];
    private int childCount;
    private Reservation[] reservations = new Reservation[4];
    private int reservationCount;

    /** Creates a root node. Its absolute path has zero components. */
    public HierarchicalScheduler() {
        parent = null;
        name = null;
        depth = 0;
        indexInParent = -1;
        ids = new IdSource();
    }

    private HierarchicalScheduler(
            HierarchicalScheduler parent, String name, int indexInParent) {
        this.parent = parent;
        this.name = name;
        this.depth = parent.depth + 1;
        this.indexInParent = indexInParent;
        this.ids = parent.ids;
    }

    /**
     * Returns the uniquely named child, creating it if necessary.
     * Names are path components and need not exclude any particular character.
     */
    public HierarchicalScheduler child(String name) {
        if (name == null || name.length() == 0) {
            throw new IllegalArgumentException("Child name must be nonempty");
        }

        Guard guard = lockSubtree();
        try {
            for (int i = 0; i < childCount; i++) {
                if (children[i].name.equals(name)) {
                    return children[i];
                }
            }

            ensureChildCapacity();
            HierarchicalScheduler result =
                    new HierarchicalScheduler(this, name, childCount);
            children[childCount++] = result;
            return result;
        } finally {
            guard.release();
        }
    }

    /**
     * Reserves [start, end), or returns -1 if a conflicting reservation exists.
     * Throws IllegalStateException if the tree has exhausted positive long IDs.
     */
    public long reserve(long start, long end) {
        if (start >= end) {
            throw new IllegalArgumentException("start must be less than end");
        }

        Guard guard = lockSubtree();
        try {
            for (HierarchicalScheduler node = parent;
                 node != null; node = node.parent) {
                if (node.overlaps(start, end)) {
                    return -1;
                }
            }

            HierarchicalScheduler node = this;
            while (node != null) {
                if (node.overlaps(start, end)) {
                    return -1;
                }
                node = nextInSubtree(node);
            }

            ensureReservationCapacity();
            long id = ids.next();
            reservations[reservationCount++] = new Reservation(id, start, end);
            return id;
        } finally {
            guard.release();
        }
    }

    /** Removes only a reservation owned by this node. */
    public boolean cancel(long reservationId) {
        if (reservationId <= 0) {
            return false;
        }

        Guard guard = lockSubtree();
        try {
            for (int i = 0; i < reservationCount; i++) {
                if (reservations[i].id == reservationId) {
                    int last = --reservationCount;
                    reservations[i] = reservations[last];
                    reservations[last] = null;
                    return true;
                }
            }
            return false;
        } finally {
            guard.release();
        }
    }

    /**
     * Returns one coherent observation of this subtree. Paths are absolute
     * arrays of name components; the root path is an empty array.
     */
    public Snapshot snapshot() {
        Guard guard = lockSubtree();
        try {
            int count = 0;
            HierarchicalScheduler node = this;
            while (node != null) {
                count++;
                node = nextInSubtree(node);
            }

            NodeSnapshot[] nodes = new NodeSnapshot[count];
            node = this;
            int index = 0;
            while (node != null) {
                String[] path = new String[node.depth];
                HierarchicalScheduler component = node;
                for (int i = path.length - 1; i >= 0; i--) {
                    path[i] = component.name;
                    component = component.parent;
                }

                Reservation[] copies = new Reservation[node.reservationCount];
                for (int i = 0; i < copies.length; i++) {
                    Reservation r = node.reservations[i];
                    copies[i] = new Reservation(r.id, r.start, r.end);
                }
                nodes[index++] = new NodeSnapshot(path, copies);
                node = nextInSubtree(node);
            }
            return new Snapshot(nodes);
        } finally {
            guard.release();
        }
    }

    /** A detached reservation record. */
    public static final class Reservation {
        public final long id;
        public final long start;
        public final long end;

        private Reservation(long id, long start, long end) {
            this.id = id;
            this.start = start;
            this.end = end;
        }
    }

    /** A detached node record. Its arrays do not reference live tree state. */
    public static final class NodeSnapshot {
        public final String[] path;
        public final Reservation[] reservations;

        private NodeSnapshot(String[] path, Reservation[] reservations) {
            this.path = path;
            this.reservations = reservations;
        }
    }

    /** A detached snapshot, in depth-first node order. */
    public static final class Snapshot {
        public final NodeSnapshot[] nodes;

        private Snapshot(NodeSnapshot[] nodes) {
            this.nodes = nodes;
        }
    }

    private boolean overlaps(long start, long end) {
        for (int i = 0; i < reservationCount; i++) {
            Reservation r = reservations[i];
            if (start < r.end && r.start < end) {
                return true;
            }
        }
        return false;
    }

    /*
     * The caller holds this subtree's exclusive gate. Children are never removed
     * or reordered, so parent pointers and child indices permit iterative DFS.
     */
    private HierarchicalScheduler nextInSubtree(HierarchicalScheduler node) {
        if (node.childCount != 0) {
            return node.children[0];
        }
        while (node != this) {
            HierarchicalScheduler p = node.parent;
            int next = node.indexInParent + 1;
            if (next < p.childCount) {
                return p.children[next];
            }
            node = p;
        }
        return null;
    }

    private void ensureChildCapacity() {
        if (childCount == children.length) {
            HierarchicalScheduler[] expanded =
                    new HierarchicalScheduler[grownLength(children.length)];
            for (int i = 0; i < childCount; i++) {
                expanded[i] = children[i];
            }
            children = expanded;
        }
    }

    private void ensureReservationCapacity() {
        if (reservationCount == reservations.length) {
            Reservation[] expanded =
                    new Reservation[grownLength(reservations.length)];
            for (int i = 0; i < reservationCount; i++) {
                expanded[i] = reservations[i];
            }
            reservations = expanded;
        }
    }

    private static int grownLength(int oldLength) {
        if (oldLength == 2147483647) {
            throw new OutOfMemoryError("Array capacity exhausted");
        }
        if (oldLength > 1073741823) {
            return 2147483647;
        }
        return oldLength * 2;
    }

    /*
     * Acquire shared gates from the root down to the parent, then the target
     * gate exclusively. Thus distinct sibling subtrees can operate concurrently,
     * while an exclusive target gate freezes its entire subtree.
     */
    private Guard lockSubtree() {
        HierarchicalScheduler[] path = new HierarchicalScheduler[depth + 1];
        HierarchicalScheduler node = this;
        for (int i = path.length - 1; i >= 0; i--) {
            path[i] = node;
            node = node.parent;
        }

        Guard guard = new Guard(path);
        int acquired = 0;
        boolean complete = false;
        try {
            while (acquired < path.length - 1) {
                path[acquired].gate.lockShared();
                acquired++;
            }
            path[path.length - 1].gate.lockExclusive();
            acquired++;
            complete = true;
            return guard;
        } finally {
            if (!complete) {
                if (acquired == path.length) {
                    path[--acquired].gate.unlockExclusive();
                }
                while (acquired > 0) {
                    path[--acquired].gate.unlockShared();
                }
            }
        }
    }

    private static final class Guard {
        private final HierarchicalScheduler[] path;

        private Guard(HierarchicalScheduler[] path) {
            this.path = path;
        }

        private void release() {
            int last = path.length - 1;
            path[last].gate.unlockExclusive();
            for (int i = last - 1; i >= 0; i--) {
                path[i].gate.unlockShared();
            }
        }
    }

    /*
     * Writer-preferring shared/exclusive gate. Acquisition is uninterruptible;
     * an interrupt received while waiting is restored before returning.
     */
    private static final class Gate {
        private int readers;
        private int waitingWriters;
        private boolean writer;

        private void lockShared() {
            boolean interrupted = false;
            try {
                synchronized (this) {
                    while (writer || waitingWriters != 0) {
                        try {
                            wait();
                        } catch (InterruptedException e) {
                            interrupted = true;
                        }
                    }
                    readers++;
                }
            } finally {
                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }

        private void unlockShared() {
            synchronized (this) {
                readers--;
                if (readers == 0) {
                    notifyAll();
                }
            }
        }

        private void lockExclusive() {
            boolean interrupted = false;
            try {
                synchronized (this) {
                    waitingWriters++;
                    try {
                        while (writer || readers != 0) {
                            try {
                                wait();
                            } catch (InterruptedException e) {
                                interrupted = true;
                            }
                        }
                        writer = true;
                    } finally {
                        waitingWriters--;
                        if (!writer) {
                            notifyAll();
                        }
                    }
                }
            } finally {
                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }

        private void unlockExclusive() {
            synchronized (this) {
                writer = false;
                notifyAll();
            }
        }
    }

    /* Only successful allocations briefly share this tree-wide monitor. */
    private static final class IdSource {
        private long next = 1;
        private boolean exhausted;

        private long next() {
            synchronized (this) {
                if (exhausted) {
                    throw new IllegalStateException("Reservation IDs exhausted");
                }
                long result = next;
                if (next == 9223372036854775807L) {
                    exhausted = true;
                } else {
                    next++;
                }
                return result;
            }
        }
    }
}
