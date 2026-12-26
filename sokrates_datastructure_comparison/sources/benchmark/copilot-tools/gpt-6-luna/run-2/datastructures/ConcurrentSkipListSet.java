@ConcurrentSkipListSet.ThreadSafe
public final class ConcurrentSkipListSet<E extends Comparable<? super E>> {
    @interface ThreadSafe {}

    private static final int MAX_LEVEL = 32;

    private static final class Node<T> {
        final T value;
        final boolean head;
        final Node<T>[] next;
        volatile boolean deleted;

        @SuppressWarnings("unchecked")
        Node(T value, int level, boolean head) {
            this.value = value;
            this.head = head;
            this.next = (Node<T>[]) new Node<?>[level];
            this.deleted = false;
        }
    }

    private static final class Search<T> {
        final Node<T>[] predecessors;
        final Node<T>[] successors;

        @SuppressWarnings("unchecked")
        Search() {
            predecessors = (Node<T>[]) new Node<?>[MAX_LEVEL];
            successors = (Node<T>[]) new Node<?>[MAX_LEVEL];
        }
    }

    private interface Action {
        void run();
    }

    private final Node<E> head = new Node<>(null, MAX_LEVEL, true);
    private final Object sizeMonitor = new Object();
    private volatile int count;

    public ConcurrentSkipListSet() {
        count = 0;
    }

    public boolean add(E value) {
        requireNonNull(value);
        int level = levelFor(value);

        for (;;) {
            Search<E> search = find(value);
            Node<E>[] locks = lockNodes(search.predecessors, level, null);
            boolean[] result = new boolean[1];

            withLocks(locks, 0, locks.length, () -> {
                if (!valid(search, level)) {
                    return;
                }

                Node<E> candidate = search.successors[0];
                if (candidate != null && compare(candidate, value) == 0) {
                    result[0] = false;
                    return;
                }

                Node<E> inserted = new Node<>(value, level, false);
                for (int i = 0; i < level; i++) {
                    inserted.next[i] = search.successors[i];
                }

                for (int i = 0; i < level; i++) {
                    if (i != 0) {
                        writeNext(search.predecessors[i], i, inserted);
                    }
                }
                writeNext(search.predecessors[0], 0, inserted);
                synchronized (sizeMonitor) {
                    count++;
                }
                result[0] = true;
            });

            if (result[0]) {
                return true;
            }
            if (valid(search, level)) {
                Node<E> candidate = search.successors[0];
                if (candidate != null && compare(candidate, value) == 0
                        && !candidate.deleted) {
                    return false;
                }
            }
        }
    }

    public boolean remove(E value) {
        requireNonNull(value);

        for (;;) {
            Search<E> search = find(value);
            Node<E> candidate = search.successors[0];
            if (candidate == null || compare(candidate, value) != 0) {
                if (valid(search, 1)) {
                    return false;
                }
                continue;
            }

            Node<E>[] locks = lockNodes(search.predecessors, candidate.next.length, candidate);
            boolean[] result = new boolean[1];

            withLocks(locks, 0, locks.length, () -> {
                if (!valid(search, candidate.next.length)
                        || candidate.deleted
                        || search.successors[0] != candidate) {
                    return;
                }

                candidate.deleted = true;
                for (int i = 0; i < candidate.next.length; i++) {
                    writeNext(search.predecessors[i], i, candidate.next[i]);
                }
                synchronized (sizeMonitor) {
                    count--;
                }
                result[0] = true;
            });

            if (result[0]) {
                return true;
            }
        }
    }

    public boolean contains(E value) {
        requireNonNull(value);
        Search<E> search = find(value);
        Node<E> candidate = search.successors[0];
        return candidate != null
                && compare(candidate, value) == 0
                && !candidate.deleted;
    }

    public int size() {
        return count;
    }

    public boolean isEmpty() {
        return count == 0;
    }

    private Search<E> find(E value) {
        Search<E> search = new Search<>();
        Node<E> current = head;

        for (int level = MAX_LEVEL - 1; level >= 0; level--) {
            for (;;) {
                Node<E> next = readNext(current, level);
                if (next != null && compare(next, value) < 0) {
                    current = next;
                } else {
                    search.predecessors[level] = current;
                    search.successors[level] = next;
                    break;
                }
            }
        }
        return search;
    }

    private boolean valid(Search<E> search, int levels) {
        for (int i = 0; i < levels; i++) {
            Node<E> predecessor = search.predecessors[i];
            if (predecessor.deleted
                    || readNext(predecessor, i) != search.successors[i]) {
                return false;
            }
        }
        return true;
    }

    private Node<E>[] lockNodes(Node<E>[] predecessors, int levels, Node<E> extra) {
        @SuppressWarnings("unchecked")
        Node<E>[] nodes = (Node<E>[]) new Node<?>[levels + (extra == null ? 0 : 1)];
        int size = 0;

        for (int i = 0; i < levels; i++) {
            Node<E> node = predecessors[i];
            boolean found = false;
            for (int j = 0; j < size; j++) {
                if (nodes[j] == node) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                nodes[size++] = node;
            }
        }

        if (extra != null) {
            boolean found = false;
            for (int j = 0; j < size; j++) {
                if (nodes[j] == extra) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                nodes[size++] = extra;
            }
        }

        for (int i = 1; i < size; i++) {
            Node<E> node = nodes[i];
            int j = i - 1;
            while (j >= 0 && compareNodesDescending(node, nodes[j]) < 0) {
                nodes[j + 1] = nodes[j];
                j--;
            }
            nodes[j + 1] = node;
        }

        @SuppressWarnings("unchecked")
        Node<E>[] result = (Node<E>[]) new Node<?>[size];
        for (int i = 0; i < size; i++) {
            result[i] = nodes[i];
        }
        return result;
    }

    private int compareNodesDescending(Node<E> first, Node<E> second) {
        if (first == second) {
            return 0;
        }
        if (first.head) {
            return 1;
        }
        if (second.head) {
            return -1;
        }
        return second.value.compareTo(first.value);
    }

    private void withLocks(Node<E>[] nodes, int index, int length, Action action) {
        if (index == length) {
            action.run();
            return;
        }
        synchronized (nodes[index]) {
            withLocks(nodes, index + 1, length, action);
        }
    }

    private Node<E> readNext(Node<E> node, int level) {
        synchronized (node) {
            return node.next[level];
        }
    }

    private void writeNext(Node<E> node, int level, Node<E> next) {
        synchronized (node) {
            node.next[level] = next;
        }
    }

    private int levelFor(E value) {
        int bits = value.hashCode();
        int level = 1;
        while (level < MAX_LEVEL && (bits & 1) == 0) {
            level++;
            bits >>>= 1;
        }
        return level;
    }

    private int compare(Node<E> node, E value) {
        return node.value.compareTo(value);
    }

    private void requireNonNull(E value) {
        if (value == null) {
            throw new NullPointerException();
        }
    }
}
