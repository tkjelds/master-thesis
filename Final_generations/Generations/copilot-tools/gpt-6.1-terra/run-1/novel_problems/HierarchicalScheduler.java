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
        // Paths contain names relative to the root; the root path is empty.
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

    private static final class IdSource {
        private long next = 1;

        long allocate() {
            synchronized (this) {
                if (next == 0) {
                    throw new IllegalStateException("Reservation IDs exhausted");
                }
                long id = next;
                next = id == Long.MAX_VALUE ? 0 : id + 1;
                return id;
            }
        }
    }

    private static final class NodeLock {
        private int readers;
        private int waitingWriters;
        private boolean writer;

        void readLock(PathGuard guard) {
            synchronized (this) {
                while (writer || waitingWriters != 0) {
                    try {
                        wait();
                    } catch (InterruptedException e) {
                        guard.interrupted = true;
                    }
                }
                readers++;
            }
        }

        void writeLock(PathGuard guard) {
            synchronized (this) {
                waitingWriters++;
                try {
                    while (writer || readers != 0) {
                        try {
                            wait();
                        } catch (InterruptedException e) {
                            guard.interrupted = true;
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
        }

        void readUnlock() {
            synchronized (this) {
                readers--;
                if (readers == 0) {
                    notifyAll();
                }
            }
        }

        void writeUnlock() {
            synchronized (this) {
                writer = false;
                notifyAll();
            }
        }
    }

    private static final class PathGuard {
        final HierarchicalScheduler[] path;
        int held;
        boolean interrupted;

        PathGuard(HierarchicalScheduler[] path) {
            this.path = path;
        }

        void release() {
            while (held != 0) {
                int index = --held;
                if (index == path.length - 1) {
                    path[index].lock.writeUnlock();
                } else {
                    path[index].lock.readUnlock();
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static final class NodeBuffer {
        HierarchicalScheduler[] nodes = new HierarchicalScheduler[8];
        int size;

        void add(HierarchicalScheduler node) {
            if (size == nodes.length) {
                int length = nodes.length <= Integer.MAX_VALUE / 2
                        ? nodes.length * 2 : Integer.MAX_VALUE;
                if (length == nodes.length) {
                    throw new OutOfMemoryError("Too many nodes");
                }
                HierarchicalScheduler[] larger = new HierarchicalScheduler[length];
                for (int i = 0; i < size; i++) {
                    larger[i] = nodes[i];
                }
                nodes = larger;
            }
            nodes[size++] = node;
        }
    }

    private final HierarchicalScheduler parent;
    private final String name;
    private final int depth;
    private final IdSource ids;
    private final NodeLock lock = new NodeLock();
    private HierarchicalScheduler[] children = new HierarchicalScheduler[0];
    private int childCount;
    private Reservation[] reservations = new Reservation[0];
    private int reservationCount;

    public HierarchicalScheduler() {
        parent = null;
        name = null;
        depth = 0;
        ids = new IdSource();
    }

    private HierarchicalScheduler(HierarchicalScheduler parent, String name) {
        this.parent = parent;
        this.name = name;
        this.depth = parent.depth + 1;
        this.ids = parent.ids;
    }

    // Shared ancestor locks and an exclusive target lock protect the subtree.
    private PathGuard lockPath() {
        HierarchicalScheduler[] path = new HierarchicalScheduler[depth + 1];
        HierarchicalScheduler node = this;
        for (int i = depth; i >= 0; i--) {
            path[i] = node;
            node = node.parent;
        }
        PathGuard guard = new PathGuard(path);
        boolean complete = false;
        try {
            for (int i = 0; i < path.length; i++) {
                if (i == path.length - 1) {
                    path[i].lock.writeLock(guard);
                } else {
                    path[i].lock.readLock(guard);
                }
                guard.held++;
            }
            complete = true;
            return guard;
        } finally {
            if (!complete) {
                guard.release();
            }
        }
    }

    public HierarchicalScheduler child(String name) {
        if (name == null || name.length() == 0) {
            throw new IllegalArgumentException("Child name must be nonempty");
        }
        PathGuard guard = lockPath();
        try {
            for (int i = 0; i < childCount; i++) {
                if (children[i].name.equals(name)) {
                    return children[i];
                }
            }
            if (depth == Integer.MAX_VALUE - 1) {
                throw new IllegalStateException("Tree is too deep");
            }
            HierarchicalScheduler child = new HierarchicalScheduler(this, name);
            if (childCount == children.length) {
                int length = nextCapacity(children.length);
                HierarchicalScheduler[] larger = new HierarchicalScheduler[length];
                for (int i = 0; i < childCount; i++) {
                    larger[i] = children[i];
                }
                children = larger;
            }
            children[childCount++] = child;
            return child;
        } finally {
            guard.release();
        }
    }

    public long reserve(long start, long end) {
        if (start >= end) {
            throw new IllegalArgumentException("Interval must be nonempty");
        }
        PathGuard guard = lockPath();
        try {
            for (HierarchicalScheduler node = parent; node != null; node = node.parent) {
                if (node.overlaps(start, end)) {
                    return -1;
                }
            }
            NodeBuffer pending = new NodeBuffer();
            pending.add(this);
            for (int i = 0; i < pending.size; i++) {
                HierarchicalScheduler node = pending.nodes[i];
                if (node.overlaps(start, end)) {
                    return -1;
                }
                for (int j = 0; j < node.childCount; j++) {
                    pending.add(node.children[j]);
                }
            }
            if (reservationCount == reservations.length) {
                Reservation[] larger = new Reservation[nextCapacity(reservations.length)];
                for (int i = 0; i < reservationCount; i++) {
                    larger[i] = reservations[i];
                }
                reservations = larger;
            }
            long id = ids.allocate();
            Reservation reservation = new Reservation(id, start, end);
            reservations[reservationCount++] = reservation;
            return id;
        } finally {
            guard.release();
        }
    }

    public boolean cancel(long reservationId) {
        PathGuard guard = lockPath();
        try {
            for (int i = 0; i < reservationCount; i++) {
                if (reservations[i].id == reservationId) {
                    reservationCount--;
                    for (int j = i; j < reservationCount; j++) {
                        reservations[j] = reservations[j + 1];
                    }
                    reservations[reservationCount] = null;
                    return true;
                }
            }
            return false;
        } finally {
            guard.release();
        }
    }

    public Snapshot snapshot() {
        PathGuard guard = lockPath();
        try {
            NodeBuffer pending = new NodeBuffer();
            pending.add(this);
            for (int i = 0; i < pending.size; i++) {
                HierarchicalScheduler node = pending.nodes[i];
                for (int j = 0; j < node.childCount; j++) {
                    pending.add(node.children[j]);
                }
            }
            NodeSnapshot[] result = new NodeSnapshot[pending.size];
            for (int i = 0; i < pending.size; i++) {
                HierarchicalScheduler node = pending.nodes[i];
                String[] path = new String[node.depth];
                HierarchicalScheduler part = node;
                for (int j = path.length - 1; j >= 0; j--) {
                    path[j] = part.name;
                    part = part.parent;
                }
                Reservation[] copies = new Reservation[node.reservationCount];
                for (int j = 0; j < copies.length; j++) {
                    Reservation original = node.reservations[j];
                    copies[j] = new Reservation(original.id, original.start, original.end);
                }
                result[i] = new NodeSnapshot(path, copies);
            }
            return new Snapshot(result);
        } finally {
            guard.release();
        }
    }

    private boolean overlaps(long start, long end) {
        for (int i = 0; i < reservationCount; i++) {
            Reservation reservation = reservations[i];
            if (start < reservation.end && reservation.start < end) {
                return true;
            }
        }
        return false;
    }

    private static int nextCapacity(int current) {
        if (current == Integer.MAX_VALUE) {
            throw new OutOfMemoryError("Too many entries");
        }
        if (current == 0) {
            return 4;
        }
        return current <= Integer.MAX_VALUE / 2 ? current * 2 : Integer.MAX_VALUE;
    }
}
