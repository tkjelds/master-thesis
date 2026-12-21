/**
 * A node in a tree of hierarchical interval reservations.
 *
 * Paths in snapshots are arrays of names from the root to the node. The
 * root's path is empty. Names are not parsed, so they may contain separators.
 *
 * Operations may wait for internal locks, but reserve never waits for an
 * interval to become available. Interrupts encountered while waiting for
 * an internal lock are preserved on the calling thread.
 */
@HierarchicalScheduler.ThreadSafe
public final class HierarchicalScheduler {
    @interface ThreadSafe {}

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

    /** A detached description of one node in a snapshot. */
    public static final class NodeSnapshot {
        public final String[] path;
        public final Reservation[] reservations;

        private NodeSnapshot(String[] path, Reservation[] reservations) {
            this.path = path;
            this.reservations = reservations;
        }
    }

    /** A detached observation of a subtree. */
    public static final class Snapshot {
        public final NodeSnapshot[] nodes;

        private Snapshot(NodeSnapshot[] nodes) {
            this.nodes = nodes;
        }
    }

    /*
     * Each node has a reader-writer gate. An operation takes shared gates
     * from the root through its target's parent, then the target's exclusive
     * gate. Thus an exclusive gate excludes all operations in that subtree,
     * while operations in separate subtrees can proceed concurrently.
     */
    private static final class Gate {
        private int readers;
        private int waitingWriters;
        private boolean writer;

        void lockShared() {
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

        void unlockShared() {
            synchronized (this) {
                readers--;
                if (readers == 0) {
                    notifyAll();
                }
            }
        }

        void lockExclusive() {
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
                        notifyAll();
                    }
                }
            } finally {
                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }

        void unlockExclusive() {
            synchronized (this) {
                writer = false;
                notifyAll();
            }
        }
    }

    /* The only tree-wide exclusive section allocates a single ID. */
    private static final class TreeState {
        private long nextId = 1;

        long allocateId() {
            synchronized (this) {
                if (nextId == 0) {
                    throw new IllegalStateException("Reservation IDs exhausted");
                }
                long result = nextId;
                if (nextId == Long.MAX_VALUE) {
                    nextId = 0;
                } else {
                    nextId++;
                }
                return result;
            }
        }
    }

    private static final class Entry {
        final long id;
        final long start;
        final long end;
        Entry next;

        Entry(long id, long start, long end, Entry next) {
            this.id = id;
            this.start = start;
            this.end = end;
            this.next = next;
        }
    }

    private final TreeState tree;
    private final HierarchicalScheduler parent;
    private final String name;
    private final int depth;
    private final Gate gate = new Gate();

    /* Protected by this node's exclusive gate or an ancestor's gate. */
    private HierarchicalScheduler firstChild;
    private HierarchicalScheduler nextSibling;
    private Entry reservations;

    /** Creates a new, independent root node. */
    public HierarchicalScheduler() {
        tree = new TreeState();
        parent = null;
        name = null;
        depth = 0;
    }

    private HierarchicalScheduler(
            TreeState tree, HierarchicalScheduler parent, String name) {
        this.tree = tree;
        this.parent = parent;
        this.name = name;
        this.depth = parent.depth + 1;
    }

    /** Returns the unique child with the given nonempty name. */
    public HierarchicalScheduler child(String name) {
        if (name == null || name.length() == 0) {
            throw new IllegalArgumentException("Child name must be nonempty");
        }

        HierarchicalScheduler[] path = lockPath();
        try {
            HierarchicalScheduler node = firstChild;
            while (node != null) {
                if (node.name.equals(name)) {
                    return node;
                }
                node = node.nextSibling;
            }

            if (depth == Integer.MAX_VALUE) {
                throw new IllegalStateException("Tree depth exhausted");
            }
            HierarchicalScheduler created =
                    new HierarchicalScheduler(tree, this, name);
            created.nextSibling = firstChild;
            firstChild = created;
            return created;
        } finally {
            unlockPath(path);
        }
    }

    /**
     * Attempts to reserve [start, end). Returns -1 on conflict.
     * If all positive long IDs have been used, throws IllegalStateException.
     */
    public long reserve(long start, long end) {
        if (start >= end) {
            throw new IllegalArgumentException("Interval must be nonempty");
        }

        HierarchicalScheduler[] path = lockPath();
        try {
            for (HierarchicalScheduler node = parent;
                    node != null; node = node.parent) {
                if (node.hasOverlap(start, end)) {
                    return -1;
                }
            }

            HierarchicalScheduler node = this;
            while (node != null) {
                if (node.hasOverlap(start, end)) {
                    return -1;
                }
                node = nextInSubtree(this, node);
            }

            long id = tree.allocateId();
            reservations = new Entry(id, start, end, reservations);
            return id;
        } finally {
            unlockPath(path);
        }
    }

    /** Removes a reservation only if it belongs to this node. */
    public boolean cancel(long reservationId) {
        HierarchicalScheduler[] path = lockPath();
        try {
            Entry previous = null;
            Entry current = reservations;
            while (current != null) {
                if (current.id == reservationId) {
                    if (previous == null) {
                        reservations = current.next;
                    } else {
                        previous.next = current.next;
                    }
                    return true;
                }
                previous = current;
                current = current.next;
            }
            return false;
        } finally {
            unlockPath(path);
        }
    }

    /** Returns a coherent, detached observation of this subtree. */
    public Snapshot snapshot() {
        HierarchicalScheduler[] lockedPath = lockPath();
        try {
            int count = 0;
            HierarchicalScheduler node = this;
            while (node != null) {
                if (count == Integer.MAX_VALUE) {
                    throw new IllegalStateException("Snapshot too large");
                }
                count++;
                node = nextInSubtree(this, node);
            }

            NodeSnapshot[] nodes = new NodeSnapshot[count];
            node = this;
            int index = 0;
            while (node != null) {
                String[] nodePath = new String[node.depth];
                HierarchicalScheduler part = node;
                for (int i = nodePath.length - 1; i >= 0; i--) {
                    nodePath[i] = part.name;
                    part = part.parent;
                }

                int reservationCount = 0;
                Entry entry = node.reservations;
                while (entry != null) {
                    if (reservationCount == Integer.MAX_VALUE) {
                        throw new IllegalStateException("Snapshot too large");
                    }
                    reservationCount++;
                    entry = entry.next;
                }

                Reservation[] copies = new Reservation[reservationCount];
                entry = node.reservations;
                for (int i = 0; i < copies.length; i++) {
                    copies[i] = new Reservation(
                            entry.id, entry.start, entry.end);
                    entry = entry.next;
                }

                nodes[index++] = new NodeSnapshot(nodePath, copies);
                node = nextInSubtree(this, node);
            }
            return new Snapshot(nodes);
        } finally {
            unlockPath(lockedPath);
        }
    }

    private boolean hasOverlap(long start, long end) {
        Entry entry = reservations;
        while (entry != null) {
            if (start < entry.end && entry.start < end) {
                return true;
            }
            entry = entry.next;
        }
        return false;
    }

    /* Iterative preorder traversal, restricted to the given subtree. */
    private static HierarchicalScheduler nextInSubtree(
            HierarchicalScheduler root, HierarchicalScheduler current) {
        if (current.firstChild != null) {
            return current.firstChild;
        }
        while (current != root) {
            if (current.nextSibling != null) {
                return current.nextSibling;
            }
            current = current.parent;
        }
        return null;
    }

    private HierarchicalScheduler[] lockPath() {
        HierarchicalScheduler[] path = new HierarchicalScheduler[depth + 1];
        HierarchicalScheduler node = this;
        for (int i = path.length - 1; i >= 0; i--) {
            path[i] = node;
            node = node.parent;
        }

        int sharedAcquired = 0;
        boolean exclusiveAcquired = false;
        try {
            while (sharedAcquired < path.length - 1) {
                path[sharedAcquired].gate.lockShared();
                sharedAcquired++;
            }
            gate.lockExclusive();
            exclusiveAcquired = true;
            return path;
        } finally {
            if (!exclusiveAcquired) {
                while (sharedAcquired > 0) {
                    path[--sharedAcquired].gate.unlockShared();
                }
            }
        }
    }

    private void unlockPath(HierarchicalScheduler[] path) {
        gate.unlockExclusive();
        for (int i = path.length - 2; i >= 0; i--) {
            path[i].gate.unlockShared();
        }
    }
}
