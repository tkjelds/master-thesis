@HierarchicalScheduler.ThreadSafe
public final class HierarchicalScheduler {
    @interface ThreadSafe {}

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
            this.path = copy(path);
            this.reservations = copy(reservations);
        }
    }

    public static final class Snapshot {
        public final NodeSnapshot[] nodes;

        private Snapshot(NodeSnapshot[] nodes, int count) {
            this.nodes = new NodeSnapshot[count];
            for (int i = 0; i < count; i++) {
                this.nodes[i] = nodes[i];
            }
        }
    }

    private static final class Gate {
        private int readers;
        private int waitingWriters;
        private boolean writer;

        void lockRead() {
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
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        void unlockRead() {
            synchronized (this) {
                readers--;
                if (readers == 0) {
                    notifyAll();
                }
            }
        }

        void lockWrite() {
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
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        void unlockWrite() {
            synchronized (this) {
                writer = false;
                notifyAll();
            }
        }
    }

    private static final class SnapshotBuilder {
        private NodeSnapshot[] nodes = new NodeSnapshot[0];
        private int count;

        void add(NodeSnapshot node) {
            if (count == nodes.length) {
                int newLength = nodes.length == 0 ? 4 : nodes.length * 2;
                NodeSnapshot[] grown = new NodeSnapshot[newLength];
                for (int i = 0; i < count; i++) {
                    grown[i] = nodes[i];
                }
                nodes = grown;
            }
            nodes[count++] = node;
        }
    }

    private final String name;
    private final HierarchicalScheduler parent;
    private final HierarchicalScheduler root;
    private final Gate gate = new Gate();
    private final Object childrenMonitor = new Object();
    private HierarchicalScheduler[] children = new HierarchicalScheduler[0];
    private Reservation[] reservations = new Reservation[0];

    private final Object idMonitor;
    private long nextId;

    public HierarchicalScheduler() {
        this.name = "";
        this.parent = null;
        this.root = this;
        this.idMonitor = new Object();
        this.nextId = 1;
    }

    private HierarchicalScheduler(String name, HierarchicalScheduler parent,
                                  HierarchicalScheduler root) {
        this.name = name;
        this.parent = parent;
        this.root = root;
        this.idMonitor = null;
    }

    public HierarchicalScheduler child(String name) {
        if (name == null || name.length() == 0) {
            throw new IllegalArgumentException("Child name must be nonempty");
        }

        HierarchicalScheduler[] ancestors = lockAncestorReads();
        gate.lockRead();
        try {
            synchronized (childrenMonitor) {
                for (int i = 0; i < children.length; i++) {
                    if (children[i].name.equals(name)) {
                        return children[i];
                    }
                }

                HierarchicalScheduler child =
                        new HierarchicalScheduler(name, this, root);
                if (children.length == childrenCount) {
                    int newLength = children.length == 0 ? 4 : children.length * 2;
                    HierarchicalScheduler[] grown =
                            new HierarchicalScheduler[newLength];
                    for (int i = 0; i < childrenCount; i++) {
                        grown[i] = children[i];
                    }
                    children = grown;
                }
                children[childrenCount++] = child;
                return child;
            }
        } finally {
            gate.unlockRead();
            unlockAncestorReads(ancestors);
        }
    }

    private int childrenCount;

    public long reserve(long start, long end) {
        if (start >= end) {
            throw new IllegalArgumentException("Interval must have start < end");
        }

        HierarchicalScheduler[] ancestors = lockAncestorReads();
        gate.lockWrite();
        try {
            if (hasConflictInSubtree(start, end)) {
                return -1;
            }

            long id;
            synchronized (root.idMonitor) {
                if (root.nextId <= 0) {
                    throw new IllegalStateException("Reservation ID space exhausted");
                }
                id = root.nextId++;
            }

            Reservation reservation = new Reservation(id, start, end);
            if (reservations.length == reservationCount) {
                int newLength = reservations.length == 0 ? 4 : reservations.length * 2;
                Reservation[] grown = new Reservation[newLength];
                for (int i = 0; i < reservationCount; i++) {
                    grown[i] = reservations[i];
                }
                reservations = grown;
            }
            reservations[reservationCount++] = reservation;
            return id;
        } finally {
            gate.unlockWrite();
            unlockAncestorReads(ancestors);
        }
    }

    private int reservationCount;

    public boolean cancel(long reservationId) {
        HierarchicalScheduler[] ancestors = lockAncestorReads();
        gate.lockWrite();
        try {
            for (int i = 0; i < reservationCount; i++) {
                if (reservations[i].id == reservationId) {
                    for (int j = i + 1; j < reservationCount; j++) {
                        reservations[j - 1] = reservations[j];
                    }
                    reservations[--reservationCount] = null;
                    return true;
                }
            }
            return false;
        } finally {
            gate.unlockWrite();
            unlockAncestorReads(ancestors);
        }
    }

    public Snapshot snapshot() {
        gate.lockWrite();
        try {
            SnapshotBuilder builder = new SnapshotBuilder();
            collectSnapshot(builder, new String[0]);
            return new Snapshot(builder.nodes, builder.count);
        } finally {
            gate.unlockWrite();
        }
    }

    private boolean hasConflictInSubtree(long start, long end) {
        for (int i = 0; i < reservationCount; i++) {
            Reservation reservation = reservations[i];
            if (start < reservation.end && reservation.start < end) {
                return true;
            }
        }
        for (int i = 0; i < childrenCount; i++) {
            if (children[i].hasConflictInSubtree(start, end)) {
                return true;
            }
        }
        return false;
    }

    private void collectSnapshot(SnapshotBuilder builder, String[] path) {
        Reservation[] detachedReservations = new Reservation[reservationCount];
        for (int i = 0; i < reservationCount; i++) {
            Reservation reservation = reservations[i];
            detachedReservations[i] =
                    new Reservation(reservation.id, reservation.start, reservation.end);
        }
        builder.add(new NodeSnapshot(path, detachedReservations));

        for (int i = 0; i < childrenCount; i++) {
            HierarchicalScheduler child = children[i];
            String[] childPath = new String[path.length + 1];
            for (int j = 0; j < path.length; j++) {
                childPath[j] = path[j];
            }
            childPath[path.length] = child.name;
            child.collectSnapshot(builder, childPath);
        }
    }

    private HierarchicalScheduler[] lockAncestorReads() {
        int count = 0;
        for (HierarchicalScheduler node = parent; node != null; node = node.parent) {
            count++;
        }

        HierarchicalScheduler[] ancestors = new HierarchicalScheduler[count];
        HierarchicalScheduler node = parent;
        for (int i = count - 1; i >= 0; i--) {
            ancestors[i] = node;
            node = node.parent;
        }
        for (int i = 0; i < ancestors.length; i++) {
            ancestors[i].gate.lockRead();
        }
        return ancestors;
    }

    private static void unlockAncestorReads(HierarchicalScheduler[] ancestors) {
        for (int i = ancestors.length - 1; i >= 0; i--) {
            ancestors[i].gate.unlockRead();
        }
    }

    private static String[] copy(String[] source) {
        String[] result = new String[source.length];
        for (int i = 0; i < source.length; i++) {
            result[i] = source[i];
        }
        return result;
    }

    private static Reservation[] copy(Reservation[] source) {
        Reservation[] result = new Reservation[source.length];
        for (int i = 0; i < source.length; i++) {
            result[i] = source[i];
        }
        return result;
    }
}
