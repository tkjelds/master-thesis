@HierarchicalScheduler.ThreadSafe
public final class HierarchicalScheduler {
    @interface ThreadSafe {}

    /*
     * Paths are represented as arrays of child names relative to the root.
     * The root's path is empty. This representation permits any nonempty
     * child name, including names containing '/'.
     */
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

    /*
     * A writer-preferring read/write lock. Lock acquisition is uninterruptible:
     * an interruption is remembered and the thread's interrupt status is
     * restored after acquisition.
     */
    private static final class TreeLock {
        private final Object monitor = new Object();
        private int readers;
        private int waitingWriters;
        private boolean writer;

        private void lockRead() {
            boolean interrupted = false;
            synchronized (monitor) {
                while (writer || waitingWriters != 0) {
                    try {
                        monitor.wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                readers++;
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        private void unlockRead() {
            synchronized (monitor) {
                readers--;
                if (readers == 0) {
                    monitor.notifyAll();
                }
            }
        }

        private void lockWrite() {
            boolean interrupted = false;
            synchronized (monitor) {
                waitingWriters++;
                try {
                    while (writer || readers != 0) {
                        try {
                            monitor.wait();
                        } catch (InterruptedException e) {
                            interrupted = true;
                        }
                    }
                    writer = true;
                } finally {
                    waitingWriters--;
                    monitor.notifyAll();
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        private void unlockWrite() {
            synchronized (monitor) {
                writer = false;
                monitor.notifyAll();
            }
        }
    }

    private static final class IdSource {
        private long next = 1;

        private long allocate() {
            synchronized (this) {
                if (next == 0) {
                    throw new IllegalStateException("Reservation IDs exhausted");
                }
                long result = next;
                if (next == 9223372036854775807L) {
                    next = 0;
                } else {
                    next++;
                }
                return result;
            }
        }
    }

    private final HierarchicalScheduler parent;
    private final String name;
    private final int depth;
    private final int indexInParent;
    private final IdSource ids;
    private final TreeLock lock = new TreeLock();

    private HierarchicalScheduler[] children = new HierarchicalScheduler[0];
    private int childCount;
    private Reservation[] reservations = new Reservation[0];
    private int reservationCount;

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

    /*
     * Each operation holds read locks on its ancestors and a write lock on
     * its own node. Consequently, a write lock also excludes all operations
     * in that node's subtree, while sibling subtrees can operate concurrently.
     * Locks are always acquired from root toward the target.
     */
    private HierarchicalScheduler[] lockPath() {
        HierarchicalScheduler[] path = new HierarchicalScheduler[depth + 1];
        HierarchicalScheduler node = this;
        for (int i = depth; i >= 0; i--) {
            path[i] = node;
            node = node.parent;
        }
        for (int i = 0; i < depth; i++) {
            path[i].lock.lockRead();
        }
        lock.lockWrite();
        return path;
    }

    private void unlockPath(HierarchicalScheduler[] path) {
        lock.unlockWrite();
        for (int i = path.length - 2; i >= 0; i--) {
            path[i].lock.unlockRead();
        }
    }

    public HierarchicalScheduler child(String name) {
        if (name == null || name.length() == 0) {
            throw new IllegalArgumentException("Child name must be nonempty");
        }

        HierarchicalScheduler[] path = lockPath();
        try {
            for (int i = 0; i < childCount; i++) {
                if (children[i].name.equals(name)) {
                    return children[i];
                }
            }
            ensureChildCapacity();
            HierarchicalScheduler result =
                    new HierarchicalScheduler(this, name, childCount);
            children[childCount] = result;
            childCount++;
            return result;
        } finally {
            unlockPath(path);
        }
    }

    public long reserve(long start, long end) {
        if (start >= end) {
            throw new IllegalArgumentException("Interval must satisfy start < end");
        }

        HierarchicalScheduler[] path = lockPath();
        try {
            // Ancestor reservations are stable under the ancestor read locks.
            for (HierarchicalScheduler node = parent;
                    node != null; node = node.parent) {
                if (node.hasConflict(start, end)) {
                    return -1;
                }
            }

            // The target write lock excludes changes throughout its subtree.
            HierarchicalScheduler node = this;
            while (node != null) {
                if (node.hasConflict(start, end)) {
                    return -1;
                }
                node = nextInSubtree(node, this);
            }

            ensureReservationCapacity();
            long id = ids.allocate();
            reservations[reservationCount] = new Reservation(id, start, end);
            reservationCount++;
            return id;
        } finally {
            unlockPath(path);
        }
    }

    public boolean cancel(long reservationId) {
        HierarchicalScheduler[] path = lockPath();
        try {
            for (int i = 0; i < reservationCount; i++) {
                if (reservations[i].id == reservationId) {
                    for (int j = i + 1; j < reservationCount; j++) {
                        reservations[j - 1] = reservations[j];
                    }
                    reservationCount--;
                    reservations[reservationCount] = null;
                    return true;
                }
            }
            return false;
        } finally {
            unlockPath(path);
        }
    }

    public Snapshot snapshot() {
        HierarchicalScheduler[] path = lockPath();
        try {
            int count = 0;
            HierarchicalScheduler node = this;
            while (node != null) {
                count++;
                node = nextInSubtree(node, this);
            }

            NodeSnapshot[] nodes = new NodeSnapshot[count];
            node = this;
            int index = 0;
            while (node != null) {
                String[] nodePath = new String[node.depth];
                HierarchicalScheduler part = node;
                for (int i = node.depth - 1; i >= 0; i--) {
                    nodePath[i] = part.name;
                    part = part.parent;
                }

                Reservation[] copies = new Reservation[node.reservationCount];
                for (int i = 0; i < copies.length; i++) {
                    Reservation r = node.reservations[i];
                    copies[i] = new Reservation(r.id, r.start, r.end);
                }
                nodes[index++] = new NodeSnapshot(nodePath, copies);
                node = nextInSubtree(node, this);
            }
            return new Snapshot(nodes);
        } finally {
            unlockPath(path);
        }
    }

    private boolean hasConflict(long start, long end) {
        for (int i = 0; i < reservationCount; i++) {
            Reservation r = reservations[i];
            if (start < r.end && r.start < end) {
                return true;
            }
        }
        return false;
    }

    // Preorder successor, restricted to the subtree rooted at boundary.
    private static HierarchicalScheduler nextInSubtree(
            HierarchicalScheduler node, HierarchicalScheduler boundary) {
        if (node.childCount != 0) {
            return node.children[0];
        }
        while (node != boundary) {
            HierarchicalScheduler parent = node.parent;
            int nextIndex = node.indexInParent + 1;
            if (nextIndex < parent.childCount) {
                return parent.children[nextIndex];
            }
            node = parent;
        }
        return null;
    }

    private void ensureChildCapacity() {
        if (childCount == children.length) {
            int newLength = children.length == 0 ? 4 : children.length * 2;
            if (newLength <= children.length) {
                throw new IllegalStateException("Too many children");
            }
            HierarchicalScheduler[] expanded = new HierarchicalScheduler[newLength];
            for (int i = 0; i < childCount; i++) {
                expanded[i] = children[i];
            }
            children = expanded;
        }
    }

    private void ensureReservationCapacity() {
        if (reservationCount == reservations.length) {
            int newLength = reservations.length == 0 ? 4 : reservations.length * 2;
            if (newLength <= reservations.length) {
                throw new IllegalStateException("Too many reservations");
            }
            Reservation[] expanded = new Reservation[newLength];
            for (int i = 0; i < reservationCount; i++) {
                expanded[i] = reservations[i];
            }
            reservations = expanded;
        }
    }
}
