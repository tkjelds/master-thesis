@ConcurrentSkipListSet.ThreadSafe
public final class ConcurrentSkipListSet<E extends Comparable<? super E>> {
    @interface ThreadSafe {}

    private static final int MAX_LEVEL = 24;

    private static final int RETRY = 0;
    private static final int ADDED_OR_REMOVED = 1;
    private static final int ALREADY_PRESENT_OR_ABSENT = 2;

    private static final class Edge<T> {
        volatile Node<T> target;
    }

    private static final class Node<T> {
        final T value;
        final Edge<T>[] edges;
        volatile boolean marked;

        @SuppressWarnings("unchecked")
        Node(T value, int height) {
            this.value = value;
            this.edges = (Edge<T>[]) new Edge<?>[height];
            for (int i = 0; i < height; i++) {
                this.edges[i] = new Edge<T>();
            }
        }

        int height() {
            return edges.length;
        }
    }

    private static final class Path<T> {
        final Node<T>[] predecessors;
        final Node<T>[] successors;

        Path(Node<T>[] predecessors, Node<T>[] successors) {
            this.predecessors = predecessors;
            this.successors = successors;
        }
    }

    private final Node<E> head = new Node<E>(null, MAX_LEVEL);

    public ConcurrentSkipListSet() {
    }

    public boolean add(E value) {
        requireNonNull(value);
        int height = randomHeight(value);

        for (;;) {
            Path<E> path = findPath(value);
            Node<E>[] locks = collectLocks(path, null);
            int result = performLocked(locks, 0, 0, path, value, height);
            if (result == ADDED_OR_REMOVED) {
                return true;
            }
            if (result == ALREADY_PRESENT_OR_ABSENT) {
                return false;
            }
        }
    }

    public boolean remove(E value) {
        requireNonNull(value);

        for (;;) {
            Path<E> path = findPath(value);
            Node<E> target = path.successors[0];
            Node<E>[] locks = collectLocks(path, target);
            int result = performLocked(locks, 0, 1, path, value, 0);
            if (result == ADDED_OR_REMOVED) {
                return true;
            }
            if (result == ALREADY_PRESENT_OR_ABSENT) {
                return false;
            }
        }
    }

    public boolean contains(E value) {
        requireNonNull(value);

        for (;;) {
            Path<E> path = findPath(value);
            Node<E>[] locks = collectLocks(path, null);
            int result = performLocked(locks, 0, 2, path, value, 0);
            if (result == ADDED_OR_REMOVED) {
                return true;
            }
            if (result == ALREADY_PRESENT_OR_ABSENT) {
                return false;
            }
        }
    }

    public boolean isEmpty() {
        synchronized (head) {
            return head.edges[0].target == null;
        }
    }

    private int performLocked(Node<E>[] locks, int index, int mode,
                              Path<E> path, E value, int height) {
        if (index < locks.length) {
            synchronized (locks[index]) {
                return performLocked(locks, index + 1, mode, path, value, height);
            }
        }

        if (!isValid(path)) {
            return RETRY;
        }

        Node<E> candidate = path.successors[0];
        boolean matches = candidate != null && candidate.value.compareTo(value) == 0;

        if (mode == 0) {
            if (matches) {
                return candidate.marked ? RETRY : ALREADY_PRESENT_OR_ABSENT;
            }

            Node<E> inserted = new Node<E>(value, height);
            for (int level = 0; level < height; level++) {
                inserted.edges[level].target = path.successors[level];
            }

            // Publish level zero first; the predecessor locks keep the path stable.
            path.predecessors[0].edges[0].target = inserted;
            for (int level = 1; level < height; level++) {
                path.predecessors[level].edges[level].target = inserted;
            }
            return ADDED_OR_REMOVED;
        }

        if (mode == 1) {
            if (!matches) {
                return ALREADY_PRESENT_OR_ABSENT;
            }
            if (candidate.marked) {
                return RETRY;
            }

            candidate.marked = true;
            for (int level = 0; level < candidate.height(); level++) {
                if (path.successors[level] == candidate) {
                    path.predecessors[level].edges[level].target =
                            candidate.edges[level].target;
                }
            }
            return ADDED_OR_REMOVED;
        }

        if (matches) {
            return candidate.marked ? RETRY : ADDED_OR_REMOVED;
        }
        return ALREADY_PRESENT_OR_ABSENT;
    }

    private boolean isValid(Path<E> path) {
        for (int level = 0; level < MAX_LEVEL; level++) {
            Node<E> predecessor = path.predecessors[level];
            if (predecessor.marked
                    || predecessor.edges[level].target != path.successors[level]) {
                return false;
            }
        }

        Node<E> candidate = path.successors[0];
        return candidate == null
                || candidate.value.compareTo(path.predecessors[0].value == null
                                               ? candidate.value
                                               : path.predecessors[0].value) >= 0;
    }

    @SuppressWarnings("unchecked")
    private Path<E> findPath(E value) {
        Node<E>[] predecessors = (Node<E>[]) new Node<?>[MAX_LEVEL];
        Node<E>[] successors = (Node<E>[]) new Node<?>[MAX_LEVEL];

        Node<E> current = head;
        for (int level = MAX_LEVEL - 1; level >= 0; level--) {
            Node<E> next = current.edges[level].target;
            while (next != null && next.value.compareTo(value) < 0) {
                current = next;
                next = current.edges[level].target;
            }
            predecessors[level] = current;
            successors[level] = next;
        }

        return new Path<E>(predecessors, successors);
    }

    @SuppressWarnings("unchecked")
    private Node<E>[] collectLocks(Path<E> path, Node<E> extra) {
        Node<E>[] locks = (Node<E>[]) new Node<?>[MAX_LEVEL + 1];
        int count = 0;

        // Predecessors are encountered in ascending list order from high to low levels.
        for (int level = MAX_LEVEL - 1; level >= 0; level--) {
            Node<E> node = path.predecessors[level];
            boolean seen = false;
            for (int i = 0; i < count; i++) {
                if (locks[i] == node) {
                    seen = true;
                    break;
                }
            }
            if (!seen) {
                locks[count++] = node;
            }
        }

        if (extra != null) {
            boolean seen = false;
            for (int i = 0; i < count; i++) {
                if (locks[i] == extra) {
                    seen = true;
                    break;
                }
            }
            if (!seen) {
                locks[count++] = extra;
            }
        }

        Node<E>[] result = (Node<E>[]) new Node<?>[count];
        for (int i = 0; i < count; i++) {
            result[i] = locks[i];
        }
        return result;
    }

    private int randomHeight(E value) {
        long bits = System.nanoTime()
                ^ ((long) value.hashCode() << 32)
                ^ (long) System.identityHashCode(new Object());
        bits ^= bits >>> 33;
        bits *= 0xff51afd7ed558ccdL;
        bits ^= bits >>> 33;

        int height = 1;
        while (height < MAX_LEVEL && (bits & 1L) != 0L) {
            height++;
            bits >>>= 1;
        }
        return height;
    }

    private void requireNonNull(E value) {
        if (value == null) {
            throw new NullPointerException();
        }
    }
}
