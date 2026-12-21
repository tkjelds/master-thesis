@SkipListSet.ThreadSafe
public final class SkipListSet<E extends Comparable<E>> {
    @interface ThreadSafe {}

    private static final int MAX_LEVEL = 32;
    private static final int RETRY = -1;
    private static final int NOT_CHANGED = 0;
    private static final int CHANGED = 1;

    private static final class Node<T extends Comparable<T>> {
        final T value;
        final int level;
        final long order;
        final boolean head;
        final Node<T>[] next;
        volatile boolean deleted;

        @SuppressWarnings("unchecked")
        Node(T value, int level, long order, boolean head) {
            this.value = value;
            this.level = level;
            this.order = order;
            this.head = head;
            this.next = (Node<T>[]) new Node[level + 1];
        }
    }

    private interface LockedAction {
        int execute();
    }

    private final Node<E> head = new Node<E>(null, MAX_LEVEL - 1, 0L, true);
    private final Object randomLock = new Object();
    private final Object countLock = new Object();

    private int randomState = 0x6D2B79F5;
    private long nextOrder = 1L;
    private int elementCount;

    public boolean add(E value) {
        requireNonNull(value);

        int level = nextLevel();
        long order = nextOrder();
        final Node<E> inserted = new Node<E>(value, level, order, false);
        final Node<E>[] predecessors = nodeArray();
        final Node<E>[] successors = nodeArray();

        for (;;) {
            findWindow(value, predecessors, successors);
            final Node<E>[] lockedNodes = collectLocks(predecessors, level, null);

            int result = withLocks(lockedNodes, 0, lockedNodes.length,
                    new LockedAction() {
                        public int execute() {
                            for (int i = 0; i <= inserted.level; i++) {
                                if (predecessors[i].deleted
                                        || predecessors[i].next[i] != successors[i]) {
                                    return RETRY;
                                }
                            }

                            Node<E> first = successors[0];
                            if (first != null && compare(first.value, value) == 0) {
                                return first.deleted ? RETRY : NOT_CHANGED;
                            }

                            for (int i = 0; i <= inserted.level; i++) {
                                if (successors[i] != null && successors[i].deleted) {
                                    return RETRY;
                                }
                                inserted.next[i] = successors[i];
                            }

                            synchronized (countLock) {
                                // Publish at level zero first; this is the insertion's
                                // linearization point.
                                predecessors[0].next[0] = inserted;
                                for (int i = 1; i <= inserted.level; i++) {
                                    predecessors[i].next[i] = inserted;
                                }
                                elementCount++;
                            }
                            return CHANGED;
                        }
                    });

            if (result == RETRY) {
                continue;
            }
            return result == CHANGED;
        }
    }

    public boolean remove(E value) {
        requireNonNull(value);
        final Node<E>[] predecessors = nodeArray();
        final Node<E>[] successors = nodeArray();

        for (;;) {
            findWindow(value, predecessors, successors);
            final Node<E> target = successors[0];

            if (target == null || compare(target.value, value) != 0) {
                return false;
            }

            final Node<E>[] lockedNodes =
                    collectLocks(predecessors, target.level, target);

            int result = withLocks(lockedNodes, 0, lockedNodes.length,
                    new LockedAction() {
                        public int execute() {
                            if (target.deleted) {
                                return RETRY;
                            }
                            for (int i = 0; i <= target.level; i++) {
                                if (predecessors[i].deleted
                                        || predecessors[i].next[i] != target) {
                                    return RETRY;
                                }
                            }

                            synchronized (countLock) {
                                target.deleted = true;
                                // Unlink at level zero first; this is the removal's
                                // linearization point.
                                predecessors[0].next[0] = target.next[0];
                                for (int i = 1; i <= target.level; i++) {
                                    predecessors[i].next[i] = target.next[i];
                                }
                                elementCount--;
                            }
                            return CHANGED;
                        }
                    });

            if (result == RETRY) {
                continue;
            }
            return result == CHANGED;
        }
    }

    public boolean contains(E value) {
        requireNonNull(value);
        final Node<E>[] predecessors = nodeArray();
        final Node<E>[] successors = nodeArray();

        for (;;) {
            findWindow(value, predecessors, successors);
            Node<E> predecessor = predecessors[0];
            Node<E> successor = successors[0];

            synchronized (predecessor) {
                if (predecessor.deleted || predecessor.next[0] != successor) {
                    continue;
                }
                return successor != null
                        && compare(successor.value, value) == 0
                        && !successor.deleted;
            }
        }
    }

    public int size() {
        synchronized (countLock) {
            return elementCount;
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    private void findWindow(E value, Node<E>[] predecessors, Node<E>[] successors) {
        Node<E> current = head;
        for (int level = MAX_LEVEL - 1; level >= 0; level--) {
            Node<E> next = current.next[level];
            while (next != null && compare(next.value, value) < 0) {
                current = next;
                next = current.next[level];
            }
            predecessors[level] = current;
            successors[level] = next;
        }
    }

    private Node<E>[] collectLocks(Node<E>[] predecessors, int level, Node<E> extra) {
        @SuppressWarnings("unchecked")
        Node<E>[] nodes = (Node<E>[]) new Node[MAX_LEVEL + 1];
        int count = 0;

        for (int i = 0; i <= level; i++) {
            Node<E> candidate = predecessors[i];
            boolean present = false;
            for (int j = 0; j < count; j++) {
                if (nodes[j] == candidate) {
                    present = true;
                    break;
                }
            }
            if (!present) {
                nodes[count++] = candidate;
            }
        }

        if (extra != null) {
            boolean present = false;
            for (int j = 0; j < count; j++) {
                if (nodes[j] == extra) {
                    present = true;
                    break;
                }
            }
            if (!present) {
                nodes[count++] = extra;
            }
        }

        // All operations acquire node monitors in the same total order.
        for (int i = 1; i < count; i++) {
            Node<E> candidate = nodes[i];
            int j = i - 1;
            while (j >= 0 && compareLockOrder(nodes[j], candidate) > 0) {
                nodes[j + 1] = nodes[j];
                j--;
            }
            nodes[j + 1] = candidate;
        }

        @SuppressWarnings("unchecked")
        Node<E>[] result = (Node<E>[]) new Node[count];
        for (int i = 0; i < count; i++) {
            result[i] = nodes[i];
        }
        return result;
    }

    private int compareLockOrder(Node<E> first, Node<E> second) {
        if (first == second) {
            return 0;
        }
        if (first.head) {
            return -1;
        }
        if (second.head) {
            return 1;
        }
        int comparison = compare(first.value, second.value);
        if (comparison != 0) {
            return comparison;
        }
        return first.order < second.order ? -1 : 1;
    }

    private int withLocks(Node<E>[] nodes, int index, int count, LockedAction action) {
        if (index == count) {
            return action.execute();
        }
        synchronized (nodes[index]) {
            return withLocks(nodes, index + 1, count, action);
        }
    }

    @SuppressWarnings("unchecked")
    private Node<E>[] nodeArray() {
        return (Node<E>[]) new Node[MAX_LEVEL];
    }

    private int nextLevel() {
        synchronized (randomLock) {
            int value = randomState;
            value ^= value << 13;
            value ^= value >>> 17;
            value ^= value << 5;
            if (value == 0) {
                value = 0x6D2B79F5;
            }
            randomState = value;

            int level = 0;
            while (level < MAX_LEVEL - 1 && (value & 1) != 0) {
                level++;
                value >>>= 1;
            }
            return level;
        }
    }

    private long nextOrder() {
        synchronized (randomLock) {
            return nextOrder++;
        }
    }

    private int compare(E first, E second) {
        return first.compareTo(second);
    }

    private void requireNonNull(E value) {
        if (value == null) {
            throw new NullPointerException("null elements are not supported");
        }
    }
}
