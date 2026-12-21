@HierarchicalScheduler.ThreadSafe
public final class HierarchicalScheduler {
    @interface ThreadSafe {}

    private final String name;
    private final HierarchicalScheduler parent;
    private final HierarchicalScheduler root;
    private final Object idMonitor;

    private int readers;
    private int waitingWriters;
    private boolean writer;

    private HierarchicalScheduler[] children = new HierarchicalScheduler[0];
    private Reservation[] reservations = new Reservation[0];
    private long nextReservationId;

    public HierarchicalScheduler() {
        this.name = "";
        this.parent = null;
        this.root = this;
        this.idMonitor = new Object();
        this.nextReservationId = 1L;
    }

    private HierarchicalScheduler(String name, HierarchicalScheduler parent) {
        this.name = name;
        this.parent = parent;
        this.root = parent.root;
        this.idMonitor = null;
    }

    public HierarchicalScheduler child(String name) {
        if (name == null || name.length() == 0) {
            throw new IllegalArgumentException("Child name must be nonempty");
        }

        HierarchicalScheduler[] ancestors = lockAncestorReads();
        try {
            lockWrite();
            try {
                for (int i = 0; i < children.length; i++) {
                    if (children[i].name.equals(name)) {
                        return children[i];
                    }
                }

                HierarchicalScheduler child = new HierarchicalScheduler(name, this);
                HierarchicalScheduler[] expanded =
                        new HierarchicalScheduler[children.length + 1];
                System.arraycopy(children, 0, expanded, 0, children.length);
                expanded[children.length] = child;
                children = expanded;
                return child;
            } finally {
                unlockWrite();
            }
        } finally {
            unlockAncestorReads(ancestors);
        }
    }

    public long reserve(long start, long end) {
        if (start >= end) {
            throw new IllegalArgumentException("Reservation must have start < end");
        }

        HierarchicalScheduler[] ancestors = lockAncestorReads();
        try {
            for (int i = 0; i < ancestors.length; i++) {
                if (overlapsAny(ancestors[i].reservations, start, end)) {
                    return -1L;
                }
            }

            lockWrite();
            try {
                if (overlapsInSubtree(this, start, end)) {
                    return -1L;
                }

                long id;
                synchronized (root.idMonitor) {
                    if (root.nextReservationId <= 0L) {
                        throw new IllegalStateException("Reservation IDs exhausted");
                    }
                    id = root.nextReservationId;
                    root.nextReservationId =
                            id == Long.MAX_VALUE ? 0L : id + 1L;
                }

                Reservation[] expanded = new Reservation[reservations.length + 1];
                System.arraycopy(reservations, 0, expanded, 0, reservations.length);
                expanded[reservations.length] = new Reservation(id, start, end);
                reservations = expanded;
                return id;
            } finally {
                unlockWrite();
            }
        } finally {
            unlockAncestorReads(ancestors);
        }
    }

    public boolean cancel(long reservationId) {
        HierarchicalScheduler[] ancestors = lockAncestorReads();
        try {
            lockWrite();
            try {
                for (int i = 0; i < reservations.length; i++) {
                    if (reservations[i].id == reservationId) {
                        Reservation[] reduced =
                                new Reservation[reservations.length - 1];
                        System.arraycopy(reservations, 0, reduced, 0, i);
                        System.arraycopy(
                                reservations, i + 1, reduced, i,
                                reservations.length - i - 1);
                        reservations = reduced;
                        return true;
                    }
                }
                return false;
            } finally {
                unlockWrite();
            }
        } finally {
            unlockAncestorReads(ancestors);
        }
    }

    public Snapshot snapshot() {
        lockWrite();
        try {
            NodeSnapshot[] nodes = new NodeSnapshot[countNodes(this)];
            int[] index = new int[] {0};
            fillSnapshot(this, new String[0], nodes, index);
            return new Snapshot(nodes);
        } finally {
            unlockWrite();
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
            ancestors[i].lockRead();
        }
        return ancestors;
    }

    private static void unlockAncestorReads(HierarchicalScheduler[] ancestors) {
        for (int i = ancestors.length - 1; i >= 0; i--) {
            ancestors[i].unlockRead();
        }
    }

    private void lockRead() {
        boolean interrupted = false;
        synchronized (this) {
            while (writer || waitingWriters > 0) {
                try {
                    wait();
                } catch (InterruptedException exception) {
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
        synchronized (this) {
            readers--;
            if (readers == 0) {
                notifyAll();
            }
        }
    }

    private void lockWrite() {
        boolean interrupted = false;
        synchronized (this) {
            waitingWriters++;
            try {
                while (writer || readers > 0) {
                    try {
                        wait();
                    } catch (InterruptedException exception) {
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

    private void unlockWrite() {
        synchronized (this) {
            writer = false;
            notifyAll();
        }
    }

    private static boolean overlapsAny(
            Reservation[] reservations, long start, long end) {
        for (int i = 0; i < reservations.length; i++) {
            if (start < reservations[i].end && reservations[i].start < end) {
                return true;
            }
        }
        return false;
    }

    private static boolean overlapsInSubtree(
            HierarchicalScheduler node, long start, long end) {
        if (overlapsAny(node.reservations, start, end)) {
            return true;
        }
        for (int i = 0; i < node.children.length; i++) {
            if (overlapsInSubtree(node.children[i], start, end)) {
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
            NodeSnapshot[] result,
            int[] index) {
        Reservation[] copies = new Reservation[node.reservations.length];
        for (int i = 0; i < copies.length; i++) {
            Reservation reservation = node.reservations[i];
            copies[i] = new Reservation(
                    reservation.id, reservation.start, reservation.end);
        }

        String[] pathCopy = new String[path.length];
        System.arraycopy(path, 0, pathCopy, 0, path.length);
        result[index[0]++] = new NodeSnapshot(pathCopy, copies);

        for (int i = 0; i < node.children.length; i++) {
            String[] childPath = new String[path.length + 1];
            System.arraycopy(path, 0, childPath, 0, path.length);
            childPath[path.length] = node.children[i].name;
            fillSnapshot(node.children[i], childPath, result, index);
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
}
