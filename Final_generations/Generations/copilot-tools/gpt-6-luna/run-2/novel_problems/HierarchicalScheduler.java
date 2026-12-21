@HierarchicalScheduler.ThreadSafe
public final class HierarchicalScheduler {
    @interface ThreadSafe {}

    private final String name;
    private final HierarchicalScheduler parent;
    private final HierarchicalScheduler root;
    private final Gate gate = new Gate();
    private final Object childrenLock = new Object();
    private HierarchicalScheduler[] children = new HierarchicalScheduler[0];
    private Entry[] entries = new Entry[0];
    private int entryCount;

    private final Object idLock;
    private long nextId;
    private boolean idsExhausted;

    public HierarchicalScheduler() {
        this.name = null;
        this.parent = null;
        this.root = this;
        this.idLock = new Object();
        this.nextId = 1L;
    }

    private HierarchicalScheduler(String name, HierarchicalScheduler parent,
                                  HierarchicalScheduler root) {
        this.name = name;
        this.parent = parent;
        this.root = root;
        this.idLock = null;
    }

    public HierarchicalScheduler child(String name) {
        if (name == null || name.length() == 0) {
            throw new IllegalArgumentException("Child name must be nonempty");
        }

        HierarchicalScheduler[] path = pathFromRoot();
        acquireShared(path, path.length);
        try {
            synchronized (childrenLock) {
                for (int i = 0; i < children.length; i++) {
                    if (children[i].name.equals(name)) {
                        return children[i];
                    }
                }

                HierarchicalScheduler created =
                        new HierarchicalScheduler(name, this, root);
                HierarchicalScheduler[] expanded =
                        new HierarchicalScheduler[children.length + 1];
                for (int i = 0; i < children.length; i++) {
                    expanded[i] = children[i];
                }
                expanded[children.length] = created;
                children = expanded;
                return created;
            }
        } finally {
            releaseShared(path, path.length);
        }
    }

    public long reserve(long start, long end) {
        if (start >= end) {
            throw new IllegalArgumentException("Reservation must have start < end");
        }

        HierarchicalScheduler[] path = pathFromRoot();
        int last = path.length - 1;
        acquireShared(path, last);
        gate.acquireWrite();
        try {
            for (int i = 0; i < last; i++) {
                if (path[i].hasOverlap(start, end)) {
                    return -1L;
                }
            }
            if (hasOverlapInSubtree(start, end)) {
                return -1L;
            }

            long id = allocateId();
            appendEntry(new Entry(id, start, end));
            return id;
        } finally {
            gate.releaseWrite();
            releaseShared(path, last);
        }
    }

    public boolean cancel(long reservationId) {
        if (reservationId <= 0L) {
            return false;
        }

        gate.acquireWrite();
        try {
            for (int i = 0; i < entryCount; i++) {
                if (entries[i].id == reservationId) {
                    for (int j = i + 1; j < entryCount; j++) {
                        entries[j - 1] = entries[j];
                    }
                    entries[--entryCount] = null;
                    return true;
                }
            }
            return false;
        } finally {
            gate.releaseWrite();
        }
    }

    public Snapshot snapshot() {
        gate.acquireWrite();
        try {
            String[] nodePaths = new String[countNodes()];
            Reservation[] reservations = new Reservation[countEntries()];
            int[] indexes = new int[2];
            fillSnapshot("/", nodePaths, reservations, indexes);
            return new Snapshot(nodePaths, reservations);
        } finally {
            gate.releaseWrite();
        }
    }

    private long allocateId() {
        synchronized (root.idLock) {
            if (root.idsExhausted) {
                throw new IllegalStateException("Reservation ID space exhausted");
            }
            long id = root.nextId;
            if (id == Long.MAX_VALUE) {
                root.idsExhausted = true;
            } else {
                root.nextId++;
            }
            return id;
        }
    }

    private boolean hasOverlap(long start, long end) {
        for (int i = 0; i < entryCount; i++) {
            Entry entry = entries[i];
            if (start < entry.end && entry.start < end) {
                return true;
            }
        }
        return false;
    }

    private boolean hasOverlapInSubtree(long start, long end) {
        if (hasOverlap(start, end)) {
            return true;
        }
        for (int i = 0; i < children.length; i++) {
            if (children[i].hasOverlapInSubtree(start, end)) {
                return true;
            }
        }
        return false;
    }

    private void appendEntry(Entry entry) {
        if (entryCount == entries.length) {
            if (entries.length > Integer.MAX_VALUE / 2) {
                throw new IllegalStateException("Too many reservations");
            }
            int capacity = entries.length == 0 ? 4 : entries.length * 2;
            Entry[] expanded = new Entry[capacity];
            for (int i = 0; i < entryCount; i++) {
                expanded[i] = entries[i];
            }
            entries = expanded;
        }
        entries[entryCount++] = entry;
    }

    private HierarchicalScheduler[] pathFromRoot() {
        int length = 0;
        for (HierarchicalScheduler node = this; node != null; node = node.parent) {
            length++;
        }

        HierarchicalScheduler[] path = new HierarchicalScheduler[length];
        int index = length - 1;
        for (HierarchicalScheduler node = this; node != null; node = node.parent) {
            path[index--] = node;
        }
        return path;
    }

    private static void acquireShared(HierarchicalScheduler[] path, int length) {
        for (int i = 0; i < length; i++) {
            path[i].gate.acquireRead();
        }
    }

    private static void releaseShared(HierarchicalScheduler[] path, int length) {
        for (int i = length - 1; i >= 0; i--) {
            path[i].gate.releaseRead();
        }
    }

    private int countNodes() {
        int count = 1;
        for (int i = 0; i < children.length; i++) {
            count += children[i].countNodes();
        }
        return count;
    }

    private int countEntries() {
        int count = entryCount;
        for (int i = 0; i < children.length; i++) {
            count += children[i].countEntries();
        }
        return count;
    }

    private void fillSnapshot(String path, String[] nodePaths,
                              Reservation[] reservations, int[] indexes) {
        nodePaths[indexes[0]++] = path;
        for (int i = 0; i < entryCount; i++) {
            Entry entry = entries[i];
            reservations[indexes[1]++] =
                    new Reservation(entry.id, entry.start, entry.end, path);
        }
        for (int i = 0; i < children.length; i++) {
            String childPath = path.length() == 1
                    ? path + encodeSegment(children[i].name)
                    : path + "/" + encodeSegment(children[i].name);
            children[i].fillSnapshot(childPath, nodePaths, reservations, indexes);
        }
    }

    private static String encodeSegment(String value) {
        String encoded = "";
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '%') {
                encoded += "%25";
            } else if (c == '/') {
                encoded += "%2F";
            } else {
                encoded += c;
            }
        }
        return encoded;
    }

    private static final class Entry {
        final long id;
        final long start;
        final long end;

        Entry(long id, long start, long end) {
            this.id = id;
            this.start = start;
            this.end = end;
        }
    }

    private static final class Gate {
        private int readers;
        private int waitingWriters;
        private boolean writer;

        void acquireRead() {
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

        void releaseRead() {
            synchronized (this) {
                readers--;
                if (readers == 0) {
                    notifyAll();
                }
            }
        }

        void acquireWrite() {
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
                } finally {
                    waitingWriters--;
                }
                writer = true;
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        void releaseWrite() {
            synchronized (this) {
                writer = false;
                notifyAll();
            }
        }
    }

    public static final class Reservation {
        public final long id;
        public final long start;
        public final long end;
        public final String nodePath;

        private Reservation(long id, long start, long end, String nodePath) {
            this.id = id;
            this.start = start;
            this.end = end;
            this.nodePath = nodePath;
        }
    }

    public static final class Snapshot {
        public final String[] nodePaths;
        public final Reservation[] reservations;

        private Snapshot(String[] nodePaths, Reservation[] reservations) {
            this.nodePaths = nodePaths.clone();
            this.reservations = reservations.clone();
        }

        public String[] getNodePaths() {
            return nodePaths.clone();
        }

        public Reservation[] getReservations() {
            return reservations.clone();
        }
    }
}
