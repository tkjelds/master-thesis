@HierarchicalScheduler.ThreadSafe
public class HierarchicalScheduler {
    @interface ThreadSafe {}

    private static final class NodeLock {
        int readers;
        int waitingWriters;
        boolean writer;
    }

    private final HierarchicalScheduler parent;
    private final HierarchicalScheduler root;
    private final Object idMonitor;
    private long nextId;
    private final String name;
    private final String path;
    private final NodeLock lock = new NodeLock();

    private HierarchicalScheduler[] children = new HierarchicalScheduler[0];
    private Reservation[] reservations = new Reservation[0];

    public HierarchicalScheduler() {
        this.parent = null;
        this.root = this;
        this.idMonitor = new Object();
        this.nextId = 1L;
        this.name = "";
        this.path = "";
    }

    private HierarchicalScheduler(HierarchicalScheduler parent, String name) {
        this.parent = parent;
        this.root = parent.root;
        this.idMonitor = parent.idMonitor;
        this.name = name;
        this.path = parent.path + "/" + encodePathComponent(name);
    }

    public HierarchicalScheduler child(String name) {
        if (name == null || name.length() == 0) {
            throw new IllegalArgumentException("Child name must be nonempty");
        }

        HierarchicalScheduler[] pathNodes = acquirePath(true);
        try {
            for (int i = 0; i < children.length; i++) {
                if (children[i].name.equals(name)) {
                    return children[i];
                }
            }

            HierarchicalScheduler created = new HierarchicalScheduler(this, name);
            HierarchicalScheduler[] expanded =
                new HierarchicalScheduler[children.length + 1];
            for (int i = 0; i < children.length; i++) {
                expanded[i] = children[i];
            }
            expanded[children.length] = created;
            children = expanded;
            return created;
        } finally {
            releasePath(pathNodes, true);
        }
    }

    public long reserve(long start, long end) {
        if (start >= end) {
            throw new IllegalArgumentException("Interval must satisfy start < end");
        }

        HierarchicalScheduler[] pathNodes = acquirePath(true);
        try {
            for (int i = 0; i < pathNodes.length - 1; i++) {
                if (pathNodes[i].hasLocalOverlap(start, end)) {
                    return -1L;
                }
            }

            if (hasOverlapInSubtree(start, end)) {
                return -1L;
            }

            long id;
            synchronized (idMonitor) {
                if (root.nextId <= 0L) {
                    throw new IllegalStateException("Reservation ID space exhausted");
                }
                id = root.nextId;
                root.nextId = (id == Long.MAX_VALUE) ? 0L : id + 1L;
            }

            Reservation[] expanded = new Reservation[reservations.length + 1];
            for (int i = 0; i < reservations.length; i++) {
                expanded[i] = reservations[i];
            }
            expanded[reservations.length] = new Reservation(id, start, end);
            reservations = expanded;
            return id;
        } finally {
            releasePath(pathNodes, true);
        }
    }

    public boolean cancel(long reservationId) {
        if (reservationId <= 0L) {
            return false;
        }

        HierarchicalScheduler[] pathNodes = acquirePath(true);
        try {
            int found = -1;
            for (int i = 0; i < reservations.length; i++) {
                if (reservations[i].id == reservationId) {
                    found = i;
                    break;
                }
            }
            if (found < 0) {
                return false;
            }

            Reservation[] reduced = new Reservation[reservations.length - 1];
            for (int i = 0, j = 0; i < reservations.length; i++) {
                if (i != found) {
                    reduced[j++] = reservations[i];
                }
            }
            reservations = reduced;
            return true;
        } finally {
            releasePath(pathNodes, true);
        }
    }

    public Snapshot snapshot() {
        HierarchicalScheduler[] pathNodes = acquirePath(true);
        try {
            NodeSnapshot[] result = new NodeSnapshot[countSubtree()];
            fillSnapshot(result, 0);
            return new Snapshot(result);
        } finally {
            releasePath(pathNodes, true);
        }
    }

    private boolean hasLocalOverlap(long start, long end) {
        for (int i = 0; i < reservations.length; i++) {
            Reservation reservation = reservations[i];
            if (start < reservation.end && reservation.start < end) {
                return true;
            }
        }
        return false;
    }

    private boolean hasOverlapInSubtree(long start, long end) {
        if (hasLocalOverlap(start, end)) {
            return true;
        }
        for (int i = 0; i < children.length; i++) {
            if (children[i].hasOverlapInSubtree(start, end)) {
                return true;
            }
        }
        return false;
    }

    private int countSubtree() {
        int count = 1;
        for (int i = 0; i < children.length; i++) {
            count += children[i].countSubtree();
        }
        return count;
    }

    private int fillSnapshot(NodeSnapshot[] destination, int index) {
        Reservation[] detachedReservations = new Reservation[reservations.length];
        for (int i = 0; i < reservations.length; i++) {
            Reservation reservation = reservations[i];
            detachedReservations[i] =
                new Reservation(reservation.id, reservation.start, reservation.end);
        }

        destination[index++] = new NodeSnapshot(
            path.length() == 0 ? "/" : path,
            detachedReservations
        );

        for (int i = 0; i < children.length; i++) {
            index = children[i].fillSnapshot(destination, index);
        }
        return index;
    }

    /*
     * Acquires shared locks from root through the parent, then an exclusive
     * lock on this node. This lets sibling subtrees proceed independently,
     * while an exclusive lock on a node excludes operations in its subtree.
     */
    private HierarchicalScheduler[] acquirePath(boolean exclusiveTarget) {
        int length = 0;
        HierarchicalScheduler current = this;
        while (current != null) {
            length++;
            current = current.parent;
        }

        HierarchicalScheduler[] nodes = new HierarchicalScheduler[length];
        current = this;
        for (int i = length - 1; i >= 0; i--) {
            nodes[i] = current;
            current = current.parent;
        }

        for (int i = 0; i < nodes.length - 1; i++) {
            acquireShared(nodes[i].lock);
        }
        if (exclusiveTarget) {
            acquireExclusive(nodes[nodes.length - 1].lock);
        }
        return nodes;
    }

    private static void releasePath(
        HierarchicalScheduler[] nodes,
        boolean exclusiveTarget
    ) {
        if (exclusiveTarget) {
            releaseExclusive(nodes[nodes.length - 1].lock);
        }
        for (int i = nodes.length - 2; i >= 0; i--) {
            releaseShared(nodes[i].lock);
        }
    }

    private static void acquireShared(NodeLock state) {
        boolean interrupted = false;
        synchronized (state) {
            while (state.writer || state.waitingWriters > 0) {
                try {
                    state.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            state.readers++;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static void acquireExclusive(NodeLock state) {
        boolean interrupted = false;
        synchronized (state) {
            state.waitingWriters++;
            while (state.writer || state.readers > 0) {
                try {
                    state.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            state.waitingWriters--;
            state.writer = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static void releaseShared(NodeLock state) {
        synchronized (state) {
            state.readers--;
            if (state.readers == 0) {
                state.notifyAll();
            }
        }
    }

    private static void releaseExclusive(NodeLock state) {
        synchronized (state) {
            state.writer = false;
            state.notifyAll();
        }
    }

    private static String encodePathComponent(String value) {
        StringBuilder encoded = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '%') {
                encoded.append("%25");
            } else if (c == '/') {
                encoded.append("%2F");
            } else {
                encoded.append(c);
            }
        }
        return encoded.toString();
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
        public final String path;
        public final Reservation[] reservations;

        private NodeSnapshot(String path, Reservation[] reservations) {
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
}
