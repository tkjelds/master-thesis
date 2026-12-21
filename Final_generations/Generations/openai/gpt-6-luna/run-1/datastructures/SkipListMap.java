@SkipListMap.ThreadSafe
public class SkipListMap<K extends Comparable<K>, V> {
    @interface ThreadSafe {}

    private static final int MAX_LEVEL = 24;

    private static final class Link<K, V> {
        volatile Node<K, V> value;

        Link(Node<K, V> value) {
            this.value = value;
        }
    }

    private static final class Node<K, V> {
        final K key;
        final Link<K, V>[] links;
        final Object mutex = new Object();
        final long id;
        final boolean head;
        volatile V value;
        volatile boolean deleted;

        @SuppressWarnings("unchecked")
        Node(K key, V value, int level, long id, boolean head) {
            this.key = key;
            this.value = value;
            this.id = id;
            this.head = head;
            this.links = (Link<K, V>[]) new Link[level + 1];
            for (int i = 0; i <= level; i++) {
                this.links[i] = new Link<K, V>(null);
            }
        }

        int level() {
            return links.length - 1;
        }
    }

    private static final class Search<K, V> {
        final Node<K, V>[] predecessors;
        final Node<K, V>[] successors;
        final Node<K, V> found;

        Search(Node<K, V>[] predecessors, Node<K, V>[] successors,
               Node<K, V> found) {
            this.predecessors = predecessors;
            this.successors = successors;
            this.found = found;
        }
    }

    private interface Work {
        void run();
    }

    private final Node<K, V> head;
    private final Object countMutex = new Object();
    private final Object randomMutex = new Object();
    private int count;
    private long nextId = 1;
    private long randomState = 0x9E3779B97F4A7C15L;

    public SkipListMap() {
        head = new Node<K, V>(null, null, MAX_LEVEL, 0, true);
    }

    /**
     * Associates key with value and returns the previous value, or null if
     * the key was absent.
     */
    public V put(K key, V value) {
        requireKey(key);

        for (;;) {
            Search<K, V> search = find(key);
            Node<K, V> target = search.found;
            Node<K, V> inserted = target == null
                    ? newNode(key, value, randomLevel())
                    : null;

            Node<K, V>[] locks = lockNodes(search, target);
            final boolean[] valid = new boolean[1];
            final Object[] previous = new Object[1];

            withLocks(locks, locks.length, 0, new Work() {
                public void run() {
                    if (!isValid(search)) {
                        return;
                    }
                    valid[0] = true;

                    if (target != null) {
                        previous[0] = target.value;
                        target.value = value;
                    } else {
                        for (int i = 0; i <= inserted.level(); i++) {
                            inserted.links[i].value = search.successors[i];
                        }

                        synchronized (countMutex) {
                            search.predecessors[0].links[0].value = inserted;
                            count++;
                        }

                        for (int i = 1; i <= inserted.level(); i++) {
                            search.predecessors[i].links[i].value = inserted;
                        }
                    }
                }
            });

            if (valid[0]) {
                @SuppressWarnings("unchecked")
                V result = (V) previous[0];
                return result;
            }
        }
    }

    public V get(K key) {
        requireKey(key);

        for (;;) {
            Search<K, V> search = find(key);
            Node<K, V> node = search.found;
            if (node == null) {
                return null;
            }
            if (!node.deleted) {
                return node.value;
            }
        }
    }

    public boolean containsKey(K key) {
        requireKey(key);

        for (;;) {
            Node<K, V> node = find(key).found;
            if (node == null) {
                return false;
            }
            if (!node.deleted) {
                return true;
            }
        }
    }

    public V remove(K key) {
        requireKey(key);

        for (;;) {
            Search<K, V> search = find(key);
            Node<K, V> target = search.found;
            if (target == null) {
                return null;
            }

            Node<K, V>[] locks = lockNodes(search, target);
            final boolean[] valid = new boolean[1];
            final Object[] previous = new Object[1];

            withLocks(locks, locks.length, 0, new Work() {
                public void run() {
                    if (!isValid(search) || target.deleted) {
                        return;
                    }
                    valid[0] = true;
                    previous[0] = target.value;

                    for (int i = target.level(); i >= 1; i--) {
                        search.predecessors[i].links[i].value =
                                target.links[i].value;
                    }

                    synchronized (countMutex) {
                        search.predecessors[0].links[0].value =
                                target.links[0].value;
                        target.deleted = true;
                        count--;
                    }
                }
            });

            if (valid[0]) {
                @SuppressWarnings("unchecked")
                V result = (V) previous[0];
                return result;
            }
        }
    }

    public int size() {
        synchronized (countMutex) {
            return count;
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    private void requireKey(K key) {
        if (key == null) {
            throw new NullPointerException("key");
        }
    }

    @SuppressWarnings("unchecked")
    private Search<K, V> find(K key) {
        for (;;) {
            Node<K, V>[] predecessors =
                    (Node<K, V>[]) new Node[MAX_LEVEL + 1];
            Node<K, V>[] successors =
                    (Node<K, V>[]) new Node[MAX_LEVEL + 1];

            Node<K, V> current = head;
            boolean restart = false;

            for (int level = MAX_LEVEL; level >= 0; level--) {
                if (current.deleted) {
                    restart = true;
                    break;
                }

                Node<K, V> next = current.links[level].value;
                while (next != null) {
                    if (next.deleted) {
                        restart = true;
                        break;
                    }
                    if (next.key.compareTo(key) >= 0) {
                        break;
                    }
                    current = next;
                    next = current.links[level].value;
                }

                if (restart) {
                    break;
                }
                predecessors[level] = current;
                successors[level] = current.links[level].value;
            }

            if (restart) {
                continue;
            }

            Node<K, V> candidate = successors[0];
            Node<K, V> found = null;
            if (candidate != null && !candidate.deleted
                    && candidate.key.compareTo(key) == 0) {
                found = candidate;
            }
            return new Search<K, V>(predecessors, successors, found);
        }
    }

    private boolean isValid(Search<K, V> search) {
        for (int i = 0; i <= MAX_LEVEL; i++) {
            Node<K, V> predecessor = search.predecessors[i];
            Node<K, V> successor = search.successors[i];

            if (predecessor.deleted
                    || predecessor.links[i].value != successor
                    || (successor != null && successor.deleted)) {
                return false;
            }
        }

        if (search.found != null) {
            return !search.found.deleted
                    && search.predecessors[0].links[0].value == search.found;
        }
        return true;
    }

    @SuppressWarnings("unchecked")
    private Node<K, V>[] lockNodes(Search<K, V> search, Node<K, V> target) {
        Node<K, V>[] nodes =
                (Node<K, V>[]) new Node[MAX_LEVEL + 2];
        int size = 0;

        for (int i = 0; i <= MAX_LEVEL; i++) {
            Node<K, V> node = search.predecessors[i];
            boolean present = false;
            for (int j = 0; j < size; j++) {
                if (nodes[j] == node) {
                    present = true;
                    break;
                }
            }
            if (!present) {
                nodes[size++] = node;
            }
        }

        if (target != null) {
            boolean present = false;
            for (int i = 0; i < size; i++) {
                if (nodes[i] == target) {
                    present = true;
                    break;
                }
            }
            if (!present) {
                nodes[size++] = target;
            }
        }

        for (int i = 1; i < size; i++) {
            Node<K, V> node = nodes[i];
            int j = i - 1;
            while (j >= 0 && compareNodes(nodes[j], node) > 0) {
                nodes[j + 1] = nodes[j];
                j--;
            }
            nodes[j + 1] = node;
        }

        Node<K, V>[] result = (Node<K, V>[]) new Node[size];
        for (int i = 0; i < size; i++) {
            result[i] = nodes[i];
        }
        return result;
    }

    private int compareNodes(Node<K, V> first, Node<K, V> second) {
        if (first == second) {
            return 0;
        }
        if (first.head) {
            return -1;
        }
        if (second.head) {
            return 1;
        }

        int comparison = first.key.compareTo(second.key);
        if (comparison != 0) {
            return comparison;
        }
        return first.id < second.id ? -1 : 1;
    }

    private void withLocks(Node<K, V>[] nodes, int length, int index,
                           Work work) {
        if (index == length) {
            work.run();
            return;
        }
        synchronized (nodes[index].mutex) {
            withLocks(nodes, length, index + 1, work);
        }
    }

    private Node<K, V> newNode(K key, V value, int level) {
        long id;
        synchronized (randomMutex) {
            id = nextId++;
        }
        return new Node<K, V>(key, value, level, id, false);
    }

    private int randomLevel() {
        synchronized (randomMutex) {
            long x = randomState;
            x ^= x << 13;
            x ^= x >>> 7;
            x ^= x << 17;
            randomState = x;

            int level = 0;
            while (level < MAX_LEVEL && (x & 1L) == 0L) {
                level++;
                x >>>= 1;
            }
            return level;
        }
    }
}
