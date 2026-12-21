@HierarchicalScheduler.ThreadSafe
public final class HierarchicalScheduler {
    @interface ThreadSafe {}

    private final HierarchicalScheduler parent;
    private final String name;
    private final String path;
    private final int depth;
    private final IdSource idSource;
    private final NodeLock lock = new NodeLock();

    private HierarchicalScheduler[] children = new HierarchicalScheduler[0];
    private int childCount;

    private long[] reservationIds = new long[0];
    private long[] reservationStarts = new long[0];
    private long[] reservationEnds = new long[0];
    private int reservationCount;

    public HierarchicalScheduler() {
        this.parent = null;
        this.name = "";
        this.path = "";
        this.depth = 0;
        this.idSource = new IdSource();
    }

    private HierarchicalScheduler(
            HierarchicalScheduler parent,
            String name,
            String path,
            IdSource idSource) {
        this.parent = parent;
        this.name = name;
        this.path = path;
        this.depth = parent.depth + 1;
        this.idSource = idSource;
    }

    public HierarchicalScheduler child(String name) {
        if (name == null || name.length() == 0) {
            throw new IllegalArgumentException("Child name must be nonempty");
        }

        HierarchicalScheduler[] pathNodes = pathNodes();
        acquireReads(pathNodes, pathNodes.length);

        try {
            synchronized (this) {
                for (int i = 0; i < childCount; i++) {
                    if (children[i].name.equals(name)) {
                        return children[i];
                    }
                }

                ensureChildCapacity(childCount + 1);
                String childPath = path + "/" + escapeName(name);
                HierarchicalScheduler created =
                        new HierarchicalScheduler(this, name, childPath, idSource);
                children[childCount++] = created;
                return created;
            }
        } finally {
            releaseReads(pathNodes, pathNodes.length);
        }
    }

    public long reserve(long start, long end) {
        if (start >= end) {
            throw new IllegalArgumentException("Reservation interval must have start < end");
        }

        HierarchicalScheduler[] pathNodes = pathNodes();
        acquireReservationLocks(pathNodes);

        try {
            for (int i = 0; i < pathNodes.length - 1; i++) {
                HierarchicalScheduler ancestor = pathNodes[i];
                if (ancestor.hasLocalOverlap(start, end)) {
                    return -1L;
                }
            }

            if (subtreeHasOverlap(start, end)) {
                return -1L;
            }

            ensureReservationCapacity(reservationCount + 1);
            long id = idSource.allocate();
            reservationIds[reservationCount] = id;
            reservationStarts[reservationCount] = start;
            reservationEnds[reservationCount] = end;
            reservationCount++;
            return id;
        } finally {
            releaseReservationLocks(pathNodes);
        }
    }

    public boolean cancel(long reservationId) {
        HierarchicalScheduler[] pathNodes = pathNodes();
        acquireReservationLocks(pathNodes);

        try {
            for (int i = 0; i < reservationCount; i++) {
                if (reservationIds[i] == reservationId) {
                    int last = reservationCount - 1;
                    reservationIds[i] = reservationIds[last];
                    reservationStarts[i] = reservationStarts[last];
                    reservationEnds[i] = reservationEnds[last];
                    reservationCount--;
                    return true;
                }
            }
            return false;
        } finally {
            releaseReservationLocks(pathNodes);
        }
    }

    public Snapshot snapshot() {
        lock.acquireWrite();
        try {
            SnapshotBuilder builder = new SnapshotBuilder();
            collectSnapshot(builder);
            return new Snapshot(builder.paths, builder.reservations);
        } finally {
            lock.releaseWrite();
        }
    }

    private boolean hasLocalOverlap(long start, long end) {
        for (int i = 0; i < reservationCount; i++) {
            if (start < reservationEnds[i] && reservationStarts[i] < end) {
                return true;
            }
        }
        return false;
    }

    private boolean subtreeHasOverlap(long start, long end) {
        if (hasLocalOverlap(start, end)) {
            return true;
        }

        for (int i = 0; i < childCount; i++) {
            if (children[i].subtreeHasOverlap(start, end)) {
                return true;
            }
        }
        return false;
    }

    private void collectSnapshot(SnapshotBuilder builder) {
        builder.addPath(path);
        for (int i = 0; i < reservationCount; i++) {
            builder.addReservation(new Reservation(
                    path,
                    reservationIds[i],
                    reservationStarts[i],
                    reservationEnds[i]));
        }
        for (int i = 0; i < childCount; i++) {
            children[i].collectSnapshot(builder);
        }
    }

    private HierarchicalScheduler[] pathNodes() {
        HierarchicalScheduler[] result = new HierarchicalScheduler[depth + 1];
        HierarchicalScheduler node = this;
        for (int i = depth; i >= 0; i--) {
            result[i] = node;
            node = node.parent;
        }
        return result;
    }

    private static void acquireReads(HierarchicalScheduler[] nodes, int count) {
        int acquired = 0;
        try {
            for (; acquired < count; acquired++) {
                nodes[acquired].lock.acquireRead();
            }
        } catch (RuntimeException | Error exception) {
            for (int i = acquired - 1; i >= 0; i--) {
                nodes[i].lock.releaseRead();
            }
            throw exception;
        }
    }

    private static void releaseReads(HierarchicalScheduler[] nodes, int count) {
        for (int i = count - 1; i >= 0; i--) {
            nodes[i].lock.releaseRead();
        }
    }

    private static void acquireReservationLocks(HierarchicalScheduler[] nodes) {
        int acquiredReads = 0;
        boolean acquiredWrite = false;
        try {
            for (; acquiredReads < nodes.length - 1; acquiredReads++) {
                nodes[acquiredReads].lock.acquireRead();
            }
            nodes[nodes.length - 1].lock.acquireWrite();
            acquiredWrite = true;
        } catch (RuntimeException | Error exception) {
            if (acquiredWrite) {
                nodes[nodes.length - 1].lock.releaseWrite();
            }
            for (int i = acquiredReads - 1; i >= 0; i--) {
                nodes[i].lock.releaseRead();
            }
            throw exception;
        }
    }

    private static void releaseReservationLocks(HierarchicalScheduler[] nodes) {
        nodes[nodes.length - 1].lock.releaseWrite();
        for (int i = nodes.length - 2; i >= 0; i--) {
            nodes[i].lock.releaseRead();
        }
    }

    private void ensureChildCapacity(int needed) {
        if (children.length >= needed) {
            return;
        }
        int newLength = children.length == 0 ? 4 : children.length * 2;
        if (newLength < needed) {
            newLength = needed;
        }
        HierarchicalScheduler[] replacement = new HierarchicalScheduler[newLength];
        for (int i = 0; i < childCount; i++) {
            replacement[i] = children[i];
        }
        children = replacement;
    }

    private void ensureReservationCapacity(int needed) {
        if (reservationIds.length >= needed) {
            return;
        }
        int newLength = reservationIds.length == 0 ? 4 : reservationIds.length * 2;
        if (newLength < needed) {
            newLength = needed;
        }

        long[] newIds = new long[newLength];
        long[] newStarts = new long[newLength];
        long[] newEnds = new long[newLength];
        for (int i = 0; i < reservationCount; i++) {
            newIds[i] = reservationIds[i];
            newStarts[i] = reservationStarts[i];
            newEnds[i] = reservationEnds[i];
        }
        reservationIds = newIds;
        reservationStarts = newStarts;
        reservationEnds = newEnds;
    }

    private static String escapeName(String value) {
        StringBuilder result = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '/' || c == '\\') {
                result.append('\\');
            }
            result.append(c);
        }
        return result.toString();
    }

    public static final class Reservation {
        public final String nodePath;
        public final long id;
        public final long start;
        public final long end;

        private Reservation(String nodePath, long id, long start, long end) {
            this.nodePath = nodePath;
            this.id = id;
            this.start = start;
            this.end = end;
        }
    }

    public static final class Snapshot {
        public final String[] nodePaths;
        public final Reservation[] reservations;

        private Snapshot(String[] nodePaths, Reservation[] reservations) {
            this.nodePaths = new String[nodePaths.length];
            for (int i = 0; i < nodePaths.length; i++) {
                this.nodePaths[i] = nodePaths[i];
            }

            this.reservations = new Reservation[reservations.length];
            for (int i = 0; i < reservations.length; i++) {
                Reservation r = reservations[i];
                this.reservations[i] = new Reservation(r.nodePath, r.id, r.start, r.end);
            }
        }
    }

    private static final class SnapshotBuilder {
        private String[] paths = new String[8];
        private int pathCount;
        private Reservation[] reservations = new Reservation[8];
        private int reservationCount;

        private void addPath(String path) {
            if (pathCount == paths.length) {
                String[] replacement = new String[paths.length * 2];
                for (int i = 0; i < paths.length; i++) {
                    replacement[i] = paths[i];
                }
                paths = replacement;
            }
            paths[pathCount++] = path;
        }

        private void addReservation(Reservation reservation) {
            if (reservationCount == reservations.length) {
                Reservation[] replacement = new Reservation[reservations.length * 2];
                for (int i = 0; i < reservations.length; i++) {
                    replacement[i] = reservations[i];
                }
                reservations = replacement;
            }
            reservations[reservationCount++] = reservation;
        }
    }

    private static final class IdSource {
        private long nextId = 1L;

        private long allocate() {
            synchronized (this) {
                if (nextId <= 0L) {
                    throw new IllegalStateException("Reservation ID space exhausted");
                }
                return nextId++;
            }
        }
    }

    private static final class NodeLock {
        private int readers;
        private int waitingWriters;
        private boolean writer;

        private void acquireRead() {
            boolean interrupted = false;
            synchronized (this) {
                while (writer || waitingWriters != 0) {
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

        private void releaseRead() {
            synchronized (this) {
                readers--;
                if (readers == 0) {
                    notifyAll();
                }
            }
        }

        private void acquireWrite() {
            boolean interrupted = false;
            synchronized (this) {
                waitingWriters++;
                try {
                    while (writer || readers != 0) {
                        try {
                            wait();
                        } catch (InterruptedException exception) {
                            interrupted = true;
                        }
                    }
                    writer = true;
                } finally {
                    waitingWriters--;
                    notifyAll();
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        private void releaseWrite() {
            synchronized (this) {
                writer = false;
                notifyAll();
            }
        }
    }
}
