@HierarchicalScheduler.ThreadSafe
public final class HierarchicalScheduler {
    @interface ThreadSafe {}

    private static final class TreeState {
        final Object idLock = new Object();
        long nextId = 1;
    }

    private static final class Gate {
        private int readers;
        private int waitingWriters;
        private boolean writer;

        boolean enterRead() {
            boolean interrupted = false;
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
            return interrupted;
        }

        boolean enterWrite() {
            boolean interrupted = false;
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
            return interrupted;
        }

        void exitRead() {
            synchronized (this) {
                readers--;
                if (readers == 0) {
                    notifyAll();
                }
            }
        }

        void exitWrite() {
            synchronized (this) {
                writer = false;
                notifyAll();
            }
        }
    }

    private static final class StoredReservation {
        final long id;
        final long start;
        final long end;
        StoredReservation next;

        StoredReservation(long id, long start, long end, StoredReservation next) {
            this.id = id;
            this.start = start;
            this.end = end;
            this.next = next;
        }
    }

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

    public static final class NodeSnapshot {
        // Components are relative to the root, whose path is empty.
        public final String[] path;
        public final Reservation[] reservations;

        private NodeSnapshot(String[] path, Reservation[] reservations) {
            this.path = path;
            this.reservations = reservations;
        }
    }

    public static final class Snapshot {
        public final NodeSnapshot[] nodes;

        private Snapshot(NodeSnapshot[] nodes) {
            this.nodes = nodes;
        }
    }

    private final HierarchicalScheduler parent;
    private final String name;
    private final int depth;
    private final TreeState tree;
    private final Gate gate = new Gate();
    private final HierarchicalScheduler nextSibling;

    private HierarchicalScheduler firstChild;
    private StoredReservation reservations;

    public HierarchicalScheduler() {
        parent = null;
        name = null;
        depth = 0;
        tree = new TreeState();
        nextSibling = null;
    }

    private HierarchicalScheduler(
            HierarchicalScheduler parent,
            String name,
            HierarchicalScheduler nextSibling) {
        this.parent = parent;
        this.name = name;
        this.depth = parent.depth + 1;
        this.tree = parent.tree;
        this.nextSibling = nextSibling;
    }

    /*
     * Ancestors are held for reading and the target for writing. Every
     * descendant operation takes the same ancestor gates, so a target's
     * write gate protects its entire subtree without locking descendants.
     */
    private static final class Guard {
        private final HierarchicalScheduler[] path;
        private int acquired;
        private boolean interrupted;

        Guard(HierarchicalScheduler target) {
            path = new HierarchicalScheduler[target.depth + 1];
            HierarchicalScheduler node = target;
            for (int i = path.length - 1; i >= 0; i--) {
                path[i] = node;
                node = node.parent;
            }
        }

        void acquire() {
            for (int i = 0; i < path.length; i++) {
                boolean wasInterrupted;
                if (i == path.length - 1) {
                    wasInterrupted = path[i].gate.enterWrite();
                } else {
                    wasInterrupted = path[i].gate.enterRead();
                }
                acquired++;
                interrupted |= wasInterrupted;
            }
        }

        void release() {
            while (acquired > 0) {
                int i = --acquired;
                if (i == path.length - 1) {
                    path[i].gate.exitWrite();
                } else {
                    path[i].gate.exitRead();
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    public HierarchicalScheduler child(String name) {
        if (name == null || name.length() == 0) {
            throw new IllegalArgumentException("Child name must be nonempty");
        }

        Guard guard = new Guard(this);
        try {
            guard.acquire();
            for (HierarchicalScheduler node = firstChild;
                    node != null;
                    node = node.nextSibling) {
                if (node.name.equals(name)) {
                    return node;
                }
            }
            HierarchicalScheduler node =
                    new HierarchicalScheduler(this, name, firstChild);
            firstChild = node;
            return node;
        } finally {
            guard.release();
        }
    }

    public long reserve(long start, long end) {
        if (start >= end) {
            throw new IllegalArgumentException("Interval must have start < end");
        }

        Guard guard = new Guard(this);
        try {
            guard.acquire();

            for (HierarchicalScheduler node = parent;
                    node != null;
                    node = node.parent) {
                if (node.overlaps(start, end)) {
                    return -1;
                }
            }
            for (HierarchicalScheduler node = this;
                    node != null;
                    node = nextInSubtree(node, this)) {
                if (node.overlaps(start, end)) {
                    return -1;
                }
            }

            long id;
            synchronized (tree.idLock) {
                if (tree.nextId == 0) {
                    throw new IllegalStateException("Reservation IDs exhausted");
                }
                id = tree.nextId;
                tree.nextId = id == 9223372036854775807L ? 0 : id + 1;
            }
            reservations = new StoredReservation(id, start, end, reservations);
            return id;
        } finally {
            guard.release();
        }
    }

    public boolean cancel(long reservationId) {
        Guard guard = new Guard(this);
        try {
            guard.acquire();
            StoredReservation previous = null;
            StoredReservation current = reservations;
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
            guard.release();
        }
    }

    public Snapshot snapshot() {
        Guard guard = new Guard(this);
        try {
            guard.acquire();
            int nodeCount = 0;
            for (HierarchicalScheduler node = this;
                    node != null;
                    node = nextInSubtree(node, this)) {
                nodeCount++;
            }

            NodeSnapshot[] nodes = new NodeSnapshot[nodeCount];
            int index = 0;
            for (HierarchicalScheduler node = this;
                    node != null;
                    node = nextInSubtree(node, this)) {
                String[] path = new String[node.depth];
                HierarchicalScheduler ancestor = node;
                for (int i = path.length - 1; i >= 0; i--) {
                    path[i] = ancestor.name;
                    ancestor = ancestor.parent;
                }

                int reservationCount = 0;
                for (StoredReservation r = node.reservations;
                        r != null;
                        r = r.next) {
                    reservationCount++;
                }
                Reservation[] copies = new Reservation[reservationCount];
                int reservationIndex = 0;
                for (StoredReservation r = node.reservations;
                        r != null;
                        r = r.next) {
                    copies[reservationIndex++] =
                            new Reservation(r.id, r.start, r.end);
                }
                nodes[index++] = new NodeSnapshot(path, copies);
            }
            return new Snapshot(nodes);
        } finally {
            guard.release();
        }
    }

    private boolean overlaps(long start, long end) {
        for (StoredReservation r = reservations; r != null; r = r.next) {
            if (start < r.end && r.start < end) {
                return true;
            }
        }
        return false;
    }

    private static HierarchicalScheduler nextInSubtree(
            HierarchicalScheduler node, HierarchicalScheduler root) {
        if (node.firstChild != null) {
            return node.firstChild;
        }
        while (node != root) {
            if (node.nextSibling != null) {
                return node.nextSibling;
            }
            node = node.parent;
        }
        return null;
    }
}
