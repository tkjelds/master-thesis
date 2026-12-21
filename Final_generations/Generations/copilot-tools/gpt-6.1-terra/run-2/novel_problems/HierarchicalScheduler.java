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

    private static final class Gate {
        private int readers;
        private int waitingWriters;
        private boolean writer;

        void enterRead() {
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

        void exitRead() {
            synchronized (this) {
                readers--;
                if (readers == 0) {
                    notifyAll();
                }
            }
        }

        void enterWrite() {
            boolean interrupted = false;
            synchronized (this) {
                waitingWriters++;
                while (writer || readers != 0) {
                    try {
                        wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                waitingWriters--;
                writer = true;
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        void exitWrite() {
            synchronized (this) {
                writer = false;
                notifyAll();
            }
        }
    }

    private static final class IdSource {
        private long lastId;

        long next() {
            synchronized (this) {
                if (lastId == Long.MAX_VALUE) {
                    throw new IllegalStateException("Reservation IDs exhausted");
                }
                return ++lastId;
            }
        }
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

    private final HierarchicalScheduler parent;
    private final String name;
    private final String path;
    private final int depth;
    private final IdSource ids;
    private final Gate gate = new Gate();

    private HierarchicalScheduler[] children = new HierarchicalScheduler[0];
    private int childCount;
    private Entry[] entries = new Entry[0];
    private int entryCount;

    public HierarchicalScheduler() {
        parent = null;
        name = null;
        path = "/";
        depth = 0;
        ids = new IdSource();
    }

    private HierarchicalScheduler(HierarchicalScheduler parent, String name) {
        this.parent = parent;
        this.name = name;
        this.path = makePath(parent, name);
        this.depth = parent.depth + 1;
        this.ids = parent.ids;
    }

    public HierarchicalScheduler child(String name) {
        if (name == null || name.length() == 0) {
            throw new IllegalArgumentException("Child name must be nonempty");
        }

        HierarchicalScheduler[] locks = lockPath();
        try {
            for (int i = 0; i < childCount; i++) {
                if (children[i].name.equals(name)) {
                    return children[i];
                }
            }

            HierarchicalScheduler child = new HierarchicalScheduler(this, name);
            if (childCount == children.length) {
                HierarchicalScheduler[] expanded =
                        new HierarchicalScheduler[nextCapacity(children.length)];
                for (int i = 0; i < childCount; i++) {
                    expanded[i] = children[i];
                }
                children = expanded;
            }
            children[childCount++] = child;
            return child;
        } finally {
            unlockPath(locks);
        }
    }

    public long reserve(long start, long end) {
        if (start >= end) {
            throw new IllegalArgumentException("Interval must have start < end");
        }

        HierarchicalScheduler[] locks = lockPath();
        try {
            for (int i = 0; i < locks.length - 1; i++) {
                if (locks[i].overlaps(start, end)) {
                    return -1;
                }
            }

            HierarchicalScheduler[] stack = new HierarchicalScheduler[8];
            int size = 0;
            stack[size++] = this;
            while (size != 0) {
                HierarchicalScheduler node = stack[--size];
                stack[size] = null;
                if (node.overlaps(start, end)) {
                    return -1;
                }
                for (int i = 0; i < node.childCount; i++) {
                    if (size == stack.length) {
                        HierarchicalScheduler[] expanded =
                                new HierarchicalScheduler[nextCapacity(stack.length)];
                        for (int j = 0; j < size; j++) {
                            expanded[j] = stack[j];
                        }
                        stack = expanded;
                    }
                    stack[size++] = node.children[i];
                }
            }

            if (entryCount == entries.length) {
                Entry[] expanded = new Entry[nextCapacity(entries.length)];
                for (int i = 0; i < entryCount; i++) {
                    expanded[i] = entries[i];
                }
                entries = expanded;
            }
            long id = ids.next();
            entries[entryCount++] = new Entry(id, start, end);
            return id;
        } finally {
            unlockPath(locks);
        }
    }

    public boolean cancel(long reservationId) {
        HierarchicalScheduler[] locks = lockPath();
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
            unlockPath(locks);
        }
    }

    public Snapshot snapshot() {
        HierarchicalScheduler[] locks = lockPath();
        try {
            HierarchicalScheduler[] stack = new HierarchicalScheduler[8];
            NodeSnapshot[] nodes = new NodeSnapshot[8];
            int size = 0;
            int count = 0;
            stack[size++] = this;

            while (size != 0) {
                HierarchicalScheduler node = stack[--size];
                stack[size] = null;

                Reservation[] reservations = new Reservation[node.entryCount];
                for (int i = 0; i < node.entryCount; i++) {
                    Entry entry = node.entries[i];
                    reservations[i] = new Reservation(entry.id, entry.start, entry.end);
                }
                if (count == nodes.length) {
                    NodeSnapshot[] expanded = new NodeSnapshot[nextCapacity(nodes.length)];
                    for (int i = 0; i < count; i++) {
                        expanded[i] = nodes[i];
                    }
                    nodes = expanded;
                }
                nodes[count++] = new NodeSnapshot(node.path, reservations);

                for (int i = node.childCount - 1; i >= 0; i--) {
                    if (size == stack.length) {
                        HierarchicalScheduler[] expanded =
                                new HierarchicalScheduler[nextCapacity(stack.length)];
                        for (int j = 0; j < size; j++) {
                            expanded[j] = stack[j];
                        }
                        stack = expanded;
                    }
                    stack[size++] = node.children[i];
                }
            }

            NodeSnapshot[] result = new NodeSnapshot[count];
            for (int i = 0; i < count; i++) {
                result[i] = nodes[i];
            }
            return new Snapshot(result);
        } finally {
            unlockPath(locks);
        }
    }

    private boolean overlaps(long start, long end) {
        for (int i = 0; i < entryCount; i++) {
            Entry entry = entries[i];
            if (entry.start < end && start < entry.end) {
                return true;
            }
        }
        return false;
    }

    // Ancestors are held for reading, then the target for writing.
    private HierarchicalScheduler[] lockPath() {
        HierarchicalScheduler[] pathNodes = new HierarchicalScheduler[depth + 1];
        HierarchicalScheduler node = this;
        for (int i = depth; i >= 0; i--) {
            pathNodes[i] = node;
            node = node.parent;
        }
        for (int i = 0; i < depth; i++) {
            pathNodes[i].gate.enterRead();
        }
        gate.enterWrite();
        return pathNodes;
    }

    private static void unlockPath(HierarchicalScheduler[] pathNodes) {
        int last = pathNodes.length - 1;
        pathNodes[last].gate.exitWrite();
        for (int i = last - 1; i >= 0; i--) {
            pathNodes[i].gate.exitRead();
        }
    }

    private static int nextCapacity(int current) {
        if (current == 0) {
            return 8;
        }
        if (current > Integer.MAX_VALUE / 2) {
            if (current == Integer.MAX_VALUE) {
                throw new OutOfMemoryError("Array capacity exhausted");
            }
            return Integer.MAX_VALUE;
        }
        return current * 2;
    }

    // Paths use JSON Pointer escaping: "~" becomes "~0" and "/" becomes "~1".
    private static String makePath(HierarchicalScheduler parent, String name) {
        long length = parent.path.length() + (parent.parent == null ? 0L : 1L);
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            length += (c == '~' || c == '/') ? 2 : 1;
        }
        if (length > Integer.MAX_VALUE) {
            throw new OutOfMemoryError("Path too long");
        }

        char[] result = new char[(int) length];
        int position = 0;
        for (int i = 0; i < parent.path.length(); i++) {
            result[position++] = parent.path.charAt(i);
        }
        if (parent.parent != null) {
            result[position++] = '/';
        }
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c == '~') {
                result[position++] = '~';
                result[position++] = '0';
            } else if (c == '/') {
                result[position++] = '~';
                result[position++] = '1';
            } else {
                result[position++] = c;
            }
        }
        return new String(result);
    }
}
