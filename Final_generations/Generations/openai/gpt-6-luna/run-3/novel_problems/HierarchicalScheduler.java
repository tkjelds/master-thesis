@HierarchicalScheduler.ThreadSafe
public class HierarchicalScheduler {
    @interface ThreadSafe {}

    private final HierarchicalScheduler parent;
    private final HierarchicalScheduler root;
    private final String name;
    private final int depth;

    private final Object gate = new Object();
    private int readers;
    private int waitingWriters;
    private boolean writer;

    private final Object topologyMonitor;
    private final Object idMonitor;
    private long nextReservationId;
    private boolean idsExhausted;

    private HierarchicalScheduler[] children;
    private Reservation[] reservations;

    public HierarchicalScheduler() {
        this.parent = null;
        this.root = this;
        this.name = "";
        this.depth = 0;

        this.topologyMonitor = new Object();
        this.idMonitor = new Object();
        this.nextReservationId = 1L;
        this.idsExhausted = false;

        this.children = new HierarchicalScheduler[0];
        this.reservations = new Reservation[0];
    }

    private HierarchicalScheduler(
            HierarchicalScheduler parent,
            String name,
            HierarchicalScheduler root) {
        this.parent = parent;
        this.root = root;
        this.name = name;
        this.depth = parent.depth + 1;

        this.topologyMonitor = null;
        this.idMonitor = null;
        this.children = new HierarchicalScheduler[0];
        this.reservations = new Reservation[0];
    }

    public HierarchicalScheduler child(String childName) {
        if (childName == null || childName.length() == 0) {
            throw new IllegalArgumentException("Child name must be nonempty");
        }

        synchronized (root.topologyMonitor) {
            for (int i = 0; i < children.length; i++) {
                if (children[i].name.equals(childName)) {
                    return children[i];
                }
            }

            HierarchicalScheduler created =
                    new HierarchicalScheduler(this, childName, root);
            HierarchicalScheduler[] expanded =
                    new HierarchicalScheduler[children.length + 1];
            for (int i = 0; i < children.length; i++) {
                expanded[i] = children[i];
            }
            expanded[children.length] = created;
            children = expanded;
            return created;
        }
    }

    public long reserve(long start, long end) {
        if (start >= end) {
            throw new IllegalArgumentException("Interval must satisfy start < end");
        }

        HierarchicalScheduler[] path = pathFromRoot();
        acquirePath(path);

        try {
            for (int i = 0; i < path.length - 1; i++) {
                if (hasOverlap(path[i].reservations, start, end)) {
                    return -1L;
                }
            }

            synchronized (root.topologyMonitor) {
                if (subtreeHasOverlap(this, start, end)) {
                    return -1L;
                }

                long id;
                synchronized (root.idMonitor) {
                    if (root.idsExhausted) {
                        throw new IllegalStateException("Reservation IDs exhausted");
                    }
                    id = root.nextReservationId;
                    if (id == Long.MAX_VALUE) {
                        root.idsExhausted = true;
                    } else {
                        root.nextReservationId = id + 1L;
                    }
                }

                Reservation[] expanded = new Reservation[reservations.length + 1];
                for (int i = 0; i < reservations.length; i++) {
                    expanded[i] = reservations[i];
                }
                expanded[reservations.length] = new Reservation(id, start, end);
                reservations = expanded;
                return id;
            }
        } finally {
            releasePath(path);
        }
    }

    public boolean cancel(long reservationId) {
        HierarchicalScheduler[] path = pathFromRoot();
        acquirePath(path);

        try {
            for (int i = 0; i < reservations.length; i++) {
                if (reservations[i].id == reservationId) {
                    Reservation[] reduced = new Reservation[reservations.length - 1];
                    for (int j = 0; j < i; j++) {
                        reduced[j] = reservations[j];
                    }
                    for (int j = i + 1; j < reservations.length; j++) {
                        reduced[j - 1] = reservations[j];
                    }
                    reservations = reduced;
                    return true;
                }
            }
            return false;
        } finally {
            releasePath(path);
        }
    }

    public Snapshot snapshot() {
        HierarchicalScheduler[] path = pathFromRoot();
        acquirePath(path);

        try {
            synchronized (root.topologyMonitor) {
                int count = countNodes(this);
                SnapshotNode[] nodes = new SnapshotNode[count];
                fillSnapshot(this, new String[0], nodes, new int[] {0});
                return new Snapshot(nodes);
            }
        } finally {
            releasePath(path);
        }
    }

    private HierarchicalScheduler[] pathFromRoot() {
        HierarchicalScheduler[] path =
                new HierarchicalScheduler[depth + 1];
        HierarchicalScheduler current = this;
        for (int i = depth; i >= 0; i--) {
            path[i] = current;
            current = current.parent;
        }
        return path;
    }

    private static void acquirePath(HierarchicalScheduler[] path) {
        for (int i = 0; i < path.length - 1; i++) {
            path[i].acquireRead();
        }
        path[path.length - 1].acquireWrite();
    }

    private static void releasePath(HierarchicalScheduler[] path) {
        for (int i = path.length - 1; i >= 0; i--) {
            if (i == path.length - 1) {
                path[i].releaseWrite();
            } else {
                path[i].releaseRead();
            }
        }
    }

    private void acquireRead() {
        boolean interrupted = false;
        synchronized (gate) {
            while (writer || waitingWriters > 0) {
                try {
                    gate.wait();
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

    private void releaseRead() {
        synchronized (gate) {
            readers--;
            gate.notifyAll();
        }
    }

    private void acquireWrite() {
        boolean interrupted = false;
        synchronized (gate) {
            waitingWriters++;
            try {
                while (writer || readers > 0) {
                    try {
                        gate.wait();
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

    private void releaseWrite() {
        synchronized (gate) {
            writer = false;
            gate.notifyAll();
        }
    }

    private static boolean hasOverlap(
            Reservation[] records, long start, long end) {
        for (int i = 0; i < records.length; i++) {
            if (start < records[i].end && records[i].start < end) {
                return true;
            }
        }
        return false;
    }

    private static boolean subtreeHasOverlap(
            HierarchicalScheduler node, long start, long end) {
        if (hasOverlap(node.reservations, start, end)) {
            return true;
        }
        for (int i = 0; i < node.children.length; i++) {
            if (subtreeHasOverlap(node.children[i], start, end)) {
                return true;
            }
        }
        return false;
    }

    private static int countNodes(HierarchicalScheduler node) {
        int count = 1;
        for (int i = 0; i < node.children.length; i++) {
            count += countNodes(node.children[i]);
        }
        return count;
    }

    private static void fillSnapshot(
            HierarchicalScheduler node,
            String[] path,
            SnapshotNode[] output,
            int[] index) {
        output[index[0]++] = new SnapshotNode(path, node.reservations);

        for (int i = 0; i < node.children.length; i++) {
            String[] childPath = new String[path.length + 1];
            for (int j = 0; j < path.length; j++) {
                childPath[j] = path[j];
            }
            childPath[path.length] = node.children[i].name;
            fillSnapshot(node.children[i], childPath, output, index);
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

    public static final class SnapshotNode {
        /*
         * The path is relative to the scheduler on which snapshot() was called.
         * Its components are kept separate so names containing separators remain
         * unambiguous. The root node of the returned snapshot has an empty path.
         */
        public final String[] path;
        public final Reservation[] reservations;

        private SnapshotNode(String[] path, Reservation[] reservations) {
            this.path = new String[path.length];
            for (int i = 0; i < path.length; i++) {
                this.path[i] = path[i];
            }

            this.reservations = new Reservation[reservations.length];
            for (int i = 0; i < reservations.length; i++) {
                Reservation r = reservations[i];
                this.reservations[i] =
                        new Reservation(r.id, r.start, r.end);
            }
        }
    }

    public static final class Snapshot {
        public final SnapshotNode[] nodes;

        private Snapshot(SnapshotNode[] nodes) {
            this.nodes = new SnapshotNode[nodes.length];
            for (int i = 0; i < nodes.length; i++) {
                this.nodes[i] = nodes[i];
            }
        }
    }
}
